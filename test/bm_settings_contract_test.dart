// batray_merge phase 0 (docs/batray_merge_plan.md): the stored settings, pinned. The Java shell of phase 4 reads
// and writes the same Android SharedPreferences file Flutter writes today (FlutterSharedPreferences.xml, keys
// "flutter." + "pref_" + key); an install upgraded from 2.1.5 (Play) or from this build must keep every value.
// Regenerate the golden only on purpose: GOLDEN_WRITE=1 flutter test test/bm_settings_contract_test.dart
import 'dart:convert';
import 'dart:io';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/main.dart' show appDefaults;
import 'package:bluetooth_gnss/settings_file.dart';
import 'package:flutter_test/flutter_test.dart';

const String golden = "test/golden/settings_contract.txt";

/// The keys 2.1.5 (the version on Play) stored, with the type of the value it stored
/// (git show v2.1.5:lib/*.dart: setDefaultValues, prefService.get/set, Pref widgets).
const Map<String, Type> keys215 = {
  "autostart": bool,
  "ble_gap_scan_mode": bool,
  "ble_uart_mode": bool,
  "ble_qstarz_mode": bool,
  "check_settings_location": bool,
  "disable_ntrip": bool,
  "list_nearest_streams_first": bool,
  "log_bt_rx": bool,
  "log_bt_rx_log_uri": String,
  "mock_alt_offset_meters": String,
  "mock_lat_offset_meters": String,
  "mock_lon_offset_meters": String,
  "mock_timestamp_offset_secs": String,
  "mock_timestamp_use_system_time": bool,
  "ntrip_host": String,
  "ntrip_mountpoint": String,
  "ntrip_pass": String,
  "ntrip_port": String,
  "ntrip_user": String,
  "reconnect": bool,
  "ref_lat_lon": String,
  "secure": bool,
  "target_bdaddr": String,
};

String table() {
  final keys = {...appDefaults.keys, ...otherSettings, ...settingSpecs.keys, ...secretSettings, ...deviceOnlySettings}.toList()..sort();
  final b = StringBuffer("# key | default | default type | spec | private | device only\n");
  for (final k in keys) {
    final d = appDefaults[k];
    final s = settingSpecs[k];
    final spec = s == null ? "-" : "${s.kind.name}${s.choices.isEmpty ? "" : " ${jsonEncode(s.choices)}"}${s.kind == SKind.number ? " ${s.min}..${s.max}" : ""}";
    b.writeln("$k | ${d == null ? "-" : jsonEncode(d)} | ${d?.runtimeType ?? "-"} | $spec | ${secretSettings.contains(k)} | ${deviceOnlySettings.contains(k)}");
  }
  return b.toString();
}

void main() {
  test('the settings table (keys, defaults, types, specs, privacy) is unchanged', () {
    final got = table();
    if (Platform.environment["GOLDEN_WRITE"] != null) {
      File(golden).writeAsStringSync(got);
      return;
    }
    final want = File(golden).readAsStringSync();
    if (want != got) {
      final w = want.split("\n"), g = got.split("\n");
      final at = List.generate(w.length < g.length ? w.length : g.length, (i) => i).firstWhere((i) => w[i] != g[i], orElse: () => w.length);
      fail("settings contract changed at line ${at + 1}:\n- ${at < w.length ? w[at] : ''}\n+ ${at < g.length ? g[at] : ''}\n(GOLDEN_WRITE=1 only if the change is meant, then the phase 4 Java reader follows)");
    }
  });

  test('every key 2.1.5 stored is still known, with the same value type', () {
    final known = {...appDefaults.keys, ...otherSettings, ...settingSpecs.keys};
    for (final e in keys215.entries) {
      expect(known, contains(e.key), reason: "${e.key}: a 2.1.5 install keeps this value; the app must still read it");
      final d = appDefaults[e.key];
      if (d != null) expect(d.runtimeType, e.value, reason: "${e.key}: 2.1.5 stored a ${e.value}; reading it as another type loses it");
    }
  });

  test('the stored key prefix is unchanged (the Java shell reads flutter.pref_<key>)', () {
    final main = File("lib/main.dart").readAsStringSync();
    expect(main, contains('PrefServiceShared.init(prefix: "pref_")'));
  });
}
