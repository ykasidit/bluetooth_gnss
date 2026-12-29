package com.clearevo.batray;

import org.json.JSONArray;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// When to alert about a battery, pure (BatRay's page, alerts-logic.js: the same six rules and limits). A rule fires
// after its condition held for hold_s, again every REPEAT_S while it lasts, and says once when it is over. A rule about
// a reading is judged only on a fresh one; the "no data" rule speaks for the gap.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
public final class alert_logic {
    private alert_logic() {
    }

    public static final class rule {
        public final String id;
        public final double value;
        public final int hold_s;
        public final boolean urgent;

        rule(String id, double value, int hold_s, boolean urgent) {
            this.id = id;
            this.value = value;
            this.hold_s = hold_s;
            this.urgent = urgent;
        }
    }

    static final int REPEAT_S = 1800, FRESH_S = 120, SILENT_S = 300, DAY_FROM_H = 9, DAY_TO_H = 15;
    static final rule[] RULES = {
            new rule("soc_low", 40, 300, false), new rule("soc_critical", 25, 120, true), new rule("no_charge", 1, 1800, false),
            new rule("cell_spread", 0.10, 600, false), new rule("silent", SILENT_S, 0, true), new rule("bms_alarm", 0, 10, true),
    };
    static final double FULL_SOC = 95;
    /** Bits of the BMS's fault line that are news, not faults: "fully charged", the GPS module, the password reminder. */
    static final long NOT_FAULTS = 1L << 4 | 1L << 18 | 1L << 19 | 1L << 28;
    static final String[] FAULTS = {"Wire resistance", "MOSFET too hot", "Cell count differs from the settings", "", "Battery is fully charged",
            "Battery voltage too high", "Charge current too high", "Short circuit while charging", "Too hot to charge", "Too cold to charge",
            "Coprocessor communication error", "Cell voltage too low", "Battery voltage too low", "Discharge current too high",
            "Short circuit while discharging", "Too hot to discharge", "Charging switch fault", "Discharging switch fault", "GPS disconnected",
            "Change the BMS password (a reminder)", "Discharge switch-on failed", "Battery too hot", "Temperature sensor fault", "Parallel module fault",
            "Short circuit release failed", "Discharge current too high (level 2)", "Discharge current too high (level 3)", "Too cold to discharge",
            "GPS remote lock", "", "", ""};

    /** What is known of one battery now. age_s = since its last reading (since the watch began when there was none). */
    public static final class sample {
        final double soc, current, spread; // NaN = not known
        final long errors, age_s;

        sample(double soc, double current, double spread, long errors, long age_s) {
            this.soc = soc;
            this.current = current;
            this.spread = spread;
            this.errors = errors;
            this.age_s = age_s;
        }
    }

    public static sample sample_of(@Nullable JSONObject r, long age_s) {
        if (r == null)
            return new sample(Double.NaN, Double.NaN, Double.NaN, 0, age_s);
        return new sample(r.optDouble("soc"), r.optDouble("current"), r.optDouble("cellDelta"), r.optLong("errors"), age_s);
    }

    static final class held {
        long since = -1, fired = -1, last = -1;
    }

    /** Which rules hold, per battery; owned by the watch loop. */
    public static final class state {
        final Map<String, held> m = new HashMap<>();
    }

    public static final class event {
        public final String rule, pack, text;
        public final boolean over, urgent;

        event(String rule, String pack, String text, boolean over, boolean urgent) {
            this.rule = rule;
            this.pack = pack;
            this.text = text;
            this.over = over;
            this.urgent = urgent;
        }
    }

    static boolean holds(rule r, sample s, double hour) {
        switch (r.id) {
            case "soc_low":
            case "soc_critical":
                return s.soc < r.value; // false for NaN
            case "no_charge":
                return hour >= DAY_FROM_H && hour < DAY_TO_H && !(s.soc >= FULL_SOC) && s.current < r.value;
            case "cell_spread":
                return s.spread > r.value;
            case "silent":
                return s.age_s > r.value;
            default:
                return (s.errors & ~NOT_FAULTS) != 0;
        }
    }

