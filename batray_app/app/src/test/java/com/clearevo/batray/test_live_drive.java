package com.clearevo.batray;

import static org.junit.Assume.assumeTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Not a test of its own: web/test/live_drive.mjs runs it. A simulated battery through the real loop and the real sender to
 *  the relay at BATRAY_LIVE_PORT, for a browser that opens the link. BATRAY_LIVE_DIR gets `link`, and `quiet` stops the BMS. */
public class test_live_drive {
    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void a_battery_shared_live() throws Exception {
        final Map<String, String> env = System.getenv();
        assumeTrue(env.containsKey("BATRAY_LIVE_PORT"));
        final File out = new File(env.get("BATRAY_LIVE_DIR"));
        final fake_bms b = new fake_bms(400);
        final link_logic.limits lim = new link_logic.limits();
        final bms_link l = new bms_link(0, 0, "DEMO battery", "AA:BB:CC:00:00:01", b, lim, () -> System.nanoTime() / 1_000_000, (x, r, t) -> {
        });
        bms_link.start(l);
        relay.test_host = "127.0.0.1";
        relay.test_port = Integer.parseInt(env.get("BATRAY_LIVE_PORT"));
        final relay.job j = relay.start(tmp.getRoot(), "DEMO bench", new relay.source() {
            @Override
            public List<relay_logic.pack> packs() {
                final bms_link.view v = l.shown.get();
                final List<relay_logic.pack> o = new ArrayList<>();
                o.add(new relay_logic.pack(l.id, l.slot, l.name, v.phase.equals("reading"), v.reading, v.info, v.settings, Math.max(0, v.reading_wall_ms), v.drops, v.fails));
                return o;
            }

            @Override
            public relay_logic.phone phone() {
                return test_rules.PH;
            }
        });
        for (int i = 0; i < 400 && !new File(out, "end").exists(); i++) {
            final org.json.JSONObject s = store.share(store.load(tmp.getRoot()));
            if (!s.optString("room").isEmpty())
                Files.write(new File(out, "link").toPath(), relay_logic.link(s.getString("room"), s.getString("key")).getBytes(StandardCharsets.UTF_8));
            b.soc = 55 + i % 10;
            b.mute = new File(out, "quiet").exists();
            Thread.sleep(200);
        }
        bms_link.stop(l);
        relay.stop(j);
        bms_link.await_end(l, 5000);
        relay.test_host = null;
    }
}
