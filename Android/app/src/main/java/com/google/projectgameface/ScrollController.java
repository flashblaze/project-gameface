package com.google.projectgameface;

import java.util.Arrays;

/**
 * Turns the estimated gaze height into a page speed.
 *
 * <p>Heights are fractions of the screen from its top edge. Speeds are screen heights per second:
 * positive moves the page on (content travels up), negative moves it back.
 *
 * <p>Moving on is proportional: the further below the start line the user looks, the faster the
 * page moves. While reading, that settles with the gaze resting just below the line and the page
 * moving at reading pace, wherever the gaze estimate happens to place the line.
 */
final class ScrollController {

    /**
     * Looking below this line moves the page on. Low enough that reading around the middle of the
     * screen leaves the page still: with the line just under the middle, the page kept creeping
     * while the reader felt they were looking at the middle.
     */
    static final float FORWARD_START = 0.7f;

    /** Looking this low or lower moves the page on at full speed. */
    private static final float FORWARD_FULL = 0.97f;
    private static final float FORWARD_MAX_SPEED = 0.15f;

    /**
     * How fast moving on may speed up, in screen heights per second, per second. Slow enough that
     * a one-second glance down the page barely moves it; slowing down is immediate.
     */
    private static final float FORWARD_RAMP = 0.05f;
    private static final long MAX_RAMP_GAP_MS = 200;

    /**
     * Two things move the page back, each once held for {@link #BACK_DWELL_MS}.
     *
     * <p>The first is looking above this line. A deliberate look at the top edge is estimated
     * around 0.25 to 0.35, not 0, once the grip has drifted from the calibration, while reading the
     * top lines of a page sits only a little lower, so this line cannot go much further down.
     */
    static final float BACK_START = 0.3f;

    /** The hold above {@link #BACK_START} starts over once the gaze drops below this line. */
    private static final float TOP_EXIT = 0.38f;

    /**
     * The second is looking up: the gaze was at {@link #LOOK_UP_FROM} or lower, where reading with
     * the page moving happens, and within {@link #LOOK_UP_WITHIN_MS} it is above
     * {@link #LOOK_UP_TO}. Reading the first lines of a page reaches the same heights, but does
     * not get there from below.
     */
    private static final float LOOK_UP_FROM = 0.65f;
    private static final float LOOK_UP_TO = 0.5f;
    private static final long LOOK_UP_WITHIN_MS = 2500;

    /** Once moving back, the page keeps going until the gaze drops below this line. */
    private static final float BACK_STOP = 0.55f;
    private static final long BACK_DWELL_MS = 1500;
    private static final float BACK_SPEED = 0.3f;

    /**
     * The gaze height used is the median over this window. A blink throws the estimate off for
     * about 300 ms, so it has to stay under half of the window to be voted out.
     */
    private static final long WINDOW_MS = 800;

    /** Without a sample for this long (face lost, eyes closed) the page stops. */
    private static final long STALE_MS = 400;

    /** How long to stay out of the way after something else took over the touch screen. */
    private static final long INTERRUPT_PAUSE_MS = 2000;

    /**
     * An estimate further than this beyond the top or bottom edge means the user is looking
     * somewhere else, not at the screen. Generous above the top: a deliberate look up to move the
     * page back has been estimated as far out as -0.7. Reading the bottom lines has been estimated
     * up to 0.19 past the bottom edge.
     */
    private static final float OFF_SCREEN_ABOVE = 1f;
    private static final float OFF_SCREEN_BELOW = 0.4f;

    private static final int CAPACITY = 64;

    private final long[] times = new long[CAPACITY];
    private final float[] heights = new float[CAPACITY];
    private final float[] sorted = new float[CAPACITY];
    private int count;
    private float gaze = Float.NaN;
    private long topSinceMs = -1;
    /** When the gaze was last down where reading happens, or -1. */
    private long lowAtMs = -1;
    private long lookUpSinceMs = -1;
    private boolean movingBack;
    private long pausedUntilMs;
    private float forwardSpeed;
    private long speedAtMs;