    /** One look at one battery. now_s = monotonic seconds, hour = local time of day. off = the rules switched off. */
    public static List<event> tick(state st, String key, String name, sample s, long now_s, double hour, List<String> off) {
        final List<event> out = new ArrayList<>();
        for (final rule r : RULES) {
            final held h = st.m.computeIfAbsent(key + "|" + r.id, (k) -> new held());
            final boolean silent = r.id.equals("silent");
            if (!silent && s.age_s > FRESH_S && !off.contains(r.id)) {
                // a weak link's gaps do not start a hold again (it would never fire); a gap that is itself told does
                if (h.fired < 0 && s.age_s > SILENT_S)
                    h.since = -1;
                continue;
            }
            if (off.contains(r.id) || !holds(r, s, hour)) {
                if (h.fired >= 0 && !off.contains(r.id))
                    out.add(new event(r.id, name, over_text(r, s), true, false));
                h.since = h.fired = h.last = -1;
                continue;
            }
            if (h.since < 0)
                h.since = now_s;
            if (h.fired < 0 ? now_s - h.since >= r.hold_s : now_s - h.last >= REPEAT_S) {
                if (h.fired < 0)
                    h.fired = now_s;
                h.last = now_s;
                out.add(new event(r.id, name, text(r, s), false, r.urgent));
            }
        }
        return out;
    }

    /** The rules that have fired and still hold, as the screen lists them. */
    public static JSONArray active(state st, String key) {
        final JSONArray a = new JSONArray();
        for (final rule r : RULES) {
            final held h = st.m.get(key + "|" + r.id);
            if (h != null && h.fired >= 0)
                a.put(r.id);
        }
        return a;
    }

    public static void forget(state st, String key) {
        st.m.keySet().removeIf((k) -> k.startsWith(key + "|"));
    }

    static String text(rule r, sample s) {
        switch (r.id) {
            case "soc_low":
                return "Battery low: " + num(s.soc, 0) + " %";
            case "soc_critical":
                return "Battery very low: " + num(s.soc, 0) + " %";
            case "no_charge":
                return "Not charging in daylight: " + num(s.current, 1) + " A at " + num(s.soc, 0) + " %";
            case "cell_spread":
                return "Cells differ by " + num(s.spread * 1000, 0) + " mV";
            case "silent":
                return "No reading for " + s.age_s / 60 + " min";
            default:
                return "BMS alarm: " + faults(s.errors & ~NOT_FAULTS);
        }
    }

    static String over_text(rule r, sample s) {
        switch (r.id) {
            case "silent":
                return "Readings are back";
            case "bms_alarm":
                return "The BMS alarm is over";
            case "no_charge":
                return "Charging again, or evening: " + num(s.current, 1) + " A";
            case "cell_spread":
                return "Cells differ by " + num(s.spread * 1000, 0) + " mV again";
            default:
                return "Battery back at " + num(s.soc, 0) + " %";
        }
    }

    public static String faults(long bits) {
        final StringBuilder b = new StringBuilder();
        for (int i = 0; i < 32; i++)
            if ((bits >>> i & 1) != 0)
                b.append(b.length() == 0 ? "" : ", ").append(FAULTS[i].isEmpty() ? "bit " + i : FAULTS[i]);
        return b.toString();
    }

    static String num(double v, int digits) {
        return Double.isNaN(v) ? "-" : String.format(Locale.US, "%." + digits + "f", v);
    }

    // ---- the phone itself: a watcher off its charger dies silently some hours later ----
    public static @Nullable String phone(int was_pct, boolean was_on, int pct, boolean on) {
        if (!on && pct <= 20 && (was_on || was_pct > 20)) // the page's order: low says more than unplugged
            return "The phone's battery is low: " + pct + " %";
        if (was_on && !on)
            return "The phone is off its charger (" + pct + " %)";
        if (!was_on && on)
            return "The phone is charging again (" + pct + " %)";
        return null;
    }
}
