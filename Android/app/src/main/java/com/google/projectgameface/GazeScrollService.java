package com.google.projectgameface;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.widget.Toast;
import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;
import androidx.lifecycle.LifecycleRegistry;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Scrolls the browser by gaze: looking low on the page moves it on, looking at the very top for a
 * moment moves it back.
 *
 * <p>Runs as an accessibility service because that is the only way to send touch gestures to
 * another app, and because it lets the camera run without the app being on screen. It reads no
 * screen content: the only events it listens to are window changes, to know which app is in front.
 * The camera is open only while the service is switched on ({@link #setActive}), a browser is in
 * front and the screen is on.
 *
 * <p>The first time it runs after being switched on it shows a dot to look at, which lines the
 * stored calibration up with how the phone is held now ({@link GazeAnchor}).
 */
public class GazeScrollService extends AccessibilityService implements LifecycleOwner {

    private static final Set<String> BROWSERS = new HashSet<>(Arrays.asList(
        "com.android.chrome",
        "com.brave.browser",
        "org.mozilla.firefox",
        "com.sec.android.app.sbrowser"));

    private static final String SYSTEM_UI = "com.android.systemui";

    /** Where across the screen the synthetic finger drags, clear of the edge back-gesture zones. */
    private static final float FINGER_X = 0.8f;
    private static final float BACK_TRAVEL_DP = 48;

    private static final String TAG = "GazeScroll";
    private static final long LOG_INTERVAL_MS = 1000;

    /** How soon to look again while the finger rests on the page with nothing to send. */
    private static final long REST_POLL_MS = 30;

    /** How often the dot is redrawn while its ring closes in. */
    private static final long DOT_FRAME_MS = 16;

    /** The connected service, if any. Main thread only, like everything else in this class. */
    private static GazeScrollService instance;

    private final LifecycleRegistry lifecycle = new LifecycleRegistry(this);
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable pumpAgain = this::pump;
    private final Runnable anchorAgain = this::updateAnchor;
    private final BroadcastReceiver screenReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            screenOn = Intent.ACTION_SCREEN_ON.equals(intent.getAction());
            updateTracking();
        }
    };
    private final GestureResultCallback gestureCallback = new GestureResultCallback() {
        @Override
        public void onCompleted(GestureDescription gesture) {
            gestureInFlight = false;
            pump();
        }

        @Override
        public void onCancelled(GestureDescription gesture) {
            onGestureLost();
        }
    };

    private boolean active;
    private boolean inBrowser;
    private boolean screenOn;
    /** Camera running and gestures allowed: active, a browser in front and the screen on. */
    private boolean tracking;

    private GazeCamera camera;
    private RidgeRegression screenHeightModel;
    private ScrollController controller;
    private ScrollFinger finger;
    private GestureDescription.StrokeDescription stroke;
    private boolean gestureInFlight;
    private GazeStrip strip;
    /** New each time the service is switched on; done once the user has looked at the dot. */
    private GazeAnchor anchor;
    /** On screen while tracking, until {@link #anchor} is done. */
    private AnchorDot dot;
    private int screenWidthPx;
    private int screenHeightPx;
    private long lastLogMs;

    /** Whether the user has enabled the service in the system's accessibility settings. */
    static boolean isConnected() {
        return instance != null;
    }

    static boolean isActive() {
        return instance != null && instance.active;
    }

    /** Switches gaze scrolling on or off. Does nothing unless {@link #isConnected}. */
    static void setActive(boolean active) {
        if (instance != null) {
            instance.activate(active);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        lifecycle.setCurrentState(Lifecycle.State.CREATED);
    }

    @Override
    protected void onServiceConnected() {
        instance = this;
        screenOn = getSystemService(PowerManager.class).isInteractive();
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        ContextCompat.registerReceiver(
            this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    public void onDestroy() {
        if (instance == this) {
            activate(false);
            unregisterReceiver(screenReceiver);
            handler.removeCallbacks(pumpAgain);
            instance = null;
        }
        lifecycle.setCurrentState(Lifecycle.State.DESTROYED);
        super.onDestroy();
    }

    @NonNull
    @Override
    public Lifecycle getLifecycle() {
        return lifecycle;
    }

    @Override
    public void onInterrupt() {}

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        if (event.getEventType() != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
            || event.getPackageName() == null) {
            return;
        }
        String app = event.getPackageName().toString();
        // The keyboard and the notification shade open over the browser without replacing it, and
        // nothing announces the browser again when they close.
        if (app.equals(SYSTEM_UI) || app.equals(keyboardPackage())) {
            return;
        }
        // Same for this service's own overlay; this app's activities do replace the browser.
        if (app.equals(getPackageName()) && !isOwnActivity(event.getClassName())) {
            return;
        }
        inBrowser = BROWSERS.contains(app);
        updateTracking();
    }

    private String keyboardPackage() {
        String id = Settings.Secure.getString(
            getContentResolver(), Settings.Secure.DEFAULT_INPUT_METHOD);
        ComponentName keyboard = id == null ? null : ComponentName.unflattenFromString(id);
        return keyboard == null ? null : keyboard.getPackageName();
    }

    private boolean isOwnActivity(CharSequence className) {
        if (className == null) {
            return false;
        }
        try {
            getPackageManager().getActivityInfo(
                new ComponentName(getPackageName(), className.toString()), 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private void activate(boolean on) {
        if (on == active) {
            return;
        }
        if (on) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
                toast("Gaze Scroll needs the camera. Open Gaze Test once to allow it.");
                return;
            }
            if (GazeCalibration.load(this) == null) {
                toast("Gaze Scroll needs a calibration. Finish one Gaze Test run first.");
                return;
            }
            camera = new GazeCamera(this, this, this::onSample);
            anchor = new GazeAnchor();
        } else {
            camera.close();
            camera = null;
        }
        active = on;
        updateTracking();
    }

    private void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    private void updateTracking() {
        boolean wanted = active && inBrowser && screenOn;
        if (wanted == tracking) {
            return;
        }
        tracking = wanted;
        Log.i(TAG, "tracking " + (tracking ? "started" : "stopped")
            + " (on=" + active + ", browser=" + inBrowser + ", screen=" + screenOn + ")");
        if (tracking) {
            DisplayMetrics metrics = new DisplayMetrics();
            WindowManager windows = getSystemService(WindowManager.class);
            windows.getDefaultDisplay().getRealMetrics(metrics);
            screenWidthPx = metrics.widthPixels;
            screenHeightPx = metrics.heightPixels;
            // Loaded on every start so a new Gaze Test run takes effect without a restart.
            screenHeightModel = GazeCalibration.load(this);
            controller = new ScrollController();
            finger = new ScrollFinger(
                screenHeightPx,
                ViewConfiguration.get(this).getScaledTouchSlop(),
                BACK_TRAVEL_DP * metrics.density);
            strip = new GazeStrip(this, screenHeightPx);
            windows.addView(strip, overlayParams((int) (GazeStrip.WIDTH_DP * metrics.density)));
            if (!anchor.isDone()) {
                anchor.start(SystemClock.uptimeMillis());
                dot = new AnchorDot(this, anchor, screenWidthPx, screenHeightPx);
                windows.addView(dot, overlayParams(WindowManager.LayoutParams.MATCH_PARENT));
                handler.postDelayed(anchorAgain, DOT_FRAME_MS);
            }
            lifecycle.setCurrentState(Lifecycle.State.RESUMED);
        } else {
            lifecycle.setCurrentState(Lifecycle.State.CREATED);
            getSystemService(WindowManager.class).removeView(strip);
            strip = null;
            removeDot();
            pump();
        }
    }

    private void onSample(long timeMs, float[] features, float distanceCm, long inferenceMs) {
        if (!tracking) {
            return;
        }
        float estimate = (float) screenHeightModel.predict(features);
        if (anchor.isDone()) {
            controller.onGaze(timeMs, estimate + anchor.offset());
        } else {
            anchor.onEstimate(timeMs, estimate);
        }
        pump();
    }

    /** Redraws the dot, and takes it away once the user has looked at it. */
    private void updateAnchor() {
        if (anchor.update(SystemClock.uptimeMillis())) {
            Log.i(TAG, "anchored: the dot at " + GazeAnchor.HEIGHT + " was estimated at "
                + (GazeAnchor.HEIGHT - anchor.offset()));
            removeDot();
            return;
        }
        dot.invalidate();
        handler.postDelayed(anchorAgain, DOT_FRAME_MS);
    }

    private void removeDot() {
        handler.removeCallbacks(anchorAgain);
        if (dot != null) {
            getSystemService(WindowManager.class).removeView(dot);
            dot = null;
        }
    }

    /** A window over everything, from the screen's right edge, that passes touches on. */
    private static WindowManager.LayoutParams overlayParams(int widthPx) {
        WindowManager.LayoutParams params = new WindowManager.LayoutParams(
            widthPx,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.END;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            params.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        return params;
    }

    /** Sends the finger's next step, unless one is still on its way. */
    private void pump() {
        handler.removeCallbacks(pumpAgain);
        if (gestureInFlight || finger == null) {
            return;
        }
        long now = SystemClock.uptimeMillis();
        ScrollFinger.Step step;
        if (tracking) {
            float speed = controller.speed(now);
            strip.show(controller.gaze(now), speed);
            if (now - lastLogMs >= LOG_INTERVAL_MS) {
                lastLogMs = now;
                Log.i(TAG, "gaze=" + controller.gaze(now) + " speed=" + speed
                    + " finger=" + (finger.isDown() ? "down" : "up"));
            }
            step = finger.next(speed * screenHeightPx, now);
        } else {
            step = finger.release();
        }
        if (step == null) {
            // Camera frames normally bring the next call, but they stop when the face is lost.
            if (finger.isDown()) {
                handler.postDelayed(pumpAgain, REST_POLL_MS);
            }
            return;
        }
        Path path = new Path();
        path.moveTo(FINGER_X * screenWidthPx, step.fromY);
        path.lineTo(FINGER_X * screenWidthPx, step.toY);
        stroke = step.press
            ? new GestureDescription.StrokeDescription(path, 0, step.durationMs, !step.lift)
            : stroke.continueStroke(path, 0, step.durationMs, !step.lift);
        gestureInFlight = dispatchGesture(
            new GestureDescription.Builder().addStroke(stroke).build(), gestureCallback, null);
        if (!gestureInFlight) {
            onGestureLost();
        }
    }

    /** The system dropped the synthetic touch, which is what a real finger on the screen does. */
    private void onGestureLost() {
        gestureInFlight = false;
        finger.reset();
        Log.i(TAG, "touch gesture dropped; pausing");
        if (controller != null) {
            controller.onInterrupted(SystemClock.uptimeMillis());
        }
    }

    /**
     * Thin strip down the right edge showing what the service thinks: lines where moving on and
     * moving back start, and a marker at the estimated gaze height, coloured while the page moves.
     */
    private static final class GazeStrip extends View {
        static final int WIDTH_DP = 6;

        private final Paint paint = new Paint();
        private final int screenHeightPx;
        private final float dp;
        private final int[] origin = new int[2];
        private float gaze = Float.NaN;
        private float speed;

        GazeStrip(Context context, int screenHeightPx) {
            super(context);
            this.screenHeightPx = screenHeightPx;
            dp = getResources().getDisplayMetrics().density;
        }

        void show(float gaze, float speed) {
            this.gaze = gaze;
            this.speed = speed;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            getLocationOnScreen(origin);
            paint.setColor(0x80808080);
            drawMark(canvas, ScrollController.FORWARD_START, 1);
            drawMark(canvas, ScrollController.BACK_START, 1);
            if (!Float.isNaN(gaze)) {
                paint.setColor(speed > 0 ? 0xFF1E8E3E : speed < 0 ? 0xFFE8710A : 0xFF9AA0A6);
                drawMark(canvas, Math.max(0f, Math.min(1f, gaze)), 6);
            }
        }

        private void drawMark(Canvas canvas, float height, float halfThicknessDp) {
            float y = height * screenHeightPx - origin[1];
            canvas.drawRect(
                0, y - halfThicknessDp * dp, getWidth(), y + halfThicknessDp * dp, paint);
        }
    }

    /** The dot to look at while {@link GazeAnchor} lines the estimate up. */
    private static final class AnchorDot extends View {
        private static final String LABEL = "Look at the dot";

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final GazeAnchor anchor;
        private final int screenWidthPx;
        private final int screenHeightPx;
        private final float dp;
        private final int[] origin = new int[2];

        AnchorDot(Context context, GazeAnchor anchor, int screenWidthPx, int screenHeightPx) {
            super(context);
            this.anchor = anchor;
            this.screenWidthPx = screenWidthPx;
            this.screenHeightPx = screenHeightPx;
            dp = getResources().getDisplayMetrics().density;
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(14 * dp);
            paint.setStrokeWidth(2 * dp);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            getLocationOnScreen(origin);
            float x = screenWidthPx / 2f - origin[0];
            float y = GazeAnchor.HEIGHT * screenHeightPx - origin[1];
            float labelHalfWidth = paint.measureText(LABEL) / 2 + 12 * dp;

            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xE6202124);
            canvas.drawCircle(x, y, 36 * dp, paint);
            canvas.drawRoundRect(
                x - labelHalfWidth, y + 44 * dp, x + labelHalfWidth, y + 72 * dp,
                14 * dp, 14 * dp, paint);

            paint.setColor(0xFFFFFFFF);
            canvas.drawText(LABEL, x, y + 63 * dp, paint);
            canvas.drawCircle(x, y, 5 * dp, paint);
            // The ring closes in on the dot while the eyes get there, then holds still.
            paint.setStyle(Paint.Style.STROKE);
            float leadLeft = anchor.leadLeft(SystemClock.uptimeMillis());
            canvas.drawCircle(x, y, (9 + 23 * leadLeft) * dp, paint);
        }
    }
}
