package com.google.projectgameface;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.WindowManager.LayoutParams;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * Measures how well the front camera can tell where on the screen the user is looking.
 *
 * <p>Shows dots one at a time, records eye and head features while the user looks at each, fits the
 * first dots and scores the rest. The result and every raw sample are saved to the app's external
 * files directory.
 */
public class GazeTestActivity extends AppCompatActivity {

    private static final long GET_READY_MS = 2000;
    /** Time to read the request to shift grip and do it. */
    private static final long GRIP_CHANGE_MS = 5000;
    /** Time for the eyes to reach a new dot and stop before samples count. */
    private static final long SETTLE_MS = 700;
    private static final long RECORD_MS = 1000;
    private static final long STATUS_INTERVAL_MS = 500;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ActivityResultLauncher<String> cameraPermission =
        registerForActivityResult(new ActivityResultContracts.RequestPermission(), granted -> {
            if (granted) {
                startCamera();
            }
        });

    // Main thread only.
    private GazeCamera camera;
    private TargetView targetView;
    private View startPanel;
    private View resultPanel;
    private TextView statusText;
    private TextView resultText;
    private EditText labelInput;
    private CheckBox darkCheck;
    private GazeSession session;
    private int targetIndex;
    private boolean recording;
    private int screenWidthPx;
    private int screenHeightPx;
    private float screenWidthCm;
    private float screenHeightCm;
    private int recordedFrames;
    private long inferenceMsSum;
    private double distanceCmSum;
    private int framesSinceStatus;
    private float lastDistanceCm;

    private final Runnable statusTick = new Runnable() {
        @Override
        public void run() {
            if (!hasCameraPermission()) {
                statusText.setText("Camera permission is needed. Tap Start to grant it.");
            } else if (framesSinceStatus == 0) {
                statusText.setText("No face detected. Hold the phone so the front camera sees you.");
            } else {
                statusText.setText(String.format(Locale.US,
                    "Face detected, about %.0f cm away, %d frames/s.",
                    lastDistanceCm, framesSinceStatus * 1000 / STATUS_INTERVAL_MS));
            }
            framesSinceStatus = 0;
            handler.postDelayed(this, STATUS_INTERVAL_MS);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_gaze_test);
        getWindow().addFlags(LayoutParams.FLAG_KEEP_SCREEN_ON);
        // Dots must be able to reach the real top and bottom of the screen.
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        new WindowInsetsControllerCompat(getWindow(), getWindow().getDecorView())
            .hide(WindowInsetsCompat.Type.systemBars());

        DisplayMetrics metrics = new DisplayMetrics();
        getWindowManager().getDefaultDisplay().getRealMetrics(metrics);
        screenWidthPx = metrics.widthPixels;
        screenHeightPx = metrics.heightPixels;
        screenWidthCm = metrics.widthPixels / metrics.xdpi * 2.54f;
        screenHeightCm = metrics.heightPixels / metrics.ydpi * 2.54f;

        targetView = new TargetView(this);
        ((FrameLayout) findViewById(R.id.gazeRoot)).addView(targetView, 0);
        startPanel = findViewById(R.id.gazeStartPanel);
        resultPanel = findViewById(R.id.gazeResultPanel);
        statusText = findViewById(R.id.gazeStatus);
        resultText = findViewById(R.id.gazeResult);
        labelInput = findViewById(R.id.gazeLabel);
        darkCheck = findViewById(R.id.gazeDark);
        findViewById(R.id.gazeStart).setOnClickListener(v -> startTest());
        findViewById(R.id.gazeAgain).setOnClickListener(v -> {
            resultPanel.setVisibility(View.GONE);
            startPanel.setVisibility(View.VISIBLE);
        });

        if (hasCameraPermission()) {
            startCamera();
        } else {
            cameraPermission.launch(Manifest.permission.CAMERA);
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        handler.post(statusTick);
    }

    @Override
    protected void onStop() {
        super.onStop();
        // A run interrupted halfway has gaps in it; drop it instead of scoring it.
        handler.removeCallbacksAndMessages(null);
        if (session != null) {
            session = null;
            recording = false;
            targetView.clear("");
            startPanel.setVisibility(View.VISIBLE);
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (camera != null) {
            camera.close();
        }
    }

    private boolean hasCameraPermission() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED;
    }

    private void startCamera() {
        camera = new GazeCamera(this, this, this::onSample);
    }

    private void onSample(long frameMs, float[] features, float distanceCm, long inferenceMs) {
        framesSinceStatus++;
        lastDistanceCm = distanceCm;
        if (recording) {
            session.add(targetIndex, frameMs, features, distanceCm);
            recordedFrames++;
            inferenceMsSum += inferenceMs;
            distanceCmSum += distanceCm;
        }
    }

    private void startTest() {
        if (!hasCameraPermission()) {
            cameraPermission.launch(Manifest.permission.CAMERA);
            return;
        }
        session = new GazeSession(screenWidthCm, screenHeightCm, System.nanoTime());
        targetIndex = -1;
        recordedFrames = 0;
        inferenceMsSum = 0;
        distanceCmSum = 0;
        startPanel.setVisibility(View.GONE);
        targetView.setDark(darkCheck.isChecked());
        targetView.clear("Follow the dot with your eyes");
        handler.postDelayed(this::nextTarget, GET_READY_MS);
    }

    private void nextTarget() {
        recording = false;
        targetIndex++;
        if (targetIndex == session.targets().size()) {
            showResult();
            return;
        }
        GazeSession.Target target = session.targets().get(targetIndex);
        if (targetIndex > 0 && target.grip != session.targets().get(targetIndex - 1).grip) {
            targetView.clear("Now hold the phone a little differently:\n"
                + "tilt it, move it nearer or further,\nor shift it in your hand.\n\n"
                + "Then keep following the dot.");
            handler.postDelayed(() -> showTarget(target), GRIP_CHANGE_MS);
        } else {
            showTarget(target);
        }
    }

    private void showTarget(GazeSession.Target target) {
        int[] origin = new int[2];
        targetView.getLocationOnScreen(origin);
        targetView.show(
            target.xFraction * screenWidthPx - origin[0],
            target.yFraction * screenHeightPx - origin[1]);
        handler.postDelayed(() -> recording = true, SETTLE_MS);
        handler.postDelayed(this::nextTarget, SETTLE_MS + RECORD_MS);
    }

    private void showResult() {
        GazeSession.Result result = session.finish();
        Date now = new Date();
        String label = labelInput.getText().toString().trim();
        StringBuilder report = new StringBuilder();
        report.append("Gaze test ")
            .append(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(now));
        if (!label.isEmpty()) {
            report.append(" [").append(label).append(']');
        }
        report.append(String.format(Locale.US, "\n%s background, screen %.1f x %.1f cm\n",
            darkCheck.isChecked() ? "Dark" : "Light", screenWidthCm, screenHeightCm));
        if (recordedFrames > 0) {
            report.append(String.format(Locale.US,
                "Face about %.0f cm away, %.0f frames/s, %d ms per frame\n",
                distanceCmSum / recordedFrames,
                recordedFrames * 1000.0 / (session.targets().size() * RECORD_MS),
                inferenceMsSum / recordedFrames));
        }
        report.append('\n').append(result.format());
        RidgeRegression screenHeightModel = session.screenHeightModel();
        if (screenHeightModel != null) {
            GazeCalibration.save(this, screenHeightModel);
            report.append("\nThis run is now the calibration Gaze Scroll uses.\n");
        }

        String name = "gaze-" + new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now);
        if (!label.isEmpty()) {
            name += "-" + label.replaceAll("[^A-Za-z0-9]+", "-");
        }
        File csv = new File(getExternalFilesDir(null), name + ".csv");
        try (Writer out = new BufferedWriter(new FileWriter(csv))) {
            session.writeCsv(out);
            report.append("\nSamples saved to ").append(csv.getPath());
        } catch (IOException e) {
            report.append("\nCould not save samples: ").append(e.getMessage());
        }
        try (Writer out = new FileWriter(new File(getExternalFilesDir(null), name + ".txt"))) {
            out.write(report.toString());
        } catch (IOException e) {
            report.append("\nCould not save this report: ").append(e.getMessage());
        }

        session = null;
        targetView.clear("");
        resultText.setText(report);
        resultPanel.setVisibility(View.VISIBLE);
    }

