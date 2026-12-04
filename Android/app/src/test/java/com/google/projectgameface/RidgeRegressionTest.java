package com.google.projectgameface;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.Random;
import org.junit.Test;

public class RidgeRegressionTest {

    /** y = 3a - 2b + 1, seen through noisy features plus one constant and one duplicated column. */
    private static float[] sample(Random random, float[] yOut) {
        float a = random.nextFloat();
        float b = random.nextFloat();
        float noisyA = a + 0.02f * (float) random.nextGaussian();
        yOut[0] = 3 * a - 2 * b + 1;
        return new float[] {noisyA, b + 0.02f * (float) random.nextGaussian(), 5f, noisyA};
    }

    @Test
    public void fitWithCv_predictsUnseenSamples_despiteConstantAndDuplicateFeatures() {
        Random random = new Random(1);
        int groups = 20;
        int perGroup = 10;
        float[][] x = new float[groups * perGroup][];
        float[] y = new float[x.length];
        int[] group = new int[x.length];
        float[] target = new float[1];
        for (int i = 0; i < x.length; i++) {
            x[i] = sample(random, target);
            y[i] = target[0];
            group[i] = i / perGroup;
        }

        RidgeRegression model = RidgeRegression.fitWithCv(x, y, group);

        double error = 0;
        for (int i = 0; i < 200; i++) {
            float[] features = sample(random, target);
            error += Math.abs(model.predict(features) - target[0]);
        }
        // Feature noise alone costs about 0.06; y spans -1..4.
        assertTrue("mean error " + error / 200, error / 200 < 0.12);

        // A stored and reloaded model must be the same model.
        float[] probe = sample(random, target);
        RidgeRegression reloaded = RidgeRegression.fromArray(model.toArray());
        assertEquals(model.predict(probe), reloaded.predict(probe), 1e-12);
    }
}
