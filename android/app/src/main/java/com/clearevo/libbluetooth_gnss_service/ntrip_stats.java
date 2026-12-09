package com.clearevo.libbluetooth_gnss_service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What the corrections stream delivered this session: bytes, reads, the rate over the last 5 s,
 * when the stream came up and when data last arrived, and the RTCM 3 message types seen with
 * counts (framed and CRC24Q-checked by rx_frames, the receiver data page's framer).
 * One writer (the NTRIP watcher thread, through add()); the app reads snapshot() every 2 s.
 * Lock: `s` itself, held only for these few lines; nothing is called out while it is held.
 */
public final class ntrip_stats {
    public static final int RING = 64; // reads kept for the rate
    public static final long RATE_WINDOW_NS = 5_000_000_000L;
    public static final int TYPES_MAX = 64; // distinct message types kept (RTCM 3 uses ~60)

    long bytes, reads, other_bytes, frames;
    long up_ns; // 0 = not up
    long last_ns; // 0 = no data yet
    final long[] ring_ns = new long[RING];
    final int[] ring_n = new int[RING];
    int ring_i;
    final rx_frames.state fs = new rx_frames.state();
    final TreeMap<Integer, long[]> types = new TreeMap<>();
    long types_dropped;
    final List<rx_frames.item> tmp = new ArrayList<>();
    final rtcm_summary.state rs = new rtcm_summary.state(); // systems, bands, station (WP14)

    /** A new session: everything back to zero. */
    public static void reset(ntrip_stats s) {
        synchronized (s) {
            s.bytes = s.reads = s.other_bytes = s.frames = s.types_dropped = 0;
            s.up_ns = s.last_ns = 0;
            java.util.Arrays.fill(s.ring_ns, 0);
            java.util.Arrays.fill(s.ring_n, 0);
            s.ring_i = 0;
            rx_frames.reset(s.fs);
            s.types.clear();
            rtcm_summary.reset(s.rs);
        }
    }

    /** The stream came up (0: it went down). Session counts are kept. */
    public static void up(ntrip_stats s, long now_ns) {
        synchronized (s) {
            s.up_ns = now_ns;
            rx_frames.reset(s.fs); // a new stream starts on a frame boundary
        }
    }

    /** RTCM 3 message type of a framed item ("RTCM3 1005"), -1 when it has none. */
    static int rtcm_type(rx_frames.item it) {
        if (!"rtcm".equals(it.kind) || !it.id.startsWith("RTCM3 "))
            return -1;
        try {
            return Integer.parseInt(it.id.substring(6));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    public static void add(ntrip_stats s, byte[] b, long now_ns) {
        if (b == null || b.length == 0)
            return;
        synchronized (s) {
            s.bytes += b.length;
            s.reads++;
            s.last_ns = now_ns;
            s.ring_ns[s.ring_i] = now_ns;
            s.ring_n[s.ring_i] = b.length;
            s.ring_i = (s.ring_i + 1) % RING;
            s.tmp.clear();
            rx_frames.feed(s.fs, b, b.length, 0, 0, s.tmp);
            for (rx_frames.item it : s.tmp) {
                final int t = rtcm_type(it);
                if (t < 0) {
                    s.other_bytes += it.n;
                    continue;
                }
                s.frames++;
                if (rtcm_summary.msm_sys(t) >= 0 || (t >= 1001 && t <= 1012) || t == 1005 || t == 1006)
                    rtcm_summary.note(s.rs, rtcm_summary.unhex(it.text));
                final long[] c = s.types.get(t);
                if (c != null)
                    c[0]++;
                else if (s.types.size() < TYPES_MAX)
                    s.types.put(t, new long[]{1});
                else
                    s.types_dropped++;
            }
            s.tmp.clear();
        }
    }

    /** Bytes per second over the last RATE_WINDOW_NS (0 when none). */
    static double rate(ntrip_stats s, long now_ns) {
        long n = 0;
        for (int i = 0; i < RING; i++) {
            final long t = s.ring_ns[i];
            if (t != 0 && now_ns - t <= RATE_WINDOW_NS && now_ns - t >= 0)
                n += s.ring_n[i];
        }
        return n / (RATE_WINDOW_NS / 1e9);
    }

    /** Plain values for the app: no host, stream, user or position. */
    public static HashMap<String, Object> snapshot(ntrip_stats s, long now_ns) {
        final HashMap<String, Object> m = new HashMap<>();
        synchronized (s) {
            m.put("bytes", s.bytes);
            m.put("reads", s.reads);
            m.put("frames", s.frames);
            m.put("other_bytes", s.other_bytes);
            m.put("rate_bps", Math.round(rate(s, now_ns)));
            if (s.up_ns != 0)
                m.put("up_s", Math.max(0, (now_ns - s.up_ns) / 1_000_000_000L));
            if (s.last_ns != 0)
                m.put("last_data_s", Math.max(0, (now_ns - s.last_ns) / 1e9));
            final HashMap<String, Object> t = new HashMap<>();
            for (Map.Entry<Integer, long[]> e : s.types.entrySet())
                t.put(String.valueOf(e.getKey()), e.getValue()[0]);
            m.put("types", t);
            if (s.types_dropped > 0)
                m.put("types_dropped", s.types_dropped);
            rtcm_summary.put(s.rs, m);
        }
        return m;
    }
}
