package com.clearevo.libbluetooth_gnss_service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Alarms (WP3, Dec 2026): what the person set in Settings > Alarms, judged once a second by the
 * service's watch loop, so an alarm also fires with the app's screen closed. Pure: the inputs are
 * plain values, the outcome is the lines for the trace, whether to sound / vibrate now and the
 * alarms to show. alarm_shell is the Android side (tone, vibration, notification).
 *
 * Each alarm: its condition must hold for its hold time to start; it ends after its clear time
 * without the condition. An alarm that starts again within FLAP_NS of its end comes and goes:
 * it is counted (no new sound, no new line except at 10, 100, ...), stays shown, and ends only
 * after FLAP_NS clear; if it holds FLAP_NS it alerts again (as note_fix_state counts a flapping fix).
 */
public final class alarm_rules {
    private alarm_rules() {
    }

    // ---- ids, in display order ----
    public static final String LINK = "link";
    public static final String NOFIX = "nofix";
    public static final String RTK_LOST = "rtk_lost";
    public static final String RTK_NOTFIXED = "rtk_notfixed";
    public static final String NTRIP_DOWN = "ntrip_down";
    public static final String CORR_AGE = "corr_age";
    public static final String ACC = "accuracy";
    public static final String PDOP = "pdop";
    public static final String SATS = "sats";
    static final String[] IDS = {LINK, NOFIX, RTK_LOST, RTK_NOTFIXED, NTRIP_DOWN, CORR_AGE, ACC, PDOP, SATS};

    // ---- connect / set_alarms args (Dart lib/alarm_logic.dart uses the same keys) ----
    public static final String K_LINK = "alarm_link";
    public static final String K_NOFIX_S = "alarm_nofix_s";
    public static final String K_RTK_LOST = "alarm_rtk_lost";
    public static final String K_RTK_NOTFIXED_S = "alarm_rtk_notfixed_s";
    public static final String K_NTRIP_DOWN_S = "alarm_ntrip_down_s";
    public static final String K_CORR_AGE_S = "alarm_corr_age_s";
    public static final String K_ACC_M = "alarm_acc_m";
    public static final String K_PDOP = "alarm_pdop";
    public static final String K_SATS_MIN = "alarm_sats_min";
    public static final String K_SOUND = "alarm_sound";
    public static final String K_VIBRATE = "alarm_vibrate";
    public static final String K_NOTIFY = "alarm_notify";
    public static final String K_REPEAT = "alarm_repeat";
    public static final String K_FEET = "alarm_feet"; // the person's length unit, for the accuracy alarm's words
    public static final String K_LEN_UNIT = "alarm_len_unit"; // which: metric, feet, ft_in, us_ft (WP15); K_FEET when absent
    public static final String[] ARGS = {K_LINK, K_NOFIX_S, K_RTK_LOST, K_RTK_NOTFIXED_S, K_NTRIP_DOWN_S, K_CORR_AGE_S, K_ACC_M, K_PDOP,
            K_SATS_MIN, K_SOUND, K_VIBRATE, K_NOTIFY, K_REPEAT, K_FEET, K_LEN_UNIT};

    // ---- bounds and times (stated) ----
    static final int SECS_MAX = 3600;
    static final double ACC_MAX_M = 1000;
    static final double PDOP_MAX = 100;
    static final int SATS_MAX = 64;
    public static final long VALUE_HOLD_NS = 2_000_000_000L;  // a value alarm: over the threshold this long
    public static final long CLEAR_NS = 5_000_000_000L;       // ended after this long without its condition
    public static final long FLAP_NS = 60_000_000_000L;       // starts again within this of its end = comes and goes
    public static final long REPEAT_NS = 15_000_000_000L;     // "repeat while it lasts": sound / vibrate this often
    public static final long VALS_STALE_NS = 30_000_000_000L; // receiver values older than this are unknown
    public static final long LINE_EPISODE_NS = 600_000_000_000L; // the trace: starts within 10 min of an end are counted

    /** What the person set; 0 / false = that alarm is off. Immutable. */
    public static final class cfg {
        public final boolean link, rtk_lost, sound, vibrate, notify, repeat, feet;
        public final int nofix_s, rtk_notfixed_s, ntrip_down_s, corr_age_s, sats_min;
        public final double acc_m, pdop;
        public final String len; // metric, feet, ft_in, us_ft

