package com.clearevo.libbluetooth_gnss_service;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Texts a person reads in notifications and toasts, in the language chosen in Settings > Look
// (the app sends it with set_app_lang; kept here so a boot start uses it too). The service keeps
// and logs its texts in English; translation happens only where a text is shown.
public final class ui_text {
    private ui_text() {
    }

    public static final String AUTO = "auto";
    public static final String EN = "en";
    public static final String JA = "ja";
    static final String PREFS = "bluetooth_gnss_ui";
    static final String KEY_LANG = "app_lang";

    private static volatile String s_lang = EN;

    // the choice, or for "auto" the phone's language when we have it
    public static String resolve(String pref, String phone_lang) {
        if (EN.equals(pref) || JA.equals(pref))
            return pref;
        return JA.equals(phone_lang) ? JA : EN;
    }

    public static String lang() {
        return s_lang;
    }

    public static void set_lang(String pref) {
        s_lang = resolve(pref, Locale.getDefault().getLanguage());
    }

    // MainActivity: the person's choice, kept for a service started at boot
    public static void save(Context ctx, String pref) {
        set_lang(pref);
        try {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_LANG, pref).apply();
        } catch (Throwable ignored) {
        }
    }

    public static void load(Context ctx) {
        try {
            final SharedPreferences p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            set_lang(p.getString(KEY_LANG, AUTO));
        } catch (Throwable ignored) {
        }
    }

    public static String t(String en) {
        return t_in(s_lang, en);
    }

    // a key of the table, or a key whose {placeholders} match the whole text; else the text as it came
    public static String t_in(String lang, String en) {
        if (en == null || !JA.equals(lang))
            return en;
        final String whole = EXACT.get(en);
        if (whole != null)
            return whole;
        for (final pat p : PATTERNS) {
            final Matcher m = p.re.matcher(en);
            if (!m.matches())
                continue;
            String out = p.ja;
            for (int i = 0; i < p.names.size(); i++) {
                final String a = m.group(i + 1);
                // one level: "your receiver" or an alarm's own words inside a sentence
                final String ta = p.nests ? t_in(lang, a) : EXACT.get(a);
                out = out.replace("{" + p.names.get(i) + "}", ta != null ? ta : a);
            }
            return out;
        }
        return en;
    }

    // the alarm notification's text: "Since 10:00:01, comes and goes (3 times); also: X (silenced)"
    public static String alarm_text(String s) {
        if (s == null || !JA.equals(s_lang))
            return s;
        return alarm_text_ja(s);
    }

    static String alarm_text_ja(String s) {
        boolean silenced = false;
        if (s.endsWith(" (silenced)")) {
            silenced = true;
            s = s.substring(0, s.length() - " (silenced)".length());
        }
        final String[] parts = s.split("; also: ", -1);
        final StringBuilder b = new StringBuilder();
        final Matcher m = SINCE.matcher(parts[0]);
        if (m.matches()) {
            b.append(m.group(1)).append(" から");
            if (m.group(2) != null)
                b.append("、断続的に発生 (").append(m.group(2)).append(" 回)");
        } else {
            b.append(t_in(JA, parts[0]));
        }
        for (int i = 1; i < parts.length; i++)
            b.append("。ほかに: ").append(t_in(JA, parts[i]));
        if (silenced)
            b.append(" (消音中)");
        return b.toString();
    }

    private static final Pattern SINCE = Pattern.compile("^Since (.+?)(?:, comes and goes \\((\\d+) times\\))?$", Pattern.DOTALL);

    static final class pat {
        final Pattern re;
        final List<String> names;
        final String ja;
        final boolean nests; // its {text} is another sentence of the table (R5-A1)

        pat(Pattern re, List<String> names, String ja, boolean nests) {
            this.re = re;
            this.names = names;
            this.ja = ja;
            this.nests = nests;
        }
    }

    private static final Pattern PH = Pattern.compile("\\{([a-zA-Z0-9_]+)\\}");
    static final Map<String, String> EXACT = new HashMap<>();
    static final List<pat> PATTERNS = new ArrayList<>();

    // placeholders that stand for one number
    static final java.util.Set<String> WORDS = new java.util.HashSet<>(java.util.Arrays.asList("s", "n", "m", "v", "secs", "tries"));

    static {
        int n_nest = 0;
        for (final String[] kv : ui_text_ja.PAIRS) {
            final Matcher m = PH.matcher(kv[0]);
            if (!m.find()) {
                EXACT.put(kv[0], kv[1]);
                continue;
            }
            final List<String> names = new ArrayList<>();
            final StringBuilder re = new StringBuilder("^");
            int at = 0;
            m.reset();
            while (m.find()) {
                // a count or a number is one word: "for {s} s" must not take "10 s: cleared after 42"
                re.append(Pattern.quote(kv[0].substring(at, m.start()))).append(WORDS.contains(m.group(1)) ? "(\\S+?)" : "(.+?)");
                names.add(m.group(1));
                at = m.end();
            }
            re.append(Pattern.quote(kv[0].substring(at))).append("$");
            final boolean nests = names.contains("text");
            final pat np = new pat(Pattern.compile(re.toString(), Pattern.DOTALL), names, kv[1], nests);
            if (nests)
                PATTERNS.add(n_nest++, np); // a sentence around another one is tried first
            else
                PATTERNS.add(np);
        }
    }
}
