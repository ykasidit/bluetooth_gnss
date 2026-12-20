package com.clearevo.bluetooth_gnss;

import org.jspecify.annotations.Nullable;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Settings > Settings file > "Load from a link" for the web screen (settings_fetch): the rules of
 * lib/settings_link.dart / settings_file.dart, pure. Https only, every hop https and without a name or
 * password, status 200 only, a byte cap, strict UTF-8.
 */
public final class settings_fetch_logic {
    private settings_fetch_logic() {
    }

    public static final int URL_MAX = 2048; // settingsUrlMax
    public static final int BYTES_MAX = 1024 * 1024; // settingsFileMaxBytes
    public static final int TIMEOUT_MS_MAX = 20000; // settingsFetchTimeout
    public static final int REDIRECTS_MAX = 3; // settingsRedirectsMax

    // the answer's "error" (Dart's log kinds)
    public static final String E_TIMEOUT = "timeout";
    public static final String E_TLS = "tls";
    public static final String E_REDIRECTS = "redirects";
    public static final String E_NON_HTTPS = "redirect to non-https";
    public static final String E_HTTP = "http";
    public static final String E_TOO_BIG = "too big";
    public static final String E_NOT_UTF8 = "not utf-8";
    public static final String E_NETWORK = "network";
    public static final String E_CANCELLED = "cancelled";

    static boolean blank_or_control(char c) {
        return c <= 0x20 || c == 0x7f || c == '\u00a0' || c == '\u3000';
    }

    /** The link a page sends, or null: as settingsUrlError (ASCII trim, length, no blank, https, a host, no user:password). */
    public static @Nullable URI url_of(@Nullable Object o) {
        if (!(o instanceof String))
            return null;
        final String t = ascii_trim((String) o);
        if (t.isEmpty() || t.length() > URL_MAX)
            return null;
        for (int i = 0; i < t.length(); i++)
            if (blank_or_control(t.charAt(i)))
                return null;
        final URI u;
        try {
            u = new URI(t);
        } catch (URISyntaxException e) {
            return null;
        }
        return hop_ok(u) ? u : null;
    }

    static String ascii_trim(String s) {
        int a = 0, b = s.length();
        while (a < b && s.charAt(a) <= 0x20)
            a++;
        while (b > a && s.charAt(b - 1) <= 0x20)
            b--;
        return s.substring(a, b);
    }

    /** A place a fetch may go (the first link or a redirect's): https, a host, a port in range, no user info. */
    public static boolean hop_ok(URI u) {
        if (u.getScheme() == null || !u.getScheme().equalsIgnoreCase("https"))
            return false;
        if (u.getRawUserInfo() != null || u.getHost() == null || u.getHost().isEmpty())
            return false;
        final int p = u.getPort();
        return p == -1 || (p >= 1 && p <= 65535);
    }

    /** Where a redirect leads from `from`, or null when its Location is missing or not an address. */
    public static @Nullable URI redirect_to(URI from, @Nullable String location) {
        if (location == null || location.isEmpty())
            return null;
        try {
            return from.resolve(new URI(location.trim()));
        } catch (URISyntaxException | IllegalArgumentException e) {
            return null;
        }
    }

    public static boolean is_redirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    /** The text of `n` bytes, or null when they are not UTF-8 (strict: no replacement characters). */
    public static @Nullable String utf8(byte[] b, int n) {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(b, 0, n)).toString();
        } catch (CharacterCodingException e) {
            return null;
        }
    }

    /** A number argument within 1..max (0..max for redirects), the default when absent, -1 when bad. */
    public static long arg(@Nullable Object v, long dflt, long min, long max) {
        if (v == null)
            return dflt;
        final long n = shell_logic.count_of(v);
        return n >= min && n <= max ? n : -1;
    }
}
