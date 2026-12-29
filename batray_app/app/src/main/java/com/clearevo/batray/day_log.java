package com.clearevo.batray;

import com.clearevo.libbluetooth_gnss_service.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

// The readings on this phone: one CSV file a UTC day (days/2026-12-29.csv), a row per battery every 3 s, with every cell's
// voltage. The oldest days go when there are more than MAX_BYTES or the phone is nearly full. Rows are made by the pure
// row(); append / history are called from one thread each.
public final class day_log {
    private day_log() {
    }

    static final long ROW_MS = 3000, MAX_BYTES = 1_000_000_000L, FREE_MIN = 300_000_000L;
    static final int KEEP_DAYS = 14;
    static final String HEAD = "utc,battery,soc_pct,volt,amp,watt,cell_min_v,cell_max_v,spread_v,mos_c,t1_c,t2_c,remain_ah,charge_on,discharge_on,balancing,alarm_bits,cells_v\n";

    public static File dir(File files) {
        return new File(files, "days");
    }

    static String day(long wall_ms) {
        return Instant.ofEpochMilli(wall_ms).atOffset(ZoneOffset.UTC).toLocalDate().toString();
    }

    static void num(StringBuilder b, JSONObject r, String key, int digits) {
        final double v = r.optDouble(key);
        b.append(',');
        if (!Double.isNaN(v))
            b.append(alert_logic.num(v, digits));
    }

    /** One line; an unknown value is empty. */
    public static String row(String name, JSONObject r, long wall_ms) {
        final StringBuilder b = new StringBuilder(260);
        b.append(Instant.ofEpochMilli(wall_ms / 1000 * 1000)).append(',').append(name.replaceAll("[,\"\\p{Cntrl}]", " "));
        num(b, r, "soc", 0);
        num(b, r, "packV", 3);
        num(b, r, "current", 3);
        num(b, r, "power", 1);
        num(b, r, "cellMin", 3);
        num(b, r, "cellMax", 3);
        num(b, r, "cellDelta", 3);
        num(b, r, "tempMos", 1);
        num(b, r, "temp1", 1);
        num(b, r, "temp2", 1);
        num(b, r, "remainAh", 2);
        b.append(',').append(r.optBoolean("chgMos") ? 1 : 0).append(',').append(r.optBoolean("dsgMos") ? 1 : 0);
        num(b, r, "balancing", 0);
        b.append(',').append(r.optLong("errors")).append(',');
        final JSONArray c = r.optJSONArray("cells");
        for (int i = 0; c != null && i < c.length(); i++) {
            final JSONObject o = c.optJSONObject(i);
            b.append(i == 0 ? "" : " ").append(o == null ? "-" : alert_logic.num(o.optDouble("v"), 3));
        }
        return b.append('\n').toString();
    }

    /** Appends rows of one moment; makes room first at a new day. */
    public static void append(File files, String rows, long wall_ms) {
        final File d = dir(files), f = new File(d, day(wall_ms) + ".csv");
        if (!d.isDirectory() && !d.mkdirs())
            return;
        final boolean fresh = !f.isFile();
        if (fresh)
            make_room(d);
        if (d.getUsableSpace() < FREE_MIN / 3) {
            Log.repeat("days", "days full", "days: the phone's storage is nearly full, readings are not kept");
            return;
        }
        try (FileOutputStream o = new FileOutputStream(f, true)) {
            if (fresh)
                o.write(HEAD.getBytes(StandardCharsets.UTF_8));
            o.write(rows.getBytes(StandardCharsets.UTF_8));
            Log.repeat_reset("days write");
        } catch (IOException e) {
            Log.repeat("days", "days write", "days: could not write (" + e.getClass().getSimpleName() + ")");
        }
    }

    /** The day files, oldest first. */
    public static List<File> days(File files) {
        final File[] l = dir(files).listFiles((x, n) -> n.matches("\\d{4}-\\d\\d-\\d\\d\\.csv"));
        if (l == null)
            return new ArrayList<>();
        Arrays.sort(l);
        return new ArrayList<>(Arrays.asList(l));
    }

