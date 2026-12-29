package com.clearevo.batray;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCallback;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.content.Context;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

// Android's Bluetooth LE for one battery. One operation at a time, each waited for with a limit; the callbacks only post.
// Every connect is a new client and every end closes it: a client left open is what wears a phone's Bluetooth out.
final class gatt_port implements ble_port {
    static final UUID SERVICE = UUID.fromString("0000ffe0-0000-1000-8000-00805f9b34fb");
    static final UUID CHAR = UUID.fromString("0000ffe1-0000-1000-8000-00805f9b34fb");
    static final UUID CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb");
    static final int CONNECT_MS = 20_000, STEP_MS = 10_000, MTU_MS = 3000;
    static final int MTU = 517; // what Chrome asks for; a frame then comes in few pieces

    private final Context ctx;
    private @Nullable BluetoothGatt gatt;                   // the link's thread only
    private @Nullable BluetoothGattCharacteristic ch;

    gatt_port(Context ctx) {
        this.ctx = ctx;
    }

    private static final class callback extends BluetoothGattCallback {
        final long gen;
        final BlockingQueue<ev> out;

        callback(long gen, BlockingQueue<ev> out) {
            this.gen = gen;
            this.out = out;
        }

        void post(int kind, int status, byte[] data) {
            out.offer(new ev(gen, kind, status, data)); // full: the reading in it is lost, the next one comes in half a second
        }

        @Override
        public void onConnectionStateChange(BluetoothGatt g, int status, int state) {
            if (state == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                post(ev.UP, 0, NO_DATA);
            } else if (state == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                if (out.remainingCapacity() == 0)
                    out.clear(); // the end of the link must get through
                post(ev.DOWN, status, NO_DATA);
            }
        }

        @Override
        public void onMtuChanged(BluetoothGatt g, int mtu, int status) {
            post(ev.MTU, status, NO_DATA);
        }

        @Override
        public void onServicesDiscovered(BluetoothGatt g, int status) {
            post(ev.SERVICES, status, NO_DATA);
        }

        @Override
        public void onDescriptorWrite(BluetoothGatt g, BluetoothGattDescriptor d, int status) {
            post(ev.SUBSCRIBED, status, NO_DATA);
        }

        @Override
        public void onCharacteristicWrite(BluetoothGatt g, BluetoothGattCharacteristic c, int status) {
            post(ev.WRITTEN, status, NO_DATA);
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c) { // Android 12 and older
            final byte[] v = c.getValue();
            if (v != null)
                post(ev.DATA, 0, v.clone());
        }

        @Override
        public void onCharacteristicChanged(BluetoothGatt g, BluetoothGattCharacteristic c, byte[] v) { // Android 13+
            post(ev.DATA, 0, v.clone());
        }
    }

    /** Waits for `kind`; the link's end or `ms` without it throws. Readings that arrive meanwhile wait their turn. */
    static ev want(BlockingQueue<ev> q, long gen, int kind, long ms, String what) throws IOException, InterruptedException {
        final long until = System.nanoTime() + ms * 1_000_000L;
        for (;;) {
            final long left = until - System.nanoTime();
            final ev e = left <= 0 ? null : q.poll(left, TimeUnit.NANOSECONDS);
            if (e == null)
                throw new IOException(what + ": no answer in " + ms / 1000 + " s");
            if (e.gen != gen)
                continue;
            if (e.kind == ev.DOWN)
                throw new IOException(what + ": " + code(e.status));
            if (e.kind == kind)
                return e;
        }
    }

    static String code(int status) {
        return status == 133 ? "refused by Android (133: out of range, or the battery is connected to another phone)" : "ended (Android code " + status + ")";
    }

    static void ok(ev e, String what) throws IOException {
        if (e.status != BluetoothGatt.GATT_SUCCESS)
            throw new IOException(what + " failed (Android code " + e.status + ")");
    }

    @SuppressLint("MissingPermission") // a missing one throws SecurityException, told as such
    @Override
    public void open(String addr, long gen, BlockingQueue<ev> out) throws IOException, InterruptedException {
        close();
        final BluetoothManager bm = ctx.getSystemService(BluetoothManager.class);
        final BluetoothAdapter a = bm == null ? null : bm.getAdapter();
        if (a == null || !a.isEnabled())
            throw new IOException("Bluetooth is off");
        try {
            final BluetoothDevice d = a.getRemoteDevice(addr);
            final BluetoothGatt g = d.connectGatt(ctx, false, new callback(gen, out), BluetoothDevice.TRANSPORT_LE);
            if (g == null)
                throw new IOException("Android gave no Bluetooth connection");
            gatt = g;
            want(out, gen, ev.UP, CONNECT_MS, "connect");
            if (g.requestMtu(MTU)) {
                try {
                    want(out, gen, ev.MTU, MTU_MS, "packet size");
                } catch (IOException e) {
                    if (!String.valueOf(e.getMessage()).contains("no answer"))
                        throw e; // the link fell; without an answer the small packets do
                }
            }
            if (!g.discoverServices())
                throw new IOException("the services could not be asked for");
            ok(want(out, gen, ev.SERVICES, STEP_MS, "services"), "services");
            final BluetoothGattService s = g.getService(SERVICE);
            if (s == null)
                throw new IOException("this device has no JK BMS service");
            final BluetoothGattCharacteristic c = notifying(s);
            if (c == null || !g.setCharacteristicNotification(c, true))
                throw new IOException("the readings could not be switched on");
            final BluetoothGattDescriptor cc = c.getDescriptor(CCCD);
            if (cc != null) {
                cc.setValue(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                if (!g.writeDescriptor(cc))
                    throw new IOException("the readings could not be switched on");
                ok(want(out, gen, ev.SUBSCRIBED, STEP_MS, "switching the readings on"), "switching the readings on");
            }
            ch = c;
            write(link_logic.command(link_logic.CMD_DEVICE_INFO));
        } catch (SecurityException e) {
            throw new IOException("Android has not allowed Nearby devices for BatRay", e);
        } catch (IllegalArgumentException e) {
            throw new IOException("the saved battery address is not valid", e);
        }
    }

    /** Some modules have ffe1 twice: the one that can notify. */
    static @Nullable BluetoothGattCharacteristic notifying(BluetoothGattService s) {
        for (final BluetoothGattCharacteristic c : s.getCharacteristics())
            if (CHAR.equals(c.getUuid()) && (c.getProperties() & BluetoothGattCharacteristic.PROPERTY_NOTIFY) != 0)
                return c;
        return s.getCharacteristic(CHAR);
    }

    @SuppressLint("MissingPermission")
    @Override
    public void write(byte[] b) throws IOException {
        final BluetoothGatt g = gatt;
        final BluetoothGattCharacteristic c = ch;
        if (g == null || c == null)
            throw new IOException("not connected");
        final boolean no_answer = (c.getProperties() & BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0;
        c.setWriteType(no_answer ? BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE : BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT);
        c.setValue(b);
        try {
            g.writeCharacteristic(c); // busy or refused: the loop asks again when nothing comes of it
        } catch (SecurityException e) {
            throw new IOException("Android has not allowed Nearby devices for BatRay", e);
        }
    }

    @SuppressLint("MissingPermission")
    @Override
    public void close() {
        final BluetoothGatt g = gatt;
        gatt = null;
        ch = null;
        if (g == null)
            return;
        try {
            g.disconnect();
        } catch (RuntimeException e) {
            // Bluetooth went off, or the permission was taken away: close() frees what is left
        }
        try {
            g.close();
        } catch (RuntimeException e) {
            // as above
        }
    }
}
