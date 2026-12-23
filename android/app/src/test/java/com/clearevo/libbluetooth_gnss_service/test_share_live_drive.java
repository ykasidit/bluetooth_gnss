package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.clearevo.bluetooth_gnss.share_drive_hook;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.io.FileWriter;
import java.io.Writer;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The phone's half of the live share check (clearevo_online_tools test/browser/btgnss_live.mjs starts it): receiver
 * bytes through the real service, the Rust parser and view state, and the real share_sender to a relay on
 * SHARE_DRIVE_PORT of this machine, while SHARE_DRIVE_OUT gets, line by line, what MainActivity would post to the
 * phone's own screen and what Java would answer it. The script shows the phone's screen from that file, the viewer's
 * from the relay, and compares them. Skipped without the two variables. Real time, SHARE_DRIVE_SECS (default 40).
 */
public class test_share_live_drive extends test_review_final7_fable_drive {
    public static class svc_share extends svc_phone {
        @Override
        public Object getSystemService(String name) {
            try {
                return test_review_round1.alloc(android.location.LocationManager.class); // every call throws
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
    }

    @Override
    @Test
    public void final7_guard_one_drive_from_receiver_bytes_to_the_posted_view() {
        // the parent's own test: run there
    }

    volatile String step = "";

    /** Every 100 ms: the state for the phone's page when it moved, with Java's answers at that moment. */
    void record(svc_phone svc, File share_dir, Writer out) throws Exception {
        final JSONObject m = post(svc);
        if (m == null)
            return;
        final HashMap<String, Object> a = new HashMap<>();
        a.put("is_bt_connected", svc.is_bt_connected());
        a.put("is_conn_thread_alive", svc.is_trying_bt_connect());
        a.put("is_auto_reconnecting", svc.is_auto_reconnecting());
        a.put("demo_session", svc.demo_session());
        a.put("session_info", svc.session_info());
        a.put("alarm_status", alarm_shell.status(svc));
        a.put("view_track", new json_value.raw(NativeParser.view_rows(1, -1)));
        a.put("name", svc.get_connected_device_alias());
        final HashMap<String, Object> line = new HashMap<>();
        line.put("t", System.currentTimeMillis());
        line.put("step", step);
        line.put("msg", new json_value.raw(m.toString()));
        line.put("answers", a);
        line.put("share", new json_value.raw(share_drive_hook.status(share_dir)));
        out.write(json_value.write(line) + "\n");
        out.flush();
    }

    @Test
    public void a_drive_shared_live() throws Exception {
        final String port = System.getenv("SHARE_DRIVE_PORT"), path = System.getenv("SHARE_DRIVE_OUT"), host = System.getenv("SHARE_DRIVE_HOST");
        assumeTrue("started by btgnss_live.mjs", port != null && path != null);
        final int n = Integer.parseInt(System.getenv().getOrDefault("SHARE_DRIVE_SECS", "40"));
        final File share_dir = Files.createTempDirectory("share_drive").toFile();
        final svc_share svc = (svc_share) svc(svc_share.class, bluetooth_gnss_service.SOURCE_USB);
        test_review_ux3.set(svc, "m_gms_ok", true);
        svc.registered_test_providers.add("gps");
        bluetooth_gnss_service.g_mock_location_active = true;
        final bluetooth_gnss_service was = bluetooth_gnss_service.curInstance;
        bluetooth_gnss_service.curInstance = svc;
        final long t0 = System.currentTimeMillis() / 1000 * 1000;
        final HashMap<String, Object> args = new HashMap<>(test_review_r24b.args());
        final java.util.concurrent.atomic.AtomicReference<Throwable> thrown = new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.atomic.AtomicBoolean end = new java.util.concurrent.atomic.AtomicBoolean();
        try (Writer out = new FileWriter(path, java.nio.charset.StandardCharsets.UTF_8)) {
            share_drive_hook.start(share_dir, host == null ? "127.0.0.1" : host, Integer.parseInt(port), "Test drive",
                    Map.of("len_unit", "feet", "speed_unit", "auto", "country", "US", "coord_format", "dms", "app_theme", "navy"));
            h.start_pump();
            svc.start_watch();
            test_review_ux9.start(svc, args, 1);
            assertTrue("link up", test_review_ux9.wait_until(svc::is_bt_connected, 5000));
            final Thread rec = new Thread(() -> {
                try {
                    while (!end.get()) {
                        record(svc, share_dir, out);
                        Thread.sleep(100);
                    }
                } catch (Throwable e) {
                    thrown.set(e);
                }
            });
            rec.start();
            // fixes, a tunnel, an offset, a lost link and its return, sending off, then the receiver goes silent
            for (String s : List.of("fix", "tunnel", "offset", "lost", "back", "off", "silent")) {
                step = s;
                if (s.equals("offset") || s.equals("off")) {
                    final HashMap<String, Object> live = new HashMap<>(args);
                    live.put(mock_opts.ARG_SEND, !s.equals("off"));
                    live.put(bluetooth_gnss_service.BT_ARG_MOCK_LAT_OFFSET_METERS, "10.0");
                    svc.setLiveArgs(live);
                }
                if (s.equals("lost")) {
                    svc.receiver_on = false;
                    svc.links.get(svc.links.size() - 1).lost();
                }
                if (s.equals("back")) {
                    svc.receiver_on = true;
                    assertTrue("link back", test_review_ux9.wait_until(svc::is_bt_connected, 8000));
                }
                test_review_ux3.set(svc, "m_dev_name", "Garmin GLO 2"); // the harness's link is a TCP one: named by its address
                test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_USB);
                final int secs = s.equals("fix") ? n : 8;
                for (int i = 0; i < secs && thrown.get() == null; i++) {
                    final long t = System.currentTimeMillis();
                    if (s.equals("tunnel"))
                        rx(svc, tunnel(t));
                    else if (!s.equals("lost") && !s.equals("silent"))
                        rx(svc, fix(t, t0));
                    Thread.sleep(Math.max(1, t + 1000 - System.currentTimeMillis()));
                }
            }
            step = "stopped";
            assertTrue("the share ends", share_drive_hook.end());
            Thread.sleep(300);
            end.set(true);
            rec.join(3000);
            if (thrown.get() != null)
                throw new AssertionError("recording the phone's screen failed", thrown.get());
        } finally {
            end.set(true);
            share_drive_hook.end();
            bluetooth_gnss_service.curInstance = was;
            svc.stop_auto_reconnect_thread();
            svc.close();
            bluetooth_gnss_service.g_mock_location_active = false;
        }
    }
}
