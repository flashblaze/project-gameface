package com.google.projectgameface;

import java.util.Arrays;

/**
 * Lines the gaze estimate up with one look at a dot whose place on the screen is known.
 *
 * <p>A fit from one sitting places looks several centimetres off in the next one, by nearly the
 * same amount all over the screen. One look at a known spot measures that amount; adding
 * {@link #offset} to every later estimate takes it out.
 *
 * <p>The dot is shown in rounds: {@link #LEAD_MS} for the eyes to get there, then
 * {@link #SAMPLE_MS} of estimates. A round whose estimates are too few or too scattered is
 * followed by another, so nothing is anchored on a face that is not there or on eyes still moving.
 * Heights are fractions of the screen from its top edge.
 */
final class GazeAnchor {

    /**
     * Where the dot sits: on the line below which the page moves on, so that line is where the
     * correction is exact.
     */
    static final float HEIGHT = ScrollController.FORWARD_START;

    static final long LEAD_MS = 1200;
    static final long SAMPLE_MS = 1000;

    private static final int MIN_SAMPLES = 12;

    /**
     * Widest the middle half of a round's estimates may be. A steady look scatters by about half
     * of this; a look that moves during the round goes well past it.
     */
    private static final float MAX_SPREAD = 0.12f;

    private static final int CAPACITY = 64;

    private final float[] heights = new float[CAPACITY];
    private int count;
    private long roundStartMs;
    private boolean done;
    private float offset;

    /** Begins a round at {@code nowMs}, forgetting any earlier anchor. */
    void start(long nowMs) {
        roundStartMs = nowMs;
        count = 0;
        done = false;
        offset = 0;
    }

    /** Feeds one gaze estimate, taken at {@code timeMs}. */
    void onEstimate(long timeMs, float height) {
        long sinceLead = timeMs - roundStartMs - LEAD_MS;
        if (!done && sinceLead >= 0 && sinceLead < SAMPLE_MS && count < CAPACITY) {
            heights[count++] = height;
        }
    }

    /**
     * Closes the round if its time is up, by anchoring or by starting another round.
     *
     * @return whether the estimate is anchored now
     */
    boolean update(long nowMs) {
        if (done || nowMs - roundStartMs < LEAD_MS + SAMPLE_MS) {
            return done;
        }
        Arrays.sort(heights, 0, count);
        if (count >= MIN_SAMPLES
            && heights[count * 3 / 4] - heights[count / 4] <= MAX_SPREAD) {
            offset = HEIGHT - heights[count / 2];
            done = true;
        } else {
            start(nowMs);
        }
        return done;
    }

    boolean isDone() {
        return done;
    }

    /** What to add to an estimate. Zero until {@link #isDone}. */
    float offset() {
        return offset;
    }

    /** How much of the round's lead time is left, from 1 down to 0 once estimates are taken. */
    float leadLeft(long nowMs) {
        return Math.max(0f, Math.min(1f, 1f - (nowMs - roundStartMs) / (float) LEAD_MS));
    }
}
