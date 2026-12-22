package com.clearevo.libbluetooth_gnss_service;

import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;

/**
 * A track file from another app (WP12: opened with this app, shared to it, or picked for the
 * map): copied into the app's cache so Dart can read it, bounded in size and in count. Pure apart
 * from the copy itself; names and paths are never logged.
 */
public final class track_import {
    private track_import() {
    }

    /** Largest file copied: about 2 million track points of GPX. */
    public static final long MAX_BYTES = 200L * 1024 * 1024;
    /** Copies kept in the cache folder (the map holds at most 10 layers). */
    public static final int KEEP = 10;
    public static final String DIR = "track_layers";

    public static final int NAME_CHARS_MAX = 100;
    // a file name is at most 255 bytes on Android's file systems and dest() puts up to 19 before it:
    // 100 characters of Japanese are 300
    public static final int NAME_BYTES_MAX = 180;
    static final int EXT_CHARS_MAX = 9; // ".geojson" and the like: kept when the name is cut

    static int utf8_len(String s) {
        return s.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
    }

    /**
     * A file name safe in our folder: the last path part, no control characters, at most
     * NAME_CHARS_MAX characters and NAME_BYTES_MAX bytes of UTF-8; a name cut keeps its
     * extension (it tells the format). "" stays "".
     */
    public static String safe_name(String n) {
        if (n == null)
            return "";
        String s = n;
        final int slash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        if (slash >= 0)
            s = s.substring(slash + 1);
        final int dot = s.lastIndexOf('.');
        String ext = dot > 0 && s.length() - dot <= EXT_CHARS_MAX ? clean(s.substring(dot), EXT_CHARS_MAX) : "";
        if (utf8_len(ext) > 2 * EXT_CHARS_MAX)
            ext = "";
        final String stem = ext.isEmpty() ? s : s.substring(0, dot);
        final StringBuilder b = new StringBuilder(clean(stem, NAME_CHARS_MAX - ext.length()));
        if (b.length() > 0 && Character.isHighSurrogate(b.charAt(b.length() - 1)))
            b.setLength(b.length() - 1); // half of a pair left by the character cut
        while (b.length() > 0 && utf8_len(b.toString()) + utf8_len(ext) > NAME_BYTES_MAX)
            b.setLength(b.length() - (b.length() > 1 && Character.isLowSurrogate(b.charAt(b.length() - 1)) ? 2 : 1));
        final String r = b.append(ext).toString();
        return r.equals(".") || r.equals("..") ? "_" : r;
    }

    static String clean(String s, int max) {
        final StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length() && b.length() < max; i++) {
            final char c = s.charAt(i);
            b.append(c < 0x20 || c == 0x7f || c == ':' || c == '*' || c == '?' || c == '"' || c == '<' || c == '>' || c == '|' ? '_' : c);
        }
        return b.toString();
    }

    /** The copy would leave too little room on the disk. */
    public static final class no_space_exception extends IOException {
        no_space_exception() {
            super("no_space");
        }
    }

    /** copy_bounded without a floor for the free space. */
    static boolean copy_bounded(InputStream in, File dst, long max) throws IOException {
        return copy_bounded(in, dst, max, new File(dst.getAbsolutePath()).getParentFile(), 0);
    }

    static final long SPACE_CHECK_BYTES = 4 * 1024 * 1024; // the free space is asked each so many bytes

    static long room_on(@Nullable File disk, long free_min) {
        return disk == null ? Long.MAX_VALUE / 2 : disk.getUsableSpace() - free_min;
    }

    /**
     * Copies [in] to [dst]; false (and [dst] removed) when it is larger than [max] bytes. It leaves [free_min] bytes
     * free on [disk] (the folder of dst), else no_space_exception and [dst] removed.
     */
    public static boolean copy_bounded(InputStream in, File dst, long max, @Nullable File disk, long free_min) throws IOException {
        long n = 0;
        boolean ok = false;
        try (OutputStream out = new FileOutputStream(dst)) {
            final byte[] buf = new byte[64 * 1024];
            long room = room_on(disk, free_min), asked = 0;
            int r;
            while ((r = in.read(buf)) > 0) {
                n += r;
                if (n > max)
                    return false;
                if (n - asked >= SPACE_CHECK_BYTES) { // others write too
                    out.flush();
                    room = Math.min(room, room_on(disk, free_min) + n - r);
                    asked = n;
                }
                if (n > room)
                    throw new no_space_exception();
                out.write(buf, 0, r);
            }
            ok = true;
            return true;
        } finally {
            if (!ok && !dst.delete() && dst.exists())
                dst.deleteOnExit();
        }
    }

    /** Removes the oldest copies so that at most [keep] stay. */
    public static void prune(File dir, int keep) {
        final File[] fs = dir.listFiles();
        if (fs == null || fs.length <= keep)
            return;
        Arrays.sort(fs, (a, b) -> Long.compare(a.lastModified(), b.lastModified()) != 0 ? Long.compare(a.lastModified(), b.lastModified()) : a.getName().compareTo(b.getName()));
        for (int i = 0; i < fs.length - keep; i++)
            if (!fs[i].delete())
                fs[i].deleteOnExit();
    }

    /** The copy's file: a fresh name in [dir] that ends with the original name (its extension tells the format). */
    public static File dest(File dir, String name, long now_ms) {
        final String n = safe_name(name);
        File f = new File(dir, now_ms + "_" + (n.isEmpty() ? "track" : n));
        for (int i = 1; f.exists() && i < 1000; i++)
            f = new File(dir, now_ms + "_" + i + "_" + (n.isEmpty() ? "track" : n));
        return f;
    }
}
