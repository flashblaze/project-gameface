package com.google.projectgameface;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.IOException;
import java.util.Random;
import org.junit.Test;

public class GazeSessionTest {

    private static final int DOTS = 36;
    private static final int VALIDATION_DOTS = 12;
    private static final int FRAMES_PER_DOT = 25;
    private static final int BLINK_FRAMES_PER_DOT = 3;
    /** The blink frames plus the 200 ms of recovery after them, at 33 ms per frame. */
    private static final int DROPPED_FRAMES_PER_DOT = 9;

    /** How far the head is tipped relative to the phone in each grip, the scored one last. */
    private static final float[] GRIP_PITCH = {-0.1f, 0.05f, 0.12f, -0.04f, 0.08f};

    /**
     * Plays a user through a session on a 7 x 15 cm screen. Iris and lids follow the dot scaled by
     * {@code signal}; each dot starts with a blink as the landmark model reports one: lids only
     * 30% lower, iris position wild.
     *
     * <p>With {@code gripEffect}, every grip tips the head by a different amount, which shows in
     * the head pitch feature and moves iris and lids as far as looking somewhere else would.
     */
    private static GazeSession simulate(float signal, float gripEffect, int dotsWithFace) {
        GazeSession session = new GazeSession(7f, 15f, 42);
        Random random = new Random(7);
        for (int target = 0; target < dotsWithFace; target++) {
            GazeSession.Target dot = session.targets().get(target);
            float pitch = gripEffect * GRIP_PITCH[dot.grip];
            for (int frame = 0; frame < FRAMES_PER_DOT; frame++) {
                float[] features = new float[GazeFeatures.COUNT];
                for (int i = 0; i < features.length; i++) {
                    features[i] = 0.01f * (float) random.nextGaussian();
                }
                features[0] += signal * 0.2f * (dot.xFraction - 0.5f);
                features[1] += signal * 0.2f * (dot.yFraction - 0.5f) + pitch;
                features[5] = pitch + 0.002f * (float) random.nextGaussian();
                float lidOpen = 0.3f - signal * 0.1f * (dot.yFraction - 0.5f) - 0.5f * pitch;
                features[GazeFeatures.LID_OPEN] = lidOpen + 0.005f * (float) random.nextGaussian();
                if (frame < BLINK_FRAMES_PER_DOT) {
                    features[1] = random.nextFloat() - 0.5f;
                    features[GazeFeatures.LID_OPEN] = 0.7f * lidOpen;
                }
                session.add(target, frame * 33L, features, 35f);
            }
        }
        return session;
    }

    @Test
    public void finish_scoresValidationDotsAndDropsBlinks() throws IOException {
        GazeSession session = simulate(1f, 0f, DOTS);

        GazeSession.Result result = session.finish();

        assertNull(result.error);
        assertEquals(DOTS * DROPPED_FRAMES_PER_DOT, result.blinkSamples);
        assertEquals(
            VALIDATION_DOTS * (FRAMES_PER_DOT - DROPPED_FRAMES_PER_DOT), result.validationSamples);
        assertEquals(VALIDATION_DOTS, result.dots);
        assertTrue("vertical error " + result.verticalMeanCm, result.verticalMeanCm < 1f);
        assertTrue("horizontal error " + result.horizontalMeanCm, result.horizontalMeanCm < 1f);
        assertTrue("dots in band " + result.dotsInBand, result.dotsInBand >= 11);
        assertTrue("correlation " + result.verticalCorrelation, result.verticalCorrelation > 0.95f);

        // The model handed to Gaze Scroll speaks in screen heights: 0 at the top, 1 at the bottom.
        float[] lookingLow = new float[GazeFeatures.COUNT];
        lookingLow[1] = 0.2f * (0.9f - 0.5f);
        lookingLow[GazeFeatures.LID_OPEN] = 0.3f - 0.1f * (0.9f - 0.5f);
        assertEquals(0.9, session.screenHeightModel().predict(lookingLow), 0.05);

        StringBuilder csv = new StringBuilder();
        session.writeCsv(csv);
        String[] lines = csv.toString().split("\n");
        assertEquals(1 + DOTS * FRAMES_PER_DOT, lines.length);
        int columns = lines[0].split(",", -1).length;
        for (String line : lines) {
            assertEquals(line, columns, line.split(",", -1).length);
        }
    }

    @Test
    public void finish_scoresAGripTheFitHasNotSeen_whenTheGripsDifferLikeLooksDo() {
        // Between grips the eyes sit as differently as between the top and bottom of the screen.
        GazeSession.Result result = simulate(1f, 1f, DOTS).finish();

        assertNull(result.error);
        assertTrue("vertical error " + result.verticalMeanCm, result.verticalMeanCm < 1f);
        assertTrue("dots in band " + result.dotsInBand, result.dotsInBand >= 11);
    }

    @Test
    public void finish_withFeaturesThatIgnoreTheDot_scoresNearGuessing() {
        GazeSession.Result result = simulate(0f, 0f, DOTS).finish();

        assertNull(result.error);
        // Guessing lands on the 4 middle-band dots; top and bottom dots sit about 5 cm away.
        assertTrue("dots in band " + result.dotsInBand, result.dotsInBand <= 6);
        assertTrue("vertical error " + result.verticalMeanCm, result.verticalMeanCm > 2.5f);
    }

    @Test
    public void finish_whenFaceWasMostlyLost_reportsWhyInsteadOfAScore() {
        GazeSession.Result result = simulate(1f, 0f, 8).finish();

        assertNotNull(result.error);
        assertEquals(result.error, result.format());
    }
}
