# BatRay for Android

BatRay for Android. Copyright (C) 2026 Kasidit Yusuf. Free software under the GNU General Public License v2 or later; no warranty.
Written with Claude (Anthropic), directed by the author.

Reads JK BMS batteries over Bluetooth LE from an Android phone left beside them (a foreground service, screen off), keeps the
readings on the phone, alerts, and shares them live to the BatRay page (https://www.clearevo.com/batray/?view=...). Its own app
(`com.clearevo.batray`) and its own Gradle project: nothing of Bluetooth GNSS's build knows about it. Not tried on a phone yet.

- `rust/`: the native glue over `clearevo_engine` (the decoder and share crypto), `batray_core` (every rule: link, status, alerts,
  history, cut-off) and `batray_store` (the history, SQLite), pinned to one revision. The page runs the same `batray_core` as
  WebAssembly.
- `app/`: Java. `bms_link` (one loop per battery) over `gatt_port` (Android's Bluetooth) with the rules in `link_logic`;
  `watcher` (what runs, alerts, day files) in `watch_service`; `relay` (the share) with `relay_logic`; `store` (the settings). Five files are compiled from `../android` (named in `app/build.gradle`): the log, the WebSocket codec.
- `web/`: the screen: the BatRay page itself (`clearevo_online_tools/public/batray`), copied by `tool/sync_page.mjs` and never
  edited here, in a WebView, loaded from the APK only. In the app the page asks the service for its state (`native.js`)
  where it asks the browser in Chrome.

Build and test (`../android/gradlew` and `../android/local.properties` as for Bluetooth GNSS; copy `local.properties` here):

    ./run_tests.sh                                          # Java, over the host build of rust/
    (cd rust && cargo test --release)
    node tool/sync_page.mjs [--check]                       # the page into web/, after every change of it
    PAGE=$PWD/web node ../../clearevo_online_tools/test/browser/batray_app_page.mjs [folder for pictures]   # the screen over a pretend app
    node tool/live_drive.mjs                                # a simulated battery -> the live relay -> the live BatRay page
    ../android/gradlew -p . :app:lintDebug :app:assembleRelease

## Proof to the live server

`phone_proof` has the phone's security chip sign the relay's question (Android Key Attestation, no Google Play): this is
our signed app on an unmodified, locked phone. A
room is made without it and the proof follows (only a relay that makes no more rooms that day is shown it at once), so
nothing about it can stop a share or change its link. The chip is asked at most every three hours while unproven. The page says
"verified", or loudly why not. A relay that does not ask is no reason for a notice. Not tried on a real phone.

## The log to clearevo.com

The bug button (send the log to clearevo.com every 15 minutes) is off until the person says yes to what it holds, and is said on the
screen as long as it is on. `log_upload`: new whole lines only, to the BatRay page's own `/batray/api/log` (90 days, read
by the author), 1 MB at most at once, 256 KB of what went before the first time; what fails comes again, over a restart too.

## The same as the page

`test_page_vectors` holds this app to the page's own answers for the link's asks, the waits between connects, the phone's
power and the rounding; `node tool/make_vectors.mjs` writes them anew after a change of `public/batray`. Differences on
purpose: a battery counts as connected for viewers only once its current link gave a reading; a weak link's alert holds go on over gaps under 5 minutes; a failed read or a 403 never makes a new link; after
another reader took the link the app comes back in 5 minutes. "Reconnect by itself" and "Start again by itself after the
phone restarts" are on until switched off; Exit holds over a restart.
Cast to TV: `tv_cast.java`, Google's cast library for Android (`play-services-cast-framework`), started at the first tap; the
list, progress and result are the page's (`appCast` in app.js). A phone without Google Play services uses the TV link or its QR.
Not run with a real TV yet.
The TV picture is drawn by the page, so it runs while the app is on the screen.

## Smart plugs (2026-12-30): the way in only

`plugs.java` / `native_bms.home`, `tuya_open`, `tuya_step` reach the shared crate `smart_home` (clearevo_online_tools
`rust/smart_home`, its README): Shelly, Sonoff (eWeLink) and Tuya on the local network, no maker's cloud. Tested with
`test_plugs` and the crate's own tests; no search, socket, setting or screen uses it yet, and no real plug was tried.