        public cfg(boolean link, int nofix_s, boolean rtk_lost, int rtk_notfixed_s, int ntrip_down_s, int corr_age_s, double acc_m,
                   double pdop, int sats_min, boolean sound, boolean vibrate, boolean notify, boolean repeat) {
            this(link, nofix_s, rtk_lost, rtk_notfixed_s, ntrip_down_s, corr_age_s, acc_m, pdop, sats_min, sound, vibrate, notify, repeat, false);
        }

        public cfg(boolean link, int nofix_s, boolean rtk_lost, int rtk_notfixed_s, int ntrip_down_s, int corr_age_s, double acc_m,
                   double pdop, int sats_min, boolean sound, boolean vibrate, boolean notify, boolean repeat, boolean feet) {
            this(link, nofix_s, rtk_lost, rtk_notfixed_s, ntrip_down_s, corr_age_s, acc_m, pdop, sats_min, sound, vibrate, notify, repeat,
                    feet ? LEN_FEET : LEN_METRIC);
        }

        public cfg(boolean link, int nofix_s, boolean rtk_lost, int rtk_notfixed_s, int ntrip_down_s, int corr_age_s, double acc_m,
                   double pdop, int sats_min, boolean sound, boolean vibrate, boolean notify, boolean repeat, String len) {
            this.len = len;
            this.feet = !LEN_METRIC.equals(len);
            this.link = link;
            this.nofix_s = nofix_s;
            this.rtk_lost = rtk_lost;
            this.rtk_notfixed_s = rtk_notfixed_s;
            this.ntrip_down_s = ntrip_down_s;
            this.corr_age_s = corr_age_s;
            this.acc_m = acc_m;
            this.pdop = pdop;
            this.sats_min = sats_min;
            this.sound = sound;
            this.vibrate = vibrate;
            this.notify = notify;
            this.repeat = repeat;
        }
    }

    public static final cfg OFF = new cfg(false, 0, false, 0, 0, 0, 0, 0, 0, false, false, false, false);

    static boolean arg_bool(Map<String, ?> a, String k) {
        final Object v = a == null ? null : a.get(k);
        if (v instanceof Boolean)
            return (Boolean) v;
        return v != null && "true".equalsIgnoreCase(v.toString().trim());
    }

    // a number from Dart (Integer / Double), Gson (Double) or Tasker (String); garbage, NaN or out of range = 0 (off)
    static double arg_num(Map<String, ?> a, String k, double max) {
        final Object v = a == null ? null : a.get(k);
        double d;
        if (v instanceof Number) {
            d = ((Number) v).doubleValue();
        } else if (v != null) {
            try {
                d = Double.parseDouble(v.toString().trim());
            } catch (NumberFormatException e) {
                return 0;
            }
        } else {
            return 0;
        }
        return Double.isFinite(d) && d > 0 && d <= max ? d : 0;
    }

    /** The alarm settings from connect / set_alarms args; missing or bad values are off. */
    public static cfg from_args(Map<String, ?> a) {
        return new cfg(arg_bool(a, K_LINK), (int) arg_num(a, K_NOFIX_S, SECS_MAX), arg_bool(a, K_RTK_LOST),
                (int) arg_num(a, K_RTK_NOTFIXED_S, SECS_MAX), (int) arg_num(a, K_NTRIP_DOWN_S, SECS_MAX),
                (int) arg_num(a, K_CORR_AGE_S, SECS_MAX), arg_num(a, K_ACC_M, ACC_MAX_M), arg_num(a, K_PDOP, PDOP_MAX),
                (int) arg_num(a, K_SATS_MIN, SATS_MAX), arg_bool(a, K_SOUND), arg_bool(a, K_VIBRATE), arg_bool(a, K_NOTIFY),
                arg_bool(a, K_REPEAT), len_unit_of(a));
    }

