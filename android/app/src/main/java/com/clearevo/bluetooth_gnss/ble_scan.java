package com.clearevo.bluetooth_gnss;

import android.Manifest;
import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.ParcelUuid;

import androidx.core.content.ContextCompat;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

// A bounded Bluetooth LE scan for receivers that do not pair (SW Maps does the same): every
// advertiser with a name, flagged when it offers the Nordic UART service (BLE NMEA, Qstarz).
// Which ones look like a receiver is decided in Dart with the paired list's rule.
public final class ble_scan {

    private ble_scan() {
    }

    static final String TAG = "btgnss_blescan";
    public static final long MIN_MS = 1000;
    public static final long MAX_MS = 15_000;
    public static final long DEFAULT_MS = 10_000;
    public static final int MAX_DEVICES = 64;

    public static long scan_ms(Object v) {
        long ms = DEFAULT_MS;
        if (v instanceof Number)
            ms = ((Number) v).longValue();
        return Math.max(MIN_MS, Math.min(MAX_MS, ms));
    }

    // Why a scan cannot run or finds nothing on this phone, in plain words; null = it can run.
    // Android 12+: Nearby devices (BLUETOOTH_SCAN, declared neverForLocation). Android 10-11:
    // precise location and location on; Android 8-9: any location permission and location on.
    public static String problem(int sdk, boolean bt_on, boolean scan_perm, boolean fine, boolean coarse, boolean location_on) {
        if (!bt_on)
            return "Bluetooth is off.";
        if (sdk >= 31)
            return scan_perm ? null : "Allow Nearby devices for Bluetooth GNSS to scan.";
        if (sdk >= 29 && !fine)
            return "On this Android version a Bluetooth scan needs precise location. Allow it for Bluetooth GNSS.";
        if (!fine && !coarse)
            return "On this Android version a Bluetooth scan needs the location permission.";
        if (!location_on)
            return "On this Android version a Bluetooth scan needs location turned on.";
        return null;
    }

    // one entry per address, the newest name kept; capped
    public static void note(Map<String, HashMap<String, Object>> found, String addr, String name, boolean nus, int rssi) {
        if (addr == null || name == null || name.trim().isEmpty())
            return;
        if (!found.containsKey(addr) && found.size() >= MAX_DEVICES)
            return;
        final HashMap<String, Object> e = new HashMap<>();
        e.put("addr", addr);
        e.put("name", name.trim());
        final HashMap<String, Object> old = found.get(addr);
        e.put("nus", nus || (old != null && Boolean.TRUE.equals(old.get("nus"))));
        e.put("rssi", rssi);
        found.put(addr, e);
    }

    // ScanCallback.SCAN_FAILED_*: 1 already started, 2 app registration, 3 internal, 4 unsupported, 6 too frequent
    public static String scan_failed_text(int code) {
        if (code == 6)
            return "Android refused the scan: too many scans in a short time. Wait 30 seconds and scan again.";
        if (code == 4)
            return "This phone cannot do a Bluetooth LE scan.";
        return "The Bluetooth scan failed (Android code " + code + "). Turn Bluetooth off and on, then scan again.";
    }

    static boolean offers_nus(ScanResult r) {
        if (r.getScanRecord() == null || r.getScanRecord().getServiceUuids() == null)
            return false;
        for (ParcelUuid u : r.getScanRecord().getServiceUuids()) {
            if (bluetooth_gnss_service.nordic_uart_service_uuid.equals(u.getUuid()))
                return true;
        }
        return false;
    }

    static boolean granted(Context c, String p) {
        return ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED;
    }

    // Scans for ms (bounded), then hands {devices, problem} to done on the handler's thread. Never throws.
    @SuppressLint("MissingPermission")
    public static void run(Context ctx, Handler h, long ms, Consumer<HashMap<String, Object>> done) {
        final HashMap<String, Object> out = new HashMap<>();
        final Map<String, HashMap<String, Object>> found = new LinkedHashMap<>();
        final BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        final boolean bt_on = a != null && a.isEnabled();
        final String why = problem(Build.VERSION.SDK_INT, bt_on,
                Build.VERSION.SDK_INT < 31 || granted(ctx, Manifest.permission.BLUETOOTH_SCAN),
                granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION), granted(ctx, Manifest.permission.ACCESS_COARSE_LOCATION),
                bluetooth_gnss_service.is_location_enabled(ctx));
        final BluetoothLeScanner sc = why == null ? a.getBluetoothLeScanner() : null;
        if (sc == null) {
            out.put("devices", new ArrayList<>());
            out.put("problem", why == null ? "Bluetooth LE scanning is not available." : why);
            Log.d(TAG, "ble scan: not run (" + (why == null ? "no scanner" : "a requirement is missing") + ")");
            h.post(() -> done.accept(out));
            return;
        }
        final ScanCallback cb = new ScanCallback() {
            @Override
            public void onScanResult(int type, ScanResult r) {
                final String name = r.getScanRecord() != null && r.getScanRecord().getDeviceName() != null
                        ? r.getScanRecord().getDeviceName() : null;
                synchronized (found) { // binder thread vs. the handler below; takes no other lock
                    note(found, r.getDevice().getAddress(), name, offers_nus(r), r.getRssi());
                }
            }

            @Override
            public void onScanFailed(int code) {
                Log.d(TAG, "ble scan: failed, code " + code);
                synchronized (found) {
                    out.put("problem", scan_failed_text(code));
                }
            }
        };
        try {
            sc.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb);
        } catch (Throwable tr) {
            out.put("devices", new ArrayList<>());
            out.put("problem", "The Bluetooth scan could not start.");
            Log.d(TAG, "ble scan: start failed: " + tr.getClass().getSimpleName());
            h.post(() -> done.accept(out));
            return;
        }
        Log.d(TAG, "ble scan: started for " + ms + " ms");
        h.postDelayed(() -> {
            try {
                sc.stopScan(cb);
            } catch (Throwable tr) {
                // Bluetooth turned off meanwhile
            }
            final List<HashMap<String, Object>> l;
            synchronized (found) {
                l = new ArrayList<>(found.values());
                out.put("devices", l);
            }
            Log.d(TAG, "ble scan: " + l.size() + " named devices"); // no names or addresses in the trace
            done.accept(out);
        }, ms);
    }
}
