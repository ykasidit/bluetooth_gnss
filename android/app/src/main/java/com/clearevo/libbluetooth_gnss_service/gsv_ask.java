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
 * What is sent (R41) is only a command that changes the GSV message alone, in the receiver's
 * current (RAM) configuration, and is documented by its maker; each document was read for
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
 * COMMANDS_MAX 8 writes, at most BYTES_MAX 256 bytes in all, queued at once into the link's
 * bounded send queue (its own writer thread sends them; nothing here waits, so no gap between
 * them: a gap would need a sleep on the receiver's reader thread).
 * Not sent, with the reason:
 * - MediaTek $PMTK314 sets every sentence's rate in one command (it could turn others off).
 * - SiRF $PSRF103 (NMEA Reference Manual 1050-0042 rev 2.1, "103 Query/Rate Control") is per
 *   message, but "NMEA message settings are saved in battery-backed memory": it outlives the
 *   session.
 * - Airoha $PAIR062,3,<rate> (Quectel LC29H / LC79H GNSS Protocol Specification V1.3, 2.4.13)
 *   is per sentence type, but the same document's 2.4.44 $PAIR513 "Saves the current
 *   configurations from RTC RAM to NVM": the setting lives in RTC (battery-backed) RAM and can
 *   outlive the session, as SiRF's.
 * - ST Teseo (UM2229 Teseo-LIV3 software manual, 10.3.8 $PSTMCFGMSGL and $PSTMSETPAR): the
 *   message list is one bit mask for all sentences ("listlow", "listhigh"); no per-message
 *   form, and writing the mask without knowing it would turn other sentences off.
 * - Septentrio: no document read now that shows a single-message, unsaved form (sno sets a
 *   stream's whole list and needs the port's name).
 * - Garmin $PGRMO: not verified that it leaves the stored configuration alone.
 * A receiver gets every sentence above: the family is not known without an answer, and gpsd
 * sends several makers' proprietary sentences to every NMEA receiver it has not identified
 * (gpsd drivers/drivers.c, nmea_event_hook). Whether a given receiver ignores the others'
 * is not known: the setting can be turned off.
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
    static final int COMMANDS_MAX = 8;
    static final int BYTES_MAX = 256;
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

    /** The sentences of one request (see the class comment for each one's source). */
    public static List<byte[]> commands(long gap_ns) {
        final int r = rate_of(gap_ns);
        final List<byte[]> out = new ArrayList<>();
        out.add(sentence("PUBX,40,GSV," + r + "," + r + "," + r + "," + r + "," + r + ",0").getBytes(StandardCharsets.US_ASCII));
        for (String m : JASC_GSV)
            out.add(("$JASC," + m + ",1\r\n").getBytes(StandardCharsets.US_ASCII)); // no checksum: as documented
        out.add(sentence("PQTMCFGMSGRATE,W,GSV,1").getBytes(StandardCharsets.US_ASCII));
        out.add("GPGSV 1\r\n".getBytes(StandardCharsets.US_ASCII)); // Unicore plain text
        return out;
    }

    public static String asked_line(int n) {
        return "satellites: fixes arrive but no GSV, asked the receiver once for GSV output (" + n + (n == 1 ? " command)" : " commands)");
    }

    public static final String NOT_SENT_LINE = "satellites: fixes arrive but no GSV; not asked for GSV output: this link takes no writes";
    public static final String STARTED_LINE = "satellites: GSV started after the request";
}
