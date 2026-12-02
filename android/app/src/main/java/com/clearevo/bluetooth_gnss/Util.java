package com.clearevo.bluetooth_gnss;

import static com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service.log;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;


import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.lang.reflect.Type;
import java.util.HashMap;
import java.util.Map;

public class Util {

    // Permissions that must not block Connect: the location FGS does not need notifications
    // (Android 13+ "Don't allow"), approximate location is enough, storage only for logging.
    static final java.util.List<String> OPTIONAL_PERMISSIONS = java.util.Arrays.asList(
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.ACCESS_MOCK_LOCATION");

    public static java.util.List<String> required_missing(java.util.List<String> not_granted, boolean coarse_granted) {
        java.util.List<String> out = new java.util.ArrayList<>();
        for (String p : not_granted) {
            if (OPTIONAL_PERMISSIONS.contains(p))
                continue;
            if (coarse_granted && p.equals("android.permission.ACCESS_FINE_LOCATION"))
                continue;
            out.add(p);
        }
        return out;
    }

    // keep the saved arg's type: flags stay Boolean ("true" from Tasker included), the rest String
    static Object override_value(Object saved, Object v) {
        if (v instanceof Boolean)
            return v;
        String s = v.toString().trim();
        if (saved instanceof Boolean && (s.equalsIgnoreCase("true") || s.equalsIgnoreCase("false")))
            return Boolean.valueOf(s);
        return s;
    }

    // Apply Tasker/intent "config" overrides onto the saved connect args (unit tested)
    public static void apply_connect_overrides(HashMap<String, Object> args, org.json.JSONObject overrides) {
        // exported Tasker entry: an intent may point NTRIP at another caster, but the saved
        // credentials stay with the saved caster unless the intent brings its own
        String new_host = overrides.optString(bluetooth_gnss_service.NTRIP_ARG_HOST, null);
        org.json.JSONObject ex = overrides.optJSONObject("extra");
        if (new_host == null && ex != null)
            new_host = ex.optString(bluetooth_gnss_service.NTRIP_ARG_HOST, null);
        Object old_host = args.get(bluetooth_gnss_service.NTRIP_ARG_HOST);
        if (new_host != null && !new_host.trim().equals(old_host == null ? "" : old_host.toString().trim())) {
            args.put(bluetooth_gnss_service.NTRIP_ARG_USER, "");
            args.put(bluetooth_gnss_service.NTRIP_ARG_PASS, "");
        }
        java.util.ArrayList<String> all_args = new java.util.ArrayList<String>();
        all_args.addAll(java.util.Arrays.asList(bluetooth_gnss_service.BT_CONNECT_ARGS));
        all_args.addAll(java.util.Arrays.asList(bluetooth_gnss_service.BT_MOCK_ARGS));
        all_args.addAll(java.util.Arrays.asList(bluetooth_gnss_service.NTRIP_CONNECT_ARGS));
        for (String pk : all_args) {
            Object v = overrides.opt(pk);
            if (v != null && v != org.json.JSONObject.NULL)
                args.put(pk, override_value(args.get(pk), v));
        }
        // README's legacy "extra" block with NTRIP settings
        org.json.JSONObject extra = overrides.optJSONObject("extra");
        if (extra != null) {
            for (String pk : bluetooth_gnss_service.NTRIP_CONNECT_ARGS) {
                Object v = extra.opt(pk);
                if (v != null && v != org.json.JSONObject.NULL)
                    args.put(pk, override_value(args.get(pk), v));
            }
        }
    }

    public static final String TAG = "btgnss_util";
    public static final String LAST_CONN_FILE_NAME = "last_connect_dev.json";

    public static File get_connect_args_file(Context context) throws Exception
    {
        return new File(context.getFilesDir(), LAST_CONN_FILE_NAME);
    }
    public static void save_connect_args(Context context, HashMap<String, Object> connectArgs) throws Exception
    {
        Gson gson = new Gson();
        String jsonString = gson.toJson(connectArgs);
        File file = get_connect_args_file(context);
        try (FileWriter writer = new FileWriter(file)) {
            writer.write(jsonString);
        }
    }

    public static HashMap<String, Object> load_last_connect_args(Context context) throws Exception {
        Gson gson = new Gson();
        Type type = new TypeToken<HashMap<String, Object>>(){}.getType();
        try (FileReader reader = new FileReader(get_connect_args_file(context))) {
            return gson.fromJson(reader, type);
        }
    }

    public static int connect(final Context context, HashMap<String, Object> args) throws Exception {
        Log.d(TAG, "connect(): args: " + bluetooth_gnss_service.args_for_log(args));
        Intent intent = new Intent(context, bluetooth_gnss_service.class);
        intent.putExtra("args", args);
        final ComponentName ssret;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ssret = context.startForegroundService(intent);
        } else {
            ssret = context.startService(intent);
        }
        Log.d(TAG, "connect(): startservice ssret: " + ssret.flattenToString());
        return 0;
    }
}