    static boolean on(cfg c, String id) {
        if (c == null)
            return false;
        switch (id) {
            case LINK: return c.link;
            case NOFIX: return c.nofix_s > 0;
            case RTK_LOST: return c.rtk_lost;
            case RTK_NOTFIXED: return c.rtk_notfixed_s > 0;
            case NTRIP_DOWN: return c.ntrip_down_s > 0;
            case CORR_AGE: return c.corr_age_s > 0;
            case ACC: return c.acc_m > 0;
            case PDOP: return c.pdop > 0;
            case SATS: return c.sats_min > 0;
            default: return false;
        }
    }

    static String num(double d) {
        if (d == Math.rint(d))
            return Long.toString((long) d);
        String s = String.format(Locale.ROOT, "%.2f", d);
        while (s.endsWith("0"))
            s = s.substring(0, s.length() - 1);
        return s;
    }

    static final double M_PER_FT = 0.3048;
    static final double M_PER_US_FT = 1200.0 / 3937.0; // US survey foot
    static final double M_PER_IN = 0.0254;

    public static final String LEN_METRIC = "metric";
    public static final String LEN_FEET = "feet";
    public static final String LEN_FT_IN = "ft_in";
    public static final String LEN_US_FT = "us_ft";

    // the unit the app sent; an old app (or Tasker) sends only alarm_feet; anything else is metric
    static String len_unit_of(Map<String, ?> a) {
        final Object v = a == null ? null : a.get(K_LEN_UNIT);
        final String s = v == null ? "" : v.toString().trim();
        if (LEN_FEET.equals(s) || LEN_FT_IN.equals(s) || LEN_US_FT.equals(s) || LEN_METRIC.equals(s))
            return s;
        return arg_bool(a, K_FEET) ? LEN_FEET : LEN_METRIC;
    }

    // as Dart feetInchesText(m, 2): inches to one decimal, rounded as a whole (never 12.0)
    static String feet_inches(double m) {
        final long total = Math.round(Math.abs(m) / M_PER_IN * 10);
        return (total / 120) + "' " + String.format(Locale.ROOT, "%.1f", (total % 120) / 10.0) + "\"";
    }

    static String us_feet(double m) {
        final double ft = m / M_PER_US_FT;
        return String.format(Locale.ROOT, ft < 1 ? "%.2f" : "%.1f", ft);
    }

    static String acc_words(cfg c) {
        switch (c.len == null ? LEN_METRIC : c.len) {
            case LEN_FEET: return feet(c.acc_m) + " ft";
            case LEN_FT_IN: return feet_inches(c.acc_m);
            case LEN_US_FT: return us_feet(c.acc_m) + " ftUS";
            default: return num(c.acc_m) + " m";
        }
    }

    // as Settings > Alarms shows the threshold (Dart accLabel): two decimals below 1 ft, else one
    static String feet(double m) {
        final double ft = m / M_PER_FT;
        return String.format(Locale.ROOT, ft < 1 ? "%.2f" : "%.1f", ft);
    }

    /** The alarm's words on screen, in the notification and the trace. */
    public static String text(cfg c, String id) {
        switch (id) {
            case LINK: return "Receiver link lost";
            case NOFIX: return "No position sent for " + c.nofix_s + " s";
            case RTK_LOST: return "RTK fixed lost";
            case RTK_NOTFIXED: return "Not RTK fixed for " + c.rtk_notfixed_s + " s";
            case NTRIP_DOWN: return "Corrections stream down for " + c.ntrip_down_s + " s";
            case CORR_AGE: return "Corrections older than " + c.corr_age_s + " s";
            case ACC: return "Accuracy worse than " + acc_words(c);
            case PDOP: return "PDOP above " + num(c.pdop);
            case SATS: return "Fewer than " + c.sats_min + " satellites used";
            default: return id;
        }
    }

    /** The settings for the trace (written once per change): numbers and switches only. */
    public static String cfg_text(cfg c) {
        final List<String> on = new ArrayList<>();
        for (String id : IDS)
            if (on(c, id))
                on.add(text(c, id));
        if (on.isEmpty())
            return "alarms: all off";
        return "alarms: " + String.join(", ", on) + " | sound " + (c.sound ? "on" : "off") + ", vibration " + (c.vibrate ? "on" : "off")
                + ", notification " + (c.notify ? "on" : "off") + ", " + (c.repeat ? "repeat while it lasts" : "once");
    }

