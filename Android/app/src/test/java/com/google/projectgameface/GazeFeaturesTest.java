package com.google.projectgameface;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class GazeFeaturesTest {

    private static final int[] RIGHT_EYE = {33, 133, 159, 145, 468, 469};
    private static final int[] LEFT_EYE = {362, 263, 386, 374, 473, 474};
    private static final float[] IDENTITY = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};

    private final float[] xs = new float[GazeFeatures.LANDMARK_COUNT];
    private final float[] ys = new float[GazeFeatures.LANDMARK_COUNT];

    /** An eye 60 px wide whose iris sits 6 px right of and 3 px below the middle of its corners. */
    private void placeEye(int[] eye, float centreX, float centreY) {
        set(eye[0], centreX - 30, centreY);
        set(eye[1], centreX + 30, centreY);
        set(eye[2], centreX, centreY - 9);
        set(eye[3], centreX, centreY + 9);
        set(eye[4], centreX + 6, centreY + 3);
        set(eye[5], centreX + 13, centreY + 3);
        set(eye[5] + 1, centreX + 6, centreY - 4);
        set(eye[5] + 2, centreX - 1, centreY + 3);
        set(eye[5] + 3, centreX + 6, centreY + 10);
    }

    private void set(int index, float x, float y) {
        xs[index] = x;
        ys[index] = y;
    }

    private float[] extract(float[] blendshapes) {
        return extract(IDENTITY, 0, blendshapes);
    }

    private float[] extract(float[] transform, int rotationDegrees, float[] blendshapes) {
        float[] out = new float[GazeFeatures.COUNT];
        GazeFeatures.extract(xs, ys, 480, 640, transform, rotationDegrees, blendshapes, out);
        return out;
    }

    @Test
    public void extract_measuresIrisAndLidsInEyeWidths() {
        placeEye(RIGHT_EYE, 180, 300);
        placeEye(LEFT_EYE, 300, 300);

        float[] features = extract(new float[GazeFeatures.BLENDSHAPES.length]);

        assertEquals(0.1f, features[0], 1e-4);
        assertEquals(0.05f, features[1], 1e-4);
        assertEquals(0.3f, features[2], 1e-4);
        assertEquals(-0.15f, features[3], 1e-4);
        assertEquals(0f, features[7], 1e-4);
        assertEquals(-20f / 640, features[8], 1e-4);
        assertEquals(14f / 640, features[9], 1e-4);
    }

    @Test
    public void extract_eyeFeaturesIgnoreHeadRollDistanceAndPosition() {
        placeEye(RIGHT_EYE, 180, 300);
        placeEye(LEFT_EYE, 300, 300);
        float[] upright = extract(new float[GazeFeatures.BLENDSHAPES.length]);

        double roll = Math.toRadians(25);
        for (int i = 0; i < xs.length; i++) {
            float x = xs[i] - 240;
            float y = ys[i] - 300;
            xs[i] = (float) (1.8 * (x * Math.cos(roll) - y * Math.sin(roll))) + 200;
            ys[i] = (float) (1.8 * (x * Math.sin(roll) + y * Math.cos(roll))) + 350;
        }
        float[] moved = extract(new float[GazeFeatures.BLENDSHAPES.length]);

        for (int i = 0; i < 4; i++) {
            assertEquals(GazeFeatures.NAMES[i], upright[i], moved[i], 1e-4);
        }
    }

    @Test
    public void extract_reportsHeadPoseInTheUprightFrame_whenTheSensorIsMountedSideways() {
        placeEye(RIGHT_EYE, 180, 300);
        placeEye(LEFT_EYE, 300, 300);
        // Upright, this face points (0.2, -0.3) off the camera axis and is rolled by 0.1.
        // A sensor whose image needs a 270 degree turn sees each of those vectors as (y, -x).
        float[] sensorFrame = IDENTITY.clone();
        sensorFrame[0] = 0.1f;
        sensorFrame[1] = -0.99f;
        sensorFrame[8] = -0.3f;
        sensorFrame[9] = -0.2f;

        float[] features = extract(sensorFrame, 270, new float[GazeFeatures.BLENDSHAPES.length]);

        assertEquals(0.2f, features[4], 1e-4);
        assertEquals(-0.3f, features[5], 1e-4);
        assertEquals(0.1f, features[6], 1e-4);
    }

    @Test
    public void extract_combinesBlendshapesIntoOneValuePerAxis() {
        placeEye(RIGHT_EYE, 180, 300);
        placeEye(LEFT_EYE, 300, 300);
        float[] blendshapes = new float[GazeFeatures.BLENDSHAPES.length];
        // Both eyes looking down, and both turned towards the subject's left.
        blendshapes[0] = 0.8f;
        blendshapes[1] = 0.6f;
        blendshapes[6] = 0.5f;
        blendshapes[5] = 0.3f;

        float[] features = extract(blendshapes);

        assertEquals(0.4f, features[10], 1e-4);
        assertEquals(0.7f, features[11], 1e-4);
    }
}
