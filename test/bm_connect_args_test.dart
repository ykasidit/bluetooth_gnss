// batray_merge phase 0 (docs/batray_merge_plan.md), review gap: what the UI gives the service at a Connect tap
// ("connect") and at each settings change ("settings_args"), from the stored settings alone. The Java shell
// of phase 4 must send the same keys with the same types and values, and must leave the store as the app's
// start does today (defaults written, migrateNtripSwitch, ensureProfiles) for an install upgraded from 2.1.5.
// The golden is also read by Java (test_bm_connect_args: the service takes every scenario's args; test_bm_prefs:
// the `prefs:` lines are what the FlutterSharedPreferences.xml fixtures decode to).
// Regenerate only on purpose: GOLDEN_WRITE=1 flutter test test/bm_connect_args_test.dart
import 'dart:collection';
import 'dart:convert';
import 'dart:io';

import 'package:bluetooth_gnss/alarm_view.dart' show pushAlarms;
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/experimental.dart' show tellServiceExperimental;
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/ntrip_settings.dart' show ensureProfiles;
import 'package:bluetooth_gnss/saved_args.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

const String golden = "test/golden/connect_args.txt";
const glo = "00:11:22:33:44:55";

/// What 2.1.5's main() wrote at its first start (git show v2.1.5:lib/main.dart, setDefaultValues).
const Map<String, Object> defaults215 = {
  'reconnect': false,
  'secure': true,
  'check_settings_location': false,
  'log_bt_rx': false,
  'disable_ntrip': false,
  'ble_gap_scan_mode': false,
  'ble_uart_mode': false,
  'ble_qstarz_mode': false,
  'autostart': false,
  'list_nearest_streams_first': true,
  'ntrip_host': "caster.centipede.fr",
  'ntrip_port': "2101",
  'mock_timestamp_use_system_time': true,
  'mock_timestamp_offset_secs': "0.0",
  'mock_lat_offset_meters': "0.0",
  'mock_lon_offset_meters': "0.0",
  'mock_alt_offset_meters': "0.0",
};

/// name -> the store before the app starts. The upgrade_215 and current maps are the fixtures
/// android/app/src/test/resources/bm_golden/FlutterSharedPreferences_*.xml (test_bm_prefs compares).
final Map<String, Map<String, Object>> scenarios = {
  // a new install: nothing stored but the receiver chosen
  'fresh': {'target_bdaddr': glo},
  // 2.1.5, a car tablet: its defaults and a receiver, nothing else touched
  'upgrade_215_plain': {...defaults215, 'target_bdaddr': glo},
  // 2.1.5, an RTK user: caster with an account, boot start, auto-reconnect, logging, a test offset
  'upgrade_215': {
    ...defaults215,
    'target_bdaddr': glo,
    'autostart': true,
    'reconnect': true,
    'secure': false,
    'log_bt_rx': true,
    'log_bt_rx_log_uri': "content://com.android.externalstorage.documents/tree/primary%3Agnss",
    'ntrip_host': "caster.example.org",
    'ntrip_port': "2101",
    'ntrip_mountpoint': "NEAR & FAR",
    'ntrip_user': "user@example.org",
    'ntrip_pass': "p<a>s\"s",
    'mock_lat_offset_meters': "1.5",
    'mock_timestamp_offset_secs': "-18",
    'ref_lat_lon': "13.7563,100.5018",
  },
  // this build, settings of every stored type changed from their defaults
  'current': {
    'target_bdaddr': glo,
    'source': "bt",
    'autostart': true,
    'reconnect': true,
    'reconnect_interval_secs': 30,
    'reconnect_max_tries': 10,
    'use_ntrip': true,
    'disable_ntrip': false,
    'ntrip_host': "caster.example.org",
    'ntrip_port': "443",
    'ntrip_mountpoint': "NEAR",
    'ntrip_user': "user",
    'ntrip_pass': "pass",
    'log_bt_rx': true,
    'rec_gpx': true,
    'rec_interval_s': 5,
    'nmea_out_server': true,
    'nmea_out_port': "10110",
    'alarm_link': true,
    'alarm_acc_cm': 50,
    'mock_send': true,
    'mock_alt_offset_meters': "-2.25",
    'device_cep': "2.5",
    'len_unit': "feet",
    'app_lang': "ja",
  },
};

String rows(String what, Map<Object?, Object?> m) {
  final b = StringBuffer();
  for (final e in SplayTreeMap<String, Object?>.from(m.map((k, v) => MapEntry(k.toString(), v))).entries) {
    b.writeln("$what | ${e.key} | ${e.value.runtimeType} | ${jsonEncode(e.value)}");
  }
  return b.toString();
}

void main() {
  testWidgets('connect and settings_args: keys, types and values from the stored settings', (tester) async {
    final out = StringBuffer();
    for (final sc in scenarios.entries) {
      // each scenario from an empty store
      await initPrefs();
      for (final k in app.prefService.getKeys().toList()) {
        await app.prefService.remove(k);
      }
      await initPrefs(sc.value);
      // the app's start, as main() does it
      await app.prefService.setDefaultValues(app.appDefaults);
      await app.migrateNtripSwitch(app.prefService);
      await ensureProfiles(app.prefService);
      final stored = {for (final k in app.prefService.getKeys()) k: app.prefService.get<Object>(k)};

      paramMap.clear();
      connectState.value = ConnectState.Loading;
      connectStatus.value = "";
      granted_perm = true;
      mockStatusReset();
      sessionReceiverName.value = "";
      sessionSeen = false;
      savedArgsReset();
      final fp = FakePlatform()..install();
      fp.bdMap = {glo: "Garmin GLO 2"};
      app.log_dir = "/data/log";
      await connect();
      final c = fp.lastConnectArgs;
      expect(c, isNotNull, reason: "${sc.key}: Connect reached the service (${connectStatus.value})");
      out.writeln("## ${sc.key}");
      out.writeln("prefs: ${jsonEncode(SplayTreeMap<String, Object>.from(sc.value))}");
      out.write(rows("stored", stored));
      out.write(rows("connect", c!));
      out.write(rows("settings_args", settingsConnectArgs(app.prefService, app.log_dir)));
      // the live pushes of a running session: "Sent to Android" at each change, the alarms, the experimental switches
      await setLiveArgs();
      await pushAlarms(app.prefService);
      await tellServiceExperimental(app.prefService);
      for (final m in const ["setLiveArgs", "set_alarms", "set_experimental"]) {
        out.write(rows(m, fp.lastArgs[m] as Map<Object?, Object?>));
      }
      fp.btConnected = false;
      fp.uninstall();
    }
    final got = out.toString();
    if (Platform.environment["GOLDEN_WRITE"] != null) {
      File(golden).writeAsStringSync(got);
      return;
    }
    final want = File(golden).readAsStringSync();
    if (want != got) {
      final w = want.split("\n"), g = got.split("\n");
      final at = List.generate(w.length < g.length ? w.length : g.length, (i) => i).firstWhere((i) => w[i] != g[i], orElse: () => w.length);
      fail("connect args changed at line ${at + 1}:\n- ${at < w.length ? w[at] : ''}\n+ ${at < g.length ? g[at] : ''}\n(GOLDEN_WRITE=1 only if the change is meant; the Java shell sends the same)");
    }
  });
}
