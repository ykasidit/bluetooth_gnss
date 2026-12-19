Bluetooth GNSS / BatRay
-----------------------

> **Resumed, December 2026.** This project was archived in April 2026. With the help of Claude Code (CLI), the pressure of development has lessened a lot, so I decided to resume it. The first release since then (2026.12.031) brings to Google Play the fixes that were in this repository but never reached Play (Play had 2.1.5 from August 2025), plus reliability fixes from the review for that release. Issues are read, though not on a fixed schedule. Source is GPL v2; forks are welcome. Build history and notes: [`ARCHIVED_NOTES.md`](ARCHIVED_NOTES.md).
>
> The receiver parsers live in a shared Rust crate, `clearevo_engine` ([clearevo_online_tools](https://github.com/ykasidit/clearevo_online_tools), `rust/engine`), since December 2026; this repo's `rust/` crate is the app's JNI glue to it. An earlier copy of the parsers (branch [`wasm`](https://github.com/ykasidit/bluetooth_gnss/tree/wasm)) runs, compiled to WebAssembly, in [GNSS Monitor online](https://www.clearevo.com/gnss/), a browser-based GPS/NMEA/UBX viewer.

This repo builds two Android apps from one codebase using Flutter flavors:

- **Bluetooth GNSS** — Connect your Android phone to external Bluetooth GPS, GLONASS, Galileo and BeiDou receivers and use the received location via the mock location provider. Available on Google Play as [Bluetooth GNSS](https://play.google.com/store/apps/details?id=com.clearevo.bluetooth_gnss&hl=en&gl=US).
- **BatRay** — not built or published from this repo.

Thank you to everyone who used, contributed to, tested, and reported issues on this project over the years. 🌞





Troubleshooting: navigation app does not follow the location
-----------

The app's own map draws the receiver's position directly, so it can look fine while other apps still use the device's own location. To check whether your navigation app really uses the location from Bluetooth GNSS:

1. Keep Android's location setting **on**, and pick Bluetooth GNSS in Developer options > "Select mock location app". The app's Setup screen (and the menu > Mock location setup) shows the steps for your phone's maker, with buttons that open the settings pages.
2. Connect to your receiver.
3. Open the map (Menu > **Full-screen map**) and long-press a point far away from you (another city). The app asks first, then adds that distance as an offset to the location it gives Android. A banner says an offset is active.
4. Open your navigation app. If it now shows you at the far-away point, it is using Bluetooth GNSS. If it stays at your real position, it is using another location source.
5. Tap **Remove offset** on the banner afterwards.

If the navigation app does not follow, please open an issue with your Android version, device, navigation app and the app's log (Menu > **Log** > Report).

Note: older store text mentioned a debug file named `bt_gnss_test_debug_mock_location_1_1_mode_flag`. Versions 3.x no longer read that file; use the offset test above.

Build instructions
-----------

Versions this repo is built and tested with (Dec 2026):

| Tool | Version |
|------|---------|
| Flutter | 3.50.1 (stable; `environment: flutter:` in `pubspec.yaml`) |
| Rust | 1.100.1 (stable) |
| flutter_rust_bridge / codegen | 2.13.0 (same in `pubspec.yaml` and `rust/Cargo.toml`) |
| Java | 17 |
| Android Gradle Plugin / Gradle | 9.3.1 / 9.5.0 (wrapper) |
| Android SDK | compileSdk 37 (minor 2), targetSdk 36, minSdk 26 |
| Android NDK | 28.2.13676358 (r28c; links native code for 16 KB pages) |

The app is built for arm64-v8a only.

1. Install the [Flutter SDK](https://docs.flutter.dev/get-started/install) version above, with its Android setup (Android SDK + command-line tools, Java 17). Then install the SDK parts:
   ```
   sdkmanager "platforms;android-37.2" "build-tools;37.0.0" "ndk;28.2.13676358"
   ```
2. Install Rust from <https://rustup.rs/> and the Android target:
   ```
   rustup default stable
   rustup target add aarch64-linux-android
   ```
   The Rust library is built during the Flutter build by cargokit (`rust_builder/`). You do not run cargo yourself.
3. Fetch the Dart packages: `flutter pub get`
4. Signing: create an upload keystore if you have none (<https://docs.flutter.dev/deployment/android#create-an-upload-keystore>). Then put `key.properties` in the **parent** of this folder:
   ```
   storeFile=/path/to/keystore.jks
   storePassword=*********
   keyAlias=bluetooth_gnss
   keyPassword=**********
   ```
5. Run the tests:
   ```
   (cd rust && cargo test)                                   # Rust glue + the parser goldens (parsers: clearevo_online_tools rust/engine)
   (cd android && ./gradlew :app:testBtgnssDebugUnitTest)    # Java (the NTRIP test needs internet, or a ~/test_ntrip_conn_mgr.properties caster)
   (cd tool && python3 -m unittest test_next_version)        # version tool
   flutter test                                              # Dart (status line, log viewer)
   flutter analyze --fatal-warnings
   ```
6. Set the version for a release. Versions are dates: `YYYY.MM.DDN`, where `N` is the release number of that day (0-9). The version code is `YYYYMMDDN`.
   ```
   python3 tool/next_version.py --write      # e.g. 2026.12.031+202612031
   ```
7. Build the release APK and AAB:
   ```
   ./build.sh       # analyze, clean, build; fails if the Rust library or arm64-only check fails
   ```
   This writes `app-release.apk` (for GitHub releases) and `app-release.aab` (for Google Play).
8. Debug run on a phone with adb: `flutter run --flavor btgnss -t lib/main.dart`

Only if you change the Rust API in `rust/src/api/`: regenerate the bindings with `cargo install flutter_rust_bridge_codegen --version 2.13.0`, then `flutter_rust_bridge_codegen generate`. The parsing path that Java uses (`NativeParser`, JNI in `rust/src/lib.rs`) does not go through these bindings.

To edit or debug the Java service in Android Studio, open the `android` subfolder as its own project.

The `batray` flavor in this repo is not built or published.

Regen icons
------------

`dart run flutter_launcher_icons`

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
