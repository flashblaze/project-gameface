package com.google.projectgameface;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * One run of the gaze accuracy test: where the dots go, the samples recorded while the user looked
 * at them, and the score.
 *
 * <p>Dots come in blocks, and the user is asked to shift how they hold the phone between blocks.
 * The first blocks calibrate (fit features to screen position) and the last one validates. Only
 * validation dots are scored, so the numbers describe positions the fit has never seen, in a grip
 * it has never seen. A fit made in a single grip reads the bottom of the screen up to 2.5 cm too
 * high once the grip changes.
 */
final class GazeSession {

    /** The screen is scored in this many equal horizontal bands: top, middle, bottom. */
    static final int BANDS = 3;

    private static final int CALIBRATION_GRIPS = 4;
    private static final int DOTS_PER_CALIBRATION_GRIP = 6;
    private static final int VALIDATION_PER_BAND = 4;

    /** How far in from the left and right edges the dots stay, as a fraction of the screen. */
    private static final float SIDE = 0.15f;

    /** Closest a dot gets to the screen edge, as a fraction of the screen. */
    private static final float EDGE = 0.06f;

    /** Closest a validation dot gets to a band boundary, where a band can't be right or wrong. */
    private static final float BAND_MARGIN = 0.05f;

    /**
     * A lid opening below this share of the dot's median is a blink. The landmark model only
     * closes the lids by about a third during a real blink, so the cut has to sit close to 1.
     */
    private static final float BLINK_LID_RATIO = 0.9f;

    /** Lids and iris are still off for this long on either side of a blink. */
    private static final long BLINK_PADDING_MS = 200;

    private static final int MIN_SAMPLES_PER_TARGET = 5;
    private static final int MIN_CALIBRATION_TARGETS = 12;
    private static final int MIN_VALIDATION_TARGETS = 6;

    static final class Target {
        /** Position as a fraction of the screen, from its top-left corner. */
        final float xFraction;
        final float yFraction;
        final boolean validation;
        /** Which block of dots this one belongs to; the user shifts their grip between blocks. */
        final int grip;

        Target(float xFraction, float yFraction, boolean validation, int grip) {
            this.xFraction = xFraction;
            this.yFraction = yFraction;
            this.validation = validation;
            this.grip = grip;
        }
    }

    static final class Result {
        /** Why the run could not be scored, or null. */
        String error;
        int calibrationSamples;
        int validationSamples;
        int blinkSamples;
        float verticalMeanCm;
        float verticalP95Cm;
        float verticalPerDotMeanCm;
        float verticalCorrelation;
        float horizontalMeanCm;
        int samplesInBand;
        int dotsInBand;
        int dots;
        /** Validation samples by [true band][predicted band]. */
        final int[][] confusion = new int[BANDS][BANDS];

        String format() {
            if (error != null) {
                return error;
            }
            StringBuilder text = new StringBuilder();
            text.append(String.format(Locale.US,
                "Samples: %d calibration over %d grips, %d validation in another grip,"
                    + " %d blinks dropped\n\n",
                calibrationSamples, CALIBRATION_GRIPS, validationSamples, blinkSamples));
            text.append("VERTICAL (what scrolling needs)\n");
            text.append(String.format(Locale.US,
                "  error per frame: mean %.2f cm, 95%% under %.2f cm\n",
                verticalMeanCm, verticalP95Cm));
            text.append(String.format(Locale.US,
                "  error per dot (1 s median): mean %.2f cm\n", verticalPerDotMeanCm));
            text.append(String.format(Locale.US,
                "  correct third of screen: %d%% of frames, %d of %d dots (guessing = 33%%)\n",
                Math.round(100f * samplesInBand / validationSamples), dotsInBand, dots));
            text.append(String.format(Locale.US,
                "  predicted vs true correlation: %.2f\n", verticalCorrelation));
            text.append("  frames by band, rows = true, columns = predicted (top/mid/bottom):\n");
            String[] names = {"top", "mid", "bottom"};
            for (int band = 0; band < BANDS; band++) {
                text.append(String.format(Locale.US, "    %-6s %4d %4d %4d\n", names[band],
                    confusion[band][0], confusion[band][1], confusion[band][2]));
            }
            text.append(String.format(Locale.US,
                "\nHORIZONTAL\n  error per frame: mean %.2f cm\n", horizontalMeanCm));
            return text.toString();
        }
    }

