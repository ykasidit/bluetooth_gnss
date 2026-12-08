package com.clearevo.libbluetooth_gnss_service;

import java.io.IOException;
import java.io.InputStream;

/**
 * HTTP/1.1 chunked transfer decoding (RFC 9112 7.1) in front of the caster's stream, as NTRIP 2.0
 * casters send it. A subclass only because InputStream is the API the reader thread takes.
 * read(buf) returns what one underlying read gives inside the current chunk: a chunk is never
 * held back until more arrives (the L16 lesson). Bounded: a size line of at most
 * SIZE_LINE_MAX bytes, a chunk of at most CHUNK_MAX bytes.
 */
public final class chunked_input extends InputStream {
    public static final int SIZE_LINE_MAX = 256;
    public static final int CHUNK_MAX = 16 * 1024 * 1024;

    final InputStream in;
    long left = 0; // bytes left in the current chunk
    boolean first = true;
    boolean done = false;

    public chunked_input(InputStream in) {
        this.in = in;
    }

    /** The next chunk's size from its size line ("1a3", "1a3;ext=1"); throws on anything else. */
    static long parse_size(String line) throws IOException {
        String s = line.trim();
        final int semi = s.indexOf(';');
        if (semi >= 0)
            s = s.substring(0, semi).trim();
        if (s.isEmpty() || s.length() > 8)
            throw new IOException("bad chunk size line");
        long n = 0;
        for (int i = 0; i < s.length(); i++) {
            final int d = Character.digit(s.charAt(i), 16);
            if (d < 0)
                throw new IOException("bad chunk size line");
            n = n * 16 + d;
        }
        if (n > CHUNK_MAX)
            throw new IOException("chunk larger than " + CHUNK_MAX + " bytes");
        return n;
    }

    String read_line() throws IOException {
        final StringBuilder b = new StringBuilder();
        while (true) {
            final int c = in.read();
            if (c < 0)
                throw new IOException("the caster's chunked stream ended inside a chunk header");
            if (c == '\n')
                return b.toString();
            if (b.length() >= SIZE_LINE_MAX)
                throw new IOException("bad chunk size line");
            if (c != '\r')
                b.append((char) c);
        }
    }

    // positions on the next chunk's data; false at the last chunk
    boolean next_chunk() throws IOException {
        if (!first) {
            // the CRLF that ends a chunk's data
            final String end = read_line();
            if (!end.isEmpty())
                throw new IOException("chunk data longer than its size");
        }
        first = false;
        while (true) {
            left = parse_size(read_line());
            if (left > 0)
                return true;
            // last chunk: trailer lines up to the blank one, then the end
            for (int i = 0; i < 100; i++) {
                if (read_line().isEmpty()) {
                    done = true;
                    return false;
                }
            }
            throw new IOException("chunked trailer too long");
        }
    }

    @Override
    public int read() throws IOException {
        final byte[] one = new byte[1];
        final int n = read(one, 0, 1);
        return n <= 0 ? -1 : one[0] & 0xff;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        if (len == 0)
            return 0;
        if (done)
            return -1;
        if (left == 0 && !next_chunk())
            return -1;
        final int n = in.read(b, off, (int) Math.min(len, left));
        if (n < 0)
            throw new IOException("the caster's chunked stream ended inside a chunk");
        left -= n;
        return n;
    }

    @Override
    public int available() throws IOException {
        return done ? 0 : (int) Math.min(left, in.available());
    }

    @Override
    public void close() throws IOException {
        in.close();
    }
}