    /** The receiver's values at its last position event (NaN / -1 / null = unknown). Immutable. */
    public static final class vals {
        public final long at_ns;
        public final String quality; // status_readouts.fix_label words, null = unknown
        public final double acc_h, pdop, diff_age;
        public final int sats;

        public vals(long at_ns, String quality, double acc_h, double pdop, double diff_age, int sats) {
            this.at_ns = at_ns;
            this.quality = quality;
            this.acc_h = acc_h;
            this.pdop = pdop;
            this.diff_age = diff_age;
            this.sats = sats;
        }
    }

    static double num_of(Object v) {
        return v instanceof Number ? ((Number) v).doubleValue() : Double.NaN;
    }

    /**
     * One position event's map -> the values the alarms read. Missing keys stay unknown.
     * sats_fallback: the fix's satellites used (-1 = none) when the map has no n_sats (no mock set).
     */
    public static vals vals_from(Map<String, Object> p, int sats_fallback, long now_ns) {
        if (p == null)
            return new vals(now_ns, null, Double.NaN, Double.NaN, Double.NaN, -1);
        Object q = p.get("ANY_fix_quality");
        if (!(q instanceof Number) && !(q instanceof String && !((String) q).isEmpty()))
            q = p.get("fix_quality");
        double pdop = num_of(p.get("ANY_pdop"));
        if (Double.isNaN(pdop))
            pdop = num_of(p.get("pdop"));
        final Object s = p.get("n_sats");
        // 0 is how the fix path says "no count" (HNR-PVT alone, RMC without GGA / GSA): unknown.
        // But a count the receiver itself gave as 0 is a count (R21-B2): a dead-reckoning fix has
        // valid position (GGA quality 6) while its GGA says 00 satellites
        int sats = s instanceof Number && ((Number) s).doubleValue() > 0 ? ((Number) s).intValue() : sats_fallback;
        if (sats < 0 || (sats == 0 && !(p.get("n_sats_used") instanceof Number)))
            sats = -1;
        return new vals(now_ns, status_readouts.fix_label(q), num_of(p.get("accuracy_h_m")), pdop, num_of(p.get("diff_age_s")), sats);
    }

    /** One tick's inputs, read by the shell from the service. Immutable. */
    public static final class inputs {
        final long now_ns;
        final int session, stop, silence; // bumped by the person's start, the person's stop, Silence
        final boolean link_up, live, ended_by_loss;
        final long link_up_ns, last_pos_ns;     // 0 = none
        final boolean ntrip_wanted, ntrip_up;
        final double ntrip_last_data_s;          // NaN = unknown
        final vals v;                            // null = none this session

        public inputs(long now_ns, int session, int stop, int silence, boolean link_up, long link_up_ns, boolean live, boolean ended_by_loss,
                      long last_pos_ns, boolean ntrip_wanted, boolean ntrip_up, double ntrip_last_data_s, vals v) {
            this.now_ns = now_ns;
            this.session = session;
            this.stop = stop;
            this.silence = silence;
            this.link_up = link_up;
            this.link_up_ns = link_up_ns;
            this.live = live;
            this.ended_by_loss = ended_by_loss;
            this.last_pos_ns = last_pos_ns;
            this.ntrip_wanted = ntrip_wanted;
            this.ntrip_up = ntrip_up;
            this.ntrip_last_data_s = ntrip_last_data_s;
            this.v = v;
        }
    }

    /** One alarm's life, owned by the watch loop. */
    static final class one {
        boolean shown;
        long cond_since;  // 0 = condition not true now
        long false_since; // shown, condition gone since (0 = it holds)
        long since;       // what "since when" says (when the condition began)
        long last_end;    // 0 = never ended
        long last_alert;
        long flaps;
        boolean flapping;
        String text;
        // the trace's episode: from a written start until the alarm was not shown for LINE_EPISODE_NS;
        // inside it only the first end and the first "comes and goes" are written, further starts counted
        long hidden_since;  // when it was last ended (0 = never)
        long ep_count;      // starts counted, not written, in this episode
        boolean told_end, told_flap, told_flap_end;
    }

    /** All alarms' state, owned by the watch loop. */
    static final long EPOCH_GAP_MAX_NS = 30_000_000_000L; // a longer gap between position events is a stop

