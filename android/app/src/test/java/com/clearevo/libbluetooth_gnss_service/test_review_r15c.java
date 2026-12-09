package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

// Review round R15-C (Java reliability, release gate).
public class test_review_r15c {

    // R15-C1. test_review_log16's "nothing personal in the trace" check (and its copies in a
    // dozen tests) searched the whole trace for "4807", "01131", "39.80", "48.117"... as plain
    // substrings. A clean trace holds such digits by chance: the line's own time (second 39,
    // millisecond 80x), an identity number the service logs for its threads, a loopback test
    // port, a stack frame's line number. The check then failed with "[4807] is in the trace"
    // and no leak.
    static final String CLEAN = "2026-12-09 06:28:39.801:D:btgnss_service: start_connecting_thread 875480712 start connect()\n"
            + "2026-12-09 06:29:48.117:D:btgnss_ntrip: start opening tcp socket to the caster, port: 48071\n"
            + "2026-12-09 06:29:11.516:D:btgnss_qtowt: queue_to_outputstream_writer_thread 201131 start\n"
            + "\tat com.clearevo.libbluetooth_gnss_service.bluetooth_gnss_service.setMock(bluetooth_gnss_service.java:4807)\n"
            + "2026-12-09 06:30:13.756:D:btgnss_service: ntrip: GGA sent to the caster (70 bytes; every 29 s while connected)\n";

    @Test
    public void r15_c1_a_clean_trace_is_not_called_a_leak_for_its_own_numbers() {
        for (String v : new String[]{"4807", "01131", "39.80", "48.117", "11.516", "13.75"}) {
            assertTrue("premise: the substring search finds [" + v + "] in a trace without any position", CLEAN.contains(v));
            assertFalse("[" + v + "] is none of the trace's own numbers", trace_leak.holds(CLEAN, v));
        }
    }

    // nothing a leak could look like is let through: the value as the receiver sends it, in a
    // key=value, after a letter, with more decimals, at a line's start or end
    @Test
    public void r15_c1_every_real_leak_is_still_found() {
        final String t = "2026-12-09 06:28:14.121:D:btgnss_service: ";
        assertTrue(trace_leak.holds(t + "parse failed: $GPGGA,123519,4807.038,N,01131.000,E,1", "4807"));
        assertTrue(trace_leak.holds(t + "parse failed: $GPGGA,123519,4807.038,N,01131.000,E,1", "01131"));
        assertTrue(trace_leak.holds(t + "parse failed: $GPGGA,123519,4807.038,N,01131.000,E,1", "4807.038"));
        assertTrue(trace_leak.holds(t + "lat=4807", "4807"));
        assertTrue(trace_leak.holds(t + "N4807 E01131", "4807"));
        assertTrue(trace_leak.holds(t + "N4807 E01131", "01131"));
        assertTrue(trace_leak.holds(t + "4807", "4807"));
        assertTrue(trace_leak.holds("4807.038 with no time before it", "4807"));
        assertTrue(trace_leak.holds(t + "STR;OTHERBASE;Springfield;USA;39.8011;-89.64", "39.80"));
        assertTrue(trace_leak.holds(t + "Location[gps 48.117300,11.516667 hAcc=5]", "48.117"));
        assertTrue(trace_leak.holds(t + "Location[gps 48.117300,11.516667 hAcc=5]", "11.516"));
        assertTrue(trace_leak.holds(t + "lon: -11.5166", "11.516"));
        assertTrue(trace_leak.holds(t + "a position after a time in the text, 06:28:39.801 then 48.11", "48.11"));
        assertTrue("a time inside a line's text is searched", trace_leak.holds(t + "fix at 12:35:19 4807.038", "4807.038"));
        assertTrue(trace_leak.holds(t + "host localhost user jane.roe", "jane.roe"));
        assertTrue(trace_leak.holds(t + "connecting to: 00:1A:7D:DA:71:13", "00:1A:7D:DA"));
        assertTrue("a second line's time is not searched, its text is", trace_leak.holds(CLEAN + t + "alt 545.4", "545.4"));
        assertTrue("not only stack frames: a line number written as text", trace_leak.holds(t + "at line 4807", "4807"));
        assertFalse(trace_leak.holds(t + "nothing", ""));
        assertFalse(trace_leak.holds(null, "4807"));
        assertFalse(trace_leak.holds(t, null));
    }
}
