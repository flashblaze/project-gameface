package com.google.projectgameface;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ScrollFingerTest {

    private static final int SCREEN_HEIGHT = 2340;
    private static final float TOUCH_SLOP = 24;
    private static final float BACK_TRAVEL = 144;
    private static final long POLL_MS = 30;

    private final ScrollFinger finger = new ScrollFinger(SCREEN_HEIGHT, TOUCH_SLOP, BACK_TRAVEL);
    private long now = 5_000;
    private long calledAt;

    /**
     * Asks for the next step as the service would: again once a step has played out, or a little
     * later when there was nothing to send. Checks what the system demands of every step.
     */
    private ScrollFinger.Step step(float speed) {
        calledAt = now;
        ScrollFinger.Step step = finger.next(speed, now);
        if (step == null) {
            now += POLL_MS;
            return null;
        }
        now += step.durationMs;
        assertEquals("whole pixels", Math.round(step.fromY), step.fromY, 0f);
        assertEquals("whole pixels", Math.round(step.toY), step.toY, 0f);
        assertTrue("a step that keeps the touch down must move it",
            step.lift || step.fromY != step.toY);
        return step;
    }

    @Test
    public void next_staysUpWhileThePageShouldNotMove() {
        assertNull(step(0));
        assertFalse(finger.isDown());
    }

    @Test
    public void next_pressesAndClearsTheTouchSlopBeforeALongPressCanFire() {
        ScrollFinger.Step press = step(40);

        assertTrue(press.press);
        assertFalse(press.lift);
        // Moving the page on means dragging up the screen.
        assertTrue(press.fromY - press.toY > TOUCH_SLOP);
        assertTrue(press.durationMs < 400);
    }

    @Test
    public void next_dragsAtTheRequestedSpeedInOneUnbrokenTouch() {
        long pressedAt = now;
        ScrollFinger.Step previous = step(200);
        float startY = previous.toY;

        for (int i = 0; i < 20; i++) {
            ScrollFinger.Step next = step(200);
            assertFalse(next.press);
            assertFalse(next.lift);
            assertEquals(previous.toY, next.fromY, 0f);
            previous = next;
        }

        assertEquals(200f * (calledAt - pressedAt) / 1000f, startY - previous.toY, 1f);
    }

    @Test
    public void next_creepsAtSpeedsBelowAPixelPerStep() {
        long pressedAt = now;
        float startY = step(5).toY;
        float y = startY;

        while (now - pressedAt < 4000) {
            ScrollFinger.Step next = step(5);
            if (next != null) {
                assertEquals(y, next.fromY, 0f);
                y = next.toY;
            }
        }

        assertTrue(finger.isDown());
        assertEquals(5f * (calledAt - pressedAt) / 1000f, startY - y, 1f);
    }

    @Test
    public void next_liftsAndPressesAgainWhenItRunsOutOfScreen() {
        ScrollFinger.Step first = step(2000);
        ScrollFinger.Step step = first;
        while (!step.lift) {
            assertTrue("finger left the screen at " + step.toY, step.toY > 0.1f * SCREEN_HEIGHT);
            step = step(2000);
        }
        assertFalse(finger.isDown());

        ScrollFinger.Step again = step(2000);
        assertTrue(again.press);
        assertEquals(first.fromY, again.fromY, 0f);
    }

    @Test
    public void next_dragsBackOnlyAShortWayPerTouch() {
        ScrollFinger.Step first = step(-500);
        assertTrue("moving back drags down the screen", first.toY > first.fromY);

        ScrollFinger.Step step = first;
        while (!step.lift) {
            step = step(-500);
        }

        // Past this a drag from the top of a page turns into the browser's pull-to-refresh.
        assertTrue(step.toY - first.fromY <= 2 * TOUCH_SLOP + BACK_TRAVEL);
    }

    @Test
    public void next_restsOnABrieflyStoppedPage_thenLifts() {
        step(200);
        step(200);

        assertNull("nothing to send while resting", step(0));
        assertTrue(finger.isDown());
        ScrollFinger.Step resumed = step(200);
        assertFalse("a brief stop must not cost a new press", resumed.press);

        long stoppedAt = now;
        ScrollFinger.Step step = step(0);
        while (step == null) {
            step = step(0);
        }
        assertTrue(step.lift);
        assertTrue(now - stoppedAt >= 1000);
        assertNull(step(0));
        assertFalse(finger.isDown());
    }

    @Test
    public void next_liftsAtOnceWhenTheDirectionReverses() {
        step(200);
        step(200);

        ScrollFinger.Step reversed = step(-200);

        assertTrue(reversed.lift);
        ScrollFinger.Step back = step(-200);
        assertNotNull(back);
        assertTrue(back.press);
    }
}