    public static final class state {
        final one[] a = new one[IDS.length];
        boolean started; // gens adopted
        int session, stop, silence;
        boolean had_link;      // the link came up in this session
        long link_down_ns;     // when it went down (0 = up or never)
        boolean seen_fixed;    // RTK fixed seen in this session
        long last_fixed_ns;
        long ntrip_down_ns;    // when the stream was first seen down (0 = up)
        boolean silenced;      // the person silenced the alarms shown now
        long last_sound;       // the last alert of any alarm: "repeat" is every REPEAT_NS, not per alarm
        String cfg_told;
        long epoch_ns, epoch_gap_ns; // the last position event and the gap before it (0 = not known)
        List<item> view = Collections.emptyList();

        public state() {
            for (int i = 0; i < a.length; i++)
                a[i] = new one();
        }
    }

    /** One shown alarm. Immutable. */
    public static final class item {
        public final String id, text;
        public final long since_ns, flaps;
        public final boolean flapping;

        item(String id, String text, long since_ns, long flaps, boolean flapping) {
            this.id = id;
            this.text = text;
            this.since_ns = since_ns;
            this.flaps = flaps;
            this.flapping = flapping;
        }
    }

    /** What one tick asks of the shell. */
    public static final class outcome {
        public final List<String> lines = new ArrayList<>();
        public boolean alert;        // sound / vibrate now (as cfg says)
        public boolean changed;      // the shown set changed: update or cancel the notification
        public String ended;         // the last ending's words ("Receiver link back after 42 s"), null = none
        public boolean quiet_end;    // ended by the person or a new session: no "cleared" notification
        public List<item> view = Collections.emptyList();
    }

    static String secs(long ns) {
        return Long.toString(Math.max(0, Math.round(ns / 1e9)));
    }

    static boolean repeat_due(long n) {
        long p = 10;
        while (p < n)
            p *= 10;
        return p == n;
    }

    static boolean fresh(inputs in) {
        return in.link_up && in.v != null && in.now_ns - in.v.at_ns <= VALS_STALE_NS;
    }

    static final long HOLD_NONE = 0;

    // the condition of one alarm now: [0] = 1 holds, 0 does not, 2 cannot be known (link down, no
    // fresh value: an alarm that ends so did not clear, R5-A2), [1] = since (ns), [2] = hold, [3] = clear time
    static long[] cond(cfg c, state s, inputs in, String id) {
        final long now = in.now_ns;
        boolean holds = false, known = true;
        long since = now, hold = VALUE_HOLD_NS, clear = CLEAR_NS;
        switch (id) {
            case LINK:
                holds = s.had_link && !in.link_up && (in.live || in.ended_by_loss);
                since = s.link_down_ns != 0 ? s.link_down_ns : now;
                hold = HOLD_NONE;
                clear = 0; // the link is back: said at once
                break;
            case NOFIX: {
                final long from = Math.max(in.link_up_ns, in.last_pos_ns);
                // never under the receiver's own interval and a second (R30-B4): a fix every 10 s
                // that arrives a little late is not "no position for 10 s"
                holds = in.link_up && now - from >= Math.max(c.nofix_s * 1_000_000_000L, s.epoch_gap_ns == 0 ? 0 : s.epoch_gap_ns + 1_000_000_000L);
                known = in.link_up;
                since = from;
                hold = HOLD_NONE;
                break;
            }
            case RTK_LOST:
                holds = s.seen_fixed && fresh(in) && in.v.quality != null && !"RTK fixed".equals(in.v.quality);
                known = fresh(in) && in.v.quality != null;
                break;
            case RTK_NOTFIXED: {
                final long from = Math.max(in.link_up_ns, s.last_fixed_ns);
                holds = in.link_up && now - from >= c.rtk_notfixed_s * 1_000_000_000L;
                known = in.link_up;
                since = from;
                hold = HOLD_NONE;
                break;
            }
            case NTRIP_DOWN: {
                final long from = Math.max(in.link_up_ns, s.ntrip_down_ns);
                holds = in.link_up && in.ntrip_wanted && !in.ntrip_up && s.ntrip_down_ns != 0
                        && now - from >= c.ntrip_down_s * 1_000_000_000L;
                known = in.link_up;
                since = from;
                hold = HOLD_NONE;
                break;
            }
            case CORR_AGE: {
                final double age = corr_age(in);
                holds = !Double.isNaN(age) && age > c.corr_age_s;
                known = !Double.isNaN(age);
                break;
            }
            case ACC:
                holds = fresh(in) && !Double.isNaN(in.v.acc_h) && in.v.acc_h > c.acc_m;
                known = fresh(in) && !Double.isNaN(in.v.acc_h);
                break;
            case PDOP:
                holds = fresh(in) && !Double.isNaN(in.v.pdop) && in.v.pdop > c.pdop;
                known = fresh(in) && !Double.isNaN(in.v.pdop);
                break;
            case SATS:
                holds = fresh(in) && in.v.sats >= 0 && in.v.sats < c.sats_min;
                known = fresh(in) && in.v.sats >= 0;
                break;
            default:
                break;
        }
        return new long[]{holds ? 1 : known ? 0 : 2, since, hold, clear};
    }