    static void make_room(File d) {
        final List<File> l = days(d.getParentFile() == null ? d : d.getParentFile());
        long sum = 0;
        for (final File f : l)
            sum += f.length();
        // a phone that is full of other things is not made free by the readings: the last KEEP_DAYS stay
        while ((sum > MAX_BYTES && !l.isEmpty()) || (l.size() > KEEP_DAYS && d.getUsableSpace() < FREE_MIN)) {
            final File f = l.remove(0);
            sum -= f.length();
            if (!f.delete())
                return;
            Log.d("days", "days: " + f.getName() + " deleted to make room");
        }
    }

    static final int BUCKETS = 240;
    static final String[] KEYS = {"soc", "v", "a", "low", "high", "spread"};
    static final int[] COLS = {2, 3, 4, 6, 7, 8};

    /** The last `hours` of one battery for the chart: {from, step, soc: [mean], ...}; null where there is nothing.
     *  low keeps the lowest and high / spread the highest of each step: a short dip is what one looks for. */
    public static JSONObject history(File files, String name, int hours, long now_ms) throws JSONException {
        final long span = hours * 3600_000L, from = now_ms - span, step = Math.max(1, span / BUCKETS);
        final double[][] sum = new double[KEYS.length][BUCKETS];
        final int[][] n = new int[KEYS.length][BUCKETS];
        final String me = name.replaceAll("[,\"\\p{Cntrl}]", " ");
        for (final File f : days(files)) {
            final String d = f.getName().substring(0, 10);
            if (d.compareTo(day(from)) < 0 || d.compareTo(day(now_ms)) > 0)
                continue;
            try (FileInputStream in = new FileInputStream(f)) {
                final long at = seek(f, from);
                if (in.skip(at) != at)
                    continue;
                final BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8), 1 << 16);
                for (String l; (l = r.readLine()) != null; )
                    add(l, me, from, step, sum, n);
            } catch (IOException e) {
                Log.repeat("days", "days read", "days: " + f.getName() + " not readable (" + e.getClass().getSimpleName() + ")");
            }
        }
        final JSONObject o = new JSONObject().put("from", from).put("step", step);
        for (int k = 0; k < KEYS.length; k++) {
            final JSONArray a = new JSONArray();
            for (int i = 0; i < BUCKETS; i++)
                a.put(n[k][i] == 0 ? JSONObject.NULL : Math.round(sum[k][i] / (k < 3 ? n[k][i] : 1) * 1000) / 1000.0);
            o.put(KEYS[k], a);
        }
        return o;
    }

    private static void add(String l, String me, long from, long step, double[][] sum, int[][] n) {
        final String[] c = l.split(",", 11);
        if (c.length < 10 || !c[1].equals(me))
            return;
        try {
            final long i = (Instant.parse(c[0]).toEpochMilli() - from) / step;
            if (i < 0 || i >= BUCKETS)
                return;
            for (int k = 0; k < COLS.length; k++) {
                if (c[COLS[k]].isEmpty())
                    continue;
                final double v = Double.parseDouble(c[COLS[k]]);
                final int b = (int) i;
                sum[k][b] = k < 3 ? sum[k][b] + v : n[k][b] == 0 ? v : k == 3 ? Math.min(sum[k][b], v) : Math.max(sum[k][b], v);
                n[k][b]++;
            }
        } catch (RuntimeException e) {
            // the header, or a line cut by a power loss
        }
    }

    /** Where to start reading: a line start before the first row of `from` (rows are in time order). */
    static long seek(File f, long from) throws IOException {
        final String t = Instant.ofEpochMilli(from).toString();
        try (RandomAccessFile r = new RandomAccessFile(f, "r")) {
            long lo = 0, hi = r.length();
            while (hi - lo > 8192) {
                final long mid = (lo + hi) / 2;
                r.seek(mid);
                r.readLine(); // the rest of a line
                final long at = r.getFilePointer();
                final String l = r.readLine();
                if (l == null || at >= hi || l.compareTo(t) >= 0)
                    hi = mid;
                else
                    lo = at;
            }
            return lo;
        }
    }
}
