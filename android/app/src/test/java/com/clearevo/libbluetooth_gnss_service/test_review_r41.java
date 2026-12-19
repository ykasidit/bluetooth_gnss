package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

// Review round R41: the one request for GSV output carries the documented, GSV-only, unsaved
// command of several receiver families (gsv_ask's header names each document). The exact
// bytes, the bounds, and through the service: once per session, nothing when off / DEMO /
// no writes, a write that throws part-way changes nothing for the link or the fixes.
public class test_review_r41 {

    static final long S = test_review_r40.S;
    final test_review_r40 r40 = new test_review_r40();

    @Before
    public void observe() {
        r40.observe();
    }

    @After
    public void tidy() {
        r40.tidy();
    }

    /** R42 added families as opt-out choices; these tests hold the four R41 families' sentences. */
    static final int R41_OFF = ((1 << gsv_ask.FAMILIES.length) - 1) & ~0xF;

    static List<String> texts(long gap_ns) {
        final List<String> out = new ArrayList<>();
        for (byte[] c : gsv_ask.commands(gap_ns, R41_OFF))
            out.add(new String(c, StandardCharsets.US_ASCII));
        return out;
    }

    // R41-1 / R41-2: the exact sentences, in order
    @Test
    public void r41_the_request_is_these_sentences_in_this_order() {
        // the checksum code against the manuals' own examples: u-blox UBX-13003221 31.3.3.1,
        // Quectel LG290P(03) V1.0 2.3.15 and 2.3.7
        assertEquals("$PUBX,40,GLL,1,0,0,0,0,0*5D\r\n", gsv_ask.sentence("PUBX,40,GLL,1,0,0,0,0,0"));
        assertEquals("$PQTMCFGMSGRATE,W,GGA,1*0A\r\n", gsv_ask.sentence("PQTMCFGMSGRATE,W,GGA,1"));
        assertEquals("$PQTMSAVEPAR*5A\r\n", gsv_ask.sentence("PQTMSAVEPAR"));
        final List<String> want = new ArrayList<>();
        want.add("$PUBX,40,GSV,1,1,1,1,1,0*58\r\n");
        // Hemisphere TRM v4.2: "$JASC,GPGSV,r[,OTHER]<CR><LF>", written without a checksum
        want.add("$JASC,GPGSV,1\r\n");
        want.add("$JASC,GLGSV,1\r\n");
        want.add("$JASC,GAGSV,1\r\n");
        want.add("$JASC,GBGSV,1\r\n");
        want.add("$JASC,GQGSV,1\r\n");
        want.add("$PQTMCFGMSGRATE,W,GSV,1*09\r\n");
        // Unicore N4 manual 7.1.1.9: "GPGSV 1  Output 1Hz GPGSV message at the current port"
        want.add("GPGSV 1\r\n");
        assertEquals(want, texts(S));
        // only the u-blox sentence follows the fix rate (its rate counts epochs)
        final List<String> fast = texts(S / 10);
        assertTrue(fast.get(0).startsWith("$PUBX,40,GSV,10,10,10,10,10,0*"));
        assertEquals(want.subList(1, want.size()), fast.subList(1, fast.size()));
    }

    static int xor(String body) {
        int c = 0;
        for (int i = 0; i < body.length(); i++)
            c ^= body.charAt(i);
        return c;
    }

    // R41-3: bounded, one line each, GSV only, never a save / reset / whole-list command
    @Test
    public void r41_every_sentence_is_one_gsv_line_within_the_stated_bounds() {
        for (long gap : new long[]{Long.MIN_VALUE, -1, 0, 1, S / 50, S / 10, S, 30 * S, Long.MAX_VALUE}) {
            final List<String> all = texts(gap);
            assertTrue(all.size() <= gsv_ask.COMMANDS_MAX);
            int bytes = 0;
            for (String t : all) {
                bytes += t.length();
                assertTrue("NMEA 0183 line length: " + t, t.length() <= 82);
                assertTrue(t, t.endsWith("\r\n"));
                final String line = t.substring(0, t.length() - 2);
                assertFalse("one line: " + t, line.contains("\r") || line.contains("\n"));
                for (int i = 0; i < line.length(); i++)
                    assertTrue("printable ASCII: " + t, line.charAt(i) >= 0x20 && line.charAt(i) < 0x7f);
                assertTrue("the GSV message only: " + t, line.contains("GSV"));
                final String up = line.toUpperCase(java.util.Locale.ROOT);
                for (String bad : new String[]{"SAVE", "JSAVE", "SAVECONFIG", "SAVEPAR", "PAIR513", "PMTK", "PSRF", "PGRM", "PAIR062", "PSTM", "RESET", "FRESET",
                        "UNLOG", "JOFF", "JBAUD", ",OTHER", "COM1", "COM2", "COM3", "BAUD", "RESTORE", ",0\r"})
                    assertFalse(bad + " in " + t, up.contains(bad));
                final int star = line.indexOf('*');
                if (star >= 0) {
                    assertTrue(line.startsWith("$"));
                    assertEquals("checksum of " + t, String.format("%02X", xor(line.substring(1, star))), line.substring(star + 1));
                } else {
                    // only the two families whose manuals write the command without one
                    assertTrue(t, line.startsWith("$JASC,") || line.equals("GPGSV 1"));
                }
            }
            assertTrue("bytes of one request: " + bytes, bytes <= gsv_ask.BYTES_MAX);
        }
        // a message is turned on, never off: no JASC rate of 0, no PQTM rate of 0
        for (String t : texts(S)) {
            assertFalse(t, t.startsWith("$JASC,") && !t.endsWith(",1\r\n"));
            assertFalse(t, t.startsWith("$PQTMCFGMSGRATE,") && !t.contains(",W,GSV,1*"));
        }
        for (String m : gsv_ask.JASC_GSV)
            assertTrue("a per-system GSV, never GNGSV (the manual: GNGSV gives GPGSV only): " + m, m.length() == 5 && m.endsWith("GSV") && !m.equals("GNGSV"));
        assertEquals("the trace names a count, never a sentence", 
                "satellites: fixes arrive but no GSV, asked the receiver once for GSV output: 4 families, 8 commands (ublox hemisphere quectel unicore)",
                gsv_ask.asked_line(R41_OFF, texts(S).size()));
    }

