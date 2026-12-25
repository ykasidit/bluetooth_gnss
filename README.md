Bluetooth GNSS / BatRay
-----------------------

> **Resumed, December 2026.** This project was archived in April 2026. With the help of Claude Code (CLI), the pressure of development has lessened a lot, so I decided to resume it. The first release since then (2026.12.031) brings to Google Play the fixes that were in this repository but never reached Play (Play had 2.1.5 from August 2025), plus reliability fixes from the review for that release. Issues are read, though not on a fixed schedule. Source is GPL v2; forks are welcome. Build history and notes: [`ARCHIVED_NOTES.md`](ARCHIVED_NOTES.md).
>
> The receiver parsers live in a shared Rust crate, `clearevo_engine` ([clearevo_online_tools](https://github.com/ykasidit/clearevo_online_tools), `rust/engine`), since December 2026; this repo's `rust/` crate is the app's JNI glue to it. An earlier copy of the parsers (branch [`wasm`](https://github.com/ykasidit/bluetooth_gnss/tree/wasm)) runs, compiled to WebAssembly, in [GNSS Monitor online](https://www.clearevo.com/gnss/), a browser-based GPS/NMEA/UBX viewer.

This repo builds the Android app **Bluetooth GNSS** — Connect your Android phone to external Bluetooth GPS, GLONASS, Galileo and BeiDou receivers and use the received location via the mock location provider. Available on Google Play as [Bluetooth GNSS](https://play.google.com/store/apps/details?id=com.clearevo.bluetooth_gnss&hl=en&gl=US).

Since December 2026 (batray_merge phase 8) the app has no Flutter: a Java shell (the Android service, Bluetooth / USB / network links, mock location, notifications, the WebView host) runs the screen as a web page bundled in the APK (`panels/`), over the Rust engine (JNI, `rust/`).

Thank you to everyone who used, contributed to, tested, and reported issues on this project over the years. 🌞





Troubleshooting: navigation app does not follow the location
-----------

The app's own map draws the receiver's position directly, so it can look fine while other apps still use the device's own location. To check whether your navigation app really uses the location from Bluetooth GNSS:

1. Keep Android's location setting **on**, and pick Bluetooth GNSS in Developer options > "Select mock location app". The app's Setup screen (and the menu > Mock location setup) shows the steps for your phone's maker, with buttons that open the settings pages.
2. Connect to your receiver.
3. Open the map (Menu > **Map**) and long-press a point far away from you (another city). The app asks first, then adds that distance as an offset to the location it gives Android. A banner says an offset is active.
4. Open your navigation app. If it now shows you at the far-away point, it is using Bluetooth GNSS. If it stays at your real position, it is using another location source.
5. Tap **Remove offset** on the banner afterwards.

If the navigation app does not follow, please open an issue with your Android version, device, navigation app and the app's log (Menu > **Report a problem** > Report).

Note: older store text mentioned a debug file named `bt_gnss_test_debug_mock_location_1_1_mode_flag`. Versions 3.x no longer read that file; use the offset test above.

Live data and Share live
-----------

- **Live data** (menu, or the card on the main screen): every line from the receiver, the corrections from the caster and what the app sent, for about the last 10 minutes of a 10 Hz receiver, in memory. Tap a line and the view pauses: what the app did with it, which value it changed (old and new), and every value as it was at that line with the line that set it. Search by sentence, value or result (`gga height`, `refused`, `corr`).
- **Share live**: a link that shows this device's screen in a browser, its position and Live data included, while you share. End-to-end encrypted: the key is in the link, the relay cannot read what it passes on. The app asks before **every** share, and writes in its own log on the device that you accepted (no position, no link).

Raw data of the last 24 hours
-----------

By default the app keeps the exact bytes of the last 24 hours, from and to the receiver and the corrections source. Your positions are in them.

- **Why:** a backup, so that you do not have to walk or drive a route again. If the app decodes something from your receiver wrongly, the original data is still there, even if you were not recording. It can be decoded again once the mistake is fixed, and the track made again from it (GPX, CSV and so on).
- **If you see a wrong position:** within 24 hours, open **Settings > Recording** and tap **Share** to save the data as one `.gz` file. Keep it, or email it to support@clearevo.com so that we can find the mistake. It holds your positions, so do not attach it to a GitHub issue, which is public. The app cannot make a GPX or CSV from this file by itself yet.
- **What uses them today:** only the "Keep the last 24 hours of raw data" card in **Settings > Recording**. It shows how much is kept, and has **Share** (one file with what the receiver sent) and **Delete**. No other page of the app reads them yet.
- **Not the same as Live data:** that page shows about the last 10 minutes from its own list in memory, not from these files.
- **In the code:** the card is [`settings-recording.js`](panels/pages/settings-recording.js), the recorder is [`raw_rec.java`](android/app/src/main/java/com/clearevo/libbluetooth_gnss_service/raw_rec.java), and Live data is [`rxdata.js`](panels/pages/rxdata.js).

They stay in the app's private folder, which other apps cannot read, are in no backup and are at most 500 MB; the app sends them nowhere unless you share them. Turn it off, delete or share the data in Settings > Recording.

Build instructions
-----------

Versions this repo is built and tested with (Dec 2026):

| Tool | Version |
|------|---------|
| Rust | 1.100.1 (stable) |
| Java | 17 |
| Node.js | 22+ (the web screen's tests and static analysis, `panels/`) |
| Android Gradle Plugin / Gradle | 9.3.1 / 9.5.0 (wrapper) |
| Android SDK | compileSdk 37 (minor 2), targetSdk 36, minSdk 26 |
| Android NDK | 28.2.13676358 (r28c; links native code for 16 KB pages) |

The app is built for 64- and 32-bit ARM (arm64-v8a, armeabi-v7a) in one APK.

1. Install the Android SDK (command-line tools) and Java 17, then the SDK parts:
   ```
   sdkmanager "platforms;android-37.2" "build-tools;37.0.0" "ndk;28.2.13676358"
   ```
2. Install Rust from <https://rustup.rs/> and the Android target:
   ```
   rustup default stable
   rustup target add aarch64-linux-android armv7-linux-androideabi
   ```
   The Rust library is built by gradle (task `buildRust`: `tool/build_rust_android.sh`, the NDK's clang) before the APK's native libraries are merged. Put `sdk.dir=/path/to/android/sdk` in `android/local.properties` (or set `ANDROID_HOME`).
3. Fetch the web screen's test tools: `(cd panels && npm ci)` (ESLint, TypeScript; nothing of them ships in the APK)
4. Signing: create an upload keystore if you have none (`keytool -genkeypair -v -keystore upload.jks -keyalg RSA -keysize 2048 -validity 10000 -alias bluetooth_gnss`). Then put `key.properties` in the **parent** of this folder:
   ```
   storeFile=/path/to/keystore.jks
   storePassword=*********
   keyAlias=bluetooth_gnss
   keyPassword=**********
   ```
5. Run the tests:
   ```
   (cd rust && cargo build --release && cargo test --release) # Rust glue + the parser goldens (parsers: clearevo_online_tools rust/engine); the Java tests load this host build
   (cd android && ./gradlew :app:testBtgnssDebugUnitTest)    # Java (the NTRIP test needs internet, or a ~/test_ntrip_conn_mgr.properties caster)
   (cd android && ./gradlew :app:lintBtgnssDebug)            # Android lint, every warning an error
   (cd panels && node --test test/*.test.mjs)                # the web screen: logic, ESLint, tsc; browser checks: node test/<name>_browser.mjs
   (cd tool && python3 -m unittest test_next_version)        # version tool
   ```
   Every Java compile runs Error Prone and NullAway with warnings as errors (`android/app/errorprone_legacy.txt` lists the older files they skip).
6. Set the version for a release. Versions are dates: `YYYY.MM.DDN`, where `N` is the release number of that day (0-9). The version code is `YYYYMMDDN`.
   ```
   python3 tool/next_version.py --write      # e.g. 2026.12.031+202612031, written to VERSION
   ```
7. Build the release APK and AAB:
   ```
   ./build.sh       # web tests, lint, clean, build; fails if the Rust library, the web screen or the ARM-only check fails
   ```
   This writes `app-release.apk` (for GitHub releases) and `app-release.aab` (for Google Play).
8. Debug build and install on a phone with adb: `(cd android && ./gradlew :app:installBtgnssDebug)` (signed with the same `key.properties`).

To edit or debug the app in Android Studio, open the `android` subfolder as its own project.

The launcher icon files under `android/app/src/main/res/mipmap-*` are kept as they are (made once from `assets/icons/ic_launcher.png`).

Initiate connection using external intent
-----------------------------------------
I'm using [Tasker](https://play.google.com/store/apps/details?id=net.dinglisch.android.taskerm) to send the intent, but other methods are possible.

**Important:** You must have connected at least once from the app before using Tasker intents, so that the connection parameters are saved.

### Configure the task
On the `TASKS` tab, create a new task (e.g. _Connect GPS_) and add the action _Send Intent_. It is configured as follows:
* Action: `bluetooth.CONNECT`
* Cat: `Default`
* Mime Type: _&lt;empty&gt;_
* Data: _&lt;empty&gt;_
* Extra: _&lt;see json string below&gt;_
* Package: `com.clearevo.bluetooth_gnss`
* Class: `com.clearevo.bluetooth_gnss.MainActivity`
* Target: `Activity`

**Note for Android 12+ users:** You **must** use Target `Activity` (not `Broadcast Receiver`). On Android 12+, starting foreground services from broadcast receivers is restricted. Sending the intent to the Activity works reliably on all Android versions. The app window will briefly appear when the intent is received.

To disconnect via Tasker, use the same settings but with Action: `bluetooth.DISCONNECT` (no Extra needed).

**json string in Extra field**

Add this string without newlines. All values are optional. Note that `config` is without double quotes

```
config: {
    "bdaddr": "%bt_address",
    "secure": false,
    "reconnect": true,
    "log_bt_rx": true,
    "disable_ntrip": true,
    "extra": {
        "ntrip_user": "taskeruser",
        "ntrip_mountpoint": "taskermount",
        "ntrip_host": "taskerhost",
        "ntrip_port": "2000",
        "ntrip_pass": "taskerpass"
    }
}
```

**Example**

If you only want to override the bluetooth address, you can send this as extra:

```
config: {bdaddr:"%bt_address"}
```

If you don't use the BT Connection Event (see below) but the BT Connection state, you have to use the real address of your device:

```
config: {bdaddr: "00:11:22:33:44:55"}
```

If you want to disable ntrip as well:

```
config: {bdaddr: "00:11:22:33:44:55", disable_ntrip: true}
```

### Configure the event
On the `PROFILES` tab, you can use a state change or a event. In this example, I'm using the [BT Connection event](https://tasker.joaoapps.com/userguide/en/help/eh_bt_connect_disconnect.html) with the following conditions:

* `%bt_connected EQ true`
* `$bt_address EQ 00:11:22:33:44:55`, the bluetooth address of the GPS receiver

This will trigger the event only when my GPS receiver is connected. You can add multiple devices here, which is why I choose this method: in the action, the variable `%bt_address` will be available as well and I'll use that to pass to Bluetooth GNSS.

Special thanks
--------------

- Thanks to Geoffrey Peck from Australia for his tests, observations and suggestions.
- Thanks to Peter Mousley from Australia for his expert advice, tests, code review, guidance and code contribution.
- Thanks to [Auric Goldfinger](https://github.com/auricgoldfinger) for his great contribution in developing the auto connect on boot feature and the detailed readme merged into above.
- Thanks to everyone who provided comments/suggestions on the [bluetooth_gnss project issues page on github](https://github.com/ykasidit/bluetooth_gnss/issues).

Authors
--------

- [Kasidit Yusuf](https://github.com/ykasidit)
- [Auric Goldfinger](https://github.com/auricgoldfinger)
- For the most up-to-date list, run `git shortlog -sne` in this git repo.

Copyright and License
---------------------

Copyright (C) 2019 Kasidit Yusuf and all respective project source code contributors.

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 2 of the License, or
(at your option) any later version.

This program is distributed in the hope that it will be useful,
but WITHOUT ANY WARRANTY; without even the implied warranty of
MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
GNU General Public License for more details.

You should have received a copy of the GNU General Public License
along with this program.  If not, see <https://www.gnu.org/licenses/>.
