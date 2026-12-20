package com.clearevo.bluetooth_gnss;

import org.json.JSONException;
import org.json.JSONObject;
import org.jspecify.annotations.Nullable;

import java.io.File;
import java.util.Set;

// The web screen's share methods (batray_merge phase 6), as {k:"call"} answers (docs/web_pages.md):
//   share_status            -> {state: off|starting|connecting|live|retry|stopping, viewers, sent, dropped,
//                               consent, name, since?, link? (only while a share runs), why?}
//   share_consent {agree}   -> true. agree true only from the warning's tick; false withdraws it and stops a share.
//   share_start {name?}     -> {started: "started"|"busy"|"no_consent"|"no_thread"}
//   share_stop              -> true
//   share_forget            -> true: stops, and the next share gets a new room and key (the old link ends)
// Runs off the main thread (a file read / write each). Nothing here is logged but states.
public final class share_calls {
    private share_calls() {
    }

    public static final Set<String> METHODS = Set.of("share_status", "share_consent", "share_start", "share_stop", "share_forget");

    public static boolean handles(@Nullable String method) {
        return method != null && METHODS.contains(method);
    }

    /** {ok: true, value} or {ok: false, code}. */
    public static JSONObject answer(File dir, String method, @Nullable JSONObject args) {
        final JSONObject a = args == null ? new JSONObject() : args;
        try {
            switch (method) {
                case "share_status":
                    return ok(share_sender.status(dir));
                case "share_consent": {
                    final Object agree = a.opt("agree");
                    if (!(agree instanceof Boolean))
                        return fail("bad_args");
                    final boolean on = (Boolean) agree;
                    if (!on)
                        share_sender.stop("consent withdrawn");
                    final share_store.saved s = share_store.update(dir, (x) -> share_store.with_consent(x, on));
                    return s.consent == on ? ok(true) : fail("not_saved");
                }
                case "share_start": {
                    final Object n = a.opt("name");
                    return ok(new JSONObject().put("started", share_sender.start(dir, n instanceof String ? (String) n : null)));
                }
                case "share_stop":
                    share_sender.stop("stop");
                    return ok(true);
                case "share_forget":
                    share_sender.stop("forget");
                    share_store.update(dir, (x) -> share_store.with_room(x, null, null, null));
                    return ok(true);
                default:
                    return fail("not_implemented");
            }
        } catch (JSONException e) {
            return fail("failed");
        }
    }

    static JSONObject ok(Object v) throws JSONException {
        return new JSONObject().put("ok", true).put("value", v);
    }

    static JSONObject fail(String code) {
        try {
            return new JSONObject().put("ok", false).put("code", code);
        } catch (JSONException e) {
            return new JSONObject();
        }
    }
}