    /** Age of the corrections: the receiver's own (GGA field 13), else the stream's last data while it is up. */
    static double corr_age(inputs in) {
        if (fresh(in) && Double.isFinite(in.v.diff_age))
            return in.v.diff_age;
        if (in.link_up && in.ntrip_wanted && in.ntrip_up && Double.isFinite(in.ntrip_last_data_s))
            return in.ntrip_last_data_s;
        return Double.NaN;
    }

    // the measured value at a start, for the trace (never a position)
    static String now_value(inputs in, String id) {
        switch (id) {
            case RTK_LOST: return in.v == null || in.v.quality == null ? "" : " (now " + in.v.quality + ")";
            case CORR_AGE: return " (now " + num(Math.round(corr_age(in) * 10) / 10.0) + " s)";
            case ACC: return in.v == null ? "" : " (now " + num(Math.round(in.v.acc_h * 100) / 100.0) + " m)";
            case PDOP: return in.v == null ? "" : " (now " + num(Math.round(in.v.pdop * 100) / 100.0) + ")";
            case SATS: return in.v == null ? "" : " (now " + in.v.sats + ")";
            default: return "";
        }
    }

    static String end_words(String id, String text, long lasted_ns) {
        if (LINK.equals(id))
            return "Receiver link back after " + secs(lasted_ns) + " s";
        return text + ": cleared after " + secs(lasted_ns) + " s";
    }

    // a start inside the trace's episode: counted, written at 10, 100, ...
    static void ep_counted(one x, outcome o) {
        x.ep_count++;
        if (repeat_due(x.ep_count))
            o.lines.add("alarm: " + x.text + " started again " + x.ep_count + " times within " + (LINE_EPISODE_NS / 60_000_000_000L)
                    + " min of its end (counted)");
    }

    static void end_all_quietly(state s, outcome o, String why) {
        boolean any = false;
        for (one x : s.a) {
            if (x.shown)
                any = true;
            x.shown = false;
            x.cond_since = 0;
            x.false_since = 0;
            x.last_end = 0;
            x.flaps = 0;
            x.flapping = false;
            x.hidden_since = 0; // a new session's alarms are written in full
            x.ep_count = 0;
        }
        s.had_link = false;
        s.link_down_ns = 0;
        s.seen_fixed = false;
        s.last_fixed_ns = 0;
        s.ntrip_down_ns = 0;
        s.silenced = false;
        if (any) {
            o.lines.add("alarm: all cleared, " + why);
            o.changed = true;
            o.quiet_end = true;
        }
    }

