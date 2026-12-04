package com.google.projectgameface;

/**
 * Plans the synthetic finger that drags the page: where it presses, how far each step moves it and
 * when it lifts. One finger press is dispatched as a chain of short steps so its speed can follow
 * the gaze.
 */
final class ScrollFinger {

    /** One piece of a drag, straight from {@code fromY} to {@code toY} in screen pixels. */
    static final class Step {
        final float fromY;
        final float toY;
        final long durationMs;
        /** True when this step puts the finger down; false when it continues the previous step. */
        final boolean press;
        /** True when the finger comes off the screen at the end of this step. */
        final boolean lift;

        Step(float fromY, float toY, long durationMs, boolean press, boolean lift) {
            this.fromY = fromY;
            this.toY = toY;
            this.durationMs = durationMs;
            this.press = press;
            this.lift = lift;
        }
    }

    private static final long STEP_MS = 60;
    private static final long PRESS_MS = 80;
    private static final long LIFT_MS = 40;

    /** How long the finger rests on a stopped page before lifting, so brief stops don't re-press. */
    private static final long HOLD_MS = 1000;

    /** Longest gap between calls the finger makes up for, so a stall can't turn into a lunge. */
    private static final long MAX_CATCH_UP_MS = 150;

    /** Screen heights where the finger presses to move the page on, and how far it may travel. */
    private static final float FORWARD_PRESS = 0.72f;
    private static final float FORWARD_TRAVEL = 0.5f;
    private static final float BACK_PRESS = 0.35f;

    private final int screenHeightPx;
    private final float touchSlopPx;
    private final float backTravelPx;

    private boolean down;
    /** +1 while moving the page on (finger travels up the screen), -1 while moving it back. */
    private int direction;
    /** Where the finger should be by now, exactly. */
    private float y;
    /** Where the touch on screen actually is: whole pixels, see {@link #next}. */
    private float touchY;
    private long movedAtMs;
    private float limitY;
    private long stoppedSinceMs = -1;

    /**
     * @param touchSlopPx distance a touch must move before apps treat it as a drag
     * @param backTravelPx furthest one press drags the page back. Kept short because a long
     *     downward drag at the top of a page is the browser's pull-to-refresh.
     */
    ScrollFinger(int screenHeightPx, float touchSlopPx, float backTravelPx) {
        this.screenHeightPx = screenHeightPx;
        this.touchSlopPx = touchSlopPx;
        this.backTravelPx = backTravelPx;
    }

    boolean isDown() {
        return down;
    }

    /**
     * The next step for a page that should move at {@code speedPxPerSecond} (positive = on), or
     * null when there is nothing to send right now: the finger is up and should stay up, or it
     * {@link #isDown} and is resting. While it is down, keep calling every few tens of
     * milliseconds.
     *
     * <p>A step that keeps the touch down always moves it by at least a pixel. The system reports
     * a continued stroke that doesn't move as failed and leaves the touch stuck down, and it only
     * accepts a continuation that starts exactly where the last step ended, which whole pixels
     * guarantee.
     */
    Step next(float speedPxPerSecond, long nowMs) {
        int wanted = speedPxPerSecond > 0 ? 1 : speedPxPerSecond < 0 ? -1 : 0;
        if (!down) {
            if (wanted == 0) {
                return null;
            }
            down = true;
            direction = wanted;
            stoppedSinceMs = -1;
            movedAtMs = nowMs;
            float pressY = Math.round(screenHeightPx * (wanted > 0 ? FORWARD_PRESS : BACK_PRESS));
            limitY = wanted > 0
                ? pressY - screenHeightPx * FORWARD_TRAVEL
                : pressY + 2 * touchSlopPx + backTravelPx;
            // A press that lingers inside the touch slop becomes a long-press (text selection,
            // link menus), so get clear of it at once.
            y = pressY - wanted * 2 * touchSlopPx;
            touchY = Math.round(y);
            return new Step(pressY, touchY, PRESS_MS, true, false);
        }
        if (wanted != direction) {
            if (wanted == 0) {
                if (stoppedSinceMs < 0) {
                    stoppedSinceMs = nowMs;
                }
                if (nowMs - stoppedSinceMs < HOLD_MS) {
                    movedAtMs = nowMs;
                    return null;
                }
            }
            return release();
        }
        stoppedSinceMs = -1;
        y -= speedPxPerSecond * Math.min(nowMs - movedAtMs, MAX_CATCH_UP_MS) / 1000f;
        movedAtMs = nowMs;
        if (direction > 0 ? y < limitY : y > limitY) {
            // Out of room: lift, and the next call presses again from the start position.
            return release();
        }
        float toY = Math.round(y);
        if (toY == touchY) {
            return null;
        }
        Step step = new Step(touchY, toY, STEP_MS, false, false);
        touchY = toY;
        return step;
    }

    /** Lifts the finger where it is, or returns null if it is already up. */
    Step release() {
        if (!down) {
            return null;
        }
        down = false;
        return new Step(touchY, touchY, LIFT_MS, false, true);
    }

    /** The touch was taken away from outside (cancelled), so there is no finger down any more. */
    void reset() {
        down = false;
    }
}
