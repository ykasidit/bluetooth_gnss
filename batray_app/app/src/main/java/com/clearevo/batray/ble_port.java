package com.clearevo.batray;

import java.io.IOException;
import java.util.concurrent.BlockingQueue;

/** The Bluetooth side of one link: gatt_port on a phone, a fake BMS in the tests. Called from the link's thread only;
 *  what arrives on Android's own threads is only posted to `out`, marked with the link's number `gen`. */
interface ble_port {
    /** One thing that happened. */
    final class ev {
        static final int UP = 1, DOWN = 2, MTU = 3, SERVICES = 4, SUBSCRIBED = 5, WRITTEN = 6, DATA = 7, CMD = 8;
        final int kind, status;
        final long gen;
        final byte[] data;

        ev(long gen, int kind, int status, byte[] data) {
            this.gen = gen;
            this.kind = kind;
            this.status = status;
            this.data = data;
        }
    }

    byte[] NO_DATA = {};

    /** Connects, finds the service and switches the notifications on; throws with a reason when it cannot. */
    void open(String addr, long gen, BlockingQueue<ev> out) throws IOException, InterruptedException;

    /** Sends a command; an error is a reason to throw, a missing answer is not. */
    void write(byte[] b) throws IOException;

    /** Ends whatever is open; may be called at any time, twice too. */
    void close();
}
