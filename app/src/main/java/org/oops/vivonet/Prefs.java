package org.oops.vivonet;

import android.content.Context;

/** App-wide preferences. */
final class Prefs {

    private static final String NAME = "vivonetmode";
    private static final String KEY_ADVANCED = "advanced_mode";

    private Prefs() {
    }

    static boolean advancedMode(Context context) {
        return context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ADVANCED, false);
    }

    static void setAdvancedMode(Context context, boolean enabled) {
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ADVANCED, enabled)
                .apply();
    }
}
