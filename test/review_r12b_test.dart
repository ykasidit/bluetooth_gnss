// Review round R12, reviewer B (Dart correctness and privacy across WP12-WP20). One test per
// finding (R12-Bn), each failing on 4dadfd7.
import 'dart:convert';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/compass.dart';
import 'package:bluetooth_gnss/coord_format.dart';
import 'package:bluetooth_gnss/corrections_view.dart' show activeProfile;
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_base.dart';
import 'package:bluetooth_gnss/map_base_logic.dart';
import 'package:bluetooth_gnss/ntrip_profiles.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart';
import 'package:bluetooth_gnss/settings_file.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
import 'package:bluetooth_gnss/settings_transfer.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

String fileOf(Map<String, Object?> settings) =>
    jsonEncode({"app": settingsFileApp, "kind": settingsFileKind, "version": 1, "settings": settings});

const _a = NtripProfile(id: 1, name: "Home", host: "a.example", port: "2101", mount: "AAA", user: "ann", pass: "pa");
const _c = NtripProfile(id: 3, name: "Work", host: "c.example", port: "2102", mount: "CCC", user: "cat", pass: "pc");

Future<void> profiles(List<NtripProfile> l, NtripProfile active) async {
  final p = app.prefService;
  for (final e in prefsOfProfile(active).entries) {
    await p.set(e.key, e.value);
  }
  await p.set(activeKey, active.id);
  await p.set(profilesKey, encodeProfiles(l));
}

