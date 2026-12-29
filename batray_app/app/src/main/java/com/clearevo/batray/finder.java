package com.clearevo.batray;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothManager;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanRecord;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.os.ParcelUuid;
import android.os.SystemClock;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentHashMap;

/** The search for batteries on the "Add" page: runs only while that page asks (it stops 15 s after the last question). */
@SuppressLint("MissingPermission") // refused: told on the page
final class finder {
    static final long KEEP_MS = 15_000;
    static final int FOUND_MAX = 60;

    static final class found {
        final String name, addr;
        final int rssi;
        final boolean jk;

        found(String name, String addr, int rssi, boolean jk) {
            this.name = name;
            this.addr = addr;
            this.rssi = rssi;
            this.jk = jk;
        }
    }

    private final Context ctx;
    private final ConcurrentHashMap<String, found> seen = new ConcurrentHashMap<>();
    private volatile long asked;
    private volatile String why = "";
    private volatile boolean on;

    finder(Context ctx) {
        this.ctx = ctx;
    }

    private final ScanCallback cb = new ScanCallback() {
        @Override
        public void onScanResult(int type, ScanResult r) {
            final ScanRecord rec = r.getScanRecord();
            final String adv = rec == null ? null : rec.getDeviceName();
            final String n = adv != null ? adv : r.getDevice().getName();
            final List<ParcelUuid> u = rec == null ? null : rec.getServiceUuids();
            final boolean jk = (u != null && u.contains(new ParcelUuid(gatt_port.SERVICE))) || (n != null && n.toUpperCase(Locale.ROOT).startsWith("JK"));
            final String addr = r.getDevice().getAddress();
            if ((n != null || jk) && (seen.size() < FOUND_MAX || seen.containsKey(addr)))
                seen.put(addr, new found(n == null ? "JK BMS" : n, addr, r.getRssi(), jk));
        }

        @Override
        public void onScanFailed(int code) {
            why = "Android refused the search (code " + code + ")";
            on = false;
        }
    };

    /** Starts when it is not running, and answers what was found so far. */
    JSONObject ask() throws JSONException {
        asked = SystemClock.elapsedRealtime();
        if (!on)
            begin();
        final List<found> l = new ArrayList<>(seen.values());
        l.sort((a, b) -> a.jk != b.jk ? (a.jk ? -1 : 1) : Integer.compare(b.rssi, a.rssi));
        final JSONArray a = new JSONArray();
        for (final found f : l)
            a.put(new JSONObject().put("name", f.name).put("addr", f.addr).put("rssi", f.rssi).put("jk", f.jk));
        return new JSONObject().put("list", a).put("why", why);
    }

    private void begin() {
        final BluetoothManager bm = ctx.getSystemService(BluetoothManager.class);
        final BluetoothAdapter ad = bm == null ? null : bm.getAdapter();
        final BluetoothLeScanner s = ad == null ? null : ad.getBluetoothLeScanner();
        if (s == null) {
            why = "Bluetooth is off";
            return;
        }
        seen.clear();
        try {
            s.startScan(null, new ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb);
            why = "";
            on = true;
        } catch (RuntimeException e) {
            why = "Android has not allowed the search yet";
            return;
        }
        final Thread t = new Thread(() -> {
            try {
                while (on && SystemClock.elapsedRealtime() - asked < KEEP_MS)
                    Thread.sleep(500);
            } catch (InterruptedException e) {
                // stopped below
            }
            on = false;
            try {
                s.stopScan(cb);
            } catch (RuntimeException e) {
                // Bluetooth went off: the search went with it
            }
        }, "finder");
        t.setDaemon(true);
        t.start();
    }

    void stop() {
        asked = -KEEP_MS;
    }
}
