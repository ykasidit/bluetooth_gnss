package com.clearevo.libbluetooth_gnss_service;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// Review round R42 (owner: every receiver family as an opt-out checkbox): the exact bytes per
// family against each manual's own example, only the checked families, the bounds, and through
// the service: once per session, none when off, a write that throws changes nothing.
public class test_review_r42 {

    static final long S = test_review_r40.S;
    static final int ALL = (1 << gsv_ask.FAMILIES.length) - 1;
    final test_review_r40 r40 = new test_review_r40();

    @Before
    public void observe() {
        r40.observe();
    }

    @After
    public void tidy() {
        r40.tidy();
    }

    static int only(int family) {
        return ALL & ~(1 << family);
    }

    static String hex(byte[] b) {
        final StringBuilder s = new StringBuilder();
        for (byte x : b)
            s.append(String.format("%02X ", x & 0xff));
        return s.toString().trim();
    }

    static List<String> texts(long gap_ns, int off) {
        final List<String> out = new ArrayList<>();
        for (byte[] c : gsv_ask.commands(gap_ns, off))
            out.add(new String(c, StandardCharsets.ISO_8859_1));
        return out;
    }

    static List<String> one(int family) {
        return texts(S, only(family));
    }

    // R42-2: the checksum code against each manual's own example, then each family's sentence
    @Test
    public void r42_each_family_sends_its_documented_sentence() {
        // GlobalTop PMTK command packet A11 p. 13
        assertEquals("$PMTK314,1,1,1,1,1,5,0,0,0,0,0,0,0,0,0,0,0,0,0*2C\r\n", gsv_ask.sentence("PMTK314,1,1,1,1,1,5,0,0,0,0,0,0,0,0,0,0,0,0,0"));
        assertEquals("$PMTK314,-1*04\r\n", gsv_ask.sentence("PMTK314,-1"));
        // SiRF NMEA Reference Manual 1050-0042 rev 2.1 p. 2-5
        assertEquals("$PSRF103,00,01,00,01*25\r\n", gsv_ask.sentence("PSRF103,00,01,00,01"));
        // Quectel LC29H / LC79H V1.3 2.4.13 and 2.4.44 (Airoha)
        assertEquals("$PAIR062,0,3*3D\r\n", gsv_ask.sentence("PAIR062,0,3"));
        assertEquals("$PAIR513*3D\r\n", gsv_ask.sentence("PAIR513"));
        // CASIC V4.2.0.3 1.6.4, 1.6.1
        assertEquals("$PCAS03,1,1,1,1,1,1,1,1,0,0,,,1,1,,,,1*33\r\n", gsv_ask.sentence("PCAS03,1,1,1,1,1,1,1,1,0,0,,,1,1,,,,1"));
        assertEquals("$PCAS00*01\r\n", gsv_ask.sentence("PCAS00"));
        // SkyTraq AN0037 p. 99: "A0 A1 00 07 64 3B 47 47 41 01 01 1E 0D 0A"
        assertEquals("A0 A1 00 07 64 3B 47 47 41 01 01 1E 0D 0A", hex(gsv_ask.skytraq(new byte[]{0x64, 0x3B, 'G', 'G', 'A', 1, 1})));
        assertEquals("A0 A1 00 02 02 00 02 0D 0A", hex(gsv_ask.skytraq(new byte[]{2, 0})));

        assertEquals(Arrays.asList("$PUBX,40,GSV,1,1,1,1,1,0*58\r\n"), one(gsv_ask.UBLOX));
        assertEquals(Arrays.asList("$JASC,GPGSV,1\r\n", "$JASC,GLGSV,1\r\n", "$JASC,GAGSV,1\r\n", "$JASC,GBGSV,1\r\n", "$JASC,GQGSV,1\r\n"), one(gsv_ask.HEMISPHERE));
        assertEquals(Arrays.asList("$PQTMCFGMSGRATE,W,GSV,1*09\r\n"), one(gsv_ask.QUECTEL));
        assertEquals(Arrays.asList("GPGSV 1\r\n"), one(gsv_ask.UNICORE));
        // 19 fields: GLL RMC VTG GGA GSA on, GSV, 11 x 0, ZDA on, MCHN off
        assertEquals(Arrays.asList("$PMTK314,1,1,1,1,1,1,0,0,0,0,0,0,0,0,0,0,0,1,0*29\r\n"), one(gsv_ask.MTK));
        // msg 03 = GSV, mode 00 = set rate, 01 s, checksum on
        assertEquals(Arrays.asList("$PSRF103,03,00,01,01*26\r\n"), one(gsv_ask.SIRF));
        assertEquals(Arrays.asList("$PGRMO,GPGSV,1*23\r\n"), one(gsv_ask.GARMIN));
        assertEquals(Arrays.asList("$PAIR062,3,1*3C\r\n"), one(gsv_ask.AIROHA));
        // 18 fields, only the 4th (nGSV) filled
        assertEquals(Arrays.asList("$PCAS03,,,,1,,,,,,,,,,,,,,*33\r\n"), one(gsv_ask.CASIC));
        // CDB 201, bit 19, mode 1 = OR into the current configuration
        assertEquals(Arrays.asList("$PSTMSETPAR,1201,0x80000,1*74\r\n"), one(gsv_ask.ST));
        final List<byte[]> sky = gsv_ask.commands(S, only(gsv_ask.SKYTRAQ));
        assertEquals(1, sky.size());
        // "GSV", every 01 s, attribute 00 = SRAM only (never 01 = SRAM and FLASH)
        assertEquals("A0 A1 00 07 64 3B 47 53 56 01 00 1C 0D 0A", hex(sky.get(0)));

        // field counts as the manuals give them
        assertEquals(19, one(gsv_ask.MTK).get(0).split("\\*")[0].split(",", -1).length - 1);
        assertEquals(18, one(gsv_ask.CASIC).get(0).split("\\*")[0].split(",", -1).length - 1);
        // MediaTek's GSV rate follows the fix rate up to 5, never 0; the other new ones do not move
        assertTrue(texts(S / 10, only(gsv_ask.MTK)).get(0).startsWith("$PMTK314,1,1,1,1,1,5,0,"));
        assertTrue(texts(S / 2, only(gsv_ask.MTK)).get(0).startsWith("$PMTK314,1,1,1,1,1,2,0,"));
        assertTrue(texts(30 * S, only(gsv_ask.MTK)).get(0).startsWith("$PMTK314,1,1,1,1,1,1,0,"));
        for (int f : new int[]{gsv_ask.SIRF, gsv_ask.GARMIN, gsv_ask.AIROHA, gsv_ask.SKYTRAQ, gsv_ask.CASIC, gsv_ask.ST})
            assertEquals(one(f), texts(S / 10, only(f)));
    }

