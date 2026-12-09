package com.clearevo.libbluetooth_gnss_service;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;

import java.io.IOException;
import java.util.UUID;

/*
 * The Android side of out_udp_bt's Bluetooth server (WP17): an RFCOMM server socket with the
 * Serial Port Profile UUID, so a paired device (a laptop, another phone, a data logger) that
 * opens "the phone's serial port" gets the receiver's NMEA. Android's accept(timeout) throws on
 * a timeout as on a failure: an exception after at least half the tick is taken as the tick, a
 * quicker one (Bluetooth off, socket closed) as a failure the loop retries.
 * Not testable on a JVM; out_udp_bt's tests use a fake bt_listener.
 */
final class bt_spp_server implements out_udp_bt.bt_listener {
    static final UUID SPP = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    final BluetoothServerSocket ss;

    bt_spp_server(BluetoothServerSocket ss) {
        this.ss = ss;
    }

    @SuppressLint("MissingPermission") // the app holds BLUETOOTH_CONNECT to connect to the receiver at all
    static out_udp_bt.bt_listener open(String name) throws IOException {
        final BluetoothAdapter a = BluetoothAdapter.getDefaultAdapter();
        if (a == null || !a.isEnabled())
            throw new IOException("bluetooth off");
        return new bt_spp_server(a.listenUsingRfcommWithServiceRecord(name, SPP));
    }

    @Override
    public out_udp_bt.bt_client accept(int ms) throws IOException {
        final long t0 = System.nanoTime();
        final BluetoothSocket s;
        try {
            s = ss.accept(ms);
        } catch (IOException e) {
            if ((System.nanoTime() - t0) / 1_000_000L >= ms / 2)
                return null; // the tick
            throw e;
        }
        return new out_udp_bt.bt_client(s.getInputStream(), s.getOutputStream(), s);
    }

    @Override
    public void close() throws IOException {
        ss.close();
    }
}
