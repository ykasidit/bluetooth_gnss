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
import java.lang.reflect.Type;
import java.util.HashMap;
import java.util.Map;

public class Util {

    // System properties that name the vendor skin; read once per guide screen, never logged.
    static final String[] SKIN_PROPS = {
            "ro.build.version.oneui", "ro.miui.ui.version.name", "ro.mi.os.version.name",
            "ro.build.version.opporom", "ro.build.version.oplusrom", "ro.build.version.realmeui",
            "ro.vivo.os.version", "ro.vivo.os.name", "ro.vivo.product.version", "ro.vivo.os.build.display.id",
            "ro.build.version.emui", "ro.build.version.magic", "ro.build.version.name",
            "ro.build.mktg.fireos", "ro.product.brand", "ro.build.characteristics",
            "ro.build.version.hios", "ro.build.version.xos", "ro.com.zui.version"};

    // "[key]: [value]" lines of getprop: only the keys asked for
    static Map<String, String> parse_getprop(String out, String[] keys) {
        HashMap<String, String> m = new HashMap<>();
        if (out == null)
            return m;
        java.util.List<String> want = java.util.Arrays.asList(keys);
        for (String line : out.split("\n")) {
            int a = line.indexOf("]: [");
            if (!line.startsWith("[") || a < 0 || !line.trim().endsWith("]"))
                continue;
            String k = line.substring(1, a);
            String v = line.trim().substring(a + 4, line.trim().length() - 1);
            if (want.contains(k) && !v.isEmpty())
                m.put(k, v);
        }
        return m;
    }

    static String read_getprop() {
        Process p = null;
        try {
            p = new ProcessBuilder("getprop").redirectErrorStream(true).start();
            java.io.InputStream in = p.getInputStream();
            java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            long deadline = android.os.SystemClock.elapsedRealtime() + 1500;
            int n;
            while ((n = in.read(buf)) > 0 && bo.size() < 512 * 1024) {
                bo.write(buf, 0, n);
                if (android.os.SystemClock.elapsedRealtime() > deadline)
                    break;
            }
            return bo.toString("UTF-8");
        } catch (Throwable tr) {
            log("Util", "getprop failed: " + tr);
            return "";
        } finally {
            if (p != null)
                p.destroy();
        }
    }

    public static HashMap<String, Object> device_info() {
        HashMap<String, Object> m = new HashMap<>();
        m.put("manufacturer", Build.MANUFACTURER == null ? "" : Build.MANUFACTURER);
        m.put("brand", Build.BRAND == null ? "" : Build.BRAND);
        m.put("model", Build.MODEL == null ? "" : Build.MODEL);
        m.put("release", Build.VERSION.RELEASE == null ? "" : Build.VERSION.RELEASE);
        m.put("sdk", Build.VERSION.SDK_INT);
        m.put("incremental", Build.VERSION.INCREMENTAL == null ? "" : Build.VERSION.INCREMENTAL);
        m.put("display", Build.DISPLAY == null ? "" : Build.DISPLAY);
        m.put("props", new HashMap<>(parse_getprop(read_getprop(), SKIN_PROPS)));
        return m;
    }

    public static boolean dev_options_enabled(android.content.ContentResolver cr) {
        try {
            if (android.provider.Settings.Global.getInt(cr, android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED, 0) != 0)
                return true;
        } catch (Throwable tr) { /* fall through */ }
        try {
            // older Fire OS / pre-4.2 builds kept it in Secure
            return android.provider.Settings.Secure.getInt(cr, "development_settings_enabled", 0) != 0;
        } catch (Throwable tr) {
            return false;
        }
    }

    // one line, no stack trace, for the screen
    public static String short_error(Throwable e) {
        if (e == null)
            return "";
        String m = e.getMessage();
        if (m == null || m.trim().isEmpty())
            m = e.getClass().getSimpleName();
        m = m.trim().split("\n")[0];
        return m.length() > 160 ? m.substring(0, 160) : m;
    }

    // Permissions that must not block Connect: the location FGS does not need notifications
    // (Android 13+ "Don't allow"), approximate location is enough, storage only for logging.
    static final java.util.List<String> OPTIONAL_PERMISSIONS = java.util.Arrays.asList(
            "android.permission.POST_NOTIFICATIONS",
            "android.permission.WRITE_EXTERNAL_STORAGE",
            "android.permission.READ_EXTERNAL_STORAGE",
            "android.permission.ACCESS_MOCK_LOCATION");