    /** Full-screen canvas that draws the dot to look at. */
    private static final class TargetView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float dp;
        private boolean dark;
        private boolean hasTarget;
        private float targetX;
        private float targetY;
        private long shownAtMs;
        private String message = "";

        TargetView(Context context) {
            super(context);
            dp = getResources().getDisplayMetrics().density;
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(18 * dp);
        }

        void setDark(boolean dark) {
            this.dark = dark;
        }

        void show(float x, float y) {
            hasTarget = true;
            targetX = x;
            targetY = y;
            shownAtMs = SystemClock.uptimeMillis();
            invalidate();
        }

        void clear(String message) {
            hasTarget = false;
            this.message = message;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            canvas.drawColor(dark ? Color.BLACK : 0xFFF5F5F5);
            paint.setColor(dark ? 0xFFE0E0E0 : 0xFF202124);
            if (!hasTarget) {
                paint.setStyle(Paint.Style.FILL);
                String[] lines = message.split("\n");
                float lineHeight = paint.getFontSpacing();
                float y = getHeight() / 2f - lineHeight * (lines.length - 1) / 2;
                for (String line : lines) {
                    canvas.drawText(line, getWidth() / 2f, y, paint);
                    y += lineHeight;
                }
                return;
            }
            // A ring closing in on the dot gives the eyes something to land on while they settle.
            float settled =
                Math.min(1f, (SystemClock.uptimeMillis() - shownAtMs) / (float) SETTLE_MS);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * dp);
            canvas.drawCircle(targetX, targetY, (28 - 18 * settled) * dp, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFD93025);
            canvas.drawCircle(targetX, targetY, 4 * dp, paint);
            if (settled < 1) {
                postInvalidateOnAnimation();
            }
        }
    }
}
