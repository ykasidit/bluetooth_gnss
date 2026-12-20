package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import com.clearevo.libbluetooth_gnss_service.Log;
import com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service;
import com.clearevo.libbluetooth_gnss_service.test_review_log13;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Review of batray_merge phase 4 (the web screen's shell), reviewer Fable.
 *
 * P4-5  MainActivity.connect_saved(): bluetooth_gnss_service.start_mark(args) runs on the
 * "web_connect" thread, after the saved settings were loaded, not on the main thread at the tap
 * (start_mark's own comment: "main thread, where the app asks for a start"; MainActivity "connect"
 * marks before it starts its thread). The mark is what lets a Disconnect cancel a start still on its
 * way (review R8-C1): taken after the load, it already holds the Disconnect's count. Connect then
 * Disconnect on the web screen while the load is slow (the saved-args writer busy, a cold file
 * system): Util.connect starts the service after the person's Disconnect.
 *
 * P4-7  MainActivity.connect_saved(): Util.load_last_connect_args throws for "no file" (a new
 * install, or an app that has never connected: saved_args_writer.load "throws as a plain file read
 * does"), so the `args == null || args.isEmpty()` branch that says "no_saved_receiver" ("No receiver
 * chosen yet: connect once from the classic screen ...") is not reached: the catch writes "web
 * screen: connect failed: FileNotFoundException" and the page says "Could not start the connection."
 */
public class test_review_p45_web {

    File dir;
    final List<String> lines = Collections.synchronizedList(new ArrayList<>());

    @Before
    public void open() throws Exception {
        dir = Files.createTempDirectory("p45web").toFile();
        Log.logObserver = (d, level, tag, msg) -> lines.add(msg.trim());
    }

    @After
    public void close() {
        Log.logObserver = null;
        final File[] fs = dir.listFiles();
        if (fs != null)
            for (File f : fs)
                f.delete();
        dir.delete();
    }

    // the app's files dir, slow to answer once
    public static class slow_ctx extends test_review_log13.dirs_context {
        public final CountDownLatch asked = new CountDownLatch(1), go = new CountDownLatch(1);

        public slow_ctx() {
            super(null);
        }

        @Override
        public File getFilesDir() {
            asked.countDown();
            try {
                go.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            return files;
        }
    }

    public static class act extends MainActivity {
        public Context ctx;

        @Override
        public Context getApplicationContext() {
            return ctx;
        }
    }

    boolean traced(String what) {
        synchronized (lines) {
            for (String l : lines)
                if (l.contains(what))
                    return true;
        }
        return false;
    }

    @Test
    public void p4_5_a_disconnect_after_the_connect_tap_cancels_the_start() throws Exception {
        final slow_ctx ctx = new slow_ctx();
        ctx.files = dir;
        final HashMap<String, Object> saved = new HashMap<>();
        saved.put("bdaddr", "00:11:22:33:44:55");
        saved.put("secure", true);
        final test_review_log13.dirs_context plain = new test_review_log13.dirs_context(null);
        plain.files = dir;
        Util.save_connect_args(plain, saved);

        final act a = new act();
        a.ctx = ctx;
        a.connect_saved(); // the Connect tap
        assertTrue("premise: the connect thread is loading the saved settings", ctx.asked.await(5, TimeUnit.SECONDS));
        bluetooth_gnss_service.user_stop(); // the Disconnect tap (MainActivity.disconnect's first line)
        ctx.go.countDown();

        final long end = System.nanoTime() + 5_000_000_000L;
        while (System.nanoTime() < end && !traced("connect(): Disconnect came first") && !traced("connect(): args:"))
            Thread.sleep(10);
        final String all;
        synchronized (lines) {
            all = String.join("\n", lines);
        }
        assertTrue("premise: the connect thread reached Util.connect:\n" + all,
                traced("connect(): Disconnect came first") || traced("connect(): args:"));
        assertFalse("the start went on after the person's Disconnect:\n" + all, traced("connect(): args:"));
        assertTrue(traced("connect(): Disconnect came first - service not started"));
    }

    @Test
    public void p4_7_no_saved_receiver_is_not_a_failed_connect() throws Exception {
        final test_review_log13.dirs_context ctx = new test_review_log13.dirs_context(null);
        ctx.files = dir; // nothing saved: the app has never connected
        assertFalse("premise: no saved settings", new File(dir, Util.LAST_CONN_FILE_NAME).exists());
        final act a = new act();
        a.ctx = ctx;
        a.connect_saved();
        for (int i = 0; i < 300; i++) {
            boolean alive = false;
            for (Thread t : Thread.getAllStackTraces().keySet())
                alive |= "web_connect".equals(t.getName()) && t.isAlive();
            if (!alive)
                break;
            Thread.sleep(10);
        }
        final String all;
        synchronized (lines) {
            all = String.join("\n", lines);
        }
        assertFalse("a first Connect without a saved receiver is told as a failed connection:\n" + all,
                all.contains("connect failed: FileNotFoundException"));
    }
}