    // R42-3: every subset sends exactly its families' sentences, in FAMILIES order, within the bounds
    @Test
    public void r42_only_the_checked_families_are_sent_within_the_bounds() {
        assertEquals(11, gsv_ask.FAMILIES.length);
        final List<List<String>> per = new ArrayList<>();
        for (int f = 0; f < gsv_ask.FAMILIES.length; f++) {
            per.add(one(f));
            assertFalse(gsv_ask.FAMILIES[f], per.get(f).isEmpty());
            assertEquals(gsv_ask.ARG_PREFIX + gsv_ask.FAMILIES[f], "ask_gsv_" + gsv_ask.FAMILIES[f]);
            assertTrue("a connect arg: " + gsv_ask.FAMILIES[f], Arrays.asList(bluetooth_gnss_service.BT_CONNECT_ARGS).contains(gsv_ask.ARG_PREFIX + gsv_ask.FAMILIES[f]));
        }
        for (int off = 0; off <= ALL; off++) {
            final List<String> want = new ArrayList<>();
            for (int f = 0; f < gsv_ask.FAMILIES.length; f++)
                if ((off & (1 << f)) == 0)
                    want.addAll(per.get(f));
            assertEquals("mask " + off, want, texts(S, off));
            assertEquals(Integer.bitCount(ALL & ~off), gsv_ask.families_on(off));
        }
        assertTrue(texts(S, ALL).isEmpty());
        assertEquals(texts(S, 0), texts(S, ALL << 1 & ~ALL)); // bits above the families mean nothing
        assertEquals(15, gsv_ask.commands(S).size());
        for (long gap : new long[]{Long.MIN_VALUE, -1, 0, 1, S / 50, S / 10, S, 30 * S, Long.MAX_VALUE}) {
            final List<byte[]> all = gsv_ask.commands(gap);
            assertTrue(all.size() <= gsv_ask.COMMANDS_MAX);
            int bytes = 0;
            for (byte[] c : all) {
                bytes += c.length;
                assertTrue(c.length <= 82);
                assertEquals('\r', c[c.length - 2]);
                assertEquals('\n', c[c.length - 1]);
            }
            assertTrue("bytes of one request: " + bytes, bytes <= gsv_ask.BYTES_MAX);
        }
        // never a save, reset, baud or protocol command, whatever the rate
        for (long gap : new long[]{S / 50, S / 10, S, 30 * S})
            for (String t : texts(gap, 0)) {
                final String up = t.toUpperCase(java.util.Locale.ROOT);
                for (String bad : new String[]{"SAVE", "PAIR513", "PCAS00", "PCAS01", "PCAS10", "PMTK251", "PMTK104", "PMTK314,-1", "PSRF100", "PSRF101", "PSRF104",
                        "PGRMC", "PGRMI", "PGRMO,,", "PSTMSAVEPAR", "PSTMSRR", "PSTMRESTOREPAR", "PSTMCFGMSGL", "PSTMSETPAR,3", "RESET", "BAUD", "JSAVE", "JBAUD"})
                    assertFalse(bad + " in " + t, up.contains(bad));
                final int star = t.indexOf('*');
                if (t.startsWith("$P") && star > 0) {
                    assertEquals(t, String.format("%02X", test_review_r41.xor(t.substring(1, star))), t.substring(star + 1, star + 3));
                    assertTrue("GSV is turned on, never off: " + t, !t.endsWith(",0\r\n") || t.startsWith("$PUBX,40,GSV,") || t.startsWith("$PMTK314,"));
                }
            }
        // the trace line: counts and family ids, no sentence
        assertEquals("satellites: fixes arrive but no GSV, asked the receiver once for GSV output: 11 families, 15 commands"
                + " (ublox hemisphere quectel unicore mtk sirf garmin airoha skytraq casic st)", gsv_ask.asked_line(0, 15));
        assertEquals("satellites: fixes arrive but no GSV, asked the receiver once for GSV output: 1 family, 1 command (sirf)", gsv_ask.asked_line(only(gsv_ask.SIRF), 1));
    }

