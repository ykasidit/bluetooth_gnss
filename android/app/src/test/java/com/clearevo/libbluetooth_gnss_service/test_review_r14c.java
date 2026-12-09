package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/*
 * Review round R14, reviewer C (the R13-C leftovers).
 * R14-C3 importing a geoid model over an installed one deleted the old file before the rename:
 * between the two there was no model (and none left when the rename failed).
 * R14-C4 the person's Stop of a recording under the receiver thread's write was written to the
 * trace as a failure with a stack (NullPointerException, or the closed stream's IOException).
 */
public class test_review_r14c {

    File dir, trace;

    @Before
    public void mk() throws Exception {
        dir = Files.createTempDirectory("r14c").toFile();
        trace = File.createTempFile("app_trace_r14c", ".txt");
        Log.traceFile = trace;
        Log.m_log_operations_fos = new FileOutputStream(trace, false);
        Log.m_trace_bytes = 0;
        Log.set_quiet(false);
        Log.repeat_clear();
    }

    @After
    public void rm() throws Exception {
        Log.m_log_operations_fos.close();
        Log.m_log_operations_fos = null;
        Log.traceFile = null;
        Log.repeat_clear();
        trace.delete();
        final File[] fs = dir.listFiles();
        if (fs != null)
            for (File f : fs)
                f.delete();
        dir.delete();
    }

    String text() throws Exception {
        Log.m_log_operations_fos.flush();
        return new String(Files.readAllBytes(trace.toPath()), StandardCharsets.UTF_8);
    }

    // ---- R14-C3 ----

    // A session that connects while the person imports another model opens the installed one
    // (geoid_grid.installed / open): at no moment may there be none.
    @Test
    public void a_model_is_installed_at_every_moment_of_an_import_over_it() throws Exception {
        final byte[] a = test_geoid_grid.gtx(10, 100, 1, 1, 2, 2, new float[]{1, 2, 3, 4});
        final byte[] b = test_geoid_grid.gtx(10, 100, 1, 1, 2, 2, new float[]{5, 6, 7, 8});
        final String[] why = {null};
        assertNotNull(geoid_grid.install(new ByteArrayInputStream(a), dir, why));
        final File model = new File(dir, geoid_grid.FILE);
        final AtomicBoolean stop = new AtomicBoolean();
        final AtomicInteger missing = new AtomicInteger(), looks = new AtomicInteger();
        final Thread[] watchers = new Thread[2];
        for (int i = 0; i < watchers.length; i++) {
            watchers[i] = new Thread(() -> {
                while (!stop.get()) {
                    looks.incrementAndGet();
                    if (!model.exists())
                        missing.incrementAndGet();
                }
            });
            watchers[i].start();
        }
        try {
            for (int i = 0; i < 3000; i++)
                assertNotNull(why[0], geoid_grid.install(new ByteArrayInputStream(i % 2 == 0 ? b : a), dir, why));
        } finally {
            stop.set(true);
            for (Thread t : watchers)
                t.join(10000);
        }
        assertTrue("premise: the watchers looked", looks.get() > 3000);
        assertEquals("looks that found no installed model (of " + looks.get() + ")", 0, missing.get());
        assertNotNull("the last import is the model", geoid_grid.installed(dir));
        assertFalse("nothing left beside it", new File(dir, geoid_grid.FILE + ".new").exists());
    }

    // a refused import still leaves the old model as it was
    @Test
    public void a_refused_import_keeps_the_old_model() throws Exception {
        final byte[] a = test_geoid_grid.gtx(10, 100, 1, 1, 2, 2, new float[]{1, 2, 3, 4});
        final String[] why = {null};
        assertNotNull(geoid_grid.install(new ByteArrayInputStream(a), dir, why));
        assertNull(geoid_grid.install(new ByteArrayInputStream("not a grid at all, just some text that is long".getBytes()), dir, why));
        assertTrue(java.util.Arrays.equals(a, Files.readAllBytes(new File(dir, geoid_grid.FILE).toPath())));
    }