    private static final class Sample {
        final int target;
        final long timeMs;
        final float[] features;
        final float distanceCm;
        boolean blink;
        float predictedXCm = Float.NaN;
        float predictedYCm = Float.NaN;

        Sample(int target, long timeMs, float[] features, float distanceCm) {
            this.target = target;
            this.timeMs = timeMs;
            this.features = features;
            this.distanceCm = distanceCm;
        }
    }

    private final float screenWidthCm;
    private final float screenHeightCm;
    private final List<Target> targets = new ArrayList<>();
    private final List<Sample> samples = new ArrayList<>();
    /** Blink-free samples of every usable dot, once {@link #finish} has scored the run. */
    private List<Sample> scored;

    GazeSession(float screenWidthCm, float screenHeightCm, long seed) {
        this.screenWidthCm = screenWidthCm;
        this.screenHeightCm = screenHeightCm;
        Random random = new Random(seed);

        for (int grip = 0; grip < CALIBRATION_GRIPS; grip++) {
            List<Target> block = new ArrayList<>();
            // One dot in each horizontal slice of the screen. Every grip has to cover the whole
            // height, or the fit could explain height by which grip it was.
            for (int slice = 0; slice < DOTS_PER_CALIBRATION_GRIP; slice++) {
                float y = EDGE + (1 - 2 * EDGE) * (slice + random.nextFloat())
                    / DOTS_PER_CALIBRATION_GRIP;
                block.add(new Target(randomX(random), y, false, grip));
            }
            // Shuffled so that slow drift (posture, fatigue) can't pass for a gaze signal.
            Collections.shuffle(block, random);
            targets.addAll(block);
        }

        List<Target> validation = new ArrayList<>();
        for (int band = 0; band < BANDS; band++) {
            float top = Math.max(EDGE, (float) band / BANDS + BAND_MARGIN);
            float bottom = Math.min(1 - EDGE, (float) (band + 1) / BANDS - BAND_MARGIN);
            for (int i = 0; i < VALIDATION_PER_BAND; i++) {
                validation.add(new Target(
                    randomX(random),
                    top + (bottom - top) * random.nextFloat(),
                    true,
                    CALIBRATION_GRIPS));
            }
        }
        Collections.shuffle(validation, random);
        targets.addAll(validation);
    }

    private static float randomX(Random random) {
        return SIDE + (1 - 2 * SIDE) * random.nextFloat();
    }

    /** Dots in the order to show them. */
    List<Target> targets() {
        return targets;
    }

    /** Records one camera frame taken while the user looked at {@code targets().get(target)}. */
    void add(int target, long timeMs, float[] features, float distanceCm) {
        samples.add(new Sample(target, timeMs, features, distanceCm));
    }

