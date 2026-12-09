// Review round R15, reviewer B.
//
// R15-B1: last_connect_dev.json (what a Tasker CONNECT, the quick tile, the widget and a boot
// start connect with) was written at a Connect tap, and since R14-B4 by setLiveArgs / set_alarms.
// Every other setting changed in Settings since the last Connect tap stayed as it was there:
// "Start at boot" turned off still started at boot (Autostart reads `autostart` from the file),
// an NMEA output closed to the network was opened to it again, a caster the person removed got
// the saved password and the position, a DEMO replay no longer "sent to apps" was sent as real,
// recording turned off recorded. On c5cfe1c nothing gives the service these settings between
// two Connect taps (there is no such call: this file does not compile there).
import 'dart:convert';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/saved_args.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

void main() {
  late FakePlatform fp;

  Future<void> start(Map<String, Object> prefs) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    connectStatus.value = "";
    granted_perm = false;
    mockStatusReset();
    sessionReceiverName.value = "";
    sessionSeen = false;
    savedArgsReset();
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": glo, "source": "bt", ...prefs});
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
    app.log_dir = "/data/log";
  }

  // the push is a microtask, then a platform call and its answer
  Future<void> settle(WidgetTester tester) async {
    for (var i = 0; i < 4; i++) {
      await tester.pump();
    }
  }

  Map<Object?, Object?> sent() => fp.lastArgs["settings_args"] as Map<Object?, Object?>;
  int pushes() => fp.calls["settings_args"] ?? 0;

  testWidgets('R15-B1 a setting changed after the Connect tap reaches the saved connect settings', (tester) async {
    await start({
      'autostart': true,
      'reconnect': true,
      'nmea_out_server': true,
      'nmea_out_lan': true,
      'log_bt_rx': true,
      'disable_ntrip': false,
      'use_ntrip': true,
      'ntrip_host': 'caster.example.org',
      'ntrip_port': '2101',
      'ntrip_mountpoint': 'NEAR',
      'ntrip_user': 'me',
      'ntrip_pass': 'secret-pass',
      'demo_mock': true,
      'reconnect_interval_secs': 15,
    });
    final p = app.prefService;
    final stop = followSettings(p);
    addTearDown(stop);
    await settle(tester);
    expect(pushes(), 1, reason: "once at start: settings a device manager or an update changed while closed");
    expect(sent()['autostart'], isTrue);
    expect(sent()['nmea_out_lan'], isTrue);
    expect(sent()['log_bt_rx_log_uri'], "/data/log");
    expect(sent()['demo_mock'], isTrue);
    expect(sent()['ntrip_host'], 'caster.example.org');

    // the person turns each off in Settings and does not tap Connect again
    await p.set('autostart', false);
    await settle(tester);
    expect(sent()['autostart'], isFalse, reason: "a boot start reads this from the saved connect settings");
    await p.set('nmea_out_lan', false);
    await settle(tester);
    expect(sent()['nmea_out_lan'], isFalse, reason: "a tile start must not open the output to the network again");
    await p.set('demo_mock', false);
    await settle(tester);
    expect(sent()['demo_mock'], isFalse, reason: "a Tasker start must not send a DEMO replay to apps as real");
    await p.set('log_bt_rx', false);
    await settle(tester);
    expect(sent()['log_bt_rx_log_uri'], "", reason: "recording off");
    await p.set('disable_ntrip', true);
    await settle(tester);
    expect(sent()['disable_ntrip'], isTrue);
    await p.set('ntrip_host', '');
    await p.set('ntrip_pass', '');
    await settle(tester);
    expect(sent()['ntrip_host'], '');
    expect(sent()['ntrip_pass'], '', reason: "a removed caster's password does not stay for the next start");
    await p.set('reconnect_interval_secs', 60);
    await settle(tester);
    expect(sent()['reconnect_interval_secs'], 60);

    // never the receiver, "open an app" or what setLiveArgs / set_alarms already send
    await p.set('open_app', 'com.example.maps');
    await p.set('target_bdaddr', 'AA:BB:CC:DD:EE:FF');
    await p.set('source', 'demo');
    await settle(tester);
    for (final k in const ['bdaddr', 'source', 'open_app', 'demo_uri', 'tcp_host', 'usb_device_name', 'mock_send', 'mock_lat_offset_meters', 'alarm_link']) {
      expect(sent().containsKey(k), isFalse, reason: k);
    }
    // nothing personal in the trace: no host, password or folder
    final lines = fp.dlogTail.join("\n");
    for (final s in const ['caster.example.org', 'secret-pass', '/data/log', 'NEAR']) {
      expect(lines.contains(s), isFalse, reason: s);
    }
  });

  testWidgets('R15-B1 one push per change, none for a setting that is not a connect setting, a failed push is tried again', (tester) async {
    await start({'autostart': false, 'nmea_out_lan': false});
    final p = app.prefService;
    final stop = followSettings(p);
    await settle(tester);
    expect(pushes(), 1);
    await p.set('app_theme', 'light');
    await p.set('coord_format', 'dms');
    await settle(tester);
    expect(pushes(), 1, reason: "the look is not a connect setting: nothing to give the service");
    // several settings stored in one turn (a profile switch, a settings file) end as the last state
    await p.set('ntrip_host', 'a.example.org');
    await p.set('ntrip_host', 'b.example.org');
    await p.set('ntrip_mountpoint', 'M2');
    await settle(tester);
    expect(sent()['ntrip_host'], 'b.example.org');
    expect(sent()['ntrip_mountpoint'], 'M2');
    final n = pushes();
    // the Java side fails once: the next change sends the whole state again
    fp.failing.add("settings_args");
    await p.set('autostart', true);
    await settle(tester);
    fp.failing.remove("settings_args");
    await p.set('nmea_out_lan', true);
    await settle(tester);
    expect(pushes(), n + 2);
    expect(sent()['autostart'], isTrue, reason: "the change whose push failed is not lost");
    expect(sent()['nmea_out_lan'], isTrue);
    stop();
    await p.set('autostart', false);
    await settle(tester);
    expect(pushes(), n + 2, reason: "removed: no more pushes");
  });

  // the list in settingsConnectArgs is kept beside connect()'s by this test: a connect arg that
  // comes from a setting and is not sent with the settings would drift again
  testWidgets('R15-B1 every settings-made connect arg is among the saved settings, with the value Connect sends', (tester) async {
    await start({
      'autostart': true,
      'reconnect': true,
      'log_bt_rx': true,
      'nmea_out_server': true,
      'nmea_out_port': '10110',
      'rec_gpx': true,
      'rec_interval_s': 5,
      'ntrip_host': 'caster.example.org',
      'ntrip_port': '2101',
      'ntrip_mountpoint': 'NEAR',
      'ntrip_gga_pos': '13.5, 100.5',
      'device_cep': '2.5',
      'secure': false,
      'reconnect_max_tries': 10,
    });
    granted_perm = true;
    await connect();
    final c = fp.lastConnectArgs!;
    final s = settingsConnectArgs(app.prefService, app.log_dir);
    const notSettings = {'bdaddr', 'source', 'open_app', 'ble_gap_scan_mode', 'bt_le', 'bt_name', 'mock_timestamp_offset_secs'};
    final missing = <Object?>[];
    for (final k in c.keys) {
      final key = k as String;
      if (notSettings.contains(key) || key.startsWith('mock_') || key.startsWith('alarm_')) {
        continue;
      }
      if (!s.containsKey(key) || jsonEncode(s[key]) != jsonEncode(c[key])) {
        missing.add("$key: connect ${c[key]} / settings ${s[key]}");
      }
    }
    expect(missing, isEmpty);
    expect(c.length, greaterThan(40), reason: "premise: the connect args were read");
    // no radio chosen: said, so a saved corr_src=usb_radio does not stay
    expect(s['corr_src'], 'ntrip');
    fp.btConnected = false;
  });
}
