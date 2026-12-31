package com.clearevo.libbluetooth_gnss_service;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

// Texts a person reads in notifications and toasts, in the language chosen in Settings > Look and language
// (the app sends it with set_app_lang; kept here so a boot start uses it too). The service keeps
// and logs its texts in English; translation happens only where a text is shown.
public final class ui_text {
    private ui_text() {
    }

    public static final String AUTO = "auto";
    public static final String EN = "en";
    public static final String JA = "ja";
    public static final String CN = "zh-CN"; // Simplified
    public static final String TW = "zh-TW"; // Traditional, Taiwan
    public static final String HK = "zh-HK"; // Traditional, Hong Kong
    static final String PREFS = "bluetooth_gnss_ui";
    static final String KEY_LANG = "app_lang";

    private static volatile String s_lang = EN;

    // the choice, or for "auto" the phone's language when we have it
    public static String resolve(String pref, String phone_tag) {
        if (EN.equals(pref) || TABLES.containsKey(pref))
            return pref;
        // the first of the phone's languages the app has, as the screen does
        for (final String t : (phone_tag == null ? "" : phone_tag).split(",")) {
            final String l = lang_of_tag(t);
            if (!l.isEmpty())
                return l;
        }
        return EN;
    }

    // the app's language for one of the phone's ("zh-Hant-TW", "yue-HK"), or "": the same rule as the screen's i18n-logic.js langOfTag
    public static String lang_of_tag(String tag) {
        final List<String> p = Arrays.asList(tag.toLowerCase(Locale.ROOT).split("[-_]"));
        final String l = p.get(0);
        if (JA.equals(l) || EN.equals(l))
            return l;
        if (!"zh".equals(l) && !"yue".equals(l) && !"cmn".equals(l))
            return "";
        if (p.contains("hans") || p.contains("cn") && !p.contains("hant"))
            return CN;
        if (p.contains("hk") || p.contains("mo") || "yue".equals(l))
            return HK;
        return p.contains("tw") || p.contains("hant") ? TW : CN;
    }

    public static String lang() {
        return s_lang;
    }

    public static void set_lang(String pref) {
        s_lang = resolve(pref, phone_tags());
    }

    // the phone's languages in the person's order, comma separated
    public static String phone_tags() {
        try {
            return android.os.LocaleList.getDefault().toLanguageTags();
        } catch (RuntimeException e) {
            return Locale.getDefault().toLanguageTag(); // a unit test's android.jar has no list
        }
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

    // the stored choice, "auto" when there is none
    public static String choice(Context ctx) {
        final String c = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_LANG, AUTO);
        return c == null ? AUTO : c;
    }

    public static String t(String en) {
        return t_in(s_lang, en);
    }

    // a key of the table, or a key whose {placeholders} match the whole text; else the text as it came
    public static String t_in(String lang, String en) {
        final table tb = TABLES.get(lang);
        if (en == null || tb == null)
            return en;
        final String whole = tb.exact.get(en);
        if (whole != null)
            return whole;
        for (final pat p : tb.patterns) {
            final Matcher m = p.re.matcher(en);
            if (!m.matches())
                continue;
            String out = p.text;
            for (int i = 0; i < p.names.size(); i++) {
                final String a = m.group(i + 1);
                // one level: "your receiver" or an alarm's own words inside a sentence
                final String ta = p.nests ? t_in(lang, a) : tb.exact.get(a);
                out = out.replace("{" + p.names.get(i) + "}", ta != null ? ta : a);
            }
            return out;
        }
        return en;
    }

    // the alarm notification's text: "Since 10:00:01, comes and goes (3 times); also: X (silenced)"
    public static String alarm_text(String s) {
        return alarm_text_in(s_lang, s);
    }