void main() {
  late FakePlatform fp;

  Future<void> start([Map<String, Object> prefs = const {}]) async {
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs(prefs);
    await app.prefService.setDefaultValues(app.appDefaults);
  }

  // R12-B1: the length units added by WP15 (feet and inches, US survey feet) are stored values
  // of len_unit, but the settings file's table knew only metric / feet: the export left the
  // person's unit out without a word and a file that carried it was refused whole.
  test('R12-B1 every length unit the app stores travels in a settings file', () {
    for (final u in lenUnitPref.values) {
      expect(settingValueError('len_unit', u), isNull, reason: u);
      final out = settingsExport((k) => k == 'len_unit' ? u : null, private: false)["settings"] as Map;
      expect(out['len_unit'], u, reason: "exported");
      expect(settingsImport(fileOf({'len_unit': u})).ok, isTrue, reason: "imported $u");
    }
    expect(settingValueError('len_unit', 'cubits'), isNotNull);
  });

  // R12-B2: the id of the active corrections profile travelled alone (it is not private, the
  // list is). On a phone whose list has no such id every Settings visit added one more copy
  // of the active caster (saveActive: added under a new id, the active id left unchanged), up
  // to the cap of 50; on a phone whose list has that id for another caster, that caster was
  // overwritten with the active one's host and login.
  testWidgets('R12-B2 an active profile id from a file never orphans or overwrites a saved caster', (tester) async {
    await start();
    final p = app.prefService;

    // the export without private settings does not carry the id
    await profiles([_a, _c], _c);
    final pub = settingsExport(p.get, private: false)["settings"] as Map;
    expect(pub.containsKey(activeKey), isFalse, reason: "the id means nothing without the list");
    final priv = settingsExport(p.get, private: true)["settings"] as Map;
    expect(priv[activeKey], 3);
    expect(priv.containsKey(profilesKey), isTrue);

    // an id the list does not have: one profile is made for it, once
    await profiles([_a], _a);
    await storeSettings(p, settingsImport(fileOf({activeKey: 7, 'ntrip_port': '2105'})).values);
    for (var i = 0; i < 4; i++) {
      await saveActive(p);
    }
    var l = parseProfiles(p.get(profilesKey) as String?);
    expect(l.length, lessThanOrEqualTo(2), reason: "no copy per Settings visit: ${l.map((x) => x.id).toList()}");
    expect(l.any((x) => x.id == activeProfile(p).id), isTrue, reason: "the active id names a saved profile");

    // an id the list has for another caster: that caster keeps its host and login
    await profiles([_a, _c], _a);
    await storeSettings(p, settingsImport(fileOf({activeKey: 3, 'ntrip_port': '2105'})).values);
    await saveActive(p);
    l = parseProfiles(p.get(profilesKey) as String?);
    final c = l.firstWhere((x) => x.id == 3);
    expect(c.host, "c.example", reason: "the other caster is not overwritten");
    expect(c.user, "cat");
    expect(c.pass, "pc");
    expect(p.get('ntrip_host'), "a.example", reason: "the caster in use is still the one the person chose");

    // the whole set (list, id and the flat values) still moves a phone to the file's caster
    await profiles([_a], _a);
    final full = <String, Object?>{profilesKey: encodeProfiles([_a, _c]), activeKey: 3, ...prefsOfProfile(_c)};
    await storeSettings(p, settingsImport(fileOf(full)).values);
    await saveActive(p);
    l = parseProfiles(p.get(profilesKey) as String?);
    expect(l.map((x) => x.id).toList(), [1, 3]);
    expect(activeProfile(p).id, 3);
    expect(l.firstWhere((x) => x.id == 3).host, "c.example");
    expect(l.firstWhere((x) => x.id == 1).host, "a.example");

    // a list with an id but without the flat values: the flat values follow the list's profile
    await profiles([_a], _a);
    await storeSettings(p, settingsImport(fileOf({profilesKey: encodeProfiles([_a, _c]), activeKey: 3})).values);
    expect(p.get('ntrip_host'), "c.example");
    await saveActive(p);
    l = parseProfiles(p.get(profilesKey) as String?);
    expect(l.firstWhere((x) => x.id == 3).host, "c.example");
    expect(l.firstWhere((x) => x.id == 1).host, "a.example");
  });

  // R12-B3: the one confirmation lists at most 30 changes in key order, so in a file that
  // changes many settings the ones that each ask on their own in Settings (a DEMO replay sent
  // to other apps as real, a test offset, the antenna height, the datum, the stationary hold,
  // outputs opened to the network, experimental features) fell under "... and N more".
  testWidgets('R12-B3 the import confirmation always names the changes that ask on their own in Settings', (tester) async {
    await start({'demo_mock': false, 'nmea_out_lan': false, 'caster_lan': false, 'mock_hold_kmh': 0, 'mock_datum': 'off',
      'mock_lat_offset_meters': '0.0', 'mock_antenna_height_m': '0.0', 'exp_on': false, 'mock_send': true});
    tester.view.physicalSize = const Size(700, 6000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final p = app.prefService;
    final settings = <String, Object?>{
      // 40 harmless changes that sort before the risky ones
      for (final k in settingSpecs.keys.where((k) => k.startsWith("alarm_") || k.startsWith("track_") || k.startsWith("nmea_out_s_") || k.startsWith("rec_")))
        if (settingSpecs[k]!.kind == SKind.boolean) k: !(p.get(k) == true),
      'alarm_nofix_s': 30, 'alarm_pdop': 4, 'alarm_sats_min': 5, 'alarm_acc_cm': 100, 'alarm_corr_age_s': 30, 'alarm_ntrip_down_s': 30,
      'alarm_rtk_notfixed_s': 60, 'app_theme': 'light', 'autostart': true, 'coord_format': 'dms', 'check_settings_location': false,
      'app_font': 'roboto', 'keep_screen_on': false, 'list_nearest_streams_first': false, 'log_bt_rx': true, 'map_compass': true,
      'rec_interval_s': 5, 'rec_min_speed_kmh': 5, 'rec_max_file_mb': 50, 'rec_space_mb': 500, 'reconnect': true, 'secure': false,
      'demo_mock': true, 'nmea_out_lan': true, 'caster_lan': true, 'mock_hold_kmh': 5, 'mock_datum': 'osgb36',
      'mock_lat_offset_meters': '250', 'mock_antenna_height_m': '2.0', 'exp_on': true, 'mock_send': false,
    };
    final read = settingsImport(fileOf(settings));
    expect(read.ok, isTrue, reason: "${read.refused}");
    expect(settingsChanges(read, p.get).length, greaterThan(changesShownMax), reason: "premise: more changes than lines");
    await tester.pumpWidget(PrefService(
        service: p,
        child: MaterialApp(
            theme: themeFor("navy"),
            home: Scaffold(body: Builder(builder: (context) => TextButton(onPressed: () => offerSettings(context, p, read, source: "file"), child: const Text("go")))))));
    await tester.tap(find.text("go"));
    await tester.pumpAndSettle();
    expect(find.text("Import these settings?"), findsOneWidget);
    for (final k in ['demo_mock', 'nmea_out_lan', 'caster_lan', 'mock_hold_kmh', 'mock_datum', 'mock_lat_offset_meters', 'mock_antenna_height_m', 'mock_send']) {
      expect(find.byKey(ValueKey("change_$k")), findsOneWidget, reason: "$k is named, not under 'and N more'");
    }
    expect(find.byKey(const ValueKey("change_exp_on")), findsNothing, reason: "an import never turns experimental switches on (R12-D)");
    expect(find.byKey(const ValueKey("import_exp_left_out")), findsOneWidget, reason: "said instead");
    expect(find.byKey(const ValueKey("import_risky")), findsOneWidget, reason: "said apart from the list");
    for (final k in riskySettings) {
      expect(settingSpecs.containsKey(k), isTrue, reason: k);
    }
    expect(jaText.containsKey(riskyImportText), isTrue, reason: "Japanese for the warning");
    await tester.tap(find.text("Cancel"));
    await tester.pumpAndSettle();
    expect(p.get('demo_mock'), false, reason: "Cancel keeps everything");

    // a file without such a change has no warning
    final calm = settingsImport(fileOf({'autostart': true}));
    await tester.pumpWidget(PrefService(
        service: p,
        child: MaterialApp(
            home: Scaffold(body: Builder(builder: (context) => TextButton(onPressed: () => offerSettings(context, p, calm, source: "file"), child: const Text("go2")))))));
    await tester.tap(find.text("go2"));
    await tester.pumpAndSettle();
    expect(find.byKey(const ValueKey("import_risky")), findsNothing);
    await tester.tap(find.text("Cancel"));
    await tester.pumpAndSettle();
    await tester.pumpWidget(const SizedBox());
  });

  // R12-B4: values the app keeps in notifiers read once at start (the base map and its
  // address, the two compass switches) and the Settings page's text fields (PrefText reads its
  // pref once) kept the values from before an import: the map showed the old source and the
  // layers sheet's choice of that old source did nothing (setMapBase returns when the notifier
  // already has it), so the imported one came back at the next start; the open Settings page
  // showed the old caster and accuracy, and typing in such a field stored old text plus the edit.
  testWidgets('R12-B4 imported settings are what the app shows and uses at once', (tester) async {
    await start({'map_base': 'osm', 'sky_compass': false, 'map_compass': false, 'device_cep': '5', 'use_ntrip': true, 'disable_ntrip': false});
    final p = app.prefService;
    await profiles([_a], _a);
    mapBaseReset();
    mapBaseLoad(p);
    compassPrefsLoad(p);
    tester.view.physicalSize = const Size(900, 16000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(PrefService(service: p, child: MaterialApp(theme: themeFor("navy"), home: const Scaffold(body: SettingsScreen()))));
    await tester.pump(const Duration(milliseconds: 300));
    expect(find.widgetWithText(TextField, "5"), findsOneWidget, reason: "premise: the accuracy field");
    expect(find.widgetWithText(TextField, "a.example"), findsOneWidget, reason: "premise: the caster field");

    final read = settingsImport(fileOf({
      'map_base': 'custom',
      'map_custom_url': 'https://tiles.example/{z}/{x}/{y}.png',
      'sky_compass': true,
      'map_compass': true,
      'device_cep': '7.5',
      'ntrip_host': 'b.example',
    }));
    expect(read.ok, isTrue, reason: "${read.refused}");
    await storeSettings(p, read.values);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));

    expect(mapBase.value, baseCustom);
    expect(mapCustomUrl.value, 'https://tiles.example/{z}/{x}/{y}.png');
    expect(skyCompass.value, isTrue);
    expect(mapCompass.value, isTrue);
    // the person goes back to the street map: stored, not a no-op
    await setMapBase(p, baseOsm);
    expect(p.get('map_base'), baseOsm);

    expect(find.widgetWithText(TextField, "7.5"), findsOneWidget, reason: "the open Settings page shows the imported accuracy");
    expect(find.widgetWithText(TextField, "b.example"), findsOneWidget, reason: "and the imported caster");
    expect(find.widgetWithText(TextField, "a.example"), findsNothing);
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
    mapBaseReset();
    skyCompass.value = false;
    mapCompass.value = false;
  });

  // R12-B5: a text setting from a file may hold a line break or a tab (only some control
  // characters were refused). No field of the app can produce one, and the caster name,
  // mountpoint and hosts go into request lines and log lines as they are.
  test('R12-B5 a text setting from a file is one line', () {
    for (final k in ['ntrip_mountpoint', 'ntrip_host', 'ntrip_srv_mount', 'open_app_label', 'tcp_host', 'serial_path']) {
      expect(settingValueError(k, "AB\nGET / HTTP/1.0"), isNotNull, reason: "$k with a line feed");
      expect(settingValueError(k, "AB\tC"), isNotNull, reason: "$k with a tab");
      expect(settingValueError(k, "AB\u007fC"), isNotNull, reason: "$k with DEL");
      expect(settingValueError(k, "AB C-1.x"), isNull, reason: k);
    }
    expect(settingsImport(fileOf({'ntrip_mountpoint': "M\nX"})).ok, isFalse);
  });
}
