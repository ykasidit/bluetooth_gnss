package com.clearevo.libbluetooth_gnss_service;

import java.io.Closeable;
import java.io.EOFException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

// A side source of corrections (WP16: a USB serial radio): ONE loop on its own thread opens the
// source, hands every read to the sink and, when the source fails or ends, waits retry_ms and
// opens it again, until stop(). The loop is the only writer of its state; the sink is told up /
// down. stop() closes the open source (that ends a blocked read) and wakes the wait.
public final class corr_feed {

    public interface opener {
        stream_conn.pair open() throws Exception;
    }

    public interface sink {
        void data(byte[] b);

        /** up: the source opened; else down with what ended it (null after stop()). */
        void state(boolean up, Exception why);
    }

    static final int READ_MAX = 4096;

    final Thread thread;
    final AtomicBoolean stopped = new AtomicBoolean(false);
    final CountDownLatch stop_latch = new CountDownLatch(1);
    volatile Closeable open_now;

    private corr_feed(String name, opener o, sink s, long retry_ms) {
        thread = new Thread(() -> run(this, o, s, retry_ms), "corr_feed " + name);
        thread.setDaemon(true);
    }

    public static corr_feed start(String name, opener o, sink s, long retry_ms) {
        final corr_feed f = new corr_feed(name, o, s, retry_ms);
        f.thread.start();
        return f;
    }

    static void run(corr_feed f, opener o, sink s, long retry_ms) {
        final byte[] buf = new byte[READ_MAX];
        while (!f.stopped.get()) {
            stream_conn.pair p = null;
            Exception why = null;
            try {
                p = o.open();
                p = new stream_conn.pair(p.in, p.out, once(p.closer)); // stop() and this loop both close it
                f.open_now = p.closer;
                if (f.stopped.get())
                    break; // stop() ran while it opened: closed in finally
                s.state(true, null);
                final InputStream in = p.in;
                while (!f.stopped.get()) {
                    final int n = in.read(buf, 0, buf.length);
                    if (n < 0)
                        throw new EOFException("the source ended");
                    if (n > 0 && !f.stopped.get()) // a read that ended after stop(): not this session's (R17-B3)
                        s.data(Arrays.copyOf(buf, n));
                }
            } catch (Exception e) {
                why = e;
            } catch (Throwable t) {
                why = new Exception(t);
            } finally {
                f.open_now = null;
                if (p != null)
                    stream_conn.close_quietly(p.closer);
            }
            if (f.stopped.get())
                break;
            s.state(false, why);
            try {
                if (f.stop_latch.await(retry_ms, TimeUnit.MILLISECONDS))
                    break;
            } catch (InterruptedException e) {
                break;
            }
        }
        s.state(false, null);
    }

    static Closeable once(Closeable c) {
        final AtomicBoolean done = new AtomicBoolean(false);
        return () -> {
            if (!done.getAndSet(true) && c != null)
                c.close();
        };
    }

    /** Ends the loop; waits at most wait_ms for it (a source whose close does not end its read). */
    public static void stop(corr_feed f, long wait_ms) {
        if (f == null || f.stopped.getAndSet(true))
            return;
        f.stop_latch.countDown();
        final Closeable c = f.open_now;
        if (c != null)
            stream_conn.close_quietly(c);
        f.thread.interrupt();
        try {
            f.thread.join(wait_ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    public static boolean alive(corr_feed f) {
        return f != null && !f.stopped.get() && f.thread.isAlive();
    }
}