    // ---- R14-C4 ----

    // a folder whose free-space question is the moment the main thread's Stop lands
    static final class folder extends File {
        transient volatile Runnable on_space;

        folder(File f) {
            super(f.getPath());
        }

        @Override
        public long getUsableSpace() {
            final Runnable r = on_space;
            on_space = null;
            if (r != null)
                r.run();
            return Long.MAX_VALUE / 4;
        }
    }

    bluetooth_gnss_service svc(File folder) throws Exception {
        final bluetooth_gnss_service s = (bluetooth_gnss_service) test_review_round1.alloc(bluetooth_gnss_service.class);
        s.g_rfcomm_mgr = new test_rx_data.link();
        s.logfile_folder = folder;
        s.logfile_trace = trace;
        s.log_name_sdf = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US);
        s.m_log_bt_rx_log_uri = "";
        final Map<String, Object> a = new HashMap<>();
        for (String k : new String[]{"rec_gpx", "rec_geojson", "rec_kml", "rec_nmea"})
            a.put(k, false);
        a.put("rec_raw", true);
        a.put("rec_csv", true);
        s.rec_args(a);
        return s;
    }

    // The receiver's thread saw the recording open; the Stop closed it before the write
    // (here: inside the once-a-megabyte free-space question, which sits between the two).
    @Test
    public void a_stop_between_the_open_check_and_the_write_is_not_a_logged_failure() throws Exception {
        final folder f = new folder(dir);
        final bluetooth_gnss_service s = svc(f);
        assertTrue(s.rx_log_set(true));
        s.log_bt_rx("$GPGGA,000001,,,,,0,00,,,M,,M,,*66\r\n".getBytes(StandardCharsets.US_ASCII));
        s.log_bt_rx_bytes_written = 999_990; // the next read crosses a megabyte: the space question is asked
        final boolean[] stopped = {false};
        f.on_space = () -> stopped[0] = s.rx_log_set(false);
        s.log_bt_rx(new byte[100]);
        assertTrue("premise: the Stop ran between the check and the write", stopped[0]);
        assertNull(s.m_log_bt_rx_fos);
        final String t = text();
        assertTrue("premise: the Stop is in the trace: " + t, t.contains("saving stopped"));
        assertFalse(t, t.contains("log_bt_rx exception"));
        assertFalse(t, t.contains("NullPointerException"));
    }

    // the Stop closed the file while the write was inside it: the stream's own "closed" error
    @Test
    public void a_write_into_a_recording_closed_under_it_is_not_a_logged_failure() throws Exception {
        final bluetooth_gnss_service s = svc(dir);
        assertTrue(s.rx_log_set(true));
        final OutputStream real = s.m_log_bt_rx_fos;
        final boolean[] stopped = {false};
        s.m_log_bt_rx_fos = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                write(new byte[]{(byte) b}, 0, 1);
            }

            @Override
            public void write(byte[] b, int o, int n) throws IOException {
                stopped[0] = s.rx_log_set(false);
                throw new IOException("Stream Closed");
            }

            @Override
            public void close() throws IOException {
                real.close();
            }
        };
        s.log_bt_rx(new byte[100]);
        assertTrue(stopped[0]);
        final String t = text();
        assertFalse(t, t.contains("log_bt_rx exception"));
    }

    // negative: a write that fails while the recording is still open is still told (once, counted)
    @Test
    public void a_write_failure_of_an_open_recording_is_still_logged() throws Exception {
        final bluetooth_gnss_service s = svc(dir);
        assertTrue(s.rx_log_set(true));
        final OutputStream real = s.m_log_bt_rx_fos;
        s.m_log_bt_rx_fos = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("No space left on device");
            }

            @Override
            public void close() throws IOException {
                real.close();
            }
        };
        for (int i = 0; i < 5; i++)
            s.log_bt_rx(new byte[100]);
        final String t = text();
        assertEquals(t, 1, test_review_r13c.count(t, "log_bt_rx exception"));
        assertTrue(s.rx_log_set(false));
    }
}