    // the connect args: on unless the arg says false
    @Test
    public void r42_a_family_is_off_only_when_its_arg_says_false() throws Exception {
        assertEquals(0, gsv_ask.off_mask(null));
        final Map<String, Object> a = new HashMap<>();
        assertEquals("old saved args carry no family: every family", 0, gsv_ask.off_mask(a));
        a.put("ask_gsv_mtk", false);
        a.put("ask_gsv_st", "false");
        a.put("ask_gsv_sirf", " FALSE ");
        a.put("ask_gsv_ublox", true);
        a.put("ask_gsv_garmin", "true");
        a.put("ask_gsv_casic", null);
        a.put("ask_gsv_airoha", 0);
        a.put("ask_gsv_skytraq", "garbage");
        a.put("ask_gsv_nobody", false);
        assertEquals(1 << gsv_ask.MTK | 1 << gsv_ask.ST | 1 << gsv_ask.SIRF, gsv_ask.off_mask(a));
        for (String f : gsv_ask.FAMILIES)
            a.put(gsv_ask.ARG_PREFIX + f, false);
        assertEquals(ALL, gsv_ask.off_mask(a));
        // through the service's own reading of a start's args
        final test_review_log7.svc_l7 svc = test_review_log7.svc();
        final Map<String, Object> b = new HashMap<>();
        b.put("ask_gsv_hemisphere", false);
        svc.reach_args(b);
        assertTrue(svc.m_gsv_ask_on);
        assertEquals(1 << gsv_ask.HEMISPHERE, svc.m_gsv_off);
        svc.reach_args(new HashMap<>());
        assertEquals(0, svc.m_gsv_off);
    }

    static List<String> sent(test_review_r40.link l) {
        final List<String> got = new ArrayList<>();
        for (byte[] b : l.sent)
            got.add(new String(b, StandardCharsets.ISO_8859_1));
        return got;
    }

