package com.clearevo.libbluetooth_gnss_service;

// package-private service helpers for tests in other packages
public class bluetooth_gnss_service_test_access {
    public static boolean rx_log_space_ok(long usable) {
        return bluetooth_gnss_service.rx_log_space_ok(usable);
    }
}
