package com.clearevo.libbluetooth_gnss_service;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Set;

// The experimental switches the app sends (set_experimental), kept beside the language so a
// boot, Tasker or broadcast start with the app closed sees them. Never written: all off.
public final class experimental_store {
    private experimental_store() {
    }

    static final String KEY_ON = "exp_on";
    static final String KEY_IDS = "exp_ids";
    // JVM unit tests run the service without an Android Context (build.gradle sets this);
    // on a device an unreadable store is off like an unwritten one
    static final String JVM_TEST_PROP = "bluetooth_gnss.jvm_test";

    public static void save(Context ctx, boolean on, Set<String> ids) {
        try {
            ctx.getSharedPreferences(ui_text.PREFS, Context.MODE_PRIVATE).edit()
                    .putBoolean(KEY_ON, on)
                    .putString(KEY_IDS, experimental.ids_text(ids))
                    .apply();
        } catch (Throwable ignored) {
        }
    }

    public static boolean allows(Context ctx, String id) {
        try {
            final SharedPreferences p = ctx.getSharedPreferences(ui_text.PREFS, Context.MODE_PRIVATE);
            return experimental.allowed(id, p.getBoolean(KEY_ON, false), experimental.parse_ids(p.getString(KEY_IDS, "")));
        } catch (Throwable tr) {
            return System.getProperty(JVM_TEST_PROP) != null || experimental.allowed(id, false, null);
        }
    }
}