    static String alarm_text_in(String lang, String s) {
        final table tb = TABLES.get(lang);
        if (s == null || tb == null)
            return s;
        boolean silenced = false;
        if (s.endsWith(" (silenced)")) {
            silenced = true;
            s = s.substring(0, s.length() - " (silenced)".length());
        }
        final String[] parts = s.split("; also: ", -1);
        final StringBuilder b = new StringBuilder();
        final Matcher m = SINCE.matcher(parts[0]);
        if (m.matches()) {
            b.append(tb.alarm[0].replace("{t}", String.valueOf(m.group(1))));
            if (m.group(2) != null)
                b.append(tb.alarm[1].replace("{n}", m.group(2)));
        } else {
            b.append(t_in(lang, parts[0]));
        }
        for (int i = 1; i < parts.length; i++)
            b.append(tb.alarm[2]).append(t_in(lang, parts[i]));
        if (silenced)
            b.append(tb.alarm[3]);
        return b.toString();
    }

    private static final Pattern SINCE = Pattern.compile("^Since (.+?)(?:, comes and goes \\((\\d+) times\\))?$", Pattern.DOTALL);

    static final class pat {
        final Pattern re;
        final List<String> names;
        final String text;
        final boolean nests; // its {text} is another sentence of the table (R5-A1)

        pat(Pattern re, List<String> names, String text, boolean nests) {
            this.re = re;
            this.names = names;
            this.text = text;
            this.nests = nests;
        }
    }

    private static final Pattern PH = Pattern.compile("\\{([a-zA-Z0-9_]+)\\}");

    // one language's words; alarm: since {t} / comes and goes {n} / also / silenced
    static final class table {
        final Map<String, String> exact = new HashMap<>();
        final List<pat> patterns = new ArrayList<>();
        final String[] alarm;

        // col: the column of this language in the rows, whose first is the English
        table(String[][] rows, int col, String... alarm) {
            this.alarm = alarm;
            int n_nest = 0;
            for (final String[] kv : rows)
                n_nest = add(this, kv[0], kv[col], n_nest);
        }
    }

    static final Map<String, table> TABLES = new HashMap<>();

    // placeholders that stand for one number
    static final java.util.Set<String> WORDS = new java.util.HashSet<>(java.util.Arrays.asList("s", "n", "m", "v", "secs", "tries"));

    static {
        TABLES.put(JA, new table(ui_text_ja.PAIRS, 1, "{t} から", "、断続的に発生 ({n} 回)", "。ほかに: ", " (消音中)"));
        TABLES.put(CN, new table(ui_text_zh.ROWS, 1, "自 {t} 起", "，时有时无（{n} 次）", "；另有：", "（已静音）"));
        TABLES.put(TW, new table(ui_text_zh.ROWS, 2, "自 {t} 起", "，時有時無（{n} 次）", "；另有：", "（已靜音）"));
        TABLES.put(HK, new table(ui_text_zh.ROWS, 3, "自 {t} 起", "，時有時無（{n} 次）", "；另有：", "（已靜音）"));
    }

    // one row into the table; answers how many sentences around another one there are
    private static int add(table tb, String en, String text, int n_nest) {
        final Matcher m = PH.matcher(en);
        if (!m.find()) {
            tb.exact.put(en, text);
            return n_nest;
        }
        final List<String> names = new ArrayList<>();
        final StringBuilder re = new StringBuilder("^");
        int at = 0;
        m.reset();
        while (m.find()) {
            final String name = String.valueOf(m.group(1));
            // a count or a number is one word: "for {s} s" must not take "10 s: cleared after 42"
            re.append(Pattern.quote(en.substring(at, m.start()))).append(WORDS.contains(name) ? "(\\S+?)" : "(.+?)");
            names.add(name);
            at = m.end();
        }
        re.append(Pattern.quote(en.substring(at))).append("$");
        final boolean nests = names.contains("text");
        final pat np = new pat(Pattern.compile(re.toString(), Pattern.DOTALL), names, text, nests);
        if (!nests) {
            tb.patterns.add(np);
            return n_nest;
        }
        tb.patterns.add(n_nest, np); // a sentence around another one is tried first
        return n_nest + 1;
    }
}
