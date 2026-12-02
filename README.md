Bluetooth GNSS / BatRay
-----------------------

> **Maintenance release, Dec 2026.** Version 3.0.8 ships to Google Play the fixes that were already in this repository but never reached Play (Play had 2.1.5 from Aug 2025). There is no active feature work. Issues are read, but not on a schedule. Source is GPL v2; forks are welcome. Toolchain and build notes: [`ARCHIVED_NOTES.md`](ARCHIVED_NOTES.md).
>
> The Rust GNSS parser in this repo (`rust/` crate, branch [`wasm`](https://github.com/ykasidit/bluetooth_gnss/tree/wasm)) also runs, compiled to WebAssembly, in [GNSS Monitor online](https://www.clearevo.com/gnss/), a browser-based GPS/NMEA/UBX viewer.

This repo builds two Android apps from one codebase using Flutter flavors:

- **Bluetooth GNSS** — Connect your Android phone to external Bluetooth GPS, GLONASS, Galileo and BeiDou receivers and use the received location via the mock location provider. Available on Google Play as [Bluetooth GNSS](https://play.google.com/store/apps/details?id=com.clearevo.bluetooth_gnss&hl=en&gl=US).
- **BatRay** — not built or published from this repo.

Thank you to everyone who used, contributed to, tested, and reported issues on this project over the years. 🌞





Troubleshooting: navigation app does not follow the location
-----------

The app's own Map tab draws the receiver's position directly, so it can look fine while other apps still use the device's own location. To check whether your navigation app really uses the location from Bluetooth GNSS:

1. Keep Android's location setting **on**, and pick Bluetooth GNSS in Developer options > "Select mock location app".
2. Connect to your receiver.
3. Open the **Map** tab and long-press a point far away from you (another city). The app adds that distance as an offset to the location it gives Android, and shows the offset in a message.
4. Open your navigation app. If it now shows you at the far-away point, it is using Bluetooth GNSS. If it stays at your real position, it is using another location source.
5. Set "Live latitude offset (meters)" and "Live longitude offset (meters)" in the **Settings** tab back to 0 afterwards.

If the navigation app does not follow, please open an issue with your Android version, device, navigation app and the app trace from the Messages tab.

Note: older store text mentioned a debug file named `bt_gnss_test_debug_mock_location_1_1_mode_flag`. Versions 3.x no longer read that file; use the offset test above.

Build instructions
-----------

* Install the the [Flutter SDK](https://flutter.dev/docs/get-started/install) as per official instructions including the 'Android setup' and make sure that the Android SDK is installed.

* Make sure the flutter sdk version matches that in pubspec.yaml:

`flutter downgrade v<flutter ver in pubspec.yaml>`

* In this folder run:
`flutter pub get`

* Install Rust - follow instructions in:
`https://rustup.rs/`

* Install flutter_rust_bridge: match that of flutter_rust_bridge in pubspec.yaml - see https://cjycode.com/flutter_rust_bridge/quickstart)
example:
```
rustup install 1.90
rustup default 1.90
cargo install flutter_rust_bridge_codegen --version 2.11.1
```

* If you modify the rust code or upgrade versions in above then you need to update update with:
`flutter_rust_bridge_codegen generate`

You might need below if above faces issues:
```
flutter_rust_bridge_codegen integrate
```

You might have to restore `main.dart` after above `generate` command:
`git checkout lib/main.dart`


* If you don't already have an android signing key, create one as per:
<https://docs.flutter.dev/deployment/android#create-an-upload-keystore>

* Create the file `key.properties` in parent of this folder and add your keystore information:
```
storeFile=/path/to/keystore.jks
storePassword=*********
keyAlias=bluetooth_gnss
keyPassword=**********
``` 
* Connect an android phone with adb working
`adb devices`

* Try build and run the app in debug mode:
```
flutter run --flavor btgnss -t lib/main.dart          # Bluetooth GNSS
flutter run --flavor batray -t lib/main_batray.dart    # BatRay
```
If all went well, you would see the app now run in your connected phone.

* Try build a release android installer (apk) file:
```
flutter build apk --flavor btgnss -t lib/main.dart          # Bluetooth GNSS
flutter build apk --flavor batray -t lib/main_batray.dart    # BatRay
```
Or use the build scripts:
```
./build.sh                          # Bluetooth GNSS
./build_batray.sh                   # BatRay
./build_and_push_release.sh         # Bluetooth GNSS build + push
./build_and_push_release_batray.sh  # BatRay build + push
```

* Develop in Android studio:
  - Open android studio, and choose 'Projects' > 'Open' to this folder (or File > Open... menu) and you can edit the source code then run 'main.dart' from there. This is suitable for editing the dart files in the lib folder.
  - UI changes to main.dart can be seen immediately (hot-reload) on phone but function changes or java/engine part changes won't, you need to 'stop' then 'run' main.dart again for the changes to take effect.
  - Auto-completion of java code (in the android subfolder) and running of the java unit-tests won't work as this Android Studio is run in a 'flutter' project mode.
  - To edit the engine part and run the java unit tests, simply open the 'android' subfolder of this folder in a new Android Studio instance: File > Open ... choose: bluetooth_gnss > android. After Android Studio is ready, then you can try run some tests like browse on the left panel to libecodroidgnss_parse > java > (test) and right click on 'test_nmea_parse' > Run.

* Use the `flutter build apk` command when you want to build a release apk file.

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
config: {bdaddr: "00:11:22:33:44:55:66"}
```

If you want to disable ntrip as well:

```
config: {bdaddr: "00:11:22:33:44:55:66", disable_ntrip: true}
```

### Configure the event
On the `PROFILES` tab, you can use a state change or a event. In this example, I'm using the [BT Connection event](https://tasker.joaoapps.com/userguide/en/help/eh_bt_connect_disconnect.html) with the following conditions:

* `%bt_connected EQ true`
* `$bt_address EQ 00:11:22:33:44:55:66`, the bluetooth address of the GPS receiver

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
