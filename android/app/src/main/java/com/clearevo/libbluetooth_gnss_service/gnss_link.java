package com.clearevo.libbluetooth_gnss_service;

import java.io.Closeable;

// One receiver link as the service sees it: Bluetooth (rfcomm_conn_mgr), USB serial or TCP (stream_conn).
public interface gnss_link extends Closeable {
    // blocks until the link is up or failed (bounded by each source's own timeouts)
    void connect() throws Exception;

    boolean is_connected();

    // false once the link's reader ended: the service's connect thread ends the session then
    boolean is_conn_state_watcher_alive();

    // bytes for the receiver (RTCM from NTRIP, UBX polls); bounded, newest kept
    void add_send_buffer(byte[] buffer);

    // false for a link that never writes what add_send_buffer queues (Bluetooth LE)
    default boolean takes_writes() {
        return true;
    }

    void close();
}
