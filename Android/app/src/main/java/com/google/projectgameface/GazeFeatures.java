package com.google.projectgameface;

/**
 * Turns one Face Landmarker result into the numbers the gaze regression is fitted on.
 *
 * <p>Eye measurements are taken in a frame attached to each eye (origin between the eye corners,
 * unit length = eye width), so they do not change when the face moves, rolls or gets closer.
 */
final class GazeFeatures {

    static final String[] NAMES = {
        "iris_x", "iris_y", "lid_open", "upper_lid_y",
        "head_yaw", "head_pitch", "head_roll",
        "face_x", "face_y", "iris_size",
        "look_h", "look_v"
    };
    static final int COUNT = NAMES.length;
    static final int LID_OPEN = 2;

    /** Landmarks in a Face Landmarker result that includes the irises. */
    static final int LANDMARK_COUNT = 478;

    /** Blendshape scores {@link #extract} expects, in this order. */
    static final String[] BLENDSHAPES = {
        "eyeLookDownLeft", "eyeLookDownRight", "eyeLookUpLeft", "eyeLookUpRight",
        "eyeLookInLeft", "eyeLookInRight", "eyeLookOutLeft", "eyeLookOutRight"
    };

    // Each eye is listed from the image-left corner to the image-right corner, so both share one
    // x direction: {left corner, right corner, upper lid, lower lid, iris centre, first iris rim}.
    private static final int[] RIGHT_EYE = {33, 133, 159, 145, 468, 469};
    private static final int[] LEFT_EYE = {362, 263, 386, 374, 473, 474};

    /**
     * @param xs landmark x positions in pixels of the upright image
     * @param ys landmark y positions in pixels of the upright image
     * @param transform facial transformation matrix, 4x4 column-major, in the frame of the image
     *     as the sensor delivered it
     * @param rotationDegrees clockwise turn that made that image upright
     * @param blendshapes scores for {@link #BLENDSHAPES}
     * @param out receives {@link #COUNT} values, named by {@link #NAMES}
     */
    static void extract(
        float[] xs,
        float[] ys,
        int imageWidth,
        int imageHeight,
        float[] transform,
        int rotationDegrees,
        float[] blendshapes,
        float[] out) {
        float[] right = new float[7];
        float[] left = new float[7];
        measureEye(xs, ys, RIGHT_EYE, right);
        measureEye(xs, ys, LEFT_EYE, left);

        for (int i = 0; i < 4; i++) {
            out[i] = (right[i] + left[i]) / 2;
        }
        // Third column of the rotation is where the face points; the first is the head's own
        // sideways axis, which tilts with roll. Both are turned from the sensor frame (y up) into
        // the upright one, where the landmarks already are.
        double turn = Math.toRadians(rotationDegrees);
        float cos = (float) Math.cos(turn);
        float sin = (float) Math.sin(turn);
        out[4] = transform[8] * cos + transform[9] * sin;
        out[5] = transform[9] * cos - transform[8] * sin;
        out[6] = transform[1] * cos - transform[0] * sin;
        out[7] = ((right[4] + left[4]) / 2 - imageWidth / 2f) / imageHeight;
        out[8] = ((right[5] + left[5]) / 2 - imageHeight / 2f) / imageHeight;
        out[9] = (right[6] + left[6]) / 2 / imageHeight;
        // "In" is towards the nose, so the two eyes disagree on which image side that is.
        out[10] = (blendshapes[6] + blendshapes[5] - blendshapes[4] - blendshapes[7]) / 2;
        out[11] = (blendshapes[0] + blendshapes[1] - blendshapes[2] - blendshapes[3]) / 2;
    }

    /** Fills {iris x, iris y, lid opening, upper lid y, eye centre x, eye centre y, iris diameter}. */
    private static void measureEye(float[] xs, float[] ys, int[] eye, float[] out) {
        float centreX = (xs[eye[0]] + xs[eye[1]]) / 2;
        float centreY = (ys[eye[0]] + ys[eye[1]]) / 2;
        float axisX = xs[eye[1]] - xs[eye[0]];
        float axisY = ys[eye[1]] - ys[eye[0]];
        float width = (float) Math.hypot(axisX, axisY);
        axisX /= width;
        axisY /= width;
        // Perpendicular to the corner line, pointing down the face.
        float downX = -axisY;
        float downY = axisX;

        float irisX = xs[eye[4]] - centreX;
        float irisY = ys[eye[4]] - centreY;
        float upperY = (xs[eye[2]] - centreX) * downX + (ys[eye[2]] - centreY) * downY;
        float lowerY = (xs[eye[3]] - centreX) * downX + (ys[eye[3]] - centreY) * downY;

        out[0] = (irisX * axisX + irisY * axisY) / width;
        out[1] = (irisX * downX + irisY * downY) / width;
        out[2] = (lowerY - upperY) / width;
        out[3] = upperY / width;
        out[4] = centreX;
        out[5] = centreY;
        // The four rim points go around the iris, so points two apart are opposite each other.
        int rim = eye[5];
        out[6] = (float) (Math.hypot(xs[rim] - xs[rim + 2], ys[rim] - ys[rim + 2])
            + Math.hypot(xs[rim + 1] - xs[rim + 3], ys[rim + 1] - ys[rim + 3])) / 2;
    }

    private GazeFeatures() {}
}
