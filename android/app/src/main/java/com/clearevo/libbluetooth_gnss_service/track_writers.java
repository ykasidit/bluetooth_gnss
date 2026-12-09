package com.clearevo.libbluetooth_gnss_service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.regex.Pattern;

// Live track files (Dec 2026, WP12): GPX 1.1, GeoJSON (RFC 7946) and KML 2.2 written point by
// point. Pure: header / point / trailer text from a small state; the shell (track_files) writes
// each point and the trailer after it in one positioned write over the old trailer, so the file
// on disk is a whole document after every point. Every point is a line of its own whose shape
// is fixed (9 decimals for lat / lon, 3 for heights), so repair() can cut a torn end back to the
// last whole point after a power loss and close the document again.
public final class track_writers {

    private track_writers() {
    }

    public static final int GPX = 0, GEOJSON = 1, KML = 2;
    public static final int N = 3;
    // <stamp>_track.gpx ...; track_rules.RECORDED knows them
    public static final String[] SUFFIX = {"_track.gpx", "_track.geojson", "_track.kml"};
    public static final String[] ARG = {"rec_gpx", "rec_geojson", "rec_kml"};
    public static final String[] LABEL = {"GPX", "GeoJSON", "KML"};

    /** One fix as recorded: NaN / 0 = not known, left out. */
    public static final class pt {
        public final double lat, lon, alt, hdop, vdop, acc_h, acc_v, speed_m_s, course;
        public final long time_ms;
        public final int sats, seg;

        public pt(double lat, double lon, double alt, long time_ms, double hdop, double vdop, double acc_h, double acc_v, int sats,
                  double speed_m_s, double course, int seg) {
            this.lat = lat;
            this.lon = lon;
            this.alt = alt;
            this.time_ms = time_ms;
            this.hdop = hdop;
            this.vdop = vdop;
            this.acc_h = acc_h;
            this.acc_v = acc_v;
            this.sats = sats;
            this.speed_m_s = speed_m_s;
            this.course = course;
            this.seg = seg;
        }
    }

    /** The writer's state: which segment is open and how many points it has. */
    public static final class state {
        public final int fmt;
        public final boolean speed, accuracy; // GPX: speed and course; satellites, DOP, accuracy
        int seg = -1; // the open segment's number, -1 = none open
        long in_seg;
        public long points;

        state(int fmt, boolean speed, boolean accuracy) {
            this.fmt = fmt;
            this.speed = speed;
            this.accuracy = accuracy;
        }
    }

    public static state start(int fmt, boolean speed, boolean accuracy) {
        if (fmt < 0 || fmt >= N)
            throw new IllegalArgumentException("format " + fmt);
        return new state(fmt, speed, accuracy);
    }

    static final String XML_DECL = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n";
    static final String CREATOR = "Bluetooth GNSS";

