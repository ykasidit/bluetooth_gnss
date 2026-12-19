// Review round "log 10" of the trace-log work (commit 1c46d6f), Dart side: no finding.
// 1c46d6f changed no Dart code. "L10 checked" PASSES on 1c46d6f and records what was read
// and run of lib/app_log.dart for this round: what a settings change and a repeating
// error put into the trace. Production code is not changed here.
import 'package:bluetooth_gnss/app_log.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  // Every setting that can hold a credential, a position, a host on the person's network,
  // an address or a chosen location is written as "(set)" / "(empty)"; a setting that is
  // none of these keeps its value (a port, a switch), which is what a report needs.
  test('L10 checked: a changed setting never writes a credential, host, position or address', () {
    const values = {
      "ntrip_user": "field-account-7",
      "ntrip_pass": "s3cret-pass",
      "ntrip_host": "caster.home.lan",
      "ntrip_mountpoint": "MYBASE01",
      "ref_lat_lon": "48.1173012,11.5166987",
      "tcp_host": "gps-bridge.local",
      "target_bdaddr": "00:11:22:33:44:55",
      "log_bt_rx_log_uri": "content://com.android.externalstorage.documents/tree/primary%3AMyTrips",
      "usb_device_name": "/dev/bus/usb/001/004",
      // connection reach (WP8): a file the person chose and a scanned receiver's address
      "demo_uri": "content://com.android.providers.downloads.documents/document/42",
      "demo_name": "trip-to-grandma.nmea",
      "ble_scan_addr": "C0:FF:EE:00:00:01",
      // corrections profiles (WP1): saved casters with logins, a position typed for the GGA
      "ntrip_profiles": '[{"id":1,"name":"Farm","host":"caster.home.lan","user":"field-account-7","pass":"s3cret-pass"}]',
      "ntrip_gga_pos": "48.1173,11.5167",
      "nmea_out_client_host": "rtk-base.myfarm.example",
      // base map (WP19): a tile address with a key, its credit, a chosen file
      "map_custom_url": "https://tiles.example.com/{z}/{x}/{y}.jpg?key=abc123",
      "map_custom_credit": "My county orthophoto",
      "map_file_uri": "content://com.android.providers.downloads.documents/document/77",
      "map_file_name": "farm-2026.mbtiles",
      // WP16: a head unit's port and a radio's device name
      "serial_path": "/dev/ttyS1",
      "usb_radio_name": "/dev/bus/usb/001/005",
      // experimental outputs (WP17): the caster this phone pushes to, its login, a LAN host
      "ntrip_srv_host": "caster.home.lan",
      "ntrip_srv_mount": "MYBASE01",
      "ntrip_srv_user": "field-account-7",
      "ntrip_srv_pass": "s3cret-pass",
      "map_last_view": "6.700000,101.620000,14.0",
    };
    for (final e in values.entries) {
      final line = settingLogText(e.key, e.value);
      expect(line, "setting: ${e.key} = (set)", reason: e.key);
      expect(settingLogText(e.key, ""), "setting: ${e.key} = (empty)");
    }
    for (final k in otherSettings) {
      final secret = values.containsKey(k);
      expect(secretSettings.contains(k), secret, reason: "$k: masked exactly when it can be personal");
    }
    expect(settingLogText("ntrip_port", "2101"), "setting: ntrip_port = 2101");
    expect(settingLogText("use_ntrip", true), "setting: use_ntrip = true");
    // experimental switches (WP13): ids and on/off only
    expect(settingLogText("exp_on", true), "setting: exp_on = true");
    expect(settingLogText("exp_usb", false), "setting: exp_usb = false");
  });

  // An error that repeats with only its numbers changing (every frame, every event) is one
  // full text and then a short line at 10, 100, 1000: a day of it at 10 Hz is 6 lines.
  test('L10 checked: an error repeating all day at 10 Hz is one report and five counts', () {
    var full = 0, counted = 0;
    for (var i = 0; i < 864000; i++) {
      final t = errorLogText("DART UNCAUGHT: RangeError (index): Invalid value: Not in inclusive range 0..${i % 7}: ${i + 8}\n#0 frame\n#1 frame");
      if (t == null) {
        continue;
      }
      if (t.contains("#0 frame")) {
        full++;
      } else {
        counted++;
        expect(t.contains("\n"), isFalse, reason: "a counted line is one line");
      }
    }
    expect(full, 1);
    expect(counted, 5, reason: "10, 100, 1000, 10000, 100000");
  });
}