    // through the service's real onPositionUpdate
    @Test
    public void r42_the_service_writes_the_checked_families_once_per_session() throws Exception {
        test_review_r40.link l = new test_review_r40.link();
        test_review_log7.svc_l7 svc = r40.session(l, true);
        test_review_r40.fixes(svc, 30, 12, false);
        assertEquals("every family by default, one write per sentence, in order", texts(S, 0).subList(1, 15), sent(l).subList(1, 15));
        assertEquals(15, l.sent.size());
        String t = r40.text();
        assertEquals(t, 1, test_review_r40.count(t, "asked the receiver once for GSV output: 11 families, 15 commands (ublox hemisphere quectel unicore mtk sirf garmin airoha skytraq casic st)"));
        for (String bytes : new String[]{"PUBX", "JASC", "PQTM", "GPGSV 1", "PMTK", "PSRF", "PGRMO", "PAIR", "PCAS", "PSTM", "0x80000", "64 3B"})
            assertFalse("family names and counts only in the trace, never " + bytes + ": " + t, t.contains(bytes));
        for (int r = 0; r < 3; r++) {
            svc.gga_only_reset();
            test_review_r40.fixes(svc, 30, 12, false);
        }
        assertEquals("reconnects of the same session: nothing more", 15, l.sent.size());
        test_review_r40.fixes(svc, 5, 0, true);
        assertEquals(15, l.sent.size());
        assertEquals(1, test_review_r40.count(r40.text(), "asked the receiver once"));

        // three families unchecked
        l = new test_review_r40.link();
        svc = r40.session(l, true);
        final int off = 1 << gsv_ask.MTK | 1 << gsv_ask.SIRF | 1 << gsv_ask.HEMISPHERE;
        svc.m_gsv_off = off;
        test_review_r40.fixes(svc, 30, 12, false);
        assertEquals(8, l.sent.size());
        assertEquals(texts(S, off).subList(1, 8), sent(l).subList(1, 8));
        for (String s : sent(l))
            assertFalse(s, s.contains("PMTK") || s.contains("PSRF") || s.contains("JASC"));
        t = r40.text();
        assertEquals(t, 1, test_review_r40.count(t, "asked the receiver once for GSV output: 8 families, 8 commands (ublox quectel unicore garmin airoha skytraq casic st)"));
    }

    @Test
    public void r42_nothing_is_written_when_off_or_when_no_family_is_checked() throws Exception {
        test_review_r40.link l = new test_review_r40.link();
        test_review_log7.svc_l7 svc = r40.session(l, false);
        svc.m_gsv_off = 0;
        test_review_r40.fixes(svc, 30, 12, false);
        assertEquals("ask_gsv off: no family's command, whatever is checked", 0, l.sent.size());
        assertFalse(r40.text(), r40.text().contains("GSV output"));

        l = new test_review_r40.link();
        svc = r40.session(l, true);
        svc.m_gsv_off = ALL;
        test_review_r40.fixes(svc, 30, 12, false);
        assertEquals("every family unchecked", 0, l.sent.size());
        assertTrue("no retry", gsv_ask.done(svc.m_gsv_ask));
        final String t = r40.text();
        assertEquals(t, 1, test_review_r40.count(t, gsv_ask.NO_FAMILY_LINE));
        assertFalse(t, t.contains("asked the receiver once"));
        for (int r = 0; r < 3; r++) {
            svc.gga_only_reset();
            test_review_r40.fixes(svc, 30, 12, false);
        }
        assertEquals(0, l.sent.size());
        assertEquals("said once per session", 1, test_review_r40.count(r40.text(), gsv_ask.NO_FAMILY_LINE));
    }

    // a write that throws at any of the 15 sentences: the fixes and the link are as without it
    @Test
    public void r42_a_write_that_throws_part_way_changes_nothing() throws Exception {
        final test_review_log7.svc_l7 ref = r40.session(new test_review_r40.link(), false);
        final String want = test_review_r40.outcome(test_review_r40.fixes(ref, 30, 12, false));
        for (int ok = 0; ok < 15; ok++) {
            final test_review_r41.part_link l = new test_review_r41.part_link();
            l.ok = ok;
            final test_review_log7.svc_l7 svc = r40.session(l, true);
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
        assertEquals("no asked line for a request not written whole: " + t, 0, test_review_r40.count(t, "asked the receiver once"));
        assertTrue(t, test_review_r40.count(t, "the request for GSV output failed (IllegalStateException), not tried again") >= 1);
    }

    // the SkyTraq frame is the only one that is not text; the args_for_log line shows no family value oddly
    @Test
    public void r42_only_the_skytraq_frame_is_binary() {
        for (int f = 0; f < gsv_ask.FAMILIES.length; f++)
            for (byte[] c : gsv_ask.commands(S, only(f))) {
                boolean text = true;
                for (int i = 0; i < c.length - 2; i++)
                    text &= c[i] >= 0x20 && c[i] < 0x7f;
                assertEquals(gsv_ask.FAMILIES[f], f != gsv_ask.SKYTRAQ, text);
            }
        assertArrayEquals(new byte[]{(byte) 0xA0, (byte) 0xA1, 0, 0, 0, 0x0D, 0x0A}, gsv_ask.skytraq(new byte[0]));
    }
}
