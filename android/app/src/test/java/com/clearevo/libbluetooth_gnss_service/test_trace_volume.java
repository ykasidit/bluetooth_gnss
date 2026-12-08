package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assume.assumeTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.BufferedWriter;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.io.Writer;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.HashMap;
import java.util.Locale;
import java.util.regex.Pattern;

// How big app_trace.txt gets (Dec 2026, measurement only, no production change).
// Each scenario drives the REAL code that writes the trace - the service (connect, connect
// thread, link loss, close, NTRIP tries, on_read_object -> note_fix_state, link_steady,
// hb_facts, activate_mock_location), stream_conn / ntrip_conn_mgr against loopback sockets,
// the Rust parser over JNI (deliver_rx, NativeParser.diag) and the watch loop's
// app_trace.watch_step - on a SIMULATED clock: the service's monotonic / wall-clock fields
// are moved back by each simulated second (warp), the watch loop runs on simulated time.
// Every line that reaches Log (after scrub) is written with its simulated timestamp in the
// trace's own format to build/trace_volume/<scenario>.trace; lines that only a JVM writes
// (android.jar stubs: broadcast / setMock / wake lock) go to <scenario>.jvm_only instead.
// Off by default (minutes of CPU): TRACE_VOLUME=1 ./gradlew :app:testBtgnssDebugUnitTest --tests '*test_trace_volume*'
public class test_trace_volume {

    static final long S = 1_000_000_000L;
    static final String TAG = bluetooth_gnss_service.TAG;

    static File out_dir() {
        File d = new File(System.getProperty("user.dir"));
        // gradle runs tests in android/app
        File w = d.getParentFile() != null && d.getParentFile().getParentFile() != null ? d.getParentFile().getParentFile() : d;
        File o = new File(w, "build/trace_volume");
        o.mkdirs();
        return o;
    }

    // ---- the recorder: what Log._write would put in the file, with the simulated time ----

    static final Pattern JVM_ONLY = Pattern.compile(
            "broadcast position intent failed|onPositionUpdate exception|link wake lock: |Method .* not mocked|Stub!");

    static final class rec implements Log.LogObserver {
        volatile long sim_ms;
        final Writer w, jvm;
        long lines, bytes;