    /** One tick of the watch loop. c null = all off. */
    public static outcome step(state s, cfg c, inputs in) {
        final outcome o = new outcome();
        final cfg cf = c == null ? OFF : c;
        final long now = in.now_ns;
        final String told = cfg_text(cf);
        if (!told.equals(s.cfg_told)) {
            if (s.cfg_told != null || !told.equals(cfg_text(OFF))) // not "all off" at every start
                o.lines.add(told);
            s.cfg_told = told;
        }
        if (!s.started) {
            s.started = true;
            s.session = in.session;
            s.stop = in.stop;
            s.silence = in.silence;
        }
        if (in.session != s.session) {
            s.session = in.session;
            s.epoch_ns = 0;
            s.epoch_gap_ns = 0;
            end_all_quietly(s, o, "a new session");
        }
        if (in.stop != s.stop) {
            s.stop = in.stop;
            end_all_quietly(s, o, "stopped by the person");
        }
        if (in.silence != s.silence) {
            s.silence = in.silence;
            boolean any = false;
            for (one x : s.a)
                any |= x.shown;
            if (any) {
                s.silenced = true;
                o.lines.add("alarm: silenced by the person until a new alarm starts");
            }
        }
        // session facts the conditions read
        if (in.v != null && in.v.at_ns != s.epoch_ns) {
            final long g = in.v.at_ns - s.epoch_ns;

            if (s.epoch_ns != 0 && g > 0 && g <= EPOCH_GAP_MAX_NS)
                s.epoch_gap_ns = g;
            s.epoch_ns = in.v.at_ns;
        }
        if (in.link_up) {
            s.had_link = true;
            s.link_down_ns = 0;
        } else if (s.had_link && s.link_down_ns == 0) {
            s.link_down_ns = now;
        }
        if (fresh(in) && "RTK fixed".equals(in.v.quality)) {
            s.seen_fixed = true;
            s.last_fixed_ns = Math.max(s.last_fixed_ns, in.v.at_ns);
        }
        if (in.link_up && in.ntrip_wanted && !in.ntrip_up) {
            if (s.ntrip_down_ns == 0)
                s.ntrip_down_ns = now;
        } else {
            s.ntrip_down_ns = 0;
        }

        for (int i = 0; i < IDS.length; i++) {
            final String id = IDS[i];
            final one x = s.a[i];
            final boolean enabled = on(cf, id);
            if (!enabled) {
                if (x.shown) {
                    o.lines.add("alarm: " + x.text + " - switched off");
                    o.changed = true;
                }
                x.shown = false;
                x.cond_since = 0;
                x.false_since = 0;
                x.flapping = false;
                x.flaps = 0;
                continue;
            }
            final long[] cd = cond(cf, s, in, id);
            final boolean holds = cd[0] == 1;
            if (holds) {
                if (x.cond_since == 0)
                    x.cond_since = now;
                if (x.shown && !text(cf, id).equals(x.text)) {
                    x.text = text(cf, id); // the unit or threshold was changed while it is shown
                    o.changed = true;
                }
                if (x.shown && x.false_since != 0) {
                    x.false_since = 0;
                    if (x.flapping) { // back while shown: one more change, counted
                        x.flaps++;
                        if (repeat_due(x.flaps))
                            o.lines.add("alarm: " + x.text + " comes and goes (" + x.flaps + " times)");
                    }
                }
                if (!x.shown && now - x.cond_since >= cd[2]) {
                    x.shown = true;
                    x.false_since = 0;
                    x.text = text(cf, id);
                    x.since = cd[1];
                    o.changed = true;
                    final boolean in_episode = x.hidden_since != 0 && now - x.hidden_since < LINE_EPISODE_NS;
                    if (!in_episode) {
                        final String counted = x.ep_count > 0 ? "; " + x.ep_count + " starts in its last episode were counted" : "";
                        x.ep_count = 0;
                        x.told_end = x.told_flap = x.told_flap_end = false;
                        x.last_end = 0;
                        x.flapping = false;
                        x.flaps = 0;
                        x.last_alert = now;
                        s.silenced = false; // a new alarm is heard
                        o.alert = true;
                        o.lines.add("alarm: " + x.text + " - started" + now_value(in, id) + counted);
                    } else if (x.last_end != 0 && now - x.last_end < FLAP_NS) {
                        x.flapping = true;
                        x.flaps++;
                        if (!x.told_flap) {
                            x.told_flap = true;
                            o.lines.add("alarm: " + x.text + " comes and goes (" + x.flaps + " times), counted until it holds or stays clear for "
                                    + secs(FLAP_NS) + " s");
                        } else {
                            ep_counted(x, o);
                        }
                    } else {
                        x.flapping = false;
                        x.flaps = 0;
                        x.last_alert = now;
                        s.silenced = false; // a new alarm is heard
                        o.alert = true;
                        ep_counted(x, o);
                    }
                } else if (x.shown && x.flapping && now - x.cond_since >= FLAP_NS) {
                    x.flapping = false; // it holds: a real alarm again
                    x.last_alert = now;
                    o.alert |= !s.silenced;
                    o.lines.add("alarm: " + x.text + " - holds for " + secs(FLAP_NS) + " s after " + x.flaps + " changes" + now_value(in, id));
                } else if (x.shown && !x.flapping && cf.repeat && !s.silenced && now - x.last_alert >= REPEAT_NS
                        && now - s.last_sound >= REPEAT_NS) {
                    x.last_alert = now;
                    o.alert = true; // no line: a repeat is the same alarm
                }
            } else {
                x.cond_since = 0;
                if (x.shown) {
                    if (x.false_since == 0)
                        x.false_since = now;
                    final long end_after = x.flapping ? FLAP_NS : cd[3];
                    if (now - x.false_since >= end_after) {
                        x.shown = false;
                        x.last_end = now;
                        x.hidden_since = now;
                        o.changed = true;
                        final long lasted = x.false_since - x.since;
                        if (cd[0] == 2) {
                            // not cleared: no "Alarm cleared" notice for a value nobody knows
                            if (!x.told_end)
                                o.lines.add("alarm: " + x.text + " - ended after " + secs(lasted)
                                        + " s: no longer known (no fix, no fresh value or the link is down)");
                            x.told_end = true;
                            if (x.flapping)
                                x.last_end = 0;
                        } else if (x.flapping) {
                            o.ended = x.text + ": clear for " + secs(FLAP_NS) + " s after " + x.flaps + " changes";
                            if (!x.told_flap_end)
                                o.lines.add("alarm: " + o.ended);
                            x.told_flap_end = true;
                            x.last_end = 0; // the flapping is over: a next start alerts
                        } else {
                            o.ended = end_words(id, x.text, lasted);
                            if (!x.told_end)
                                o.lines.add("alarm: " + o.ended);
                            x.told_end = true;
                        }
                        x.flapping = false;
                        x.flaps = 0;
                        x.false_since = 0;
                    }
                }
            }
        }
        if (o.alert)
            s.last_sound = now;
        boolean any = false;
        for (one x : s.a)
            any |= x.shown;
        if (!any)
            s.silenced = false;
        if (o.changed || s.view.size() != count_shown(s))
            s.view = view(s);
        o.view = s.view;
        return o;
    }

