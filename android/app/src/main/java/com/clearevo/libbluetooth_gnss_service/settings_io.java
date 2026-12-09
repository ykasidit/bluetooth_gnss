package com.clearevo.libbluetooth_gnss_service;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

// Settings file and managed configuration (WP19), the Java half: read a picked file with a cap,
// and hand a device manager's values to Dart, which checks them (lib/settings_file.dart). Pure but
// for the Bundle adapter; no logging of values (they can hold a caster's login).
public final class settings_io {
    private settings_io() {
    }

    /** The whole stream, or null when it is longer than max bytes (read stops at max + 1). */
    public static byte[] read_capped(InputStream in, int max) throws IOException {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) >= 0) {
            out.write(buf, 0, n);
            if (out.size() > max)
                return null;
        }
        return out.toByteArray();
    }

    /**
     * Values as Dart may take them: Boolean, Integer and String pass; any other type becomes a
     * one-element list naming its class, which every setting refuses, so the whole configuration
     * is refused and nothing is half applied.
     */
    public static HashMap<String, Object> plain(Map<String, Object> m) {
        final HashMap<String, Object> out = new HashMap<>();
        if (m == null)
            return out;
        for (Map.Entry<String, Object> e : new TreeMap<>(m).entrySet()) {
            final Object v = e.getValue();
            if (v instanceof Boolean || v instanceof Integer || v instanceof String)
                out.put(e.getKey(), v);
            else
                out.put(e.getKey(), Collections.singletonList(v == null ? "null" : v.getClass().getSimpleName()));
        }
        return out;
    }

    /** RestrictionsManager's Bundle as plain values (empty when no device manager set any). */
    // Bundle.get is deprecated for typed getters, but a typed getter would hide a value of a type
    // we do not expect; it must reach plain() so the whole configuration is refused.
    @SuppressWarnings("deprecation")
    public static HashMap<String, Object> bundle_values(android.os.Bundle b) {
        final HashMap<String, Object> m = new HashMap<>();
        if (b == null)
            return m;
        for (String k : b.keySet())
            m.put(k, b.get(k));
        return plain(m);
    }
}
