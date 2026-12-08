package com.clearevo.libbluetooth_gnss_service;

import static com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service.log;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

// A receiver link over a byte stream (USB serial, TCP): one reader thread feeds the same
// deliver_rx -> parser -> on_read_object path as Bluetooth; a writer thread drains the
// outgoing queue (RTCM, UBX polls). close() closes the streams, which wakes the reader.
public final class stream_conn implements gnss_link {

    static final String TAG = "btgnss_stream";
    static final int READ_BUFF_SIZE = 4 * 1024;

    // an open link: streams plus what closes them all
    public static final class pair {
        final InputStream in;
        final OutputStream out;
        final Closeable closer;

        public pair(InputStream in, OutputStream out, Closeable closer) {
            this.in = in;
            this.out = out;
            this.closer = closer;
        }
    }

    // opens the source; hands what close() must close while it blocks to on_opening first
    public interface opener {
        pair open(Consumer<Closeable> on_opening) throws Exception;
    }

    final String m_kind; // "usb" or "tcp", for the trace log
    final opener m_opener;
    final rfcomm_conn_callbacks m_cb;
    final rfcomm_conn_mgr.parse_fn m_parse;
    final LinkedBlockingQueue<byte[]> m_outgoing = new LinkedBlockingQueue<>();
    final AtomicBoolean m_close_started = new AtomicBoolean(false);
    final AtomicBoolean m_loss_reported = new AtomicBoolean(false);
    volatile boolean closed = false;
    volatile Closeable m_opening = null;
    volatile pair m_pair = null;
    volatile Thread m_reader = null;
    volatile queue_to_outputstream_writer_thread m_writer = null;

    public stream_conn(String kind, opener o, rfcomm_conn_callbacks cb, rfcomm_conn_mgr.parse_fn parse) {
        m_kind = kind;
        m_opener = o;
        m_cb = cb;
        m_parse = parse;
    }

    public void connect() throws Exception {
        try {
            final pair p = m_opener.open(c -> m_opening = c);
            m_opening = null;
            m_pair = p;
            if (closed) {
                // close() ran before the pair existed and runs once: this is its only closer (R5-C2)
                close_quietly(p.in);
                close_quietly(p.out);
                close_quietly(p.closer);
                throw new IOException(m_kind + ": closed while opening");
            }
            log(TAG, m_kind + ": link open");
            if (m_cb != null)
                m_cb.on_rfcomm_connected();
            final queue_to_outputstream_writer_thread w = new queue_to_outputstream_writer_thread(m_outgoing, p.out);
            m_writer = w;
            w.start();
            final Thread r = new Thread(() -> reader_run(p, w), "stream_conn_" + m_kind);
            m_reader = r;
            r.start();
            if (closed) {
                // close() ran after the check above and before the threads existed (during the
                // callback); it runs once, so the writer is closed here (R6-C2). The reader sees "closed".
                w.close();
                throw new IOException(m_kind + ": closed while opening");
            }
        } catch (Exception e) {
            close();
            throw e;
        }
    }

    void reader_run(pair p, Thread writer) {
        String why = "stopped";
        try {
            why = read_loop(p.in, m_cb, m_parse, () -> closed || !writer.isAlive());
            if (!closed)
                why = "write failed";
        } catch (Throwable tr) {
            why = tr.getClass().getSimpleName() + ": " + tr.getMessage();
        }
        boolean report = !closed && !m_loss_reported.getAndSet(true);
        log(TAG, m_kind + ": reader ended (" + why + ")" + (report ? " - link lost" : ""));
        if (report && m_cb != null) {
            try {
                m_cb.on_rfcomm_disconnected();
            } catch (Throwable tr) {
                log(TAG, "on_rfcomm_disconnected exception: " + Log.getStackTraceString(tr));
            }
        }
        close();
    }

    // Reads until stopped (returns why) or the stream fails (throws). A parse failure is
    // logged once per run, with the count at the end, never per read.
    static String read_loop(InputStream in, rfcomm_conn_callbacks cb, rfcomm_conn_mgr.parse_fn parse, BooleanSupplier stopped) throws IOException {
        final byte[] buf = new byte[READ_BUFF_SIZE];
        int parse_failures = 0;
        try {
            while (!stopped.getAsBoolean()) {
                int n = in.read(buf, 0, buf.length);
                if (n < 0)
                    throw new IOException("end of stream");
                if (n == 0 || stopped.getAsBoolean())
                    continue;
                try {
                    rfcomm_conn_mgr.deliver_rx(buf, n, 0, cb, parse);
                } catch (Exception e) {
                    if (parse_failures++ == 0)
                        log(TAG, "parse failed (logged once): " + e);
                }
            }
            return "stopped";
        } finally {
            if (parse_failures > 1)
                log(TAG, "parse failed " + parse_failures + " times in this link");
        }
    }

    public boolean is_connected() {
        final Thread r = m_reader;
        return !closed && r != null && r.isAlive();
    }

    public boolean is_conn_state_watcher_alive() {
        final Thread r = m_reader;
        return r != null && r.isAlive();
    }

    public void add_send_buffer(byte[] buffer) {
        rfcomm_conn_mgr.offer_bounded(m_outgoing, buffer, rfcomm_conn_mgr.MAX_OUTGOING_BUFFERS);
    }

    // Never blocks on the reader: closing the streams wakes it. Runs once.
    public void close() {
        closed = true;
        if (m_close_started.getAndSet(true))
            return;
        close_quietly(m_opening);
        final pair p = m_pair;
        if (p != null) {
            close_quietly(p.in);
            close_quietly(p.out);
            close_quietly(p.closer);
        }
        final queue_to_outputstream_writer_thread w = m_writer;
        if (w != null)
            w.close();
        final Thread r = m_reader;
        if (r != null && r != Thread.currentThread())
            r.interrupt();
        log(TAG, m_kind + ": closed");
    }

    static void close_quietly(Closeable c) {
        if (c == null)
            return;
        try {
            c.close();
        } catch (Throwable tr) {
            // closing is best effort; the reader reports what matters
        }
    }
}
