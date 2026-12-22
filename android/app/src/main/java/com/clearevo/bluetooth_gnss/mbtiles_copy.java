package com.clearevo.bluetooth_gnss;

import com.clearevo.libbluetooth_gnss_service.track_import;

import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.function.BooleanSupplier;

/**
 * A picked MBTiles file as this app's own file. Android's SQLite opens a database by its real path only (it resolves
 * a /proc/self/fd link first), and from Android 10 another app's or a provider's file cannot be opened by path. So
 * the file is copied once and the copy is used again while the picked file is the same: one copy is kept, the last.
 */
final class mbtiles_copy {
    static final String SUFFIX = ".mbtiles", PART = ".part";
    static final String RUN = "copy" + System.nanoTime() + "_"; // this process's cut copies clean up after themselves
    static final int HEADER = 100; // SQLite's header: its change counter moves with every write to the file

    private mbtiles_copy() {
    }

    /** The copy's name: the address, the size and the database header, so a changed file is copied again. */
    static String name_of(String uri, long size, byte[] header) {
        try {
            final MessageDigest d = MessageDigest.getInstance("SHA-256");
            d.update(uri.getBytes(StandardCharsets.UTF_8));
            d.update(ByteBuffer.allocate(8).putLong(size).array());
            d.update(header);
            final StringBuilder b = new StringBuilder();
            for (byte x : d.digest())
                b.append(Character.forDigit((x >> 4) & 15, 16)).append(Character.forDigit(x & 15, 16));
            return b.append(SUFFIX).toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e); // every Android has SHA-256
        }
    }

    /** The channel from its start as a stream that ends with an exception once `wanted` is false. */
    static InputStream stream(FileChannel ch, BooleanSupplier wanted) {
        return new InputStream() {
            long at = 0;

            @Override
            public int read() throws IOException {
                final byte[] one = new byte[1];
                return read(one, 0, 1) < 1 ? -1 : one[0] & 0xff;
            }

            @Override
            public int read(byte[] b, int off, int len) throws IOException {
                if (!wanted.getAsBoolean())
                    throw new IOException("closed");
                final int n = ch.read(ByteBuffer.wrap(b, off, len), at);
                if (n > 0)
                    at += n;
                return n;
            }
        };
    }

    /** Everything in dir but `keep` goes (an open copy stays readable until it is closed). */
    static void prune(File dir, @Nullable String keep) {
        final File[] fs = dir.listFiles();
        if (fs == null)
            return;
        for (File f : fs)
            if (!f.getName().equals(keep) && !f.getName().startsWith(RUN) && !f.delete())
                f.deleteOnExit();
    }

    /**
     * The copy of the picked file, made now or earlier. It leaves free_min bytes free (no_space_exception); an open
     * that is no longer wanted ends the copy with an IOException. A cut copy is never taken for a whole one.
     */
    static File file(File dir, String uri, FileChannel ch, long free_min, BooleanSupplier wanted) throws IOException {
        if (!wanted.getAsBoolean())
            throw new IOException("closed");
        final long size = ch.size();
        final String name = name_of(uri, size, offline_tiles.read(ch, 0, (int) Math.min(size, HEADER)));
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory())
            throw new IOException("no folder");
        final File dst = new File(dir, name);
        prune(dir, name); // first: the last map's room is this one's
        if (dst.isFile() && dst.length() == size)
            return dst;
        final File part = File.createTempFile(RUN, PART, dir);
        try {
            if (!track_import.copy_bounded(stream(ch, wanted), part, size, dir, free_min) || part.length() != size)
                throw new IOException("changed while it was read");
            Files.move(part.toPath(), dst.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            if (part.exists() && !part.delete())
                part.deleteOnExit();
        }
        return dst;
    }
}