    public static String xml_escape(String s) {
        final StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            switch (c) {
            case '&':
                b.append("&amp;");
                break;
            case '<':
                b.append("&lt;");
                break;
            case '>':
                b.append("&gt;");
                break;
            case '"':
                b.append("&quot;");
                break;
            case '\'':
                b.append("&apos;");
                break;
            default:
                if (c >= 0x20 || c == '\t' || c == '\n' || c == '\r')
                    b.append(c); // other control characters are not allowed in XML 1.0
            }
        }
        return b.toString();
    }

    public static String json_escape(String s) {
        final StringBuilder b = new StringBuilder(s.length() + 2);
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c == '"' || c == '\\')
                b.append('\\').append(c);
            else if (c < 0x20)
                b.append(String.format(Locale.US, "\\u%04x", (int) c));
            else
                b.append(c);
        }
        return b.toString();
    }

    /** The document's start; [name] is the recording's own name (the file's stamp). */
    public static String header(state s, String name) {
        switch (s.fmt) {
        case GPX:
            return XML_DECL + "<gpx version=\"1.1\" creator=\"" + CREATOR + "\" xmlns=\"http://www.topografix.com/GPX/1/1\""
                    + " xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\""
                    + " xmlns:gpxtpx=\"http://www.garmin.com/xmlschemas/TrackPointExtension/v2\""
                    + " xmlns:bgnss=\"https://github.com/ykasidit/bluetooth_gnss\""
                    + " xsi:schemaLocation=\"http://www.topografix.com/GPX/1/1 http://www.topografix.com/GPX/1/1/gpx.xsd\">\n"
                    + "<metadata><name>" + xml_escape(name) + "</name></metadata>\n<trk>\n<name>" + xml_escape(name) + "</name>\n";
        case GEOJSON:
            return "{\"type\":\"FeatureCollection\",\"name\":\"" + json_escape(name) + "\",\"features\":[\n";
        default:
            return XML_DECL + "<kml xmlns=\"http://www.opengis.net/kml/2.2\">\n<Document>\n<name>" + xml_escape(name) + "</name>\n"
                    + "<Style id=\"track\"><LineStyle><color>ff0000ff</color><width>3</width></LineStyle></Style>\n";
        }
    }

    /** A fixed-point decimal, trailing zeros cut (xsd:decimal has no exponent). */
    public static String dec(double v, int places) {
        final String s = BigDecimal.valueOf(v).setScale(places, RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString();
        return "-0".equals(s) ? "0" : s;
    }

    /** Exactly [places] decimals: the fixed shape repair() recognises. */
    public static String fixed(double v, int places) {
        final String s = BigDecimal.valueOf(v).setScale(places, RoundingMode.HALF_EVEN).toPlainString();
        return s.startsWith("-") && s.matches("-0\\.0*") ? s.substring(1) : s;
    }

    static final DateTimeFormatter ISO = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).withZone(ZoneOffset.UTC);

    static boolean known(double v) {
        return !Double.isNaN(v) && !Double.isInfinite(v);
    }

    static boolean pos(double v) {
        return known(v) && v > 0;
    }

    // 0001-01-01 .. 9999-12-31: what the four-digit year of ISO 8601 / xsd:dateTime holds here
    static boolean time_ok(long ms) {
        return ms > 0 && ms < 253402300800000L;
    }

    /** A position this writer takes: finite, in range. Anything else is not written. */
    public static boolean usable(pt p) {
        return p != null && known(p.lat) && known(p.lon) && Math.abs(p.lat) <= 90 && Math.abs(p.lon) <= 180;
    }

    static String gpx_pt(state s, pt p) {
        final StringBuilder b = new StringBuilder(200);
        b.append("<trkpt lat=\"").append(fixed(p.lat, 9)).append("\" lon=\"").append(fixed(p.lon, 9)).append("\">");
        if (known(p.alt))
            b.append("<ele>").append(fixed(p.alt, 3)).append("</ele>");
        if (time_ok(p.time_ms))
            b.append("<time>").append(ISO.format(Instant.ofEpochMilli(p.time_ms))).append("</time>");
        if (s.accuracy) {
            if (p.sats > 0)
                b.append("<sat>").append(p.sats).append("</sat>");
            if (pos(p.hdop))
                b.append("<hdop>").append(dec(p.hdop, 2)).append("</hdop>");
            if (pos(p.vdop))
                b.append("<vdop>").append(dec(p.vdop, 2)).append("</vdop>");
        }
        final boolean spd = s.speed && known(p.speed_m_s) && p.speed_m_s >= 0;
        final boolean crs = s.speed && known(p.course) && p.course >= 0 && p.course <= 360;
        final boolean acc = s.accuracy && (pos(p.acc_h) || pos(p.acc_v));
        if (spd || crs || acc) {
            b.append("<extensions>");
            if (spd || crs) {
                b.append("<gpxtpx:TrackPointExtension>");
                if (spd)
                    b.append("<gpxtpx:speed>").append(dec(p.speed_m_s, 3)).append("</gpxtpx:speed>");
                if (crs)
                    b.append("<gpxtpx:course>").append(dec(p.course % 360, 2)).append("</gpxtpx:course>");
                b.append("</gpxtpx:TrackPointExtension>");
            }
            if (s.accuracy && pos(p.acc_h))
                b.append("<bgnss:hacc>").append(dec(p.acc_h, 3)).append("</bgnss:hacc>");
            if (s.accuracy && pos(p.acc_v))
                b.append("<bgnss:vacc>").append(dec(p.acc_v, 3)).append("</bgnss:vacc>");
            b.append("</extensions>");
        }
        return b.append("</trkpt>").toString();
    }

    static String json_pos(pt p) {
        return "[" + fixed(p.lon, 9) + "," + fixed(p.lat, 9) + (known(p.alt) ? "," + fixed(p.alt, 3) : "") + "]";
    }

    static String kml_tuple(pt p) {
        return fixed(p.lon, 9) + "," + fixed(p.lat, 9) + (known(p.alt) ? "," + fixed(p.alt, 3) : "");
    }

    static String json_type(long n) {
        return n >= 2 ? "LineString" : "MultiPoint"; // RFC 7946: a LineString has two or more positions
    }

    static String seg_close(state s) {
        switch (s.fmt) {
        case GPX:
            return "</trkseg>\n";
        case GEOJSON:
            return "],\"type\":\"" + json_type(s.in_seg) + "\"}}\n";
        default:
            return "</coordinates>\n</LineString>\n</Placemark>\n";
        }
    }

    static String seg_open(state s, pt p, boolean first_feature) {
        final String t = time_ok(p.time_ms) ? ISO.format(Instant.ofEpochMilli(p.time_ms)) : null;
        switch (s.fmt) {
        case GPX:
            return "<trkseg>\n";
        case GEOJSON:
            return (first_feature ? "" : ",") + "{\"type\":\"Feature\",\"properties\":{\"segment\":" + p.seg
                    + (t != null ? ",\"start\":\"" + t + "\"" : "") + "},\"geometry\":{\"coordinates\":[\n";
        default:
            return "<Placemark>\n<name>Segment " + p.seg + "</name>\n" + (t != null ? "<TimeSpan><begin>" + t + "</begin></TimeSpan>\n" : "")
                    + "<styleUrl>#track</styleUrl>\n<LineString>\n<tessellate>1</tessellate>\n<coordinates>\n";
        }
    }

    /** The text that adds [p] (and opens or changes its segment); "" when it is not usable. */
    public static String point(state s, pt p) {
        if (!usable(p))
            return "";
        final StringBuilder b = new StringBuilder(256);
        if (p.seg != s.seg || s.seg < 0) {
            final boolean first = s.points == 0;
            if (s.seg >= 0)
                b.append(seg_close(s));
            b.append(seg_open(s, p, first));
            s.seg = p.seg;
            s.in_seg = 0;
        }
        switch (s.fmt) {
        case GPX:
            b.append(gpx_pt(s, p)).append('\n');
            break;
        case GEOJSON:
            b.append(s.in_seg > 0 ? "," : "").append(json_pos(p)).append('\n');
            break;
        default:
            b.append(kml_tuple(p)).append('\n');
        }
        s.in_seg++;
        s.points++;
        return b.toString();
    }

    /** What closes the document after the points so far. */
    public static String trailer(state s) {
        final String open = s.seg >= 0 ? seg_close(s) : "";
        switch (s.fmt) {
        case GPX:
            return open + "</trk>\n</gpx>\n";
        case GEOJSON:
            return open + "]}\n";
        default:
            return open + "</Document>\n</kml>\n";
        }
    }

    static String trailer_after_point(int fmt, boolean geojson_more_than_one) {
        final state s = new state(fmt, true, true);
        s.seg = 1;
        s.in_seg = geojson_more_than_one ? 2 : 1;
        return trailer(s);
    }

    // a whole point line as point() writes it
    static final String LL = "-?\\d{1,3}\\.\\d{9}";
    static final String H = "-?\\d+\\.\\d{3}";
    static final Pattern[] POINT_LINE = {
            Pattern.compile("<trkpt lat=\"" + LL + "\" lon=\"" + LL + "\">.*</trkpt>"),
            Pattern.compile(",?\\[" + LL + "," + LL + "(," + H + ")?\\]"),
            Pattern.compile(LL + "," + LL + "(," + H + ")?"),
    };

    /** How far repair reads back from the end. A point line is a few hundred bytes. */
    public static final int REPAIR_WINDOW = 64 * 1024;

    public static final class repair_plan {
        public final long cut;
        public final byte[] add;

        repair_plan(long cut, byte[] add) {
            this.cut = cut;
            this.add = add;
        }
    }

    /**
     * The end of a file this writer made, [tail] = its last bytes from [tail_start] (the whole
     * file when tail_start is 0): where to cut and what to write there so it is a whole document
     * again, or null when it already is one or cannot be repaired from this window. The cut is
     * at the end of the last whole point line; the trailer closes that point's segment.
     */
    public static repair_plan repair(int fmt, String name, byte[] tail, long tail_start) {
        final String t = new String(tail, StandardCharsets.ISO_8859_1); // byte offsets = char offsets
        int from = 0;
        if (tail_start > 0) {
            from = t.indexOf('\n') + 1; // the first line is cut by the window
            if (from == 0)
                return null;
        }
        int best_end = -1;
        boolean more = false;
        int i = from;
        while (i < t.length()) {
            final int nl = t.indexOf('\n', i);
            if (nl < 0)
                break; // an unfinished last line: never a whole point
            final String line = t.substring(i, nl);
            if (POINT_LINE[fmt].matcher(line).matches()) {
                best_end = nl;
                more = line.startsWith(",");
            }
            i = nl + 1;
        }
        final String add;
        final long cut;
        if (best_end >= 0) {
            cut = tail_start + best_end + 1; // the point line with its line end
            add = trailer_after_point(fmt, more);
        } else if (tail_start == 0) {
            final state s = new state(fmt, true, true);
            cut = 0;
            add = header(s, name) + trailer(s);
        } else {
            return null;
        }
        final byte[] add_b = add.getBytes(StandardCharsets.UTF_8);
        final long rest = tail_start + tail.length - cut;
        if (rest == add_b.length) {
            boolean same = true;
            final int off = (int) (cut - tail_start);
            for (int k = 0; k < add_b.length && same; k++)
                same = tail[off + k] == add_b[k];
            if (same)
                return null; // whole
        }
        return new repair_plan(cut, add_b);
    }
}