    static int count_shown(state s) {
        int n = 0;
        for (one x : s.a)
            if (x.shown)
                n++;
        return n;
    }

    static List<item> view(state s) {
        final List<item> v = new ArrayList<>();
        for (int i = 0; i < IDS.length; i++) {
            final one x = s.a[i];
            if (x.shown)
                v.add(new item(IDS[i], x.text, x.since, x.flaps, x.flapping));
        }
        return Collections.unmodifiableList(v);
    }

    /** Whether the alarms shown now are silenced (Silence was pressed). */
    public static boolean silenced(state s) {
        return s.silenced;
    }

    /** The alarm notification's title and text, or null when none is shown (cancel it). */
    public static String[] notice(List<item> v, long now_ns, long now_ms, java.time.ZoneId zone, boolean silenced) {
        if (v == null || v.isEmpty())
            return null;
        final item first = v.get(0);
        final StringBuilder b = new StringBuilder("Since " + clock(first.since_ns, now_ns, now_ms, zone));
        if (first.flapping)
            b.append(", comes and goes (").append(first.flaps).append(" times)");
        for (int i = 1; i < v.size(); i++)
            b.append("; also: ").append(v.get(i).text);
        if (silenced)
            b.append(" (silenced)");
        return new String[]{"Alarm: " + first.text, b.toString()};
    }

    static final java.time.format.DateTimeFormatter CLOCK = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT);

    /** A monotonic time as the wall clock it was. */
    public static long wall_ms(long t_ns, long now_ns, long now_ms) {
        return now_ms - Math.max(0, (now_ns - t_ns) / 1_000_000L);
    }

    static String clock(long t_ns, long now_ns, long now_ms, java.time.ZoneId zone) {
        return CLOCK.format(java.time.Instant.ofEpochMilli(wall_ms(t_ns, now_ns, now_ms)).atZone(zone));
    }
}
