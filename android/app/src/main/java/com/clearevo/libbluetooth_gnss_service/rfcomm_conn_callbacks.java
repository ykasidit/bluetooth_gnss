package com.clearevo.libbluetooth_gnss_service;


import org.json.JSONObject;

public interface rfcomm_conn_callbacks extends tcp_server_client_callbacks {
    public void on_rfcomm_connected();
    public void on_rfcomm_disconnected();
    public void on_read_object(JSONObject object);
    // every byte read from the receiver, before parsing (RX log)
    default void on_bt_rx(byte[] buf, int n) {}
    // a Classic connect's socket try failed and try `next_try` of `tries` starts (R37-1); connect thread
    default void on_connect_retry(int next_try, boolean audio) {}
}
