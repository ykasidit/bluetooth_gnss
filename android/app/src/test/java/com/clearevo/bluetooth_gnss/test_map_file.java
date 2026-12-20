package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.jspecify.annotations.Nullable;
import org.junit.After;
import org.junit.Test;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * batray_merge phase 4/8: map_file_open / close_map_file, the picked MBTiles or PMTiles raster file served to the
 * web screen at /mapfile/<gen>/<z>/<x>/<y>. PMTiles through the engine reader over JNI (needs `cargo build
 * --release` in rust/), MBTiles through a fake of Android's SQLite.
 */
public class test_map_file {
    @After
    public void close() {
        map_file.close();
    }

    static JSONObject j(Object... kv) throws Exception {
        final JSONObject o = new JSONObject();
        for (int i = 0; i < kv.length; i += 2)
            o.put((String) kv[i], kv[i + 1]);
        return o;
    }

    static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0};
    static final byte[] JPG = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 0};
    static final byte[] MVT = {0x1a, 0x05, 'w', 'a', 't', 'e', 'r'};

    @Test
    public void the_rules() throws Exception {
        assertEquals("mbtiles", map_file_logic.kind_of("SQLite format 3\u0000xx".getBytes(StandardCharsets.ISO_8859_1)));
        assertEquals("pmtiles", map_file_logic.kind_of("PMTiles\u0003".getBytes(StandardCharsets.ISO_8859_1)));
        assertNull(map_file_logic.kind_of("PMTiles".getBytes(StandardCharsets.ISO_8859_1)));
        assertNull(map_file_logic.kind_of(new byte[0]));
        assertNull(map_file_logic.kind_of("SQLite format 2\u0000".getBytes(StandardCharsets.ISO_8859_1)));
        assertNull(map_file_logic.kind_of(PNG));
        assertEquals("png", map_file_logic.mb_format("PNG "));
        assertEquals("jpg", map_file_logic.mb_format("jpeg"));
        assertEquals("webp", map_file_logic.mb_format("webp"));
        assertEquals("", map_file_logic.mb_format(null));
        assertEquals("vector", map_file_logic.mb_format("pbf"));
        assertEquals("vector", map_file_logic.mb_format("mvt"));
        assertEquals("unsupported", map_file_logic.mb_format("tiff"));
        assertEquals("png", map_file_logic.image_format(PNG));
        assertEquals("jpg", map_file_logic.image_format(JPG));
        assertEquals("webp", map_file_logic.image_format("RIFF\u0000\u0000\u0000\u0000WEBPVP8 ".getBytes(StandardCharsets.ISO_8859_1)));
        assertNull(map_file_logic.image_format(MVT));
        assertNull(map_file_logic.image_format(null));
        assertNull(map_file_logic.plan_refusal(Arrays.asList("SEARCH tiles USING INDEX tile_index (zoom_level=? AND tile_column=? AND tile_row=?)")));
        assertNull("a view over map and images", map_file_logic.plan_refusal(Arrays.asList("SEARCH map USING INDEX map_index (zoom_level=? AND tile_column=? AND tile_row=?)",
                "SEARCH images USING INDEX images_id (tile_id=?)")));
        assertEquals("noIndex", map_file_logic.plan_refusal(Arrays.asList("SCAN tiles")));
        assertEquals("noIndex", map_file_logic.plan_refusal(Arrays.asList("SEARCH map USING INDEX m (zoom_level=?)", "SCAN images")));
        assertNull(map_file_logic.plan_refusal(Arrays.asList("SCAN CONSTANT ROW", "SEARCH tiles USING PRIMARY KEY (zoom_level=?)")));
        assertEquals("unsupported", map_file_logic.plan_refusal(new ArrayList<>()));
        assertEquals(5, map_file_logic.zoom_of(" 5 "));
        assertEquals(-1, map_file_logic.zoom_of("31"));
        assertEquals(-1, map_file_logic.zoom_of("x"));
        assertEquals(-1, map_file_logic.zoom_of(null));
        assertEquals(0, map_file_logic.tms_row(0, 0));
        assertEquals(3, map_file_logic.tms_row(2, 0));
        assertEquals(0, map_file_logic.tms_row(2, 3));
        assertEquals("png", map_file_logic.pm_format(j("tile_type", 2, "tile_compression", 1)));
        assertEquals("!vector", map_file_logic.pm_format(j("tile_type", 1, "tile_compression", 2)));
        assertEquals("!unsupported", map_file_logic.pm_format(j("tile_type", 9, "tile_compression", 1)));
        assertEquals("!unsupported", map_file_logic.pm_format(j("tile_type", 2, "tile_compression", 3)));
        assertEquals("!unsupported", map_file_logic.pm_format(j("error", "PMTiles version 2 (only 3 is read)")));
        assertEquals("!corrupt", map_file_logic.pm_format(j("error", "the root directory is not within the first read")));
        assertEquals("https://appassets.androidplatform.net/mapfile/7/{z}/{x}/{y}", map_file_logic.url(7));
    }

    /** An MBTiles file as SQLite would answer: metadata, the lookup's plan, tiles by (z, x, tms row). */
    static final class fake_db implements map_file.db {
        final HashMap<String, String> meta = new HashMap<>();
        List<String> plan = Arrays.asList("SEARCH tiles USING INDEX tile_index (zoom_level=? AND tile_column=? AND tile_row=?)");
        boolean no_table = false;
        final HashMap<String, byte[]> tiles = new HashMap<>();
        boolean closed = false;

        @Override
        public @Nullable String meta(String name) {
            return meta.get(name);
        }

        @Override
        public List<String> plan() {
            if (no_table)
                throw new IllegalStateException("no such table: tiles");
            return plan;
        }

        @Override
        public byte @Nullable [] tile(int z, long x, long row) {
            if (closed)
                throw new IllegalStateException("closed");
            return tiles.get(z + "/" + x + "/" + row);
        }

        @Override
        public byte @Nullable [] any_tile() {
            return tiles.isEmpty() ? null : tiles.values().iterator().next();
        }

        @Override
        public int @Nullable [] zooms() {
            return new int[] {3, 9};
        }

        @Override
        public void close() {
            closed = true;
        }
    }

    static File mbtiles_file() throws Exception {
        final File f = File.createTempFile("mapfile_m", ".mbtiles");
        Files.write(f.toPath(), "SQLite format 3\u0000................".getBytes(StandardCharsets.ISO_8859_1));
        return f;
    }

    static Map<?, ?> open(test_shell_calls.fake_host h, String uri) throws Exception {
        final HashMap<String, Object> a = new HashMap<>();
        a.put("uri", uri);
        final test_shell_calls.answer r = test_shell_calls.call(h, "map_file_open", a);
        assertNull(r.code);
        return (Map<?, ?>) r.value;
    }

    static long gen_of(Map<?, ?> m) {
        final String u = (String) m.get("url");
        return Long.parseLong(u.substring(map_file_logic.URL_BASE.length(), u.indexOf("/{z}")));
    }

    @Test
    public void an_mbtiles_file_is_served_by_its_tms_rows() throws Exception {
        final test_shell_calls.fake_host h = new test_shell_calls.fake_host();
        final File f = mbtiles_file();
        final fake_db d = new fake_db();
        d.meta.put("format", "jpg");
        d.meta.put("minzoom", "2");
        d.meta.put("maxzoom", "14");
        d.meta.put("attribution", "<a href=\"x\">Survey</a> 2026");
        d.tiles.put("2/1/3", JPG); // z 2, x 1, y 0 counted from the top
        h.map_files.put("content://m", f);
        h.dbs.put(f.getPath(), d);
        final Map<?, ?> m = open(h, "content://m");
        assertEquals("mbtiles", m.get("kind"));
        assertEquals("jpg", m.get("format"));
        assertEquals(2, m.get("min_zoom"));
        assertEquals(14, m.get("max_zoom"));
        assertEquals("Survey 2026", m.get("attribution"));
        final long g = gen_of(m);
        assertArrayEquals(JPG, map_file.tile(g + "/2/1/0"));
        assertEquals("image/jpeg", map_file.mime());
        assertEquals("a tile the file lacks: 204", 0, map_file.tile(g + "/2/0/0").length);
        assertNull("another file's tiles: 404", map_file.tile((g - 1) + "/2/1/0"));
        assertNull(map_file.tile(g + "/2/9/0"));
        assertNull(map_file.tile("x"));
        test_shell_calls.call(h, "close_map_file", null);
        assertTrue(d.closed);
        assertNull("closed: nothing served", map_file.tile(g + "/2/1/0"));
    }

    @Test
    public void mbtiles_refusals() throws Exception {
        final String[][] cases = {{"pbf", "vector"}, {"tiff", "unsupported"}};
        for (String[] c : cases) {
            final test_shell_calls.fake_host h = new test_shell_calls.fake_host();
            final File f = mbtiles_file();
            final fake_db d = new fake_db();
            d.meta.put("format", c[0]);
            h.map_files.put("u", f);
            h.dbs.put(f.getPath(), d);
            assertEquals(c[0], c[1], open(h, "u").get("refused"));
            assertTrue("closed on a refusal", d.closed);
        }
        test_shell_calls.fake_host h = new test_shell_calls.fake_host();
        File f = mbtiles_file();
        fake_db d = new fake_db();
        d.plan = Arrays.asList("SCAN tiles");
        h.map_files.put("u", f);
        h.dbs.put(f.getPath(), d);
        assertEquals("noIndex", open(h, "u").get("refused"));
        d = new fake_db();
        d.no_table = true;
        h.dbs.put(f.getPath(), d);
        assertEquals("unsupported", open(h, "u").get("refused"));
        d = new fake_db();
        d.tiles.put("0/0/0", MVT); // no format in the metadata: a vector tile tells
        h.dbs.put(f.getPath(), d);
        assertEquals("vector", open(h, "u").get("refused"));
        d = new fake_db();
        d.tiles.put("0/0/0", PNG); // no format, no zooms in the metadata: the tiles tell
        h.dbs.put(f.getPath(), d);
        final Map<?, ?> ok = open(h, "u");
        assertEquals("png", ok.get("format"));
        assertEquals(3, ok.get("min_zoom"));
        assertEquals(9, ok.get("max_zoom"));
        h.dbs.clear();
        assertEquals("SQLite refuses the file", "corrupt", open(h, "u").get("refused"));
        final File junk = File.createTempFile("mapfile_j", ".bin");
        Files.write(junk.toPath(), PNG);
        h.map_files.put("j", junk);
        assertEquals("notMapFile", open(h, "j").get("refused"));
        final File empty = File.createTempFile("mapfile_e", ".bin");
        h.map_files.put("e", empty);
        assertEquals("notMapFile", open(h, "e").get("refused"));
        assertEquals("notOpened", open(h, "gone").get("refused"));
        assertEquals("bad_args", test_shell_calls.call(h, "map_file_open", new HashMap<String, Object>()).code);
    }

    @Test
    public void a_newer_open_wins() throws Exception {
        final File f = mbtiles_file();
        final fake_db a = new fake_db(), b = new fake_db();
        a.meta.put("format", "png");
        b.meta.put("format", "png");
        // an open that finishes after a newer one started is closed and shows nothing
        final long old_gen = map_file.next_gen();
        final long new_gen = map_file.next_gen();
        final test_shell_calls.fake_host h = new test_shell_calls.fake_host();
        h.map_files.put("u", f);
        h.dbs.put(f.getPath(), b);
        assertNotNull(map_file.open(h, new_gen, "u").get("url"));
        h.dbs.put(f.getPath(), a);
        assertEquals("closed", map_file.open(h, old_gen, "u").get("refused"));
        assertTrue(a.closed);
        assertTrue("the newer file stays", !b.closed && map_file.current.get() != null && map_file.current.get().gen == new_gen);
    }

    @Test
    public void a_pmtiles_file_through_the_engine_reader() throws Exception {
        final File f = File.createTempFile("mapfile_r", ".pmtiles");
        try (InputStream in = test_map_file.class.getResourceAsStream("/offline_region.pmtiles")) {
            Files.write(f.toPath(), in.readAllBytes());
        }
        final test_shell_calls.fake_host h = new test_shell_calls.fake_host();
        h.map_files.put("content://p", f);
        final Map<?, ?> m = open(h, "content://p");
        assertEquals(m.toString(), "pmtiles", m.get("kind"));
        assertEquals("png", m.get("format"));
        final int lo = (Integer) m.get("min_zoom");
        final long g = gen_of(m);
        final byte[] t = map_file.tile(g + "/" + lo + "/0/0");
        assertNotNull(t);
        int served = 0;
        final int n = 1 << lo;
        for (int x = 0; x < n; x++)
            for (int y = 0; y < n; y++) {
                final byte[] b = map_file.tile(g + "/" + lo + "/" + x + "/" + y);
                assertNotNull(b);
                if (b.length > 0)
                    served++; // the fixture's tiles are the reference writer's stand-in bytes, not real images
            }
        assertTrue("the region's tiles are served", served > 0);
        assertEquals("image/png", map_file.mime());
        map_file.close();
        assertNull(map_file.tile(g + "/" + lo + "/0/0"));
        // a damaged PMTiles: refused, nothing left open
        final File bad = File.createTempFile("mapfile_b", ".pmtiles");
        Files.write(bad.toPath(), Arrays.copyOf(Files.readAllBytes(f.toPath()), 40));
        h.map_files.put("b", bad);
        assertEquals("corrupt", open(h, "b").get("refused"));
    }

    @Test
    public void the_web_screen_serves_and_closes_it() throws Exception {
        File s = new File("src/main/java/com/clearevo/bluetooth_gnss/MainActivity.java");
        if (!s.isFile())
            s = new File("app/src/main/java/com/clearevo/bluetooth_gnss/MainActivity.java");
        final String w = new String(Files.readAllBytes(s.toPath()), StandardCharsets.UTF_8);
        assertTrue(w.contains(".addPathHandler(\"/mapfile/\", MainActivity::map_tile)"));
        assertTrue(w.contains("map_file.close_owned(app.m_shell); // the file this screen showed")); // only its own (final 3)
        assertTrue("never the network for a missing tile", w.contains("return offline_tiles.not_found();"));
    }
}
