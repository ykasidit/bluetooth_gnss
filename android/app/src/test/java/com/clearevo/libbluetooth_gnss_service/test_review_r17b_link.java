package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.bluetooth.BluetoothGattCharacteristic;

import org.json.JSONObject;
import org.junit.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Review round R17, reviewer B: data of a link that was already stopped must not reach the
 * service (it may be in its next session by then).
 */
public class test_review_r17b_link {

    // a source whose read does not end when it is closed or interrupted (a USB transfer in flight)
    static final class slow_in extends InputStream {
        final CountDownLatch reading = new CountDownLatch(1), go = new CountDownLatch(1);
        volatile boolean ended;

        @Override
        public int read() {
            return -1;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            if (ended)
                throw new IOException("closed");
            reading.countDown();
            for (;;) {
                try {
                    go.await();
                    break;
                } catch (InterruptedException e) {
                    // stop() interrupts: this source still answers with what it had read
                }
            }
            ended = true;
            b[off] = (byte) 0xD3;
            return 1;
        }
    }

    static final class count_sink implements corr_feed.sink {
        final AtomicInteger data = new AtomicInteger();

        public void data(byte[] b) {
            data.incrementAndGet();
        }

        public void state(boolean up, Exception why) {
        }
    }

    static corr_feed feed(slow_in in, count_sink s) {
        return corr_feed.start("r17b", () -> new stream_conn.pair(in, OutputStream.nullOutputStream(), () -> { }), s, 50);
    }

    // R17-B3
    @Test(timeout = 20000)
    public void a_radio_read_that_ends_after_stop_is_not_handed_on() throws Exception {
        final slow_in in = new slow_in();
        final count_sink s = new count_sink();
        final corr_feed f = feed(in, s);
        assertTrue("premise: the loop is in its read", in.reading.await(5, TimeUnit.SECONDS));
        corr_feed.stop(f, 100); // the session ended; the read is still in flight
        assertTrue("premise: the read outlived stop()", f.thread.isAlive());
        in.go.countDown(); // now it returns one byte
        f.thread.join(5000);
        assertFalse(f.thread.isAlive());
        assertEquals("bytes read after stop() were given to the service (by then maybe in its next session)", 0, s.data.get());
    }

    @Test(timeout = 20000)
    public void guard_a_read_before_stop_is_handed_on() throws Exception {
        final slow_in in = new slow_in();
        final count_sink s = new count_sink();
        final corr_feed f = feed(in, s);
        assertTrue(in.reading.await(5, TimeUnit.SECONDS));
        in.go.countDown();
        assertTrue(test_ntrip_parity.wait_for(() -> s.data.get() == 1, 5000));
        corr_feed.stop(f, 2000);
        assertEquals(1, s.data.get());
    }

    // ---- BLE ----

    public static class chrc extends BluetoothGattCharacteristic {
        UUID uuid;
        byte[] value;

        public chrc() {
            super(null, 0, 0);
        }

        @Override
        public UUID getUuid() {
            return uuid;
        }

        @Override
        public byte[] getValue() {
            return value;
        }
    }

    static final class count_cb implements rfcomm_conn_callbacks {
        final AtomicInteger rx = new AtomicInteger();

        public void on_rfcomm_connected() {
        }

        public void on_rfcomm_disconnected() {
        }

        public void on_read_object(JSONObject object) {
        }

        public void on_target_tcp_connected() {
        }

        public void on_target_tcp_disconnected() {
        }

        @Override
        public void on_bt_rx(byte[] buf, int n) {
            rx.incrementAndGet();
        }
    }

    static int notified(boolean closed) throws Exception {
        final rfcomm_conn_mgr m = (rfcomm_conn_mgr) test_review_round1.alloc(rfcomm_conn_mgr.class);
        final count_cb cb = new count_cb();
        m.m_rfcomm_to_tcp_callbacks = cb;
        m.closed = closed;
        final chrc c = (chrc) test_review_round1.alloc(chrc.class);
        c.uuid = bluetooth_gnss_service.nus_chrc_tx_uuid;
        c.value = "$GPTXT,01,01,02,x*00\r\n".getBytes("US-ASCII");
        try {
            m.gatt_changed(c);
        } catch (Throwable t) {
            // the parser behind on_bt_rx may not be loaded in this test: the count is what is read
        }
        return cb.rx.get();
    }

    // R17-B4
    @Test
    public void a_ble_notification_after_close_is_not_handed_on() throws Exception {
        assertEquals("a notification that arrived after close() reached the service's receiver path", 0, notified(true));
    }

    @Test
    public void guard_a_ble_notification_of_an_open_link_is_handed_on() throws Exception {
        assertEquals(1, notified(false));
    }
}