    // Android stops showing the permission dialog after the second refusal: the rationale flag
    // goes true -> false on that refusal, and later requests are answered at once without a
    // dialog. A first dialog dismissed without a choice (false -> false, slow) is not blocked.
    static final long PERM_NO_DIALOG_MS = 300;

    public static boolean perm_blocked(boolean denied, boolean rationale_before, boolean rationale_after, long answer_ms) {
        if (!denied || rationale_after)
            return false;
        return rationale_before || answer_ms < PERM_NO_DIALOG_MS;
    }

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

    // Service to ask for connection state: the bound one, else the running instance in this
    // process (on resume the activity is briefly unbound; asking nobody showed "not connected")
    static <T> T state_source(boolean bound, T bound_service, T running_service) {
        return bound && bound_service != null ? bound_service : running_service;
    }

    // Settings changed an experimental switch: the running service is told whether or not the
    // activity is bound to it (after a resume, or a session Tasker / boot started, it is not yet)
    static bluetooth_gnss_service exp_tell(boolean bound, bluetooth_gnss_service bound_service, bluetooth_gnss_service running_service) {
        final bluetooth_gnss_service s = state_source(bound, bound_service, running_service);
        if (s != null)
            s.exp_changed();
        return s;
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
        final String host_before = host_key(args.get(bluetooth_gnss_service.NTRIP_ARG_HOST));
        java.util.Set<String> supplied = new java.util.HashSet<>();
        java.util.ArrayList<String> all_args = new java.util.ArrayList<String>();
        all_args.addAll(java.util.Arrays.asList(bluetooth_gnss_service.BT_CONNECT_ARGS));
        all_args.addAll(java.util.Arrays.asList(bluetooth_gnss_service.BT_MOCK_ARGS));
        all_args.addAll(java.util.Arrays.asList(bluetooth_gnss_service.NTRIP_CONNECT_ARGS));
        for (String pk : all_args) {
            Object v = overrides.opt(pk);
            if (v != null && v != org.json.JSONObject.NULL) {
                args.put(pk, override_value(args.get(pk), v));
                supplied.add(pk);
            }
        }
        // README's legacy "extra" block with NTRIP settings (applied last, so it wins)
        org.json.JSONObject extra = overrides.optJSONObject("extra");
        if (extra != null) {
            for (String pk : bluetooth_gnss_service.NTRIP_CONNECT_ARGS) {
                Object v = extra.opt(pk);
                if (v != null && v != org.json.JSONObject.NULL) {
                    args.put(pk, override_value(args.get(pk), v));
                    supplied.add(pk);
                }
            }
        }
        // exported Tasker entry: an intent may point NTRIP at another caster, but the saved
        // credentials stay with the saved caster; judged on the host that won
        if (!host_key(args.get(bluetooth_gnss_service.NTRIP_ARG_HOST)).equals(host_before)) {
            for (String k : new String[] {bluetooth_gnss_service.NTRIP_ARG_USER, bluetooth_gnss_service.NTRIP_ARG_PASS, com.clearevo.libbluetooth_gnss_service.ntrip_cfg.K_GGA_POS}) {
                if (!supplied.contains(k)) {
                    args.put(k, "");
                    Log.d(TAG, "apply_connect_overrides: new NTRIP host, saved " + k + " not reused");
                }
            }
        }
    }

    static String host_key(Object host) {
        return host == null ? "" : host.toString().trim().toLowerCase(java.util.Locale.ROOT);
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
        write_whole(get_connect_args_file(context), jsonString);
    }