    /** Feeds one gaze estimate, taken at {@code timeMs}. */
    void onGaze(long timeMs, float height) {
        int expired = 0;
        while (expired < count && timeMs - times[expired] > WINDOW_MS) {
            expired++;
        }
        if (count - expired == CAPACITY) {
            expired++;
        }
        System.arraycopy(times, expired, times, 0, count - expired);
        System.arraycopy(heights, expired, heights, 0, count - expired);
        count -= expired;
        times[count] = timeMs;
        heights[count] = height;
        count++;

        // Until the window has filled up, a few odd frames would decide the median.
        if (timeMs - times[0] < WINDOW_MS * 3 / 4) {
            gaze = Float.NaN;
            return;
        }
        System.arraycopy(heights, 0, sorted, 0, count);
        Arrays.sort(sorted, 0, count);
        gaze = sorted[count / 2];

        if (isOffScreen(gaze)) {
            stopMovingBack();
            return;
        }
        if (gaze >= LOOK_UP_FROM) {
            lowAtMs = timeMs;
        }
        if (gaze > TOP_EXIT) {
            topSinceMs = -1;
        } else if (gaze < BACK_START && topSinceMs < 0) {
            topSinceMs = timeMs;
        }
        if (gaze > BACK_STOP) {
            if (movingBack) {
                // The eyes follow the text down and stop the page before the user is done.
                // Counting that as coming from below lets a second look up carry on.
                lowAtMs = timeMs;
            }
            lookUpSinceMs = -1;
            movingBack = false;
        } else if (gaze < LOOK_UP_TO && lookUpSinceMs < 0
            && lowAtMs >= 0 && timeMs - lowAtMs <= LOOK_UP_WITHIN_MS) {
            lookUpSinceMs = timeMs;
        }
        boolean heldAtTop =
            topSinceMs >= 0 && gaze < BACK_START && timeMs - topSinceMs >= BACK_DWELL_MS;
        boolean heldLookingUp =
            lookUpSinceMs >= 0 && timeMs - lookUpSinceMs >= BACK_DWELL_MS;
        if (heldAtTop || heldLookingUp) {
            movingBack = true;
        }
    }

    private void stopMovingBack() {
        topSinceMs = -1;
        lookUpSinceMs = -1;
        movingBack = false;
    }

    /** Something else (the user's finger) took the touch screen at {@code nowMs}. */
    void onInterrupted(long nowMs) {
        pausedUntilMs = nowMs + INTERRUPT_PAUSE_MS;
    }

    /** The smoothed gaze height the speed is based on, or NaN when there is none right now. */
    float gaze(long nowMs) {
        if (count == 0 || nowMs - times[count - 1] > STALE_MS) {
            count = 0;
            gaze = Float.NaN;
            lowAtMs = -1;
            stopMovingBack();
        }
        return gaze;
    }

    /** The speed the page should move at right now. Call it regularly: it ramps between calls. */
    float speed(long nowMs) {
        float elapsedSeconds = Math.min(nowMs - speedAtMs, MAX_RAMP_GAP_MS) / 1000f;
        speedAtMs = nowMs;
        float height = gaze(nowMs);
        float target = 0;
        if (!Float.isNaN(height) && nowMs >= pausedUntilMs && !isOffScreen(height)) {
            if (movingBack) {
                forwardSpeed = 0;
                return -BACK_SPEED;
            }
            if (height > FORWARD_START) {
                target = FORWARD_MAX_SPEED
                    * Math.min(1f, (height - FORWARD_START) / (FORWARD_FULL - FORWARD_START));
            }
        }
        forwardSpeed = Math.min(target, forwardSpeed + FORWARD_RAMP * elapsedSeconds);
        return forwardSpeed;
    }

    private static boolean isOffScreen(float height) {
        return height < -OFF_SCREEN_ABOVE || height > 1 + OFF_SCREEN_BELOW;
    }
}
