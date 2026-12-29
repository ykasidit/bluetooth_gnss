package com.clearevo.batray;

import java.io.IOException;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** A JK BMS in the room: answers 0x97 with its device info and streams cell frames after 0x96, in 20-byte pieces. */
final class fake_bms implements ble_port {
    volatile int refuse = 0, soc = 55;      // refuse = how many opens fail
    volatile int ignore_asks = 0;           // how many 0x96 it does not serve
    volatile boolean mute, half, dead;      // mute: streams nothing; half: every frame is cut; dead: no byte ever
    final long period_ms;
    final List<Integer> commands = new CopyOnWriteArrayList<>();
    final AtomicInteger opens = new AtomicInteger(), closes = new AtomicInteger(), open_now = new AtomicInteger(), most_open = new AtomicInteger();
    private volatile AtomicBoolean link = new AtomicBoolean();
    private volatile long gen;
    private volatile BlockingQueue<ev> out;

    fake_bms(long period_ms) {
        this.period_ms = period_ms;
    }

    static byte[] frame(int type) {
        final byte[] f = new byte[300];
        f[0] = 0x55;
        f[1] = (byte) 0xaa;
        f[2] = (byte) 0xeb;
        f[3] = (byte) 0x90;
        f[4] = (byte) type;
        return f;
    }

    static byte[] sum(byte[] f) {
        int s = 0;
        for (int i = 0; i < 299; i++)
            s += f[i] & 0xff;
        f[299] = (byte) s;
        return f;
    }

    static void put(byte[] f, int o, long v, int n) {
        for (int i = 0; i < n; i++)
            f[o + i] = (byte) (v >> (8 * i));
    }

    static byte[] info() {
        final byte[] f = frame(3);
        final byte[] m = "JK_B1A24S15P".getBytes(java.nio.charset.StandardCharsets.US_ASCII), sw = "11.38".getBytes(java.nio.charset.StandardCharsets.US_ASCII);
        System.arraycopy(m, 0, f, 6, m.length);
        System.arraycopy(sw, 0, f, 30, sw.length);
        return sum(f);
    }

    static byte[] cells(int soc) {
        final byte[] f = frame(2);
        for (int i = 0; i < 14; i++)
            put(f, 6 + 2 * i, 3700, 2);
        put(f, 70, 0x3fff, 4);
        put(f, 150, 51_800, 4);
        put(f, 158, -10_000, 4);
        f[173] = (byte) soc;
        return sum(f);
    }

    void send(byte[] b, long g, BlockingQueue<ev> q) {
        for (int i = 0; i < b.length; i += 20)
            q.offer(new ev(g, ev.DATA, 0, java.util.Arrays.copyOfRange(b, i, Math.min(b.length, i + 20))));
    }

    @SuppressWarnings("NonAtomicVolatileUpdate") // counted down by the link's one thread
    @Override
    public void open(String addr, long g, BlockingQueue<ev> q) throws IOException, InterruptedException {
        opens.incrementAndGet();
        most_open.accumulateAndGet(open_now.incrementAndGet(), Math::max);
        try {
            Thread.sleep(2);
            if (refuse > 0) {
                refuse--;
                throw new IOException("connect: refused by Android");
            }
            gen = g;
            out = q;
            link = new AtomicBoolean(true);
            commands.add(link_logic.CMD_DEVICE_INFO);
            if (!dead)
                send(info(), g, q);
        } finally {
            open_now.decrementAndGet();
        }
    }

    @SuppressWarnings("NonAtomicVolatileUpdate") // counted down by the link's one thread
    @Override
    public void write(byte[] b) {
        commands.add(b[4] & 0xff);
        if (dead)
            return;
        if (ignore_asks > 0) {
            ignore_asks--;
            return;
        }
        final AtomicBoolean mine = link;
        final long g = gen;
        final BlockingQueue<ev> q = out;
        if (!streaming.compareAndSet(false, true))
            return;
        final Thread t = new Thread(() -> {
            try {
                while (mine.get()) {
                    if (!mute)
                        send(half ? java.util.Arrays.copyOf(cells(soc), 150) : cells(soc), g, q);
                    Thread.sleep(period_ms);
                }
            } catch (InterruptedException e) {
                // the test is over
            } finally {
                streaming.set(false);
            }
        });
        t.setDaemon(true);
        t.start();
    }

    private final AtomicBoolean streaming = new AtomicBoolean();

    void drop() {
        link.set(false);
        out.offer(new ev(gen, ev.DOWN, 8, NO_DATA));
    }

    @Override
    public void close() {
        link.set(false);
        closes.incrementAndGet();
    }
}
