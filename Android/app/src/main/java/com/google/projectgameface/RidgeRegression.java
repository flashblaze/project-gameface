package com.google.projectgameface;

import java.util.Arrays;

/** Linear fit from features to one number, shrunk towards zero so few noisy samples can't overfit. */
final class RidgeRegression {

    /** Shrinkage strengths to choose from, relative to the sample count. */
    private static final double[] PENALTIES = {1e-4, 1e-3, 1e-2, 1e-1, 1};

    private static final int NO_GROUP = -1;

    private final double[] coefficients;
    private final double intercept;

    private RidgeRegression(double[] coefficients, double intercept) {
        this.coefficients = coefficients;
        this.intercept = intercept;
    }

    /** Rebuilds a model from {@link #toArray}. */
    static RidgeRegression fromArray(double[] values) {
        return new RidgeRegression(
            Arrays.copyOf(values, values.length - 1), values[values.length - 1]);
    }

    /** The fitted model as numbers to store: one coefficient per feature, then the intercept. */
    double[] toArray() {
        double[] values = Arrays.copyOf(coefficients, coefficients.length + 1);
        values[coefficients.length] = intercept;
        return values;
    }

    /**
     * Fits with the penalty that best predicts each group from the others. Samples of one group
     * (one dot on screen) are near copies of each other, so holding out single samples would
     * always favour the weakest penalty.
     *
     * @param group non-negative group id per sample
     */
    static RidgeRegression fitWithCv(float[][] x, float[] y, int[] group) {
        int[] groups = Arrays.stream(group).distinct().toArray();
        double bestError = Double.MAX_VALUE;
        double bestPenalty = PENALTIES[0];
        for (double penalty : PENALTIES) {
            double error = 0;
            for (int held : groups) {
                RidgeRegression model = fit(x, y, group, held, penalty);
                for (int i = 0; i < x.length; i++) {
                    if (group[i] == held) {
                        double miss = model.predict(x[i]) - y[i];
                        error += miss * miss;
                    }
                }
            }
            if (error < bestError) {
                bestError = error;
                bestPenalty = penalty;
            }
        }
        return fit(x, y, group, NO_GROUP, bestPenalty);
    }

    double predict(float[] features) {
        double value = intercept;
        for (int j = 0; j < coefficients.length; j++) {
            value += coefficients[j] * features[j];
        }
        return value;
    }

    private static RidgeRegression fit(
        float[][] x, float[] y, int[] group, int excluded, double penalty) {
        int size = x[0].length;
        int count = 0;
        double[] mean = new double[size];
        double yMean = 0;
        for (int i = 0; i < x.length; i++) {
            if (group[i] == excluded) {
                continue;
            }
            count++;
            yMean += y[i];
            for (int j = 0; j < size; j++) {
                mean[j] += x[i][j];
            }
        }
        yMean /= count;
        double[] scale = new double[size];
        for (int j = 0; j < size; j++) {
            mean[j] /= count;
        }
        for (int i = 0; i < x.length; i++) {
            if (group[i] == excluded) {
                continue;
            }
            for (int j = 0; j < size; j++) {
                double centred = x[i][j] - mean[j];
                scale[j] += centred * centred;
            }
        }
        for (int j = 0; j < size; j++) {
            scale[j] = Math.sqrt(scale[j] / count);
            // A feature that never moves carries nothing; leave it unscaled so it stays at zero.
            if (scale[j] < 1e-9) {
                scale[j] = 1;
            }
        }

        // Normal equations on standardised features, as an augmented matrix [A | b].
        double[][] system = new double[size][size + 1];
        double[] row = new double[size];
        for (int i = 0; i < x.length; i++) {
            if (group[i] == excluded) {
                continue;
            }
            for (int j = 0; j < size; j++) {
                row[j] = (x[i][j] - mean[j]) / scale[j];
            }
            double target = y[i] - yMean;
            for (int j = 0; j < size; j++) {
                for (int k = 0; k < size; k++) {
                    system[j][k] += row[j] * row[k];
                }
                system[j][size] += row[j] * target;
            }
        }
        for (int j = 0; j < size; j++) {
            system[j][j] += penalty * count;
        }
        double[] weights = solve(system);

        double[] coefficients = new double[size];
        double intercept = yMean;
        for (int j = 0; j < size; j++) {
            coefficients[j] = weights[j] / scale[j];
            intercept -= coefficients[j] * mean[j];
        }
        return new RidgeRegression(coefficients, intercept);
    }

    /** Gaussian elimination with partial pivoting; the penalty keeps the matrix invertible. */
    private static double[] solve(double[][] system) {
        int size = system.length;
        for (int column = 0; column < size; column++) {
            int pivot = column;
            for (int r = column + 1; r < size; r++) {
                if (Math.abs(system[r][column]) > Math.abs(system[pivot][column])) {
                    pivot = r;
                }
            }
            double[] swap = system[column];
            system[column] = system[pivot];
            system[pivot] = swap;
            for (int r = column + 1; r < size; r++) {
                double factor = system[r][column] / system[column][column];
                for (int k = column; k <= size; k++) {
                    system[r][k] -= factor * system[column][k];
                }
            }
        }
        double[] solution = new double[size];
        for (int r = size - 1; r >= 0; r--) {
            double value = system[r][size];
            for (int k = r + 1; k < size; k++) {
                value -= system[r][k] * solution[k];
            }
            solution[r] = value / system[r][r];
        }
        return solution;
    }
}