    /** Fits the calibration dots and scores the validation dots. */
    Result finish() {
        Result result = new Result();
        List<List<Sample>> byTarget = new ArrayList<>();
        for (int i = 0; i < targets.size(); i++) {
            byTarget.add(new ArrayList<>());
        }
        for (Sample sample : samples) {
            byTarget.get(sample.target).add(sample);
        }

        int calibrationTargets = 0;
        int validationTargets = 0;
        List<Sample> calibration = new ArrayList<>();
        List<Sample> usable = new ArrayList<>();
        for (int i = 0; i < targets.size(); i++) {
            List<Sample> kept = dropBlinks(byTarget.get(i));
            result.blinkSamples += byTarget.get(i).size() - kept.size();
            byTarget.set(i, kept);
            if (kept.size() < MIN_SAMPLES_PER_TARGET) {
                kept.clear();
            } else {
                usable.addAll(kept);
                if (targets.get(i).validation) {
                    validationTargets++;
                    result.validationSamples += kept.size();
                } else {
                    calibrationTargets++;
                    calibration.addAll(kept);
                }
            }
        }
        result.calibrationSamples = calibration.size();
        if (calibrationTargets < MIN_CALIBRATION_TARGETS
            || validationTargets < MIN_VALIDATION_TARGETS) {
            result.error = String.format(Locale.US,
                "Not enough face data to score this run: %d of %d calibration dots and %d of %d"
                    + " validation dots had a tracked face. Check lighting and that the front"
                    + " camera sees your whole face, then run again.",
                calibrationTargets, CALIBRATION_GRIPS * DOTS_PER_CALIBRATION_GRIP,
                validationTargets, BANDS * VALIDATION_PER_BAND);
            return result;
        }
        scored = usable;

        float[][] features = new float[calibration.size()][];
        float[] xCm = new float[calibration.size()];
        float[] yCm = new float[calibration.size()];
        // The fit's penalty is chosen by leaving out one dot at a time. Leaving out a whole grip
        // instead picks the strongest penalty, which squeezes every estimate towards the middle of
        // the screen and scored worse on an unseen grip (1.6 cm against 1.3 cm).
        int[] group = new int[calibration.size()];
        for (int i = 0; i < calibration.size(); i++) {
            Sample sample = calibration.get(i);
            features[i] = sample.features;
            xCm[i] = targets.get(sample.target).xFraction * screenWidthCm;
            yCm[i] = targets.get(sample.target).yFraction * screenHeightCm;
            group[i] = sample.target;
        }
        RidgeRegression xModel = RidgeRegression.fitWithCv(features, xCm, group);
        RidgeRegression yModel = RidgeRegression.fitWithCv(features, yCm, group);

        float[] verticalErrors = new float[result.validationSamples];
        int count = 0;
        double horizontalSum = 0;
        double perDotSum = 0;
        double sumTrue = 0;
        double sumPredicted = 0;
        double sumTrueSquared = 0;
        double sumPredictedSquared = 0;
        double sumProduct = 0;
        for (int i = 0; i < targets.size(); i++) {
            Target target = targets.get(i);
            List<Sample> kept = byTarget.get(i);
            if (!target.validation || kept.isEmpty()) {
                continue;
            }
            float trueX = target.xFraction * screenWidthCm;
            float trueY = target.yFraction * screenHeightCm;
            int trueBand = band(trueY);
            float[] predictedYs = new float[kept.size()];
            for (int k = 0; k < kept.size(); k++) {
                Sample sample = kept.get(k);
                sample.predictedXCm = (float) xModel.predict(sample.features);
                sample.predictedYCm = (float) yModel.predict(sample.features);
                predictedYs[k] = sample.predictedYCm;
                verticalErrors[count++] = Math.abs(sample.predictedYCm - trueY);
                horizontalSum += Math.abs(sample.predictedXCm - trueX);
                int predictedBand = band(sample.predictedYCm);
                result.confusion[trueBand][predictedBand]++;
                if (predictedBand == trueBand) {
                    result.samplesInBand++;
                }
                sumTrue += trueY;
                sumPredicted += sample.predictedYCm;
                sumTrueSquared += trueY * trueY;
                sumPredictedSquared += sample.predictedYCm * sample.predictedYCm;
                sumProduct += trueY * sample.predictedYCm;
            }
            float dotY = median(predictedYs);
            perDotSum += Math.abs(dotY - trueY);
            result.dots++;
            if (band(dotY) == trueBand) {
                result.dotsInBand++;
            }
        }

        double errorSum = 0;
        for (float error : verticalErrors) {
            errorSum += error;
        }
        Arrays.sort(verticalErrors);
        result.verticalMeanCm = (float) (errorSum / count);
        result.verticalP95Cm = verticalErrors[(int) Math.ceil(0.95 * count) - 1];
        result.verticalPerDotMeanCm = (float) (perDotSum / result.dots);
        result.horizontalMeanCm = (float) (horizontalSum / count);
        double covariance = sumProduct - sumTrue * sumPredicted / count;
        double spread = Math.sqrt((sumTrueSquared - sumTrue * sumTrue / count)
            * (sumPredictedSquared - sumPredicted * sumPredicted / count));
        result.verticalCorrelation = (float) (covariance / spread);
        return result;
    }

