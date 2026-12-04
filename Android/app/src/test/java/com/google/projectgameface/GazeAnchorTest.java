package com.google.projectgameface;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class GazeAnchorTest {

    private static final long FRAME_MS = 40;
    private static final long ROUND_MS = GazeAnchor.LEAD_MS + GazeAnchor.SAMPLE_MS;

    /** Feeds one estimate per camera frame over [fromMs, toMs), closing rounds as it goes. */
    private static void look(GazeAnchor anchor, long fromMs, long toMs, float height) {
        for (long t = fromMs; t < toMs; t += FRAME_MS) {
            anchor.onEstimate(t, height + (t / FRAME_MS % 2 == 0 ? 0.02f : -0.02f));
            anchor.update(t);
        }
    }

    @Test
    public void steadyLookMovesTheEstimateOntoTheDot() {
        GazeAnchor anchor = new GazeAnchor();
        anchor.start(1000);
        look(anchor, 1000, 1000 + ROUND_MS, 0.45f);
        assertFalse(anchor.isDone());

        assertTrue(anchor.update(1000 + ROUND_MS));
        assertEquals(GazeAnchor.HEIGHT, 0.45f + anchor.offset(), 0.03f);
    }

    @Test
    public void whereTheEyesWereBeforeTheyReachedTheDotDoesNotCount() {
        GazeAnchor anchor = new GazeAnchor();
        anchor.start(0);
        look(anchor, 0, GazeAnchor.LEAD_MS, 0.1f);
        look(anchor, GazeAnchor.LEAD_MS, ROUND_MS, 0.9f);

        assertTrue(anchor.update(ROUND_MS));
        assertEquals(GazeAnchor.HEIGHT, 0.9f + anchor.offset(), 0.03f);
    }

    @Test
    public void eyesStillMovingGetAnotherRound() {
        GazeAnchor anchor = new GazeAnchor();
        anchor.start(0);
        long half = GazeAnchor.LEAD_MS + GazeAnchor.SAMPLE_MS / 2;
        look(anchor, 0, half, 0.2f);
        look(anchor, half, ROUND_MS, 0.8f);
        assertFalse(anchor.update(ROUND_MS));
        assertEquals(0f, anchor.offset(), 0f);

        look(anchor, ROUND_MS, 2 * ROUND_MS, 0.8f);
        assertTrue(anchor.update(2 * ROUND_MS));
        assertEquals(GazeAnchor.HEIGHT, 0.8f + anchor.offset(), 0.03f);
    }

    @Test
    public void noFaceKeepsTheDotUp() {
        GazeAnchor anchor = new GazeAnchor();
        anchor.start(0);
        assertFalse(anchor.update(ROUND_MS));
        assertFalse(anchor.update(5 * ROUND_MS));
        assertEquals(1f, anchor.leadLeft(5 * ROUND_MS), 0f);
    }
}