        rec(String name, long start_ms) throws Exception {
            sim_ms = start_ms;
            w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(new File(out_dir(), name + ".trace")), StandardCharsets.UTF_8), 1 << 16);
            jvm = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(new File(out_dir(), name + ".jvm_only")), StandardCharsets.UTF_8));
        }

        @Override
        public synchronized void onLog(java.util.Date d, String level, String tag, String msg) {
            final String s = Log.format(sim_ms) + ":" + level + ":" + tag + ": " + msg.trim() + "\n";
            try {
                if (JVM_ONLY.matcher(msg).find()) {
                    jvm.write(s);
                    return;
                }
                w.write(s);
                lines++;
                bytes += s.getBytes(StandardCharsets.UTF_8).length;
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }

        synchronized void close() throws Exception {
            w.close();
            jvm.close();
        }
    }

    rec r;
    PrintStream old_out;
    final java.util.List<AutoCloseable> to_close = new java.util.ArrayList<>();

    @Before
    public void setup() {
        assumeTrue("TRACE_VOLUME=1 to run (minutes)", "1".equals(System.getenv("TRACE_VOLUME")));
        assumeTrue("host librust_lib_bluetooth_gnss.so (cargo build --release in rust/)", test_longrun.native_loaded());
        old_out = System.out;
        System.setOut(new PrintStream(new ByteArrayOutputStream() {
            @Override
            public synchronized void write(byte[] b, int off, int len) {
            }

            @Override
            public synchronized void write(int b) {
            }
        }));
        Log.m_log_operations_fos = null; // the recorder is the file
        Log.traceFile = null;
        Log.set_quiet(false);
        Log.repeat_clear();
        app_trace.told_reset();
        NativeParser.reset();
        bluetooth_gnss_service.m_native_diag_ok = true;
    }

    @After
    public void teardown() throws Exception {
        for (AutoCloseable c : to_close) {
            try {
                c.close();
            } catch (Throwable ignored) {
            }
        }
        Thread.sleep(200);
        Log.logObserver = null;
        if (r != null)
            r.close();
        if (old_out != null)
            System.setOut(old_out);
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    void begin(String name, long start_ms) throws Exception {
        r = new rec(name, start_ms);
        Log.logObserver = r;
    }

    void meta(String name, double span_s, String what) throws Exception {
        try (Writer m = new OutputStreamWriter(new FileOutputStream(new File(out_dir(), name + ".meta")), StandardCharsets.UTF_8)) {
            m.write("span_s=" + span_s + "\nlines=" + r.lines + "\nbytes=" + r.bytes + "\nwhat=" + what + "\n");
        }
        old_out.println("TRACE_VOLUME " + name + ": " + span_s / 3600 + " h, " + r.lines + " records, " + r.bytes + " bytes");
    }

    // ---- the real service, with what needs a phone replaced (test_review_log7.svc_l7) ----

    public static class svc_vol extends test_review_log7.svc_l7 {
        public volatile Integer appop = AppOpsManagerCompat.ALLOWED;

        @Override
        Integer mock_appop_mode() {
            return appop;
        }
    }

    static final class AppOpsManagerCompat {
        static final Integer ALLOWED = 0, ERRORED = 2;
    }

    static svc_vol svc(boolean auto_reconnect) throws Exception {
        final svc_vol svc = (svc_vol) test_review_round1.alloc(svc_vol.class);
        svc.notes = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        svc.loss_calls = new java.util.concurrent.atomic.AtomicInteger();
        svc.loss_handled = new java.util.concurrent.atomic.AtomicInteger();
        test_review_ux5.posted.clear();
        test_review_ux3.set(svc, "m_handler", test_review_ux5.recording_handler());
        test_review_ux3.set(svc, "m_wake_guard", new Object());
        test_review_ux3.set(svc, "m_mock_lock", new Object());
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_TCP);
        test_review_ux3.set(svc, "m_dev_name", "Garmin GLO 2");
        test_review_ux3.set(svc, "m_bdaddr", "");
        test_review_ux3.set(svc, "m_is_foreground", true);
        test_review_ux3.set(svc, "m_auto_reconnect", auto_reconnect);
        test_review_ux3.set(svc, "m_created_ns", System.nanoTime());
        test_review_ux3.set(svc, "providers_to_mock", new String[]{bluetooth_gnss_service.FUSED_PROVIDER, bluetooth_gnss_service.GPS_PROVIDER, bluetooth_gnss_service.NETWORK_PROVIDER});
        test_review_ux3.set(svc, "registered_test_providers", new java.util.HashSet<String>());
        return svc;
    }

    static final String[] NS_FIELDS = {"m_fix_state_ns", "m_link_came_ns", "m_link_up_ns", "m_session_ns", "m_last_rmc_ns",
            "m_last_gga_only_ns", "m_last_rx_ns", "m_created_ns", "m_ntrip_up_ns", "m_link_drop_ns", "m_fix_flap_ns"};
    static final String[] MS_FIELDS = {"last_ntrip_connect_retry", "m_next_mock_activation_ms", "m_last_ntrip_gga_send_ts", "m_fused_failed_at"};

    // the service's clock reads now; its stored times move back by `ns`: as if `ns` had passed
    static void warp(bluetooth_gnss_service svc, long ns) throws Exception {
        for (String f : NS_FIELDS) {
            final Field fl = bluetooth_gnss_service.class.getDeclaredField(f);
            fl.setAccessible(true);
            final long v = fl.getLong(svc);
            if (v != 0)
                fl.setLong(svc, v - ns);
        }
        for (String f : MS_FIELDS) {
            final Field fl = bluetooth_gnss_service.class.getDeclaredField(f);
            fl.setAccessible(true);
            final long v = fl.getLong(svc);
            if (v != 0)
                fl.setLong(svc, v - ns / 1_000_000);
        }
    }

    // ---- the watch loop on simulated time (the real loop: link_steady + watch_step + log) ----

    final class watcher {
        static final long SIM0 = 1_000_000L * S; // far from 0: 0 means "none" to watch_step
        final app_trace.watch w = new app_trace.watch(SIM0);
        final bluetooth_gnss_service svc;
        long sim_ns = SIM0;
        boolean data_flows = false; // a source sending at its rate between the epochs fed (real sockets)

        watcher(bluetooth_gnss_service svc) {
            this.svc = svc;
        }

        long to_sim(long real_ns) {
            return real_ns == 0 ? 0 : sim_ns - Math.max(0, System.nanoTime() - real_ns);
        }

        // one simulated second passes
        void tick() throws Exception {
            warp(svc, S);
            sim_ns += S;
            r.sim_ms += 1000;
            svc.link_steady(System.nanoTime());
            final long up = to_sim(svc.m_link_up_ns);
            long rx = to_sim(svc.m_last_rx_ns);
            if (data_flows && up != 0)
                rx = sim_ns - S / 4;
            for (String l : app_trace.watch_step(w, sim_ns, up == 0 ? 0 : Math.max(1, up), rx,
                    bluetooth_gnss_service::parser_diag, svc::hb_facts))
                bluetooth_gnss_service.log(TAG, l);
        }
    }

    // ---- NMEA ----

    static String nmea_epoch(long t_ms, boolean valid, int nsats) {
        final ZonedDateTime z = Instant.ofEpochMilli(t_ms).atZone(ZoneOffset.UTC);
        final String hms = String.format(Locale.ROOT, "%02d%02d%02d.%02d", z.getHour(), z.getMinute(), z.getSecond(), z.getNano() / 10_000_000);
        final String date = String.format(Locale.ROOT, "%02d%02d%02d", z.getDayOfMonth(), z.getMonthValue(), z.getYear() % 100);
        return longrun_sim.ck("GNGGA," + hms + ",4807.038000,N,01131.000000,E," + (valid ? 1 : 0) + "," + String.format(Locale.ROOT, "%02d", nsats) + ",0.9,545.4,M,46.9,M,,")
                + longrun_sim.ck("GNGSA,A," + (valid ? 3 : 1) + ",01,02,03,04,05,06,,,,,,,1.5,0.9,1.2,1")
                + longrun_sim.ck("GNRMC," + hms + "," + (valid ? "A" : "V") + ",4807.038000,N,01131.000000,E,0.010,84.40," + date + ",,," + (valid ? "A" : "N"))
                + longrun_sim.ck("GNVTG,84.40,T,,M,0.010,N,0.019,K," + (valid ? "A" : "N"));
    }

    static void feed(bluetooth_gnss_service svc, byte[] b) throws Exception {
        // one read per epoch: the keepalive below cannot land inside a sentence
        rfcomm_conn_mgr.deliver_rx(b, b.length, 0, svc, NativeParser::feed_bytes);
    }

    // A network receiver (the JVM-runnable source) that accepts and holds. The epochs are fed
    // in on the simulated clock; on the socket it sends only CR LF every 5 s real, so the
    // link's 15 s read timeout (tcp_conn.READ_TIMEOUT_MS, real time) does not end it.
    static final class holder implements AutoCloseable {
        final java.net.ServerSocket ss;
        final java.util.List<Socket> clients = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        final Thread t, k;
        volatile boolean run = true;

        holder() throws Exception {
            ss = new java.net.ServerSocket(0, 8, java.net.InetAddress.getLoopbackAddress());
            t = new Thread(() -> {
                try {
                    while (true)
                        clients.add(ss.accept());
                } catch (Throwable ended) {
                }
            }, "vol_receiver");
            t.setDaemon(true);
            t.start();
            k = new Thread(() -> {
                while (run) {
                    try {
                        Thread.sleep(5000);
                        synchronized (clients) {
                            for (Socket c : clients)
                                try {
                                    c.getOutputStream().write("\r\n".getBytes(StandardCharsets.US_ASCII));
                                } catch (Throwable ignored) {
                                }
                        }
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }, "vol_keepalive");
            k.setDaemon(true);
            k.start();
        }

        int port() {
            return ss.getLocalPort();
        }

        void drop_clients() {
            synchronized (clients) {
                for (Socket c : clients)
                    try {
                        c.close();
                    } catch (Throwable ignored) {
                    }
                clients.clear();
            }
        }

        @Override
        public void close() throws Exception {
            run = false;
            k.interrupt();
            ss.close();
            drop_clients();
            t.join(3000);
        }
    }

    holder up(svc_vol svc, HashMap<String, Object> args, watcher wt) throws Exception {
        final holder rx = new holder();
        to_close.add(rx);
        args.putAll(test_review_log7.tcp_args(rx.port()));
        svc.connect(args);
        wait_until(() -> svc.is_bt_connected(), 5000);
        return rx;
    }

    interface cond {
        boolean ok() throws Exception;
    }

    static boolean wait_until(cond c, long ms) throws Exception {
        final long t0 = System.currentTimeMillis();
        while (!c.ok()) {
            if (System.currentTimeMillis() - t0 > ms)
                return false;
            Thread.sleep(2);
        }
        return true;
    }

    long start_ms() {
        return System.currentTimeMillis() / 1000 * 1000;
    }

    // ---- a / b: steady receiver, valid fix ----

    void steady(String name, int hz, boolean ntrip, long secs) throws Exception {
        final long t0 = start_ms();
        begin(name, t0);
        final svc_vol svc = svc(false);
        final watcher wt = new watcher(svc);
        final HashMap<String, Object> args = new HashMap<>();
        test_review_log16.caster ca = null;
        if (ntrip) {
            ca = new test_review_log16.caster();
            ca.mode = "ok";
            to_close.add(ca);
            args.putAll(test_review_log16.ntrip_args(0, "localhost", ca.ss.getLocalPort()));
            test_review_ux3.set(svc, "m_send_gga_to_ntrip", true);
        }
        up(svc, args, wt);
        final longrun_sim sim = new longrun_sim(4242);
        final long period = 1000 / hz;
        for (long s = 0; s < secs; s++) {
            for (int k = 0; k < hz; k++) {
                final long ms = s * 1000 + k * period;
                final double t_s = ms / 1000.0;
                if (longrun_sim.receiver_off(t_s))
                    continue;
                feed(svc, sim.damage(longrun_sim.epoch(t0 + ms, t_s)));
            }
            if (ntrip && svc.is_trying_ntrip_connect())
                wait_until(() -> !svc.is_trying_ntrip_connect(), 3000);
            wt.tick();
            if (s % 3600 == 0)
                test_review_ux5.posted.clear();
        }
        svc.close();
        Thread.sleep(300);
        wt.tick();
        meta(name, secs, "steady " + hz + " Hz, valid fix (30 s void every 6 h, receiver off 5 s every 8 h, 0.5% damaged epochs)" + (ntrip ? ", NTRIP stream up" : ", no NTRIP"));
    }

    @Test
    public void a_steady_10hz_ntrip_24h() throws Exception {
        steady("a_steady_10hz_ntrip_24h", 10, true, 24 * 3600);
    }

    @Test
    public void b_steady_1hz_24h() throws Exception {
        steady("b_steady_1hz_24h", 1, false, 24 * 3600);
    }

    // ---- c: receiver out of range, auto-reconnect every 15 s fails for 8 h ----

    // the auto-reconnect loop's own lines for a pass (bluetooth_gnss_service.java:504-516, its
    // 15 s sleep cannot run on a simulated clock): written only while m_link_last_fail is null
    static void loop_pass_lines(bluetooth_gnss_service svc) {
        if (svc.m_link_last_fail == null)
            bluetooth_gnss_service.log(TAG, "auto-reconnect thread - has target dev and not connected - try reconnect...");
        if (svc.m_link_last_fail == null)
            bluetooth_gnss_service.log(TAG, "Auto-Reconnect: Trying to connect...");
    }

    @Test
    public void c_out_of_range_reconnect_8h() throws Exception {
        final String name = "c_out_of_range_reconnect_8h";
        begin(name, start_ms());
        final svc_vol svc = svc(true);
        final watcher wt = new watcher(svc);
        final HashMap<String, Object> args = new HashMap<>();
        final holder rx = up(svc, args, wt);
        wt.data_flows = true;
        long t = 0;
        for (; t < 600; t++) { // 10 min connected
            feed(svc, nmea_epoch(r.sim_ms, true, 9).getBytes(StandardCharsets.US_ASCII));
            wt.tick();
        }
        rx.close(); // out of range: link gone, nothing listens
        wait_until(() -> !svc.is_bt_connected() && !svc.is_trying_bt_connect(), 5000);
        wt.data_flows = false;
        final long span = 8 * 3600;
        while (t < span) {
            for (int i = 0; i < 15; i++, t++)
                wt.tick();
            loop_pass_lines(svc);
            svc.connect(args);
            final Thread ct = svc.m_connect_thread;
            if (ct != null)
                ct.join(10000);
            Thread.sleep(2);
            if (test_review_ux5.posted.size() > 1000)
                test_review_ux5.posted.clear();
        }
        meta(name, span, "10 min connected, then receiver gone: 15 s reconnect tries (TCP connect refused) until 8 h");
    }

    // ---- d: receiver flapping: up 20-90 s, then dropped, for 8 h ----

    @Test
    public void d_flapping_link_8h() throws Exception {
        final String name = "d_flapping_link_8h";
        begin(name, start_ms());
        final svc_vol svc = svc(true);
        final watcher wt = new watcher(svc);
        final holder rx = new holder();
        to_close.add(rx);
        final HashMap<String, Object> args = test_review_log7.tcp_args(rx.port());
        final longrun_sim rnd = new longrun_sim(99);
        final long span = 8 * 3600;
        long t = 0;
        int cycles = 0;
        while (t < span) {
            loop_pass_lines(svc);
            svc.connect(args);
            if (!wait_until(svc::is_bt_connected, 5000))
                throw new AssertionError("no link");
            wt.data_flows = true;
            final int upfor = 20 + rnd.rnd(71);
            for (int i = 0; i < upfor; i++, t++) {
                feed(svc, nmea_epoch(r.sim_ms, true, 9).getBytes(StandardCharsets.US_ASCII));
                wt.tick();
            }
            final Thread ct = svc.m_connect_thread;
            rx.drop_clients();
            wait_until(() -> !svc.is_bt_connected() && (ct == null || !ct.isAlive()), 5000);
            Thread.sleep(5);
            wt.data_flows = false;
            for (int i = 0; i < 15; i++, t++) // the next pass of the 15 s loop
                wt.tick();
            cycles++;
            if (test_review_ux5.posted.size() > 1000)
                test_review_ux5.posted.clear();
        }
        meta(name, span, cycles + " links up 20-90 s then dropped by the receiver, next try 15 s later");
    }

    // ---- e: NTRIP failing for 8 h while the receiver is fine ----

    void ntrip_failing(String name, String mode, long span) throws Exception {
        begin(name, start_ms());
        final svc_vol svc = svc(false);
        final watcher wt = new watcher(svc);
        int caster_port;
        test_review_log16.caster ca = null;
        if (mode.equals("down")) {
            try (java.net.ServerSocket tmp = new java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress())) {
                caster_port = tmp.getLocalPort();
            }
        } else {
            ca = new test_review_log16.caster();
            ca.mode = mode;
            to_close.add(ca);
            caster_port = ca.ss.getLocalPort();
        }
        final HashMap<String, Object> args = test_review_log16.ntrip_args(0, "localhost", caster_port);
        test_review_ux3.set(svc, "m_send_gga_to_ntrip", true);
        up(svc, args, wt);
        wt.data_flows = true;
        for (long t = 0; t < span; t++) {
            feed(svc, nmea_epoch(r.sim_ms, true, 9).getBytes(StandardCharsets.US_ASCII)); // its GGA starts the NTRIP tries
            if (svc.is_trying_ntrip_connect())
                wait_until(() -> !svc.is_trying_ntrip_connect(), 15000);
            if (mode.equals("silent") && svc.is_ntrip_connected()) {
                // the caster accepted and sends nothing: 20 s later the read times out (real 20 s per try)
                final ntrip_conn_mgr m = svc.m_ntrip_conn_mgr;
                for (int i = 0; i < 20; i++, t++)
                    wt.tick();
                wait_until(() -> !m.is_connected(), 30000);
                Thread.sleep(50);
            }
            wt.tick();
        }
        svc.close();
        Thread.sleep(300);
        wt.tick();
        meta(name, span, "receiver fine at 1 Hz, NTRIP caster " + mode + " the whole time");
    }

    @Test
    public void e1_ntrip_caster_down_8h() throws Exception {
        ntrip_failing("e1_ntrip_caster_down_8h", "down", 8 * 3600);
    }

    @Test
    public void e2_ntrip_wrong_password_8h() throws Exception {
        ntrip_failing("e2_ntrip_wrong_password_8h", "401", 8 * 3600);
    }

    // real 20 s per try: 1 simulated hour (~150 tries); the per-try pattern is what extrapolates
    @Test
    public void e3_ntrip_base_offline_read_timeout_1h() throws Exception {
        ntrip_failing("e3_ntrip_base_offline_read_timeout_1h", "silent", Long.parseLong(System.getenv().getOrDefault("TRACE_VOLUME_E3_S", "1800")));
    }

    @Test
    public void e4_ntrip_caster_drops_at_once_8h() throws Exception {
        ntrip_failing("e4_ntrip_caster_drops_at_once_8h", "drop", 8 * 3600);
    }

    // ---- f: fix comes and goes; junk bursts ----

    @Test
    public void f1_indoors_fix_flapping_8h() throws Exception {
        final String name = "f1_indoors_fix_flapping_8h";
        begin(name, start_ms());
        final svc_vol svc = svc(false);
        final watcher wt = new watcher(svc);
        up(svc, new HashMap<>(), wt);
        final longrun_sim rnd = new longrun_sim(7);
        final long span = 8 * 3600;
        boolean valid = true;
        long left = 5;
        int changes = 0;
        for (long t = 0; t < span; t++) {
            if (--left <= 0) {
                valid = !valid;
                changes++;
                // mostly a few seconds, now and then a longer hold
                left = rnd.rnd(100) < 85 ? 2 + rnd.rnd(9) : 30 + rnd.rnd(91);
            }
            feed(svc, nmea_epoch(r.sim_ms, valid, valid ? 5 : 2).getBytes(StandardCharsets.US_ASCII));
            wt.tick();
        }
        meta(name, span, "1 Hz, fix valid / void flipping " + changes + " times (85% of states 2-10 s, 15% 30-120 s)");
    }

    @Test
    public void f2_junk_bursts_10hz_8h() throws Exception {
        final String name = "f2_junk_bursts_10hz_8h";
        final long t0 = start_ms();
        begin(name, t0);
        final svc_vol svc = svc(false);
        final watcher wt = new watcher(svc);
        up(svc, new HashMap<>(), wt);
        final longrun_sim sim = new longrun_sim(31337);
        final long span = 8 * 3600;
        for (long s = 0; s < span; s++) {
            final boolean junk = s % 1800 >= 600 && s % 1800 < 720; // 2 min of pure junk every 30 min
            for (int k = 0; k < 10; k++) {
                final long ms = s * 1000 + k * 100;
                if (junk) {
                    final byte[] b = new byte[120];
                    for (int i = 0; i < b.length; i++)
                        b[i] = (byte) sim.rnd(256);
                    feed(svc, b);
                    continue;
                }
                byte[] e = longrun_sim.epoch(t0 + ms, ms / 1000.0);
                for (int i = 0; i < 10; i++) // ~5% of epochs damaged (10x the long run's rate)
                    e = sim.damage(e);
                feed(svc, e);
            }
            wt.tick();
        }
        meta(name, span, "10 Hz, ~5% damaged epochs, 2 min of random bytes every 30 min");
    }

    // ---- g: mock location not allowed (AppOp off) for 8 h while connected ----

    @Test
    public void g_mock_not_allowed_8h() throws Exception {
        final String name = "g_mock_not_allowed_8h";
        begin(name, start_ms());
        final svc_vol svc = svc(false);
        svc.appop = AppOpsManagerCompat.ERRORED;
        bluetooth_gnss_service.g_mock_location_active = false;
        final watcher wt = new watcher(svc);
        up(svc, new HashMap<>(), wt);
        final Method act = bluetooth_gnss_service.class.getDeclaredMethod("activate_mock_location_locked");
        act.setAccessible(true);
        final long span = 8 * 3600;
        for (long t = 0; t < span; t++) {
            feed(svc, nmea_epoch(r.sim_ms, true, 9).getBytes(StandardCharsets.US_ASCII));
            // setMock -> activate_mock_location() per fix (setMock itself needs a phone)
            act.invoke(svc);
            wt.tick();
        }
        meta(name, span, "1 Hz valid fix, mock-location AppOp MODE_ERRORED: activation tried per fix (gated 5 s)");
    }
}
