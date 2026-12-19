// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
package com.clearevo.btgnss_pilot;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.clearevo.libbluetooth_gnss_service.NativeParser;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PipedInputStream;
import java.io.PipedOutputStream;
import java.lang.reflect.Method;
import java.nio.channels.Channels;
import java.nio.channels.Pipe;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.Test;

/**
 * The truth about each boundary at 10 Hz (owner 2026-12-19: "share data by messaging; across a language or a thread
 * prefer one byte stream each way - a pipe, NDJSON - over queues of objects; measure, even where sure"). Simulates an
 * hour at 10 Hz of GNSS NMEA (demo_10hz) and of Qstarz BLE (four notification chunks a fix) through the real Rust
 * parser over JNI, then carries the view states from a producer thread to a consumer thread five ways. Prints one
 * table (stdout of the test run, see build/test-results); asserts only what must hold on any machine: everything
 * arrives, in order, and the per-epoch cost is far under a 10 Hz budget. Needs the host library (cargo build
 * --release), like test_view_logic.
 */
public class test_boundary_bench {
    static final int EPOCHS = 36_000; // an hour at 10 Hz
    static final Object MX;
    static final Method CPU;

    static {
        // java.lang.management is in the test JVM but not in android.jar, which the tests compile against
        try {
            MX = Class.forName("java.lang.management.ManagementFactory").getMethod("getThreadMXBean").invoke(null);
            CPU = Class.forName("java.lang.management.ThreadMXBean").getMethod("getCurrentThreadCpuTime");
        } catch (ReflectiveOperationException e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    /** CPU time of the calling thread, ns. */
    static long cpu_ns() {
        try {
            return (Long) CPU.invoke(MX);
        } catch (ReflectiveOperationException e) {
            throw new LinkageError("ThreadMXBean", e);
        }
    }

    static final byte[][] QSTARZ_CHUNKS = {
        hex("03549001faf202ec8b91a34069519fe42eadc740"),
        hex("86f2de6040de4b40aec799435c8fd442480082ff"),
        hex("52001100b81ee53fec51783f0d05013c00000000"),
        hex("054603003b0000410c00130000551100b00000"),
    }; // rust/src/golden_tests.rs qstarz_chunks: one fix with satellites, as four BLE notifications

    static byte[] hex(String h) {
        final byte[] b = new byte[h.length() / 2];
        for (int i = 0; i < b.length; i++)
            b[i] = (byte) Integer.parseInt(h.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    static final List<String> rows = new ArrayList<>();

    static void row(String what, String value) {
        final String r = String.format(Locale.US, "%-58s %s", what, value);
        rows.add(r);
        System.out.println("BENCH " + r);
    }

    static double us(long ns, long n) {
        return ns / 1000.0 / n;
    }

    // ---- 1 and 2: Java -> Rust -> Java -------------------------------------------------------------------------

    @Test
    public void jni_gnss_10hz_per_epoch_call_and_the_json_it_returns() {
        final byte[][] ep = new byte[EPOCHS][];
        long in_bytes = 0;
        for (int i = 0; i < EPOCHS; i++) {
            ep[i] = demo_10hz.epoch(i * 100L);
            in_bytes += ep[i].length;
        }
        NativeParser.reset();
        long out_bytes = 0;
        long parse_ns = 0, view_ns = 0;
        final view_logic.memo m = new view_logic.memo();
        int states = 0;
        final long cpu0 = cpu_ns();
        for (int i = 0; i < EPOCHS; i++) {
            final long a = System.nanoTime();
            final String out = NativeParser.feed_bytes(ep[i], ep[i].length, 0);
            final long b = System.nanoTime();
            final String st = view_logic.state(out, i * 100L, m);
            final long c = System.nanoTime();
            parse_ns += b - a;
            view_ns += c - b;
            out_bytes += out.length();
            if (st != null)
                states++;
        }
        final long cpu = cpu_ns() - cpu0;
        assertEquals("a view state per epoch", EPOCHS, states);
        row("GNSS 10 Hz: bytes in per epoch (NMEA)", String.format(Locale.US, "%.0f B", in_bytes / (double) EPOCHS));
        row("GNSS 10 Hz: JSON out of Rust per epoch", String.format(Locale.US, "%.0f B", out_bytes / (double) EPOCHS));
        row("GNSS 10 Hz: JNI feed_bytes (parse + JSON) per epoch", String.format(Locale.US, "%.1f us", us(parse_ns, EPOCHS)));
        row("GNSS 10 Hz: Java JSON -> view state per epoch", String.format(Locale.US, "%.1f us", us(view_ns, EPOCHS)));
        final double pct = cpu / 1e9 / (EPOCHS / 10.0) * 100;
        row("GNSS 10 Hz: CPU of one core for the chain", String.format(Locale.US, "%.3f %%", pct));
        assertTrue("the chain fits a 10 Hz budget with room: " + pct + " %", pct < 10);
    }

    @Test
    public void jni_call_overhead_one_call_per_epoch_against_one_call_per_ten() {
        final int n = 6_000;
        final byte[][] ep = new byte[n][];
        for (int i = 0; i < n; i++)
            ep[i] = demo_10hz.epoch(i * 100L);
        NativeParser.reset();
        long t = System.nanoTime();
        int got1 = 0;
        for (int i = 0; i < n; i++)
            got1 += NativeParser.feed_bytes(ep[i], ep[i].length, 0).length();
        final long one = System.nanoTime() - t;
        NativeParser.reset();
        t = System.nanoTime();
        int got10 = 0;
        for (int i = 0; i < n; i += 10) {
            int len = 0;
            for (int k = 0; k < 10; k++)
                len += ep[i + k].length;
            final byte[] b = new byte[len];
            int at = 0;
            for (int k = 0; k < 10; k++) {
                System.arraycopy(ep[i + k], 0, b, at, ep[i + k].length);
                at += ep[i + k].length;
            }
            got10 += NativeParser.feed_bytes(b, b.length, 0).length();
        }
        final long ten = System.nanoTime() - t;
        row("JNI: one call per epoch, per epoch", String.format(Locale.US, "%.1f us", us(one, n)));
        row("JNI: one call per ten epochs, per epoch", String.format(Locale.US, "%.1f us", us(ten, n)));
        assertTrue("both returned events", got1 > 0 && got10 > 0);
    }

    @Test
    public void jni_qstarz_ble_10hz_four_chunks_a_fix() {
        NativeParser.reset();
        long ns = 0, out_bytes = 0;
        int fixes = 0;
        for (int i = 0; i < EPOCHS; i++) {
            for (final byte[] c : QSTARZ_CHUNKS) {
                final long a = System.nanoTime();
                final String out = NativeParser.feed_bytes(c, c.length, 1);
                ns += System.nanoTime() - a;
                out_bytes += out.length();
                if (out.contains("\"latitude\"")) // the Qstarz fields keep their own names (rust/golden/qstarz_ble.txt)
                    fixes++;
            }
        }
        row("Qstarz BLE 10 Hz: JNI per chunk", String.format(Locale.US, "%.1f us", us(ns, EPOCHS * 4L)));
        row("Qstarz BLE 10 Hz: JNI per fix (4 chunks)", String.format(Locale.US, "%.1f us", us(ns, EPOCHS)));
        row("Qstarz BLE 10 Hz: JSON out per fix", String.format(Locale.US, "%.0f B", out_bytes / (double) EPOCHS));
        assertEquals("a fix per four chunks", EPOCHS, fixes);
    }

    // ---- 3: thread -> thread ----------------------------------------------------------------------------------

    static List<String> states() {
        NativeParser.reset();
        final view_logic.memo m = new view_logic.memo();
        final List<String> out = new ArrayList<>(EPOCHS);
        for (int i = 0; i < EPOCHS; i++) {
            final byte[] b = demo_10hz.epoch(i * 100L);
            final String s = view_logic.state(NativeParser.feed_bytes(b, b.length, 0), i * 100L, m);
            assertNotNull(s);
            out.add(s);
        }
        return out;
    }

    interface carrier {
        /** producer side: one state; end() after the last */
        void put(String s) throws Exception;

        void end() throws Exception;

        /** consumer side: the next state, null at the end */
        String next() throws Exception;
    }

    /** Runs producer and consumer threads; checks every state arrives once and in order; returns cpu ns (both). */
    static long[] run(carrier c, List<String> in) throws Exception {
        final AtomicLong prod_cpu = new AtomicLong(), cons_cpu = new AtomicLong();
        final List<String> got = new ArrayList<>(in.size());
        final Throwable[] err = new Throwable[1];
        final Thread cons = new Thread(() -> {
            final long c0 = cpu_ns();
            try {
                for (String s; (s = c.next()) != null;)
                    got.add(s);
            } catch (Throwable e) {
                err[0] = e;
            }
            cons_cpu.set(cpu_ns() - c0);
        }, "consumer");
        final Thread prod = new Thread(() -> {
            final long c0 = cpu_ns();
            try {
                for (final String s : in)
                    c.put(s);
                c.end();
            } catch (Throwable e) {
                err[0] = e;
            }
            prod_cpu.set(cpu_ns() - c0);
        }, "producer");
        final long t0 = System.nanoTime();
        cons.start();
        prod.start();
        prod.join(60_000);
        cons.join(60_000);
        final long wall = System.nanoTime() - t0;
        assertTrue("threads ended", !prod.isAlive() && !cons.isAlive());
        if (err[0] != null)
            throw new AssertionError(err[0]);
        assertEquals("every state arrives, once, in order", in, got);
        return new long[] { wall, prod_cpu.get() + cons_cpu.get() };
    }

    static final String END = "\u0000end";

    static carrier clq() {
        final ConcurrentLinkedQueue<String> q = new ConcurrentLinkedQueue<>();
        return new carrier() {
            @Override
            public void put(String s) {
                q.add(s);
            }

            @Override
            public void end() {
                q.add(END);
            }

            @Override
            public String next() throws InterruptedException {
                for (;;) { // a ConcurrentLinkedQueue has no blocking take: poll and back off, as the app's readers do
                    final String s = q.poll();
                    if (s != null)
                        return END.equals(s) ? null : s;
                    Thread.sleep(0, 100_000);
                }
            }
        };
    }

    static carrier lbq() {
        final LinkedBlockingQueue<String> q = new LinkedBlockingQueue<>(1024);
        return new carrier() {
            @Override
            public void put(String s) throws InterruptedException {
                q.put(s);
            }

            @Override
            public void end() throws InterruptedException {
                q.put(END);
            }

            @Override
            public String next() throws InterruptedException {
                final String s = q.poll(10, TimeUnit.SECONDS);
                return s == null || END.equals(s) ? null : s;
            }
        };
    }

    /** One OS pipe (java.nio Pipe is a pipe(2) pair on Linux / Android), NDJSON: one state a line. */
    static carrier os_pipe() throws IOException {
        final Pipe p = Pipe.open();
        final OutputStream out = new java.io.BufferedOutputStream(Channels.newOutputStream(p.sink()), 1 << 16);
        final BufferedReader in = new BufferedReader(new InputStreamReader(Channels.newInputStream(p.source()), StandardCharsets.UTF_8), 1 << 16);
        return new carrier() {
            @Override
            public void put(String s) throws IOException {
                out.write(s.getBytes(StandardCharsets.UTF_8));
                out.write('\n');
                out.flush(); // one state = one write: no batching beyond what the pipe does itself
            }

            @Override
            public void end() throws IOException {
                out.close();
            }

            @Override
            public String next() throws IOException {
                return in.readLine();
            }
        };
    }

    /** java.io.PipedInputStream: a pipe in name only (a lock + wait(1000) inside), shown for comparison. */
    static carrier java_piped() throws IOException {
        final PipedInputStream pin = new PipedInputStream(1 << 16);
        final PipedOutputStream pout = new PipedOutputStream(pin);
        final BufferedReader in = new BufferedReader(new InputStreamReader(pin, StandardCharsets.UTF_8));
        return new carrier() {
            @Override
            public void put(String s) throws IOException {
                pout.write(s.getBytes(StandardCharsets.UTF_8));
                pout.write('\n');
                pout.flush();
            }

            @Override
            public void end() throws IOException {
                pout.close();
            }

            @Override
            public String next() throws IOException {
                return in.readLine();
            }
        };
    }

    @Test
    public void thread_to_thread_an_hour_of_states_five_ways() throws Exception {
        final List<String> in = states();
        long bytes = 0;
        for (final String s : in)
            bytes += s.length() + 1;
        row("view states: an hour at 10 Hz", in.size() + " states, " + bytes / 1024 + " KB as NDJSON");
        final String[] names = { "ConcurrentLinkedQueue<String> (poll + sleep)", "LinkedBlockingQueue<String> (put / poll)",
            "OS pipe, NDJSON (java.nio Pipe)", "java.io PipedInputStream, NDJSON" };
        for (int k = 0; k < names.length; k++) {
            run(k == 0 ? clq() : k == 1 ? lbq() : k == 2 ? os_pipe() : java_piped(), in.subList(0, 2000)); // warm up
            final long[] r = run(k == 0 ? clq() : k == 1 ? lbq() : k == 2 ? os_pipe() : java_piped(), in);
            row("thread->thread " + names[k], String.format(Locale.US, "%.2f us CPU / state, %.0f ms wall for the hour",
                    us(r[1], in.size()), r[0] / 1e6));
        }
        // the pilot's slot: newest wins, the consumer takes at its own rate (not every state: that is its point)
        final coalesce.slot s = new coalesce.slot();
        final long c0 = cpu_ns();
        for (final String x : in)
            coalesce.offer(s, x);
        final long cpu = cpu_ns() - c0;
        row("thread->thread coalesce slot (newest wins, offer side)", String.format(Locale.US, "%.2f us CPU / state", us(cpu, in.size())));
        assertEquals(in.get(in.size() - 1), coalesce.take(s));
    }

    @Test
    public void ten_hz_paced_latency_queue_against_os_pipe() throws Exception {
        final List<String> in = states().subList(0, 50); // 5 s at the real rate
        for (final boolean pipe : new boolean[] { false, true }) {
            final carrier c = pipe ? os_pipe() : lbq();
            final long[] lat = new long[in.size()];
            final long[] sent = new long[in.size()];
            final Thread cons = new Thread(() -> {
                try {
                    for (int i = 0; c.next() != null; i++)
                        lat[i] = System.nanoTime() - sent[i];
                } catch (Exception e) {
                    // the assert below sees zeros
                }
            });
            cons.start();
            for (int i = 0; i < in.size(); i++) {
                Thread.sleep(100);
                sent[i] = System.nanoTime();
                c.put(in.get(i));
            }
            c.end();
            cons.join(10_000);
            final long[] sorted = Arrays.copyOf(lat, lat.length);
            Arrays.sort(sorted);
            assertTrue("every state measured", sorted[0] > 0);
            row("10 Hz paced latency, " + (pipe ? "OS pipe NDJSON" : "LinkedBlockingQueue"),
                    String.format(Locale.US, "p50 %.0f us, max %.0f us", sorted[sorted.length / 2] / 1e3, sorted[sorted.length - 1] / 1e3));
        }
    }

    /**
     * The same carriers at a REAL 10 Hz (a state every 100 ms): the consumer's CPU per state, which a burst hides
     * (a burst never lets the consumer sleep; at 10 Hz each state is a wake-up, and a polled queue wakes even when
     * nothing came). Review R4-B1.
     */
    @Test
    public void paced_10hz_consumer_cpu_per_carrier() throws Exception {
        final List<String> in = states().subList(0, 50); // 5 s at 10 Hz
        final String[] names = { "ConcurrentLinkedQueue (poll + 0.1 ms sleep)", "LinkedBlockingQueue (timed poll)", "OS pipe, NDJSON" };
        for (int k = 0; k < names.length; k++) {
            final carrier c = k == 0 ? clq() : k == 1 ? lbq() : os_pipe();
            final AtomicLong cons_cpu = new AtomicLong(-1);
            final int[] got = new int[1];
            final Thread cons = new Thread(() -> {
                final long c0 = cpu_ns();
                try {
                    while (c.next() != null)
                        got[0]++;
                } catch (Exception e) {
                    return;
                }
                cons_cpu.set(cpu_ns() - c0);
            }, "consumer");
            cons.start();
            for (final String x : in) {
                Thread.sleep(100);
                c.put(x);
            }
            c.end();
            cons.join(10_000);
            assertEquals(names[k] + ": every state arrives", in.size(), got[0]);
            assertTrue(cons_cpu.get() >= 0);
            final double per = us(cons_cpu.get(), in.size());
            row("paced 10 Hz consumer, " + names[k], String.format(Locale.US, "%.1f us CPU / state = %.3f %% of a core", per, per * 10 / 1e4));
        }
    }
}
