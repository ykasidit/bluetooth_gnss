// WP19 settings file and managed configuration: every stored setting has a type and range or is
// known as this phone's own; private ones leave only when asked; a file or a device manager's
// configuration is taken whole or not at all, with reasons; app_restrictions.xml is the table's.
//
// After a change of the table: WRITE_APP_RESTRICTIONS=1 flutter test test/settings_file_test.dart
import 'dart:convert';
import 'dart:io';

import 'package:bluetooth_gnss/alarm_logic.dart';
import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/settings_file.dart';
import 'package:bluetooth_gnss/settings_transfer.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const restrictionsPath = "android/app/src/main/res/xml/app_restrictions.xml";

Map<String, Object> get defaults => {...app.appDefaults, ...alarmDefaults};

String fileOf(Map<String, Object?> settings, {int version = 1}) =>
    jsonEncode({"app": settingsFileApp, "kind": settingsFileKind, "version": version, "settings": settings});

void main() {
  test('every stored setting has a spec or is this phone\'s own; no spec without a stored setting', () {
    final stored = {...defaults.keys, ...otherSettings, ...secretSettings};
    for (final k in stored) {
      final kinds = [settingSpecs.containsKey(k), deviceOnlySettings.contains(k), noPageSettings.contains(k)];
      expect(kinds.where((x) => x).length, 1, reason: "$k: a spec, this phone's own, or without a page - exactly one");
    }
    for (final k in [...settingSpecs.keys, ...deviceOnlySettings, ...noPageSettings]) {
      expect(stored.contains(k), isTrue, reason: "a spec for a setting the app never stores: $k");
    }
  });

  test('every default value passes its own spec', () {
    for (final e in defaults.entries.where((e) => !deviceOnlySettings.contains(e.key) && !noPageSettings.contains(e.key))) {
      expect(settingValueError(e.key, e.value), isNull, reason: "${e.key} = ${e.value}");
    }
  });

  test('values: positive and negative per kind', () {
    final ok = <String, Object>{
      'reconnect': true,
      'reconnect_interval_secs': 30,
      'source': 'usb',
      'ntrip_port': '2101',
      'device_cep': '2.5',
      'mock_lat_offset_meters': '-12.5',
      'mock_antenna_height_m': '1.8',
      'ref_lat_lon': '13.7,100.5',
      'ntrip_gga_pos': '',
      'ntrip_host': 'caster.example',
      'ntrip_profiles': '[{"id":1,"name":"A","host":"h","port":"2101"}]',
      'ntrip_profile_active': 1,
      'stored_points': '[]',
      'usb_baud': '115200',
      'alarm_acc_cm': 10,
    };
    for (final e in ok.entries) {
      expect(settingValueError(e.key, e.value), isNull, reason: "${e.key} = ${e.value}");
    }
    final bad = <String, Object>{
      'reconnect': 'true',
      'reconnect_interval_secs': 16,
      'source': 'serial9', // 'serial' is a source since WP16
      'ntrip_port': '0x835',
      'device_cep': '0',
      'mock_lat_offset_meters': 'NaN',
      'mock_antenna_height_m': '101',
      'ref_lat_lon': '91,0',
      'ntrip_gga_pos': '13.7',
      'ntrip_host': 'a\u0000b',
      'ntrip_profiles': '{"id":1}',
      'ntrip_profile_active': 1.5,
      'stored_points': 'x',
      'usb_baud': 115200,
      'alarm_acc_cm': 7,
      'speed_unit': 'furlongs',
      'usb_device_name': '/dev/bus/usb/001/002',
      'no_such_setting': true,
    };
    for (final e in bad.entries) {
      expect(settingValueError(e.key, e.value), isNotNull, reason: "${e.key} = ${e.value}");
    }
    expect(settingValueError('ntrip_user', "x" * (settingsTextMax + 1)), isNotNull);
    final many = jsonEncode([for (var i = 0; i < 60; i++) {"id": i + 1, "name": "$i", "host": "h", "port": "2101"}]);
    expect(settingValueError('ntrip_profiles', many), isNotNull, reason: "over profilesMax");
  });

  test('export: private settings only when asked, this phone\'s own never; the file reads back whole', () {
    final store = <String, Object>{
      ...defaults,
      'ntrip_user': 'jane',
      'ntrip_pass': 's3cret',
      'ntrip_host': 'caster.example',
      'target_bdaddr': '00:11:22:33:44:55',
      'usb_device_name': '/dev/bus/usb/001/002',
      'demo_uri': 'content://x/1',
      'map_base': 'usgs',
      'device_cep': '3.0',
    };
    final plain = settingsExport((k) => store[k], private: false)["settings"] as Map;
    for (final k in secretSettings) {
      expect(plain.containsKey(k), isFalse, reason: k);
    }
    for (final k in deviceOnlySettings) {
      expect(plain.containsKey(k), isFalse, reason: k);
    }
    expect(plain['map_base'], 'usgs');
    final all = settingsExportText((k) => store[k], private: true, appVersion: "2026.12.091+202612091");
    expect(jsonDecode(all)["private_included"], true);
    expect(all, contains("s3cret"));
    expect(all, isNot(contains("/dev/bus/usb")));
    final back = settingsImport(all);
    expect(back.ok, isTrue, reason: "${back.refused}");
    expect(back.values['ntrip_pass'], 's3cret');
    expect(back.values['device_cep'], '3.0');
    expect(back.values['reconnect_interval_secs'], 15);
    expect(back.privateCount, 7, reason: "user, pass, host, address, antenna height; the local caster mountpoint and UDP host (WP17) have defaults");
    for (final e in back.values.entries) {
      expect(store[e.key], e.value, reason: e.key);
    }
    // a stored value this version would refuse stays home rather than make the file unreadable
    final odd = settingsExport((k) => k == 'speed_unit' ? 'furlongs' : store[k], private: false)["settings"] as Map;
    expect(odd.containsKey('speed_unit'), isFalse);
  });

  test('import: refused whole, with reasons, for any problem; numbers typed in fields stored as text', () {
    for (final (text, why) in [
      ("not json", "not a JSON file"),
      ('{"app":"Other","kind":"settings","version":1,"settings":{}}', "not a settings file of this app"),
      ('[1,2]', "not a settings file of this app"),
      (fileOf({}, version: 2), "made by a newer version of the app"),
      (fileOf({}, version: 0), "not a settings file of this app"),
      ('{"app":"Bluetooth GNSS","kind":"settings","version":1}', "no settings in it"),
      ("x" * (settingsFileMaxBytes + 1), "larger than 1 MB"),
    ]) {
      final r = settingsImport(text);
      expect(r.ok, isFalse, reason: text.length > 80 ? "big" : text);
      expect(r.refused.single.why, why);
      expect(r.values, isEmpty);
    }
    final r = settingsImport(fileOf({'reconnect': true, 'speed_unit': 'mph', 'no_such': 1, 'reconnect_interval_secs': 7, 'demo_uri': 'x'}));
    expect(r.ok, isFalse);
    expect(r.values, isEmpty, reason: "nothing half applied");
    expect(r.refused.map((p) => p.key).toSet(), {'no_such', 'reconnect_interval_secs', 'demo_uri'});
    expect(r.refused.firstWhere((p) => p.key == 'reconnect_interval_secs').toString(), "reconnect_interval_secs: must be one of 5, 15, 30, 60");
    final many = settingsImport(fileOf({for (var i = 0; i < 50; i++) "k$i": 1}));
    expect(many.refused.length, settingsReasonsMax);
    final n = settingsImport(fileOf({'device_cep': 2, 'mock_alt_offset_meters': -1.5}));
    expect(n.ok, isTrue);
    expect(n.values, {'device_cep': '2', 'mock_alt_offset_meters': '-1.5'});
    expect(settingsImport(fileOf({})).ok, isTrue, reason: "an empty file changes nothing and is fine");
  });

  test('every problem template has Japanese with the same placeholders', () {
    final whys = <String>{
      for (final k in [...settingSpecs.keys, 'usb_device_name', 'x']) settingValueError(k, const Object())?.why ?? "",
      "not a JSON file", "not a settings file of this app", "made by a newer version of the app", "no settings in it",
      "larger than 1 MB", "not offered to device managers",
    }..remove("");
    for (final w in whys) {
      expect(jaText.containsKey(w), isTrue, reason: "no Japanese for: $w");
      final ph = RegExp(r"\{[a-z]+\}");
      expect(ph.allMatches(jaText[w]!).map((m) => m[0]).toSet(), ph.allMatches(w).map((m) => m[0]).toSet(), reason: w);
    }
  });

  test('app_restrictions.xml is made from the table: types and keys', () {
    final want = appRestrictionsXml();
    if (Platform.environment["WRITE_APP_RESTRICTIONS"] == "1") File(restrictionsPath).writeAsStringSync(want);
    expect(File(restrictionsPath).readAsStringSync(), want, reason: "run WRITE_APP_RESTRICTIONS=1 flutter test test/settings_file_test.dart");
    expect(managedKeys, isNot(contains('stored_points')));
    expect(managedKeys, isNot(contains('ntrip_profiles')));
    expect(managedKeys, contains('ntrip_pass'), reason: "a fleet sets its caster login");
    expect(want, contains('android:key="reconnect" android:restrictionType="bool"'));
    expect(want, contains('android:key="reconnect_interval_secs" android:restrictionType="integer"'));
    expect(want, contains('android:key="device_cep" android:restrictionType="string"'));
    for (final k in deviceOnlySettings) {
      expect(want, isNot(contains('"$k"')));
    }
  });

  test('managed configuration: whole or nothing; the log line names settings, never values', () {
    final ok = managedCheck({'ntrip_host': 'fleet-caster.example', 'ntrip_pass': 'pw', 'reconnect': true, 'reconnect_interval_secs': 5});
    expect(ok.ok, isTrue);
    expect(managedLogText(ok), "settings: device manager set 4 settings (2 private)");
    for (final b in <Map<Object?, Object?>>[
      {'stored_points': '[]'},
      {'ntrip_profiles': '[]'},
      {'reconnect': ['Long']}, // a type Java could not pass on (settings_io.plain)
      {'reconnect': 'true'},
      {'reconnect_interval_secs': 16, 'ntrip_pass': 'pw'},
      {'usb_device_name': '/dev/bus/usb/001/002'},
    ]) {
      final r = managedCheck(b);
      expect(r.ok, isFalse, reason: "$b");
      expect(r.values, isEmpty);
      final line = managedLogText(r);
      expect(line, isNot(contains('pw')));
      expect(line, isNot(contains('/dev')));
      expect(line, isNot(contains('Long')));
    }
    expect(managedLogText(managedCheck({'evil key with value': 1})), contains("other"));
  });

  testWidgets('at start: a device manager\'s settings are stored and named in Settings; a refused one changes nothing', (tester) async {
    final fp = FakePlatform()..install();
    await initPrefs({'reconnect': false, 'ntrip_host': 'old.example'});
    fp.managedConfig = {'reconnect': true, 'ntrip_host': 'fleet.example', 'use_ntrip': true};
    final r = await applyManagedConfig(app.prefService);
    expect(r!.ok, isTrue);
    expect(app.prefService.get('reconnect'), true);
    expect(app.prefService.get('ntrip_host'), 'fleet.example');
    expect(app.prefService.get('disable_ntrip'), false, reason: "kept in step with use_ntrip");
    expect(managedSet.value, ['ntrip_host', 'reconnect', 'use_ntrip']);
    expect(fp.dlogTail.join("\n"), isNot(contains("fleet.example")));
    await tester.pumpWidget(PrefService(
        service: app.prefService, child: const MaterialApp(home: Scaffold(body: SettingsTransferSection()))));
    expect(find.textContaining("device manager set 3 settings"), findsOneWidget);

    fp.managedConfig = {'reconnect': false, 'ntrip_host': 'other.example', 'reconnect_interval_secs': 7};
    final bad = await applyManagedConfig(app.prefService);
    expect(bad!.ok, isFalse);
    expect(app.prefService.get('reconnect'), true, reason: "nothing half applied");
    expect(app.prefService.get('ntrip_host'), 'fleet.example');
    fp.managedConfig = {};
    expect(await applyManagedConfig(app.prefService), isNull, reason: "no device manager");
    managedSet.value = const [];
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('Export shares a file without private settings unless ticked; Import asks, then stores', (tester) async {
    final fp = FakePlatform()..install();
    await initPrefs({'ntrip_pass': 's3cret', 'ntrip_user': 'jane', 'speed_unit': 'auto'});
    final tmp = Directory.systemTemp.createTempSync("settings_share");
    addTearDown(() => tmp.deleteSync(recursive: true));
    app.log_dir = tmp.path;
    final shared = <String>[];
    final m = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    const share = MethodChannel("dev.fluttercommunity.plus/share");
    m.setMockMethodCallHandler(share, (call) async {
      final paths = (call.arguments as Map)["paths"] as List;
      shared.add(File(paths.single as String).readAsStringSync());
      return "dev.fluttercommunity.plus/share/success";
    });
    addTearDown(() => m.setMockMethodCallHandler(share, null));
    await tester.pumpWidget(PrefService(
        service: app.prefService, child: const MaterialApp(home: Scaffold(body: SettingsTransferSection()))));

    Future<void> export(bool private) async {
      await tester.tap(find.byKey(const ValueKey("settings_export")));
      await tester.pumpAndSettle();
      expect(find.text("Include private settings"), findsOneWidget);
      if (private) {
        await tester.tap(find.byKey(const ValueKey("export_private")));
        await tester.pump();
        expect(find.textContaining("Anyone who gets this file"), findsOneWidget);
      }
      await tester.runAsync(() async {
        await tester.tap(find.byKey(const ValueKey("export_go")));
        for (var i = 0; i < 50 && (shared.length < (private ? 2 : 1) || Directory("${tmp.path}/share_tmp").existsSync()); i++) {
          await Future<void>.delayed(const Duration(milliseconds: 20));
          await tester.pump();
        }
      });
      await tester.pumpAndSettle();
    }

    await export(false);
    expect(shared.length, 1);
    expect(shared[0], isNot(contains("s3cret")));
    expect(shared[0], isNot(contains("jane")));
    expect(jsonDecode(shared[0])["private_included"], false);
    await export(true);
    expect(shared[1], contains("s3cret"));
    expect(Directory("${tmp.path}/share_tmp").existsSync(), isFalse, reason: "the file does not wait after the share");
    final trace = fp.dlogTail.join("\n");
    expect(trace, contains("settings: exported"));
    expect(trace, isNot(contains("s3cret")));

    // import: a refused file shows its problems and changes nothing
    fp.settingsPick = {"text": fileOf({'speed_unit': 'mph', 'reconnect_interval_secs': 7})};
    await tester.tap(find.byKey(const ValueKey("settings_import")));
    await tester.pumpAndSettle();
    expect(find.text("Settings not imported"), findsOneWidget);
    expect(find.textContaining("reconnect_interval_secs: must be one of 5, 15, 30, 60"), findsOneWidget);
    await tester.tap(find.text("Close"));
    await tester.pumpAndSettle();
    expect(app.prefService.get('speed_unit'), 'auto');

    // a good file: asked first, Cancel keeps everything
    fp.settingsPick = {"text": fileOf({'speed_unit': 'mph', 'ntrip_pass': 'new-pass'})};
    await tester.tap(find.byKey(const ValueKey("settings_import")));
    await tester.pumpAndSettle();
    expect(find.textContaining("2 settings, 1 of them private"), findsOneWidget);
    await tester.tap(find.text("Cancel"));
    await tester.pumpAndSettle();
    expect(app.prefService.get('speed_unit'), 'auto');
    await tester.tap(find.byKey(const ValueKey("settings_import")));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey("import_go")));
    await tester.pumpAndSettle();
    expect(app.prefService.get('speed_unit'), 'mph');
    expect(app.prefService.get('ntrip_pass'), 'new-pass');
    expect(fp.dlogTail.join("\n"), isNot(contains("new-pass")));
    // too big or unreadable: said, nothing changed
    fp.settingsPick = {"error": "too_big"};
    await tester.tap(find.byKey(const ValueKey("settings_import")));
    await tester.pumpAndSettle();
    expect(find.text("Not imported: the file is larger than 1 MB."), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
  });
}
