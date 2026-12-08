package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/*
 * WP9: the u-blox card (lib/ublox_card.dart) reads the receiver's ACK-ACK / ACK-NAK from the
 * Receiver data tap's lines. Dart parses the hex text rx_frames writes; this pins that text
 * (lib/ublox_cfg.dart ubxAckOf; test/ublox_cfg_test.dart uses the same literal).
 */
public class test_ublox_cfg {

    static byte[] ack(int ack_id, int cls, int id) {
        final byte[] b = {(byte) 0xb5, 0x62, 0x05, (byte) ack_id, 0x02, 0x00, (byte) cls, (byte) id, 0, 0};
        final int[] ck = rx_frames.ubx_ck(b, 2, 6);
        b[8] = (byte) ck[0];
        b[9] = (byte) ck[1];
        return b;
    }

    static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    static List<rx_frames.item> feed(byte[]... reads) {
        final rx_frames.state s = new rx_frames.state();
        final List<rx_frames.item> out = new ArrayList<>();
        for (byte[] r : reads)
            rx_frames.feed(s, r, r.length, 0, 0, out);
        return out;
    }

    @Test
    public void ack_line_text_is_what_dart_reads() {
        final List<rx_frames.item> l = feed(ack(0x01, 0x06, 0x8a));
        assertEquals(1, l.size());
        assertEquals("ubx", l.get(0).kind);
        assertEquals("UBX ACK-ACK", l.get(0).id);
        assertEquals("B5 62 05 01 02 00 06 8A 98 C1", l.get(0).text);
        assertEquals("accepted: CFG-VALSET", l.get(0).info);
    }

    @Test
    public void nak_split_across_reads_between_nmea() {
        final byte[] nak = ack(0x00, 0x06, 0x08);
        final List<rx_frames.item> l = feed(ascii("$GPGGA,1*00\r\n"), Arrays.copyOfRange(nak, 0, 4),
                Arrays.copyOfRange(nak, 4, 10), ascii("$GPRMC,1*00\r\n"));
        final List<String> ids = new ArrayList<>();
        for (rx_frames.item x : l)
            ids.add(x.id);
        assertEquals("[GPGGA, UBX ACK-NAK, GPRMC]", ids.toString());
        assertEquals("refused: CFG-RATE", l.get(1).info);
    }

    @Test
    public void damaged_ack_is_not_an_ubx_line() {
        final byte[] bad = ack(0x01, 0x06, 0x01);
        bad[9] ^= 1;
        for (rx_frames.item x : feed(bad))
            assertNotEquals("ubx", x.kind);
    }
}
