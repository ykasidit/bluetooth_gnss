package com.clearevo.libbluetooth_gnss_service;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One request per session for GSV output, to a receiver that sends fixes but no satellite
 * list (R40-5). Pure: when to ask and what to send; the service writes it through the link's
 * own bounded, non-blocking send queue and never waits for an answer.
 *
 * The R41 families (1-4) get only a command that changes the GSV message alone, in the
 * receiver's current (RAM) configuration, documented by its maker; each document was read for
 * this file. One sentence per write, in this order:
 * 1. u-blox "$PUBX,40,GSV,rddc,rus1,rus2,rusb,rspi,0*cs": UBX-13003221 R28 31.3.3.1 "Set NMEA
 *    message output rate" ("1 means that this message is output every epoch", "if the rate of
 *    a navigation message is set to 2, the message is sent every second navigation solution").
 *    The rate asked is the receiver's fixes per second, so the list comes about once a second
 *    whatever the fix rate (a full GSV set per fix at 10 Hz could fill a slow serial link).
 * 2. Hemisphere GNSS "$JASC,<msg>,1" for GPGSV, GLGSV, GAGSV, GBGSV, GQGSV: Technical
 *    Reference Manual v4.2, "JASC,GP Command" (p. 52-53: GPGSV "20,10,1,0 OR 2"), "JASC,GL" (p. 49-50:
 *    GLGSV "1 or 0"), "JASC,GA" (p. 50-51: GAGSV "1 or 0"), "JASC,GQ" (p. 51: GQGSV "1 or 0"),
 *    "GPGSV Message" / "GBGSV Message" (p. 175-177: "$JASC,GBGSV,r[,OTHER]<CR><LF>"; "If you
 *    request GNGSV the receiver will respond with GPGSV messages only", so each system has its
 *    own). 'r' is the rate in Hz, 0 turns the message off; without ",OTHER" the command "enacts
 *    a change on the current port (THIS port)", the port it arrived on. The manual writes these
 *    commands without a checksum and so do we. Not saved: "To save the settings issue the JSAVE
 *    command. The receiver records the current configuration to non-volatile memory" (p. 24),
 *    "Use the JSAVE command to save changes you need to keep"; $JSAVE is never sent.
 *    Why Hemisphere: Bad Elf wrote in July 2020 that the Bad Elf Flex moved to the Hemisphere
 *    Phantom OEM module (bad-elf.com/blogs/news, "Bad Elf Flex GNSS Receiver Adopts the
 *    Hemisphere Phantom OEM Module"). Whether a Flex Mini has that module, and whether a Bad
 *    Elf passes a command from Bluetooth to its module, is NOT known.
 * 3. Quectel "$PQTMCFGMSGRATE,W,GSV,1*cs": LG290P(03) GNSS Protocol Specification V1.0, 2.3.15
 *    ("Sets/gets the message output rate on the current interface", Rate "N = Output once every
 *    N position fix(es)", Table 5: GSV range 1; its example "$PQTMCFGMSGRATE,W,GGA,1*0A" checks
 *    the checksum code). Not saved: the note of 2.3 says to "send $PQTMSAVEPAR*5A to save the
 *    configuration ... Otherwise, the module will restore default values after powering on";
 *    $PQTMSAVEPAR is never sent. (LC29H / LC79H V1.3 2.3.5 takes only $PQTM message names
 *    there, Table 6, and answers a GSV request with an error.)
 * 4. Unicore "GPGSV 1" (plain text, no "$", no checksum, as written in the manual): Reference
 *    Commands Manual for N4 High Precision Products V2 R1.4, chapter 7 ("If you do not specify
 *    the [serial port], the message will be output at the current port"; the rate parameter 1
 *    is 1 Hz) and 7.1.1.9 "GPGSV 1  Output 1Hz GPGSV message at the current port" (p. 77; "users
 *    should add GP before each command name ... Do not use other characters such as GB, GL, GA
 *    or GN": the one command gives every system's GSV). Not saved: 8.4 SAVECONFIG (p. 318)
 *    "saves the current configuration into non-volatile memory (NVM), including LOG messages";
 *    SAVECONFIG is never sent.
 * R42 (owner: "get MediaTek, SiRF, Garmin, u-blox, the Taiwan and China chips etc too", each a
 * checkbox, all on by default): the families below join as opt-out choices (ARG_PREFIX + id).
 * Each is the least disruptive documented command found that makes GSV come out; where it is
 * kept by the receiver by itself, or sets more than GSV, the checkbox says so. Read for R42:
 * 5. MediaTek "$PMTK314,1,1,1,1,1,g,0,0,0,0,0,0,0,0,0,0,0,1,0*cs": GlobalTop "PMTK command
 *    packet" Rev. A11 (MT3318, MT3329, MT3339) p. 12-13 and "MT3339 PMTK command packet" Rev.
 *    A01 p. 12-13, "Packet Type: 314 PMTK_API_SET_NMEA_OUTPUT": 19 fields, 0 GLL, 1 RMC, 2 VTG,
 *    3 GGA, 4 GSA, 5 GSV, 17 ZDA (A01; reserved in A11), 18 MCHN; "0 - Disabled", "1 - Output
 *    once every one position fix" .. "5"; its example "$PMTK314,1,1,1,1,1,5,0,...,0*2C" checks
 *    the checksum code. There is NO per-sentence form: the one command sets the whole list. So
 *    it is sent with GLL, RMC, VTG, GGA, GSA and ZDA at 1 and GSV at g = fixes per second
 *    (1..5), so that no standard sentence the receiver may be sending is turned off; it can
 *    turn GLL, VTG and ZDA ON, and turns the PMTKCHN channel status sentence off. Kept while the
 *    backup supply lasts (A11 p. 5: "When the power of device (module) is removed, any modified
 *    setting will be lost ... If the device (module) has backup power supply through VBACKUP or
 *    coin battery, it will be able to keep the modified setting until the backup power is
 *    exhausted").
 * 6. SiRF "$PSRF103,03,00,01,01*26": NMEA Reference Manual 1050-0042 rev 2.1 (December 2007),
 *    "103 - Query/Rate Control" p. 2-5, Tables 2-9 / 2-10: Msg 3 = GSV, Mode 0 = SetRate, Rate
 *    in seconds (1), CksumEnable 1; its example "$PSRF103,00,01,00,01*25" checks the checksum
 *    code. GSV alone, but "NMEA message settings are saved in battery-backed memory for each
 *    entry when the message is accepted": the receiver keeps it after power-off.
 * 7. Garmin "$PGRMO,GPGSV,1*23": GPS 18x Technical Specifications 190-00879-08 rev. F (January
 *    2024), 4.1.5 "Output Sentence Enable/Disable (PGRMO)" p. 15: "$PGRMO,<1>,<2>*hh", <1>
 *    "Target sentence description (for example, PGRMT, GPGSV, etc.)", <2> "1 = enable specified
 *    sentence". GSV alone. The section does not say whether it is kept; the same manual says of
 *    its other settings "Configuration parameters are stored in non-volatile memory and
 *    retained between power cycles" (4.1.3, 4.1.4), so the checkbox says it may be kept. Read
 *    for the GPS 18x only; whether a Garmin GLO takes it is NOT known.
 * 8. Airoha "$PAIR062,3,1*3C": Quectel LC29H Series & LC79H (AL) GNSS Protocol Specification
 *    V1.3 (2024-03-12), 2.4.13 "PAIR062: PAIR_COMMON_SET_NMEA_OUTPUT_RATE" p. 74-75: Type "3 =
 *    NMEA_SEN_GSV", OutputRate "N = Output message once every N position fix(es)" (some models
 *    "only 0 or 1": 1 is sent); its example "$PAIR062,0,3*3D" checks the checksum code. GSV
 *    alone. Held in RTC RAM (2.4.44 $PAIR513 "Saves the current configurations from RTC RAM to
 *    NVM", p. 104): it can outlive a power-off while the backup supply lasts; $PAIR513 is never
 *    sent.
 * 9. SkyTraq binary "A0 A1 00 07 64 3B 47 53 56 01 00 1C 0D 0A": Application Note AN0037
 *    "Binary Messages of SkyTraq Phoenix GNSS Receiver" ver 1.4.69 (March 26, 2025), "CONFIGURE
 *    NMEA STRING INTERVAL (ID: 0x64, SID: 0x3B)" p. 99: payload 64 3B, the NMEA string without
 *    talker ("GSV" = 47 53 56), Interval in seconds (01), Attributes "0: update to SRAM" (never
 *    1 = "SRAM & FLASH"); checksum = XOR of the payload bytes (p. 4-5); its example "A0 A1 00
 *    07 64 3B 47 47 41 01 01 1E 0D 0A" checks the checksum code. GSV alone, 14 bytes that are
 *    not text. SRAM is kept while the receiver's backup supply lasts. Older Venus receivers'
 *    0x08 command (whole list) was not read and is not sent.
 * 10. CASIC (Hangzhou Zhongke Microelectronics; ATGM33x and other China modules)
 *    "$PCAS03,,,,1,,,,,,,,,,,,,,*33": CASIC Multimode Satellite Navigation Receiver Protocol
 *    Specification V4.2.0.3 (2020.01.06), 1.6.4 "CAS03" p. 27: "$PCAS03,nGGA,nGLL,nGSA,nGSV,
 *    nRMC,nVTG,nZDA,nANT,nDHV,nLPS,res1,res2,nUTC,nGST,res3,res4,res5,nTIM*CS", "N (0~9) means
 *    output once every n times of positioning ... If the sentence is empty, the original
 *    configuration will be maintained": every field but nGSV is left empty, so GSV alone. Its
 *    example "$PCAS03,1,1,1,1,1,1,1,1,0,0,,,1,1,,,,1*33" checks the checksum code. Not
 *    saved: 1.6.1 "$PCAS00" "Save the current configuration information to FLASH" is never sent.
 * 11. ST Teseo "$PSTMSETPAR,1201,0x80000,1*74": UM2229 rev 5 "Teseo-LIV3 GNSS Module - Software
 *    manual", 10.3.1 "$PSTMSETPAR" p. 71-72 ("$PSTMSETPAR,<ConfigBlock><ID>,<param_value>[,
 *    <mode>]", mode "1: the parameter in the configuration block is the result of bit-to-bit
 *    'OR' between old value and the param_value. This is useful for bit mask setting"; "only
 *    the current configuration, stored in the RAM memory, can be written") and 12.14 "CDB-ID
 *    201 ... NMEA on UART message list" Table 208 p. 190 (bit 19, 0x80000, "$GPGSV Message").
 *    The OR form sets the GSV bit and leaves the rest of the list: GSV alone (R41 knew only the
 *    whole-mask $PSTMCFGMSGL, which is still not sent). Not saved: 2.2.1 p. 8 "Current
 *    Configuration will be lost when there is a power cycle"; $PSTMSAVEPAR is never sent. The
 *    manual's own example restarts the module after a change ("to guarantee that the change
 *    made is effective"): whether the message list changes without a restart is NOT known.
 * Holux (owner: "ensure holux works"): the OpenStreetMap wiki page "Holux" (read 2026-12-19)
 * lists "chipset: MTK MT3318" for the M-1000 and M-1200, "MTK3329" / "MTK MT3329" for the
 * M-241, M-1000C, M-1200E, RCV-3000 and GPSport 260, and "SiRFstar III" for the GR-213,
 * GPSlim236 and GPSlim240; PMTK314's document names MT3318 and MT3329 as supported chips. So
 * the MediaTek and SiRF choices are the ones for a Holux; nothing here was run on one.
 * Not found in a document read now, so not sent: Allystar, Broadcom, Techtotop, BDStar,
 * Septentrio (R41).
 * COMMANDS_MAX 16 writes (15 with every family on), at most BYTES_MAX 512 bytes in all (334
 * at the highest fix rate), queued at once into the link's bounded send queue (its own writer
 * thread sends them; nothing here waits, so no gap between them: a gap would need a sleep on
 * the receiver's reader thread). Never sent for any family: a save command, a reset, a baud
 * rate or port protocol change.
 * A receiver gets every checked family's command: the family is not known without an answer,
 * and gpsd sends several makers' proprietary sentences to every NMEA receiver it has not
 * identified (gpsd drivers/drivers.c, nmea_event_hook). Whether a given receiver ignores the
 * others' is not known: each family, and the whole request, can be turned off.
 */
public final class gsv_ask {

    public static final String ARG = "ask_gsv";

    /** Fixes must have arrived for this long on the link, without any GSV. */
    static final long ASK_AFTER_NS = 10_000_000_000L;
    /** GSV that starts within this of the request is written to the trace as its answer. */
    static final long STARTED_WITHIN_NS = 30_000_000_000L;
    /** Fixes in a row before the request: "a few of the receiver's own epochs". */
    static final int FIXES_MIN = 4;
    /** PUBX,40 rates are small integers; 50 Hz is above any receiver here. */
    static final int RATE_MAX = 50;
    /** One request: at most this many writes and bytes (a test holds commands() to both). */
    static final int COMMANDS_MAX = 16;
    static final int BYTES_MAX = 512;
    /** MediaTek PMTK314 rates are 0..5 fixes. */
    static final int MTK_RATE_MAX = 5;

    /** Per-family switch: ARG_PREFIX + id, on unless false (R42). Order = send order = bit number. */
    public static final String ARG_PREFIX = "ask_gsv_";
    public static final String[] FAMILIES = {"ublox", "hemisphere", "quectel", "unicore", "mtk", "sirf", "garmin", "airoha", "skytraq", "casic", "st"};
    public static final int UBLOX = 0, HEMISPHERE = 1, QUECTEL = 2, UNICORE = 3, MTK = 4, SIRF = 5, GARMIN = 6, AIROHA = 7, SKYTRAQ = 8, CASIC = 9, ST = 10;
    public static final String ARG_UBLOX = "ask_gsv_ublox", ARG_HEMISPHERE = "ask_gsv_hemisphere", ARG_QUECTEL = "ask_gsv_quectel",
            ARG_UNICORE = "ask_gsv_unicore", ARG_MTK = "ask_gsv_mtk", ARG_SIRF = "ask_gsv_sirf", ARG_GARMIN = "ask_gsv_garmin",
            ARG_AIROHA = "ask_gsv_airoha", ARG_SKYTRAQ = "ask_gsv_skytraq", ARG_CASIC = "ask_gsv_casic", ARG_ST = "ask_gsv_st";
    /** Hemisphere: one JASC per system's GSV (GNGSV gives GPGSV only). */
    static final String[] JASC_GSV = {"GPGSV", "GLGSV", "GAGSV", "GBGSV", "GQGSV"};

    public static final int NOTHING = 0, ASK = 1, STARTED = 2;

    /** One per session (the person's start to its stop); a reconnect keeps it. */
    public static final class state {
        boolean asked;
        long asked_ns;
        boolean gsv_seen;
        boolean started_told;
        /** the first usable fix of the current run of fixes on this link, 0 = none yet */
        long first_fix_ns;
        /** usable fixes in a row since then */
        long fixes;
        /** the interval between fixes measured for the request (elapsed / fixes), 0 = none */
        long gap_ns;
    }

    private gsv_ask() {
    }

    /** A new link of the same session: the wait starts again, what was asked stays asked. */
    public static void link_up(state s) {
        if (s != null) {
            s.first_fix_ns = 0;
            s.fixes = 0;
        }
    }

    /** Nothing more can happen in this session: the caller may skip the per-fix check. */
    public static boolean done(state s) {
        return s == null || (s.asked ? s.started_told || s.asked_ns == 0 : s.gsv_seen);
    }

    /** Any "<talker>_GSV_count" above 0 in the parser's state: the receiver sent a GSV on this link. */
    public static boolean has_gsv(Map<String, Object> params) {
        if (params == null)
            return false;
        for (Map.Entry<String, Object> e : params.entrySet()) {
            final String k = e.getKey();
            if (k != null && k.endsWith("_GSV_count") && e.getValue() instanceof Number && ((Number) e.getValue()).longValue() > 0)
                return true;
        }
        return false;
    }

    /**
     * Per position event of an NMEA receiver. ASK exactly once per session: the setting is on,
     * at least FIXES_MIN usable fixes in a row arrived over ASK_AFTER_NS or more on this link
     * and no GSV was seen in the session; `s.gap_ns` is then the interval between them (the
     * average over the run: two fixes in one Bluetooth read say nothing about the rate).
     * STARTED once, when GSV comes within STARTED_WITHIN_NS of the request.
     */
    public static int step(state s, boolean on, boolean usable_fix, boolean gsv_now, long now_ns) {
        if (s == null)
            return NOTHING;
        if (s.asked && s.asked_ns != 0 && now_ns - s.asked_ns > STARTED_WITHIN_NS) {
            s.asked_ns = 0; // no answer in time: nothing more to watch for (done)
            return NOTHING;
        }
        if (gsv_now) {
            final boolean answer = s.asked && s.asked_ns != 0 && !s.started_told && !s.gsv_seen && now_ns - s.asked_ns <= STARTED_WITHIN_NS;
            s.gsv_seen = true;
            if (answer) {
                s.started_told = true;
                return STARTED;
            }
            return NOTHING;
        }
        if (!on || s.asked || s.gsv_seen)
            return NOTHING;
        if (!usable_fix) {
            s.first_fix_ns = 0; // fixes must arrive without a break
            s.fixes = 0;
            return NOTHING;
        }
        if (s.first_fix_ns == 0 || now_ns < s.first_fix_ns) {
            s.first_fix_ns = now_ns;
            s.fixes = 1;
            return NOTHING;
        }
        s.fixes++;
        if (s.fixes < FIXES_MIN || now_ns - s.first_fix_ns < ASK_AFTER_NS)
            return NOTHING;
        s.gap_ns = (now_ns - s.first_fix_ns) / (s.fixes - 1);
        s.asked = true;
        s.asked_ns = now_ns;
        return ASK;
    }

    /** The request was not written (the link takes no writes, the write threw): no answer to wait for. */
    public static void not_sent(state s) {
        if (s != null)
            s.asked_ns = 0;
    }

    /** Fixes per second from the interval between them, 1..RATE_MAX: GSV about once a second. */
    public static int rate_of(long gap_ns) {
        if (gap_ns <= 0)
            return 1;
        final long r = Math.round(1e9 / gap_ns);
        return (int) Math.max(1, Math.min(RATE_MAX, r));
    }

    static String sentence(String body) {
        int c = 0;
        for (int i = 0; i < body.length(); i++)
            c ^= body.charAt(i);
        return "$" + body + "*" + String.format("%02X", c & 0xff) + "\r\n";
    }

    /**
     * Bit i set = family i is turned off. A family is off only when its arg says false (Boolean
     * or the text "false"); absent, null or anything else is on: the default, and old saved args.
     */
    public static int off_mask(Map<String, Object> args) {
        int off = 0;
        if (args == null)
            return 0;
        for (int i = 0; i < FAMILIES.length; i++) {
            final Object v = args.get(ARG_PREFIX + FAMILIES[i]);
            if (Boolean.FALSE.equals(v) || (v instanceof String && ((String) v).trim().equalsIgnoreCase("false")))
                off |= 1 << i;
        }
        return off;
    }

    static boolean family_on(int off, int i) {
        return (off & (1 << i)) == 0;
    }

    /** How many families a request with this mask asks. */
    public static int families_on(int off) {
        int n = 0;
        for (int i = 0; i < FAMILIES.length; i++)
            if (family_on(off, i))
                n++;
        return n;
    }

    static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    /** SkyTraq frame: A0 A1, length (2, big endian), payload, XOR of the payload, 0D 0A. */
    static byte[] skytraq(byte[] payload) {
        final byte[] o = new byte[payload.length + 7];
        o[0] = (byte) 0xA0;
        o[1] = (byte) 0xA1;
        o[2] = (byte) (payload.length >> 8);
        o[3] = (byte) payload.length;
        int c = 0;
        for (int i = 0; i < payload.length; i++) {
            o[4 + i] = payload[i];
            c ^= payload[i];
        }
        o[4 + payload.length] = (byte) c;
        o[5 + payload.length] = 0x0D;
        o[6 + payload.length] = 0x0A;
        return o;
    }

    /** Every family's sentences (see the class comment for each one's source). */
    public static List<byte[]> commands(long gap_ns) {
        return commands(gap_ns, 0);
    }

    /** The sentences of one request: only the families not turned off, in FAMILIES order. */
    public static List<byte[]> commands(long gap_ns, int off) {
        final int r = rate_of(gap_ns);
        final List<byte[]> out = new ArrayList<>();
        if (family_on(off, UBLOX))
            out.add(ascii(sentence("PUBX,40,GSV," + r + "," + r + "," + r + "," + r + "," + r + ",0")));
        if (family_on(off, HEMISPHERE))
            for (String m : JASC_GSV)
                out.add(ascii("$JASC," + m + ",1\r\n")); // no checksum: as documented
        if (family_on(off, QUECTEL))
            out.add(ascii(sentence("PQTMCFGMSGRATE,W,GSV,1")));
        if (family_on(off, UNICORE))
            out.add(ascii("GPGSV 1\r\n")); // Unicore plain text
        if (family_on(off, MTK)) // the whole list: GLL RMC VTG GGA GSA on, GSV once a second, ZDA on
            out.add(ascii(sentence("PMTK314,1,1,1,1,1," + Math.min(MTK_RATE_MAX, r) + ",0,0,0,0,0,0,0,0,0,0,0,1,0")));
        if (family_on(off, SIRF)) // GSV, set rate, every 1 s, with checksum
            out.add(ascii(sentence("PSRF103,03,00,01,01")));
        if (family_on(off, GARMIN))
            out.add(ascii(sentence("PGRMO,GPGSV,1")));
        if (family_on(off, AIROHA))
            out.add(ascii(sentence("PAIR062,3,1")));
        if (family_on(off, SKYTRAQ)) // 64 3B "GSV", every 1 s, attribute 0 = SRAM only
            out.add(skytraq(new byte[]{0x64, 0x3B, 'G', 'S', 'V', 0x01, 0x00}));
        if (family_on(off, CASIC)) // only nGSV filled: empty fields keep their configuration
            out.add(ascii(sentence("PCAS03,,,,1,,,,,,,,,,,,,,")));
        if (family_on(off, ST)) // CDB 201 |= 0x80000 (GSV) in the current (RAM) configuration
            out.add(ascii(sentence("PSTMSETPAR,1201,0x80000,1")));
        return out;
    }

    /** The trace line of a request: counts and the families' ids, never a sentence. */
    public static String asked_line(int off, int n) {
        final StringBuilder names = new StringBuilder();
        for (int i = 0; i < FAMILIES.length; i++)
            if (family_on(off, i))
                names.append(names.length() == 0 ? "" : " ").append(FAMILIES[i]);
        final int f = families_on(off);
        return "satellites: fixes arrive but no GSV, asked the receiver once for GSV output: " + f + (f == 1 ? " family, " : " families, ") + n
                + (n == 1 ? " command (" : " commands (") + names + ")";
    }

    public static final String NO_FAMILY_LINE = "satellites: fixes arrive but no GSV; not asked for GSV output: every receiver family is turned off in Settings";
    public static final String NOT_SENT_LINE = "satellites: fixes arrive but no GSV; not asked for GSV output: this link takes no writes";
    public static final String STARTED_LINE = "satellites: GSV started after the request";
}
