# BatRay: one core, two shells (owner, 2026-12-29)

Owner: "anything in Rust as most as possible to prevent diffs ... local shell is just either the Java or the Chrome ... the
API is different for Bluetooth, but the core should be the same ... mostly in Rust for engine and logic where possible, and
JS, HTML for UI ... fully complete, so I test once." He agreed to the four moves (faults and glue; link asks and waits; status;
alerts), the live page included, and wants everything the page has in the APK, history (SQLite) too.

## Shape

    public/batray (HTML / JS, the only screen)            one copy, in Chrome and in the APK
      app.js: APP (native.js) is null in Chrome
        Chrome shell: Web Bluetooth, WebSocket, OPFS worker, Notification
        app shell (native.js): the same doors over the WebView's bridge (shell.call, JSON)
    rust/batray_core (pure, no IO, no clock, forbid unsafe)   every rule
        wasm for the page (one door: call(json) -> json) | rlib for the app
    batray_native (JNI): batray_core + the day store (rusqlite, bundled SQLite)
    Java: the service (GATT, sockets, notifications, wake locks, boot), one loop per lifecycle; no rule of its own

The app's page is the page's READER screen. What lives in the service there is behind the page's existing narrow doors:

| door in the page | Chrome | app |
|---|---|---|
| `BleConn` (tell(cmd), cs, hooks) | conn.js over Web Bluetooth | `NativeConn`: the service's bms_link state and readings |
| `Publisher` (start, stop, state, publish, credentials, link) | live.js | `NativePublisher`: the service's relay loop |
| `HistoryStore`'s worker (postMessage {id, op, args}) | history-worker.js, SQLite wasm over OPFS | the same ops in batray_native's store.rs |
| alerts' tick and delivery | alerts.js in the page | the service; the page only edits the settings |

So the readings, the share, the history and the alerts go on with the screen off; the page is a window on them.

## batray_core

faults (labels, mask) - link (step, wait after an end) - status (snapshot, changed, due, phone power, link quality) - alerts
(settings, tick, words EN / TH) - history (row, day, ids, rollover, replica, plan, queue, retention, chunks, bucket step, SQL
text and schema) - cutoff (per-day facts, learned value, settings) - trend (time to go) - share (what is due to be sent, ping
rule, request gate, links). State goes in and comes out as JSON; no handles. The page's `*-logic.js` keep their exports and
become calls; their existing node tests stay UNCHANGED and are the proof. The old JS of each rule is frozen as an oracle for
random comparison (as test/batray_jk_oracle.js). SQLite itself: the same C library in both, the SQL text from the core.

## Order

1. core crate, wasm door, faults / link / status / alerts; page wired; page tests green.
2. history + cut-off + trend in the core; page wired; store.rs with the worker's ops, tested on the same cases.
3. Java on the core: link_logic, alert_logic, relay_logic's rules and day_log go; the service writes rows with ids, answers
   hist-req, sends hello.cut, status prev / mem / sto / hist / log, `r` rows; ntfy from the service.
4. native.js + the page in the APK (synced copy, a test that it equals the repo's); app-only parts of the page (add / rename
   / remove batteries, permissions as checklist rows, reconnect and boot switches, Bluetooth restart, proof, Exit).
5. Old settings and day files of 0.1.x: batteries, share link and switches kept; NDJSON days imported once.
6. Fable rounds (tests per finding) until clean; year run; page deployed; APK.

## Decided

- TV: made by the page while it is open, as in Chrome. With the screen off a viewer's request is answered with why not. No Cast
  button in the app (a WebView has no Cast); the link and QR work, and a Chrome viewer casts.
- ntfy stays off in the page (NTFY_ENABLED) and is offered in the app: there it goes out from the phone's own address.
- Web Push, tone, tab stores, reader lock, wake video, browser gate: Chrome's own troubles, absent in the app.

## As built (2026-12-29)

- A fourth door: the reader session (which batteries, setup checklist, switches, log): `state`, polled twice a second.
- The page's store ops are answered by `batray_store`; the service alone writes. 0.1.x day files are CSV, imported once.
- Tests: `batray_app_page.mjs` (the page over a pretend app with the real store), `batray_native.test.js`, `sync_page --check`.
