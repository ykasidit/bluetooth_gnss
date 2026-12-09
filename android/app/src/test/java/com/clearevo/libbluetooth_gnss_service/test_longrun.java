package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.BitSet;
import java.util.Map;

// A month (or less) of a receiver at N Hz, on a simulated clock starting now:
// truth (sine waves of time) -> NMEA bytes -> Bluetooth-sized reads (damage included) ->
// rfcomm_conn_mgr.deliver_rx -> Rust parser over JNI -> fix_from_params -> csv_line -> location CSV.
// Then every CSV row is checked against truth(its gnss_time); every undamaged valid epoch must have
// its row; memory (Java heap, native) and CPU per epoch must stay flat.
// Default: 10 simulated minutes at 10 Hz. A month: tool/longrun.sh.
public class test_longrun {
    static final double CEP = 4.0;

    static boolean native_loaded() {
        try {
            NativeParser.reset();
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    static long rss_kb() {
        try {
            for (String l : Files.readAllLines(Paths.get("/proc/self/status")))
                if (l.startsWith("VmRSS:"))
                    return Long.parseLong(l.replaceAll("[^0-9]", ""));
        } catch (Exception e) {
        }
        return -1;
    }

    // java.lang.management is not on the android.jar compile classpath; the host JVM has it
    static long thread_cpu_ns() {
        try {
            Object mx = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null);
            return (Long) Class.forName("java.lang.management.ThreadMXBean").getMethod("getCurrentThreadCpuTime").invoke(mx);
        } catch (Exception e) {
            return System.nanoTime();
        }
    }

    // what the service does with an RMC object, minus the Android calls
    static final class service_shell implements rfcomm_conn_callbacks {
        OutputStream csv; // the service opens a new location CSV on every connect
        int rows = 0, errors = 0;
        volatile boolean model_known = false; // a whole MON-VER went by on this link
        long model_rows = 0;
        final StringBuilder err = new StringBuilder();

        service_shell(OutputStream csv) {
            this.csv = csv;
        }

        public void on_rfcomm_connected() {}
        public void on_rfcomm_disconnected() {}
        public void on_target_tcp_connected() {}
        public void on_target_tcp_disconnected() {}

        long start_ms, pvt_rows = 0, pvt_bad = 0, sig_lists = 0, sigs_max = 0;

        // R12-C: a NAV-PVT's own position against the truth at its own time; signals per satellite bounded
        void pvt(JSONObject st) throws Exception {
            if (!"Valid".equals(st.optString("status")) || !st.has("ANY_rmc_ts"))
                return;
            final longrun_sim.truth r = longrun_sim.truth_at((st.getLong("ANY_rmc_ts") - start_ms) / 1000.0);
            pvt_rows++;
            if (Math.abs(st.getDouble("lat") - r.lat) > 2e-7 || Math.abs(st.getDouble("lon") - r.lon) > 2e-7
                    || Math.abs(st.getDouble("alt") - r.alt_msl) > 0.002)
                pvt_bad++; // counted: a damaged frame passes its 16-bit checksum once in 65536
        }

        void sats(org.json.JSONArray sats) throws Exception {
            for (int i = 0; i < sats.length(); i++) {
                final org.json.JSONArray g = sats.getJSONObject(i).optJSONArray("sigs");
                if (g == null)
                    continue;
                sig_lists++;
                sigs_max = Math.max(sigs_max, g.length());
            }
        }

        public void on_read_object(JSONObject o) {
            try {
                if (o.has("pvt_state"))
                    pvt(o.getJSONObject("pvt_state"));
                if (o.has("state") && o.getJSONObject("state").has("sats"))
                    sats(o.getJSONObject("state").getJSONArray("sats"));
                if (!o.has("nmea") || !"RMC".equals(o.optString("name")))
                    return;
                Map<String, Object> p = bluetooth_gnss_service.jsonToMap(o.getJSONObject("state"));
                bluetooth_gnss_service.fix f = bluetooth_gnss_service.fix_from_params(p, CEP, bluetooth_gnss_service.SATS_USED_KEYS);
                if (f == null)
                    return;
                // MON-VER's keys stay for the link (status_fields.mon_ver_to_params)
                if (model_known) {
                    model_rows++;
                    if (!longrun_sim.MODEL.equals(p.get("rx_model")) || !"27.31".equals(p.get("rx_protver")))
                        throw new Exception("rx_model / rx_protver lost or wrong: " + p.get("rx_model") + " / " + p.get("rx_protver"));
                }
                // setMock: accuracy floor, floats, mock time = GNSS time (mock_location_timestamp_use_system_time off)
                float acc = bluetooth_gnss_service.mock_accuracy((float) f.accuracy);
                String line = bluetooth_gnss_service.csv_line(f.gnss_ts, ZoneOffset.UTC, f.lat, f.lon, f.alt, f.gnss_ts, f.hdop,
                        bluetooth_gnss_service.getDoubleOrNaN(p, "vdop"), acc, (float) f.vaccuracy, f.n_sats, (float) f.speed_m_s, f.bearing, 1);
                csv.write(line.getBytes(StandardCharsets.US_ASCII));
                rows++;
            } catch (Exception e) {
                if (errors++ < 10)
                    err.append(e).append('\n');
            }
        }
    }

    // reads the rows written so far and checks each one against the truth
    static final class checker {
        final long start_ms, period_ms;
        final BitSet relaxed, absent; // relaxed: epoch's own GGA/GSA may be lost; absent: no row allowed
        long next_k = 0, rows = 0, missing = 0, fails = 0, gst_rows = 0;
        double max_dlat = 0, max_dalt = 0, max_dhdop = 0;
        final StringBuilder err = new StringBuilder();
        BufferedReader in;

        checker(long start_ms, long period_ms, BitSet relaxed, BitSet absent) {
            this.start_ms = start_ms;
            this.period_ms = period_ms;
            this.relaxed = relaxed;
            this.absent = absent;
        }

        PrintStream live; // failures as they happen (the run can be hours long)

        void fail(String m) {
            if (fails++ < 20) {
                err.append(m).append('\n');
                if (live != null)
                    live.println("FAIL " + m);
            }
        }

        static boolean near(double a, double b, double tol) {
            return Math.abs(a - b) <= tol;
        }

        void next_file() throws Exception {
            if (in != null)
                in.close();
            in = null;
        }

        // up to (not including) epoch `upto`, all rows must be in the file
        void check(File f, long upto) throws Exception {
            if (in == null) {
                in = new BufferedReader(new FileReader(f, StandardCharsets.US_ASCII));
                assertEquals(bluetooth_gnss_service.CSV_HEADER.trim(), in.readLine());
            }
            String l;
            while ((l = in.readLine()) != null) {
                String[] c = l.split(",");
                if (c.length != 13) {
                    fail("bad row: " + l);
                    continue;
                }
                long t = Instant.parse(c[4]).toEpochMilli();
                long k = (t - start_ms) / period_ms;
                if ((t - start_ms) % period_ms != 0 || k < next_k) {
                    fail("row time off the grid or not increasing: " + l);
                    continue;
                }
                if (!c[0].replace(' ', 'T').concat("Z").equals(c[4]))
                    fail("mock time != gnss time: " + l);
                for (long j = next_k; j < k; j++)
                    if (!absent.get((int) j) && !relaxed.get((int) j)) {
                        missing++;
                        fail("no row for clean epoch " + j + " (" + Instant.ofEpochMilli(start_ms + j * period_ms) + ")");
                    }
                next_k = k + 1;
                rows++;
                if (absent.get((int) k)) {
                    fail("row in a tunnel / receiver-off epoch: " + l);
                    continue;
                }
                longrun_sim.truth r = longrun_sim.truth_at((t - start_ms) / 1000.0);
                double lat = Double.parseDouble(c[1]), lon = Double.parseDouble(c[2]);
                double dlon = Math.abs(lon - r.lon);
                dlon = Math.min(dlon, 360 - dlon);
                max_dlat = Math.max(max_dlat, Math.max(Math.abs(lat - r.lat), dlon));
                if (!near(lat, r.lat, 1e-9) || dlon > 1e-9)
                    fail("epoch " + k + " lat/lon " + lat + "," + lon + " truth " + r.lat + "," + r.lon);
                // a damaged epoch may have a suspect value blanked (NaN = unknown, not wrong)
                boolean rel = relaxed.get((int) k);
                double sp = Double.parseDouble(c[10]), br = Double.parseDouble(c[11]);
                if (!(rel && Double.isNaN(sp)) && !near(sp, r.speed_kn * 0.514444, 1e-3))
                    fail("epoch " + k + " speed " + c[10] + " truth " + r.speed_kn * 0.514444);
                if (!(rel && Double.isNaN(br)) && !near(br, r.course, 1e-3))
                    fail("epoch " + k + " bearing " + c[11] + " truth " + r.course);
                if (rel)
                    continue; // this epoch's GGA/GSA may be the damaged part: they hold the last good values
                double alt = Double.parseDouble(c[3]), hdop = Double.parseDouble(c[5]), vdop = Double.parseDouble(c[6]);
                max_dalt = Math.max(max_dalt, Math.abs(alt - (r.alt_msl + r.geoid)));
                max_dhdop = Math.max(max_dhdop, Math.abs(hdop - r.hdop));
                if (!near(alt, r.alt_msl + r.geoid, 2e-3))
                    fail("epoch " + k + " alt " + alt + " truth " + (r.alt_msl + r.geoid));
                if (!near(hdop, r.hdop, 1e-5) || !near(vdop, r.vdop, 1e-5))
                    fail("epoch " + k + " hdop/vdop " + hdop + "/" + vdop + " truth " + r.hdop + "/" + r.vdop);
                // accuracy: GST's sigmas while the receiver sends GST (status_readouts.pick), else DOP x CEP;
                // the keys stay status_fields FRESH_S 5 s (and one epoch) after the last GST: the edges are not judged
                double t_k = (t - start_ms) / 1000.0, step = period_ms / 1000.0;
                boolean edge = k < 2 || longrun_sim.truth_at(t_k - step).gst != r.gst || longrun_sim.truth_at(t_k - 2 * step).gst != r.gst
                        || longrun_sim.truth_at(Math.max(0, t_k - 5.0 - 2 * step)).gst != r.gst
                        || relaxed.get((int) k - 1) || relaxed.get((int) k - 2);
                double want_h = r.gst ? Math.hypot(r.lat_sd, r.lon_sd) : r.hdop * CEP, want_v = r.gst ? r.alt_sd : r.vdop * CEP;
                if (r.gst)
                    gst_rows++;
                if (!edge && (!near(Double.parseDouble(c[7]), want_h, 1e-4) || !near(Double.parseDouble(c[8]), want_v, 1e-4)))
                    fail("epoch " + k + " accuracy " + c[7] + "/" + c[8] + " truth " + want_h + "/" + want_v + (r.gst ? " (GST)" : " (DOP)"));
                if (Integer.parseInt(c[9]) != r.n_sats)
                    fail("epoch " + k + " n_sats " + c[9] + " truth " + r.n_sats);
            }
            for (long j = next_k; j < upto; j++)
                if (!absent.get((int) j) && !relaxed.get((int) j)) {
                    missing++;
                    fail("no row for clean epoch " + j);
                }
            next_k = Math.max(next_k, upto);
        }
    }

    static void run(double days, int hz, long seed) throws Exception {
        assumeTrue("host librust_lib_bluetooth_gnss.so not on java.library.path (cargo build --release in rust/)", native_loaded());
        long period = 1000 / hz;
        long start = System.currentTimeMillis() / period * period; // now, on the epoch grid
        long epochs = (long) (days * 86400 * hz);
        assertTrue("too many epochs for the bitsets", epochs < Integer.MAX_VALUE);
        BitSet relaxed = new BitSet((int) epochs), absent = new BitSet((int) epochs);
        File csv = File.createTempFile("longrun_", "_location.csv");
        long csv_files = 1, csv_max = 0;
        longrun_sim sim = new longrun_sim(seed);
        PrintStream old_out = System.out;
        System.setOut(new PrintStream(new ByteArrayOutputStream())); // service log lines
        StringBuilder report = new StringBuilder();
        long cpu = 0, heap0 = -1, native0 = -1, heap_max = 0, native_max = 0, damaged = 0, wire_bytes = 0;
        checker chk = new checker(start, period, relaxed, absent);
        chk.live = old_out;
        service_shell sh;
        OutputStream os = new BufferedOutputStream(new FileOutputStream(csv), 1 << 16);
        try {
            os.write(bluetooth_gnss_service.CSV_HEADER.getBytes(StandardCharsets.US_ASCII));
            sh = new service_shell(os);
            sh.start_ms = start;
            byte[] buf = new byte[4096]; // rfcomm read buffer size
            boolean was_off = false;
            NativeParser.reset();
            long day_epochs = 86400L * hz;
            for (long k = 0; k < epochs; k++) {
                long t_ms = start + k * period;
                double t_s = k * period / 1000.0;
                if (longrun_sim.receiver_off(t_s)) {
                    absent.set((int) k);
                    was_off = true;
                    sh.model_known = false;
                    continue;
                }
                if (was_off) {
                    NativeParser.reset(); // the service resets the parser on each connect
                    was_off = false;
                    // and starts new log files: check the old one to the end, then drop it (disk)
                    os.close();
                    chk.check(csv, k);
                    chk.next_file();
                    csv_max = Math.max(csv_max, csv.length());
                    csv.delete();
                    csv = File.createTempFile("longrun_", "_location.csv");
                    csv_files++;
                    os = new BufferedOutputStream(new FileOutputStream(csv), 1 << 16);
                    os.write(bluetooth_gnss_service.CSV_HEADER.getBytes(StandardCharsets.US_ASCII));
                    sh.csv = os;
                }
                if (!longrun_sim.truth_at(t_s).valid)
                    absent.set((int) k);
                byte[] clean = longrun_sim.epoch(t_ms, t_s);
                byte[] wire = sim.damage(clean);
                if (wire != clean) {
                    damaged++;
                    relaxed.set((int) k);
                    relaxed.set((int) k + 1); // a cut at the end can take the next epoch's first line
                }
                wire_bytes += wire.length;
                long c0 = thread_cpu_ns();
                for (int i = 0; i < wire.length; ) {
                    int n = Math.min(1 + sim.rnd(300), wire.length - i);
                    System.arraycopy(wire, i, buf, 0, n);
                    rfcomm_conn_mgr.deliver_rx(buf, n, 0, sh, NativeParser::feed_bytes);
                    i += n;
                }
                cpu += thread_cpu_ns() - c0;
                if (wire == clean && t_ms % longrun_sim.MON_VER_EVERY_MS == 0)
                    sh.model_known = true; // from the next RMC on
                boolean last = k == epochs - 1;
                if ((k + 1) % day_epochs == 0 || last || k + 1 == 3600L * hz) {
                    os.flush();
                    chk.check(csv, last ? epochs : k - 1); // the newest epoch's row may still be pending
                    Runtime rt = Runtime.getRuntime();
                    for (int i = 0; i < 3; i++)
                        System.gc();
                    long heap = rt.totalMemory() - rt.freeMemory();
                    long nat = rss_kb() - rt.totalMemory() / 1024; // RSS minus the committed Java heap
                    if (heap0 < 0) {
                        heap0 = heap;
                        native0 = nat;
                    }
                    heap_max = Math.max(heap_max, heap);
                    native_max = Math.max(native_max, nat);
                    report.append(String.format("day %6.2f rows %9d missing %d fails %d heap %6d KB native %7d KB csv %4d MB cpu/epoch %.1f us%n",
                            (k + 1) / (double) day_epochs, chk.rows, chk.missing, chk.fails, heap / 1024, nat, csv.length() >> 20, cpu / 1000.0 / (k + 1)));
                    old_out.print(report.substring(report.lastIndexOf("day ", report.length() - 2)));
                }
            }
            os.close();
            csv_max = Math.max(csv_max, csv.length());
        } finally {
            System.setOut(old_out);
            csv.delete();
        }
        double cpu_us = cpu / 1000.0 / epochs;
        System.out.printf("%d Hz, %d epochs from %s, %d damaged, %d wire MB, %d rows, max |dlat/dlon| %.2e deg |dalt| %.2e m |dhdop| %.2e%n",
                hz, epochs, Instant.ofEpochMilli(start), damaged, wire_bytes >> 20, chk.rows, chk.max_dlat, chk.max_dalt, chk.max_dhdop);
        System.out.printf("cpu/epoch %.1f us, heap growth %d KB, native growth %d KB%n", cpu_us, (heap_max - heap0) / 1024, native_max - native0);
        System.out.printf("%d CSV files (one per connect), largest %d MB%n", csv_files, csv_max >> 20);
        assertEquals("shell errors:\n" + sh.err, 0, sh.errors);
        assertEquals("row check failures:\n" + chk.err, 0, chk.fails);
        assertEquals("rows written vs checked", sh.rows, chk.rows);
        System.out.printf("%d rows with GST accuracy, %d rows with the MON-VER model checked%n", chk.gst_rows, sh.model_rows);
        if (epochs * period > 2 * longrun_sim.MON_VER_EVERY_MS)
            assertTrue("no row was checked for GST accuracy / the MON-VER model", chk.gst_rows > 0 && sh.model_rows > 0);
        System.out.printf("%d NAV-PVT positions checked (%d off), %d per-signal satellite lists, at most %d signals per satellite%n",
                sh.pvt_rows, sh.pvt_bad, sh.sig_lists, sh.sigs_max);
        assertTrue("NAV-PVT positions: " + sh.pvt_rows + " for " + chk.rows + " rows", sh.pvt_rows > chk.rows / 2);
        assertTrue("NAV-PVT positions off the truth: " + sh.pvt_bad, sh.pvt_bad <= 2 + sh.pvt_rows / 10_000_000);
        if (epochs * period > 10_000)
            assertTrue("no per-signal satellite list", sh.sig_lists > 0);
        assertTrue("signals kept per satellite: " + sh.sigs_max, sh.sigs_max <= 2);
        assertTrue("Java heap grew " + (heap_max - heap0) / 1024 + " KB", heap_max - heap0 < 16L * 1024 * 1024);
        assertTrue("native memory grew " + (native_max - native0) + " KB", native_max - native0 < 32L * 1024);
        assertTrue("CPU per epoch " + cpu_us + " us", cpu_us < 2000);
    }

    @Test
    public void ten_minutes_10hz() throws Exception {
        run(600.0 / 86400, 10, 1234567);
    }

    @Test
    public void configured() throws Exception {
        double days = Double.parseDouble(System.getProperty("longrun.days", "0"));
        assumeTrue("set -PlongrunDays=N for the long run", days > 0);
        run(days, Integer.parseInt(System.getProperty("longrun.hz", "10")), 7654321);
    }
}