    // The file is the old text or the new one, never an empty or cut one: boot and Tasker starts
    // read it, and a kill or power cut (a car tablet at ignition off) can come mid-write.
    static void write_whole(File file, String text) throws Exception {
        final File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        try (java.io.FileOutputStream out = new java.io.FileOutputStream(tmp)) {
            out.write(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            out.flush();
            out.getFD().sync();
        }
        if (!tmp.renameTo(file)) {
            tmp.delete();
            throw new java.io.IOException("could not replace the saved connect settings");
        }
    }

    public static HashMap<String, Object> load_last_connect_args(Context context) throws Exception {
        Gson gson = new Gson();
        Type type = new TypeToken<HashMap<String, Object>>(){}.getType();
        try (FileReader reader = new FileReader(get_connect_args_file(context))) {
            return gson.fromJson(reader, type);
        }
    }

    /** The given keys of `v` into the saved connect args (none saved yet: nothing to do). Never throws. */
    public static void update_saved_args(Context context, java.util.Map<String, Object> v, String[] keys) {
        try {
            if (v == null || !get_connect_args_file(context).isFile())
                return;
            final HashMap<String, Object> a = load_last_connect_args(context);
            if (a == null)
                return;
            for (String k : keys)
                if (v.containsKey(k))
                    a.put(k, v.get(k));
            save_connect_args(context, a);
        } catch (Throwable tr) {
            Log.d(TAG, "update_saved_args failed: " + tr.getClass().getSimpleName());
        }
    }

    /**
     * "Sent to Android" settings as the app sends them at each change: to the running service,
     * and into the saved connect args, so a Tasker / tile / boot start uses what the screen shows
     * (R14-B4: a removed test offset or "Send positions" off came back with such a start).
     */
    public static void live_args(Context context, bluetooth_gnss_service s, HashMap<String, Object> args) {
        if (s != null)
            s.setLiveArgs(args);
        if (args != null && !args.isEmpty())
            update_saved_args(context, args, args.keySet().toArray(new String[0]));
    }

    // what settings_args never writes: which receiver the saved connection is (only a Connect tap
    // chooses it) and the keys of one start
    static final String[] SETTINGS_ARGS_KEEP = {
            bluetooth_gnss_service.BT_ARG_BDADDR, bluetooth_gnss_service.BT_ARG_SOURCE,
            bluetooth_gnss_service.BT_ARG_USB_DEVICE_NAME, bluetooth_gnss_service.BT_ARG_USB_VENDOR_ID,
            bluetooth_gnss_service.BT_ARG_USB_PRODUCT_ID, bluetooth_gnss_service.BT_ARG_USB_BAUD,
            bluetooth_gnss_service.BT_ARG_TCP_HOST, bluetooth_gnss_service.BT_ARG_TCP_PORT,
            com.clearevo.libbluetooth_gnss_service.serial_port.ARG_PATH, com.clearevo.libbluetooth_gnss_service.serial_port.ARG_BAUD,
            com.clearevo.libbluetooth_gnss_service.connect_reach.ARG_USB_PORT, com.clearevo.libbluetooth_gnss_service.connect_reach.ARG_DEMO_URI,
            com.clearevo.libbluetooth_gnss_service.connect_reach.ARG_BT_LE, com.clearevo.libbluetooth_gnss_service.connect_reach.ARG_BT_NAME,
            com.clearevo.libbluetooth_gnss_service.connect_reach.ARG_OPEN_APP, com.clearevo.libbluetooth_gnss_service.connect_reach.ARG_STARTED_BY,
            bluetooth_gnss_service.ARG_STOP_GEN,
    };

    /**
     * The settings a session starts with, as Settings holds them now, into the saved connect args
     * (R15-B1): a Tasker / tile / widget / boot start used the values of the last Connect tap, so
     * "Start at boot" turned off still started at boot, an NMEA output closed to the network was
     * opened to it again, a removed caster got the position and a DEMO replay was sent as real.
     * The saved receiver stays. Writes only on a change; never throws, logs no value.
     * Returns whether the file was written.
     */
    public static boolean settings_args(Context context, java.util.Map<String, Object> args) {
        try {
            if (args == null || args.isEmpty() || !get_connect_args_file(context).isFile())
                return false;
            final HashMap<String, Object> a = load_last_connect_args(context);
            if (a == null)
                return false;
            final java.util.Set<String> keep = new java.util.HashSet<>(java.util.Arrays.asList(SETTINGS_ARGS_KEEP));
            boolean changed = false;
            for (Map.Entry<String, Object> e : args.entrySet()) {
                if (keep.contains(e.getKey()) || e.getValue() == null)
                    continue;
                if (!same_arg(a.get(e.getKey()), e.getValue())) {
                    a.put(e.getKey(), e.getValue());
                    changed = true;
                }
            }
            if (changed)
                save_connect_args(context, a);
            return changed;
        } catch (Throwable tr) {
            Log.d(TAG, "settings_args failed: " + tr.getClass().getSimpleName());
            return false;
        }
    }

    // Gson reads every saved number back as a Double
    static boolean same_arg(Object saved, Object v) {
        if (saved instanceof Number && v instanceof Number)
            return ((Number) saved).doubleValue() == ((Number) v).doubleValue();
        return v.equals(saved);
    }

    public static int connect(final Context context, HashMap<String, Object> args) throws Exception {
        if (bluetooth_gnss_service.start_cancelled(args)) {
            Log.d(TAG, "connect(): Disconnect came first - service not started");
            return 1;
        }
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
