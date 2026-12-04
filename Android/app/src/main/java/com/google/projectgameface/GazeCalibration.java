package com.google.projectgameface;

import android.content.Context;
import android.content.SharedPreferences;

/** The user's latest fit from eye and head features to height on screen, kept across launches. */
final class GazeCalibration {

    private static final String PREFERENCES = "GazeCalibration";
    private static final String KEY_SCREEN_HEIGHT_MODEL = "screenHeightModel";

    static void save(Context context, RidgeRegression screenHeightModel) {
        StringBuilder text = new StringBuilder();
        for (double value : screenHeightModel.toArray()) {
            text.append(value).append(',');
        }
        preferences(context).edit().putString(KEY_SCREEN_HEIGHT_MODEL, text.toString()).apply();
    }

    /** The saved model, or null if there is none or it was fitted on a different feature set. */
    static RidgeRegression load(Context context) {
        String text = preferences(context).getString(KEY_SCREEN_HEIGHT_MODEL, "");
        String[] parts = text.isEmpty() ? new String[0] : text.split(",");
        if (parts.length != GazeFeatures.COUNT + 1) {
            return null;
        }
        double[] values = new double[parts.length];
        for (int i = 0; i < parts.length; i++) {
            values[i] = Double.parseDouble(parts[i]);
        }
        return RidgeRegression.fromArray(values);
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    private GazeCalibration() {}
}