    // through the service's real onPositionUpdate
    @Test
    public void r41_the_service_writes_each_sentence_once_per_session() throws Exception {
        final test_review_r40.link l = new test_review_r40.link();
        final test_review_log7.svc_l7 svc = r40.session(l, true);
        svc.m_gsv_off = R41_OFF;
        test_review_r40.fixes(svc, 30, 12, false);
        final List<String> got = new ArrayList<>();
        for (byte[] b : l.sent)
            got.add(new String(b, StandardCharsets.US_ASCII));
        assertEquals("one write per sentence, in order", texts(S).subList(1, 8), got.subList(1, got.size()));
        assertTrue(got.get(0).startsWith("$PUBX,40,GSV,"));
        final String t = r40.text();
        assertEquals(t, 1, test_review_r40.count(t, "asked the receiver once for GSV output: 4 families, 8 commands (ublox hemisphere quectel unicore)"));
        for (String bytes : new String[]{"PUBX", "JASC", "PQTM", "GPGSV 1"})
            assertFalse("kind and count only in the trace, never " + bytes + ": " + t, t.contains(bytes));
        // reconnects of the same session, then GSV starting: nothing more is written
        for (int r = 0; r < 3; r++) {
            svc.gga_only_reset();
            test_review_r40.fixes(svc, 30, 12, false);
        }
        assertEquals(8, l.sent.size());
        test_review_r40.fixes(svc, 5, 0, true);
        assertEquals(8, l.sent.size());
        assertEquals(1, test_review_r40.count(r40.text(), "asked the receiver once"));
    }

    @Test
    public void r41_nothing_is_written_when_off_for_a_demo_or_a_link_without_writes() throws Exception {
        test_review_r40.link l = new test_review_r40.link();
        test_review_log7.svc_l7 svc = r40.session(l, false);
        test_review_r40.fixes(svc, 30, 12, false);
        assertEquals("the setting is off: not one of the families' commands", 0, l.sent.size());
        l = new test_review_r40.link();
        svc = r40.session(l, true);
        test_review_ux3.set(svc, "m_source", bluetooth_gnss_service.SOURCE_DEMO);
        test_review_r40.fixes(svc, 30, 12, false);
        assertEquals("DEMO", 0, l.sent.size());
        l = new test_review_r40.link();
        l.writes = false;
        svc = r40.session(l, true);
        test_review_r40.fixes(svc, 30, 12, false);
        assertEquals("a link that takes no writes", 0, l.sent.size());
        assertFalse(r40.text(), r40.text().contains("asked the receiver once"));
    }

    /** Takes `ok` writes, then throws. */
    static class part_link extends test_review_r40.link {
        int ok;

        @Override
        public void add_send_buffer(byte[] b) {
            if (sent.size() >= ok)
                throw new IllegalStateException("queue 48.1173");
            sent.add(b);
        }
    }

    // a write that throws at any of the 8 sentences: the fixes and the link are as without it
    @Test
    public void r41_a_write_that_throws_part_way_changes_nothing() throws Exception {
        final test_review_log7.svc_l7 ref = r40.session(new test_review_r40.link(), false);
        final String want = test_review_r40.outcome(test_review_r40.fixes(ref, 30, 12, false));
        for (int ok = 0; ok < 8; ok++) {
            final part_link l = new part_link();
            l.ok = ok;
            final test_review_log7.svc_l7 svc = r40.session(l, true);
            svc.m_gsv_off = R41_OFF;
            final int notes = svc.notes.size();
            assertEquals("fixes with a throw at sentence " + ok, want, test_review_r40.outcome(test_review_r40.fixes(svc, 30, 12, false)));
            assertEquals("nothing tried again after the throw", ok, l.sent.size());
            assertTrue(gsv_ask.done(svc.m_gsv_ask));
            assertEquals(notes, svc.notes.size());
            assertEquals(0, svc.loss_calls.get());
            assertFalse(svc.closing);
            assertTrue(l.up);
        }
        final String t = r40.text();
        assertFalse(t, t.contains("onPositionUpdate exception"));
        assertFalse(t, t.contains("48.1173"));
        assertEquals("no asked line for a request not written whole: " + t, 0, test_review_r40.count(t, "asked the receiver once"));
        assertTrue("counted, said once in full: " + t, test_review_r40.count(t, "the request for GSV output failed (IllegalStateException), not tried again") >= 1);
    }
}
