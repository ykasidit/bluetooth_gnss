package com.clearevo.bluetooth_gnss;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import com.clearevo.libbluetooth_gnss_service.Log;

import org.junit.After;
import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Review round 7 (Opus) of batray_merge phase 7, offline maps, at 0ef9ec3 (engine aa23467).
 *
 * R7-J1  (offline_map.fetch, R6S-2's `t = -1`) A try that wrote at least one byte more than the try before resets
 * the try count and skips the gap. A server (or a proxy, or a flaky link) that ends every answer after a few bytes
 * therefore gets a new request at once, again and again, until the whole range has come a few bytes at a time: one
 * request per byte for a server that cuts after one byte, with no gap between them and no cap on their number (a
 * tile range of 50 MB = 50 million requests). With 20 s stalls between the bytes (the read timeout), the same range
 * takes 20 s per byte: the download never ends in practice and shows no progress (reports come per range). The bar:
 * bounded, with the number stated; a retry after a failure keeps a gap.
 *
 * R7-J2  (offline_tiles.get, R6-J1's Log.repeat key "unreadable <id>") The count is never reset when the file goes
 * (offline_tiles.delete), and ids are reused (next_id = the highest id + 1): after the person deletes an unreadable
 * newest map, the next file that gets its id and is unreadable too writes no line of its own ("again (N times)" at
 * the 10th at best). Only a new receiver session (Log.repeat_clear) or 64 other keys bring it back.
 */
public class test_review_r7_offline {
    File dir;
    final List<String> lines = Collections.synchronizedList(new ArrayList<>());

    @After
    public void end() throws Exception {
        Log.logObserver = null;
        if (dir != null) {
            for (long id : offline_tiles.ids(dir))
                offline_tiles.delete(dir, id);
            final File[] f = dir.listFiles();
            if (f != null)
                for (File x : f)
                    x.delete();
            dir.delete();
        }
    }

    static final Pattern RANGE = Pattern.compile("(?i)range:\\s*bytes=(\\d+)-(\\d+)");

    /** A server that answers every range as asked (206, right Content-Range and length) but sends `per` bytes and
     *  closes. Counts the requests. */
    static ServerSocket cutting_server(long total, int per, AtomicInteger requests) throws Exception {
        final ServerSocket ss = new ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"));
        final Thread t = new Thread(() -> {
            while (!ss.isClosed()) {
                try (Socket s = ss.accept()) {
                    requests.incrementAndGet();
                    final InputStream in = s.getInputStream();
                    final ByteArrayOutputStream h = new ByteArrayOutputStream();
                    int c, n = 0;
                    while ((c = in.read()) >= 0) {
                        h.write(c);
                        n = c == '\n' || c == '\r' ? n + 1 : 0;
                        if (n == 4)
                            break;
                    }
                    final Matcher m = RANGE.matcher(h.toString("ISO-8859-1"));
                    if (!m.find())
                        continue;
                    final long a = Long.parseLong(m.group(1)), b = Long.parseLong(m.group(2));
                    final OutputStream o = s.getOutputStream();
                    o.write(("HTTP/1.1 206 Partial Content\r\nContent-Range: bytes " + a + "-" + b + "/" + total
                            + "\r\nContent-Length: " + (b - a + 1) + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.ISO_8859_1));
                    o.write(new byte[per]);
                    o.flush();
                } catch (Exception e) {
                    // the next connection
                }
            }
        }, "r7_cutting_server");
        t.setDaemon(true);
        t.start();
        return ss;
    }

    // ---- R7-J1 ----

    @Test
    public void r7_j1_a_server_that_cuts_every_answer_gets_bounded_requests_with_a_gap() throws Exception {
        final AtomicInteger requests = new AtomicInteger(0);
        final long len = 1_000_000;
        try (ServerSocket ss = cutting_server(len, 1, requests)) {
            final String url = "http://127.0.0.1:" + ss.getLocalPort() + "/map.pmtiles";
            final offline_map.job j = new offline_map.job((o) -> {
            });
            final Throwable[] out = {null};
            final Thread f = new Thread(() -> {
                try {
                    offline_map.fetch(j, url, 0, len, new ByteArrayOutputStream());
                } catch (Throwable e) {
                    out[0] = e;
                }
            }, "r7_fetch");
            f.start();
            Thread.sleep(3000); // TRIES 3 with a TRY_GAP_MS 2 s gap: at most 2 requests in 3 s before R6S-2
            final int n = requests.get();
            j.stop.countDown();
            f.join(30000);
            assertTrue("premise: the fetch ends at Cancel", !f.isAlive());
            assertTrue("one range from a server that cuts every answer after 1 byte: " + n
                    + " requests in 3 s, back to back with no gap, and on until all " + len + " bytes came one at a time", n <= 10);
        }
    }

    // ---- R7-J2 ----

    @Test
    public void r7_j2_a_new_unreadable_file_with_a_deleted_one_s_id_gets_its_own_line() throws Exception {
        assumeTrue("cargo build --release in rust/ first", test_offline_map.native_loaded());
        dir = Files.createTempDirectory("r7_offline").toFile();
        final long id = 7777;
        Log.repeat_reset("unreadable " + id);
        Log.logObserver = (d, level, tag, msg) -> lines.add(msg);
        final File f = new File(dir, offline_map_logic.file_name(id));
        Files.write(f.toPath(), new byte[4096]); // a header the reader refuses
        offline_tiles.unreadable(dir);
        assertEquals("premise: the first unreadable file is written once", 1, count(id));
        assertTrue("premise: the person deletes it", offline_tiles.delete(dir, id));
        final byte[] other = new byte[8192];
        java.util.Arrays.fill(other, (byte) 0x5a);
        Files.write(f.toPath(), other); // another file, given the same id (next_id = the highest + 1)
        assertEquals("premise: the new file is listed apart as damaged", 1, offline_tiles.unreadable(dir).length());
        assertEquals("a new unreadable file wrote no line of its own: it took the deleted file's count", 2, count(id));
    }

    int count(long id) {
        int n = 0;
        synchronized (lines) {
            for (String l : lines)
                if (l.contains("offline map " + id + ": not readable"))
                    n++;
        }
        return n;
    }
}
