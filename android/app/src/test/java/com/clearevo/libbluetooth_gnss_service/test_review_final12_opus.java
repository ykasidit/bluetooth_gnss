package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Final review round 12 (Opus).
 *
 * F1 / F2: Android's InetAddress.getLoopbackAddress() is not the JVM's. libcore (ojluni InetAddress.java: "Always
 * returns IPv6 loopback address in Android", Inet6AddressImpl.loopbackAddresses() = {::1, 127.0.0.1}; read in the
 * android-8.0.0_r1, android-14.0.0_r1 and main sources) answers ::1, and a socket bound to ::1 takes no connection to
 * 127.0.0.1. The JVM answers 127.0.0.1, so every output test passes here. This machine has no IPv6, so the refused
 * connection itself cannot be shown: the test reads what the compiled server asks the platform for.
 *
 * F3: the Flutter builds' map cached its tiles in <cache>/fm_cache (flutter_map 8.2 built-in cache, up to 1 GB).
 */
public class test_review_final12_opus {
    static File repo() {
        File d = new File("").getAbsoluteFile();
        while (d != null && !new File(d, "panels/index.html").isFile())
            d = d.getParentFile();
        assertTrue("premise: the repo is found", d != null);
        return d;
    }

    // the constant pool names every method a class calls
    static String class_text(Class<?> c) throws Exception {
        try (InputStream in = c.getResourceAsStream(c.getSimpleName() + ".class")) {
            return new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
        }
    }

    static String read(File f) throws Exception {
        return new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void f1_the_nmea_server_listens_where_the_screen_sends_the_apps() throws Exception {
        assertTrue("premise: the screen names 127.0.0.1", read(new File(repo(), "panels/pages/outputs.js"))
                .contains("Apps on this phone connect to localhost (127.0.0.1) at the port below."));
        final String s = class_text(nmea_out.class);
        assertTrue("premise: the class that binds the server socket", s.contains("java/net/ServerSocket"));
        assertFalse("the NMEA TCP server binds InetAddress.getLoopbackAddress(), which is ::1 on Android: an app that connects"
                + " to 127.0.0.1, as the screen says, is refused while Output status says Listening", s.contains("getLoopbackAddress"));
    }

    @Test
    public void f2_the_local_caster_listens_on_the_ipv4_loopback() throws Exception {
        final String s = class_text(ntrip_server.class);
        assertTrue("premise: the class that binds the server socket", s.contains("java/net/ServerSocket"));
        assertFalse("the local caster binds InetAddress.getLoopbackAddress(), which is ::1 on Android: a rover app on this phone"
                + " set to 127.0.0.1 is refused while Output status says Listening", s.contains("getLoopbackAddress"));
    }

    @Test
    public void f3_the_flutter_maps_tile_cache_is_removed_after_the_update() throws Exception {
        final StringBuilder src = new StringBuilder();
        for (String d : new String[]{"android/app/src/main/java", "panels"}) {
            final List<Path> l;
            try (Stream<Path> w = Files.walk(new File(repo(), d).toPath())) {
                l = w.filter((p) -> p.toString().matches(".*\\.(java|js)") && !p.toString().matches(".*/(node_modules|vendor|test)/.*"))
                        .collect(Collectors.toList());
            }
            assertTrue("premise: sources found in " + d, l.size() > 20);
            for (Path p : l)
                src.append(read(p.toFile()));
        }
        assertTrue("nothing in the app removes <cache>/fm_cache: after an update from a Flutter build up to 1 GB of map tiles"
                + " (where the person has been) that no screen can use stays on the phone", src.indexOf("fm_cache") >= 0);
    }
}
