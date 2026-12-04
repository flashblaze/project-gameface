package com.google.projectgameface;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ScrollControllerTest {

    private static final long FRAME_MS = 40;

    private final ScrollController controller = new ScrollController();
    private long now = 10_000;

    /**
     * Feeds camera frames with the gaze held at {@code height} for {@code durationMs}, asking for
     * the speed after each frame as the service does.
     */
    private void look(float height, long durationMs) {
        for (long end = now + durationMs; now < end; now += FRAME_MS) {
            controller.onGaze(now, height);
            controller.speed(now);
        }
    }

    @Test
    public void speed_growsTheFurtherBelowTheStartLineTheUserLooks() {
        look(0.4f, 2000);
        assertEquals(0f, controller.speed(now), 0f);
        look(0.6f, 3000);
        assertEquals("reading around the middle", 0f, controller.speed(now), 0f);

        look(0.77f, 2000);
        float justBelow = controller.speed(now);
        look(0.95f, 2000);
        float wellBelow = controller.speed(now);
        look(1.1f, 2000);
        float bottomEdge = controller.speed(now);

        assertTrue("just below " + justBelow, justBelow > 0);
        assertTrue(wellBelow > 2 * justBelow);
        assertTrue(bottomEdge >= wellBelow);
        // The page must never be flung: at most a third of a screen per second.
        assertTrue("bottom edge " + bottomEdge, bottomEdge < 0.34f);
    }

    @Test
    public void speed_buildsUpGradually_soAGlanceDownBarelyMovesThePage() {
        look(0.4f, 2000);

        look(0.95f, 1000);
        float afterGlance = controller.speed(now);
        look(0.95f, 3000);
        float afterStaring = controller.speed(now);
        look(0.4f, 600);
        float afterLookingUp = controller.speed(now);

        assertTrue("after a glance " + afterGlance, afterGlance < 0.04f);
        assertTrue("after staring " + afterStaring, afterStaring > 3 * afterGlance);
        assertEquals("slowing down is immediate", 0f, afterLookingUp, 0f);
    }

    @Test
    public void speed_isZeroWhileTheUserLooksPastTheScreen() {
        look(0.8f, 2000);
        assertTrue(controller.speed(now) > 0);

        // Looking at something below the phone.
        look(1.6f, 2000);
        assertEquals(0f, controller.speed(now), 0f);

        // Looking well over the top of the phone, for longer than the dwell that moves back.
        look(-1.5f, 4000);
        assertEquals(0f, controller.speed(now), 0f);
    }

    @Test
    public void speed_ignoresABlink() {
        look(0.4f, 2000);
        // A blink reads as a 300 ms plunge towards the bottom of the screen.
        for (long end = now + 300; now < end; now += FRAME_MS) {
            controller.onGaze(now, 1.2f);
            assertEquals(0f, controller.speed(now), 0f);
        }
        for (long end = now + 1000; now < end; now += FRAME_MS) {
            controller.onGaze(now, 0.4f);
            assertEquals(0f, controller.speed(now), 0f);
        }
    }

    @Test
    public void speed_movesBackOnlyAfterDwellingAtTheTop_andUntilTheGazeComesDown() {
        look(0.4f, 2000);
        look(0.05f, 1000);
        assertEquals("a glance at the top", 0f, controller.speed(now), 0f);

        look(0.05f, 1500);
        assertTrue(controller.speed(now) < 0);
        // Following the text as it comes down the upper half must not stop the page again.
        look(0.45f, 1000);
        assertTrue(controller.speed(now) < 0);

        look(0.6f, 1000);
        assertEquals(0f, controller.speed(now), 0f);
    }

    @Test
    public void speed_movesBackWhenTheUserLooksUpFromReadingAndHoldsThere() {
        look(0.8f, 2000);
        assertTrue(controller.speed(now) > 0);

        // Up into the upper half, though nowhere near the top line.
        look(0.42f, 1000);
        assertEquals("a glance up", 0f, controller.speed(now), 0f);
        look(0.42f, 1500);
        assertTrue(controller.speed(now) < 0);

        look(0.6f, 1000);
        assertEquals(0f, controller.speed(now), 0f);

        // Looking up again right after it stopped carries on, without reading low in between.
        look(0.42f, 2500);
        assertTrue(controller.speed(now) < 0);
    }

    @Test
    public void speed_staysZeroInTheUpperHalfUnlessTheGazeJustCameFromBelow() {
        // Reading the first lines of a page.
        look(0.42f, 5000);
        assertEquals(0f, controller.speed(now), 0f);

        // Reading low, then working slowly back up the screen over several seconds.
        look(0.8f, 2000);
        look(0.6f, 4000);
        look(0.42f, 4000);
        assertEquals(0f, controller.speed(now), 0f);
    }

    @Test
    public void speed_movesBackForADeliberateLookUp_evenWhenEstimatedAboveTheScreen() {
        look(0.5f, 2000);

        look(-0.5f, 3000);

        assertTrue(controller.speed(now) < 0);
    }

    @Test
    public void speed_stopsWhenTheFaceIsLost_andNeedsFreshFramesToResume() {
        look(0.8f, 2000);
        assertTrue(controller.speed(now) > 0);

        now += 500;
        assertEquals(0f, controller.speed(now), 0f);

        controller.onGaze(now, 0.8f);
        assertEquals("one frame after a gap", 0f, controller.speed(now), 0f);
        look(0.8f, 1000);
        assertTrue(controller.speed(now) > 0);
    }

    @Test
    public void speed_staysOutOfTheWayForAWhileAfterAnInterruption() {
        look(0.8f, 2000);
        controller.onInterrupted(now);

        look(0.8f, 1500);
        assertEquals(0f, controller.speed(now), 0f);
        look(0.8f, 1000);
        assertTrue(controller.speed(now) > 0);
    }
}
