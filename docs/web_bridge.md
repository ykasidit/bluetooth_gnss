# The web screen's bridge to Java (batray_merge phase 4/8)

The web screen (`MainActivity`, a WebView over `panels/`; `web_activity` until phase 8) can make every call the
Flutter screen made and listen to the same event streams. They go through one Java class, `app_calls`
(`android/app/src/main/java/com/clearevo/bluetooth_gnss/app_calls.java`): the method handler that was
MainActivity's MethodChannel, the engine / settings / compass streams, the file pickers' activity results,
permission answers and the service binding. Since phase 8 (no Flutter) the WebView host is the only one.

Messages are JSON strings over the page's message channel (`btgnss.postMessage(...)`; answers arrive through
the same listener as `{"k":"view"}`). Every message has a key `"k"`; an unknown `"k"` is dropped quietly.

## Page -> Java

| message | meaning |
|---|---|
| `{"k":"call","id":<int>,"method":"<name>","args":<json or null>}` | one call; `id` is any 32-bit integer the page picks (not `-2147483648`), `method` is `[A-Za-z0-9_]{1,64}`, the whole message at most 4 M characters |
| `{"k":"listen","channel":"engine"\|"settings"\|"compass","on":true\|false}` | start / stop forwarding that stream |
| `{"k":"loop_error","loop":"map"\|"fullmap","error":"..."}` | a supervised page loop threw: one counted trace line per loop (`Log.repeat`), addresses cut out (`web_logic.loop_error_text`: a tile's z/x/y is a position), at most 120 characters (P46-O2) |
| `{"k":"back_done","leave":true\|false}` | the page's answer to Android's Back (`{"k":"back"}` below): `leave` closes the screen (phase 8) |

The method names and their arguments are the Flutter screen's (`lib/*.dart`, the `MethodChannel`
`com.clearevo.bluetooth_gnss/engine` calls; the full list is
`android/app/src/test/resources/bm_golden/method_channel.txt`), plus the two settings methods below and the
shell services (`app_info`, `open_url`, `share_*`, `keep_screen_on`, `copy_text`, `file*`: `shell_calls`, contract
in `docs/web_pages.md` "Shell services").
A call without arguments sends `"args": null` (or leaves it out).

## Java -> page

| message | meaning |
|---|---|
| `{"k":"answer","id":N,"ok":true,"value":<json>}` | the call's answer |
| `{"k":"answer","id":N,"ok":false,"code":"...","message":"..."}` | refused or failed; `code` `not_implemented` (unknown method), `bad_json`, `bad_id`, `bad_method`, `too_big`, `bad_pref`, `encode_failed`, `call_failed`, or a handler's own error code |
| `{"k":"event","channel":"engine"\|"settings"\|"compass","data":<json>}` | one event of a stream the page listens to |
| `{"k":"back"}` | Android's Back (key or gesture); the page closes a menu or dialog, goes back a page, or answers `leave` (nav.js). Without a page, or after 1 s without an answer to an earlier one, Back closes the screen at once |

- Every message of the page carries its reply proxy, and Java takes it from each one: a call posted before
  `{"k":"ready"}` (nav.js asks `prefs_all` first) is answered; `ready` only turns on the view states (FR1-F1).
- The page writes and pushes nothing made from defaults: when `prefs_all` fails three times (20 s, 8 s, 8 s) it shows
  "The settings could not be read" with Try again (and tries again every 30 s); `setPref` refuses (`not_loaded`)
  and the start steps, `settings_args` and the live pushes are not sent until the settings were read (FR1-F7).
- Each call is answered exactly once, by its `id`. Answers can come late (file pickers wait for the person,
  `ble_scan` up to 15 s, `request_usb_permission` up to 60 s) and in any order; a call whose message could
  not be read and that names no usable `id` gets no answer.
- A page made again (renderer gone, reload) gets no answers for the old page's calls and listens to nothing
  until it sends `listen` again.
- Engine events (positions, at the receiver's rate) go out at most 20 a second, newest wins; device
  messages (the map has `"is_dev_msg_map": true`) go out at once. While the screen is hidden the newest
  waiting position is sent when it shows again.
- Many answers are `false` when the handler had nothing to say (as the Flutter channel answered); the four
  "nothing to tell" methods (`take_ntrip_import`, `take_track_import`, `session_info`, `geoid_info`) answer
  `false` too.

## Types (both directions as Flutter's StandardMessageCodec gives them)

Page -> Java (`json_value.parse`, strict RFC 8259, the same on the JVM and the phone):

| JSON | Java |
|---|---|
| object | `HashMap<String, Object>` |
| array | `ArrayList<Object>` |
| integer (no `.`, no exponent) | `Integer` when it fits 32 bits, else `Long`; beyond 64 bits refused |
| number with `.` or exponent | `Double` (finite only; `3.0` is a Double, `3` an Integer) |
| `true` / `false`, string, `null` | `Boolean`, `String`, `null` |
| `{"$b64":"<base64>"}` (that one key) | `byte[]` (e.g. `rx_send`'s `data`) |

Refused: `NaN`, `Infinity`, comments, trailing commas, nesting deeper than 64. JavaScript's
`JSON.stringify(3.0)` writes `3`: the handlers read numbers as `Number`, so that is fine.

Java -> page (`json_value.write`): Map -> object (keys as text), List / Set / arrays -> array,
`byte[]` -> `{"$b64":"<base64>"}`, Integer / Long / Short / Byte -> integer, Double / Float -> number, a NaN or
infinite one -> `{"$num":"NaN"|"Infinity"|"-Infinity"}` (for example `compass_declination` without a
position), Boolean, String, Character -> text, null -> null. A value of any other type answers
`encode_failed`.

## Settings (the web screen's own methods)

Flutter keeps the settings in Android's `SharedPreferences("FlutterSharedPreferences")` as
`flutter.pref_<key>`; the encoding is `flutter_prefs.java` (pinned by `test_bm_prefs`).

- `prefs_all` (no args) -> `{key: value}` for every app setting, key without `flutter.pref_`: Boolean,
  integer (stored as a long), String; a stored double is a number and a stored list of text an array (the app
  stores neither). Values of a type Flutter never writes are left out.
- `prefs_set` `{"key": "<[A-Za-z0-9_]{1,128}>", "value": true|false|<integer>|"<text>"|null}` -> `true`;
  `null` removes the setting; an integer is stored as a long, text at most 64 K characters and never starting
  with Flutter's list / double prefixes. Refused with `code` `bad_pref` and `message` `bad_key`, `bad_type`
  (a fraction, list, object or bytes), `too_long` or `reserved_prefix`. After a write the settings stream
  sends `{"key": "<key>", "value": <value>}`.
- Setting values never reach the trace (only the key's name); they are the page's to show.
- A running Flutter screen does not see a write until it starts again (its plugin caches the store).
- Settings that the Flutter screen also pushes to the service when they change (`setLiveArgs`,
  `set_alarms`, `set_experimental`, `settings_args`, `set_app_lang`) are separate calls: a page that changes
  such a setting makes the same call Settings makes.

## Tests

`android/app/src/test/java/com/clearevo/bluetooth_gnss/test_web_bridge.java` (types both ways, the call
message, answers, events, the 20 a second rule, every method of master's MainActivity answered by
`app_calls.handle`, the web screen's routing), `libbluetooth_gnss_service/test_flutter_prefs.java` and
`test_bm_prefs.java` (the store's encoding), `test_shell_calls.java` (the shell services).