    /**
     * Fit from features to height on screen (0 = top edge, 1 = bottom edge) over every dot of the
     * run, validation dots included, for use outside the test. Null unless {@link #finish} scored
     * the run.
     */
    RidgeRegression screenHeightModel() {
        if (scored == null) {
            return null;
        }
        float[][] features = new float[scored.size()][];
        float[] height = new float[scored.size()];
        int[] group = new int[scored.size()];
        for (int i = 0; i < scored.size(); i++) {
            Sample sample = scored.get(i);
            features[i] = sample.features;
            height[i] = targets.get(sample.target).yFraction;
            group[i] = sample.target;
        }
        return RidgeRegression.fitWithCv(features, height, group);
    }

    /** Every recorded sample as CSV, with predictions on the validation rows once scored. */
    void writeCsv(Appendable out) throws IOException {
        out.append("time_ms,phase,grip,target,target_x_cm,target_y_cm,blink,face_distance_cm");
        for (String name : GazeFeatures.NAMES) {
            out.append(',').append(name);
        }
        out.append(",predicted_x_cm,predicted_y_cm\n");
        for (Sample sample : samples) {
            Target target = targets.get(sample.target);
            out.append(String.format(Locale.US, "%d,%s,%d,%d,%.3f,%.3f,%d,%.1f",
                sample.timeMs,
                target.validation ? "validation" : "calibration",
                target.grip,
                sample.target,
                target.xFraction * screenWidthCm,
                target.yFraction * screenHeightCm,
                sample.blink ? 1 : 0,
                sample.distanceCm));
            for (float feature : sample.features) {
                out.append(',').append(Float.toString(feature));
            }
            if (Float.isNaN(sample.predictedYCm)) {
                out.append(",,\n");
            } else {
                out.append(String.format(Locale.US, ",%.3f,%.3f\n",
                    sample.predictedXCm, sample.predictedYCm));
            }
        }
    }

    /**
     * Flags blinks, with the frames just before and after them, and returns the rest. Lids also
     * lower when looking down, so each dot is judged against its own typical lid opening instead
     * of a fixed threshold.
     */
    private static List<Sample> dropBlinks(List<Sample> target) {
        List<Sample> kept = new ArrayList<>();
        if (target.isEmpty()) {
            return kept;
        }
        float[] openings = new float[target.size()];
        for (int i = 0; i < openings.length; i++) {
            openings[i] = target.get(i).features[GazeFeatures.LID_OPEN];
        }
        float threshold = BLINK_LID_RATIO * median(openings);
        for (Sample closed : target) {
            if (closed.features[GazeFeatures.LID_OPEN] < threshold) {
                for (Sample near : target) {
                    if (Math.abs(near.timeMs - closed.timeMs) <= BLINK_PADDING_MS) {
                        near.blink = true;
                    }
                }
            }
        }
        for (Sample sample : target) {
            if (!sample.blink) {
                kept.add(sample);
            }
        }
        return kept;
    }

    private int band(float yCm) {
        int band = (int) Math.floor(yCm / screenHeightCm * BANDS);
        return Math.max(0, Math.min(BANDS - 1, band));
    }

    private static float median(float[] values) {
        float[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }
}
