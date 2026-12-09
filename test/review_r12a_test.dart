// Review round R12, reviewer A (road trip with a Bluetooth Classic receiver, English and
// Japanese, over WP12-WP20). Real pages over the fake Java side; one test per finding
// (R12-An), each failing on 4dadfd7.
import 'package:bluetooth_gnss/app_theme.dart';
import 'dart:convert';
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/compass.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/coord_format.dart';
import 'package:bluetooth_gnss/experimental.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_base.dart';
import 'package:bluetooth_gnss/map_base_logic.dart';
import 'package:bluetooth_gnss/map_layers.dart';
import 'package:bluetooth_gnss/track_layers.dart';
import 'package:bluetooth_gnss/settings_file.dart';
import 'package:bluetooth_gnss/settings_transfer.dart';
import 'package:bluetooth_gnss/usb_radio_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

void main() {
  late FakePlatform fp;

  Future<void> start(Map<String, Object> prefs) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    granted_perm = false;
    mockStatusReset();
    connectSelectedDevice.value = loadingSelectedDevice;
    sessionReceiverName.value = "";
    sessionSeen = false;
    selectedReceiverName.value = "";
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": glo, "source": "bt", ...prefs});
    for (final k in [...expPrefKeys, ...radioPrefKeys, 'len_unit']) {
      if (!prefs.containsKey(k)) {
        await app.prefService.remove(k);
      }
    }
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
  }

  Widget inApp(Widget home) =>
      PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: Scaffold(body: home)));

  void size(WidgetTester tester, double w, double h) {
    tester.view.physicalSize = Size(w, h);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  // R12-A1: WP15 added "Feet and inches" and "US survey feet" to Settings > Look, the settings
  // file's table still knew metric and feet only: an export left the unit out without a word
  // (the other phone stayed metric) and a file that named it was refused whole.
  test('R12-A1: every length unit Settings offers travels in the settings file', () async {
    for (final u in lenUnitLabels.keys) {
      expect(settingValueError('len_unit', u), isNull, reason: u);
      final file = settingsExportText((k) => k == 'len_unit' ? u : app.appDefaults[k], private: false);
      final back = settingsImport(file);
      expect(back.ok, isTrue, reason: "$u: ${back.refused}");
      expect(back.values['len_unit'], u, reason: "the unit chosen is in the file");
    }
    expect(settingValueError('len_unit', "furlongs"), isNotNull);
    expect(settingValueError('len_unit', 3), isNotNull);
  });

  // R12-A2: a USB serial radio chosen as the corrections source, then experimental features
  // turned off: its switch left Settings (only "turned off" was shown) but Connect still sent
  // it, so the session started no NTRIP stream - a turned-off feature kept the NTRIP client off.
  testWidgets('R12-A2: with the USB radio feature off, Connect starts a plain NTRIP session', (tester) async {
    const radio = {corrSrcKey: corrSrcRadio, radioNameKey: "/dev/bus/usb/001/005", radioVidKey: "1027", radioPidKey: "24577"};
    Future<Map<Object?, Object?>?> connectArgs(Map<String, Object> exp) async {
      await start({...exp, ...radio, "use_ntrip": true, "disable_ntrip": false});
      size(tester, 1000, 3000);
      await tester.pumpWidget(inApp(const ConnectScreen()));
      await checkConnectState();
      await tester.pump();
      await tester.tap(find.textContaining("Connect to Garmin GLO 2"));
      await tester.pump(const Duration(milliseconds: 300));
      expect(fp.connectCalls, 1);
      final a = fp.lastConnectArgs;
      await tester.pumpWidget(const SizedBox());
      await tester.pump(const Duration(seconds: 1));
      return a;
    }

    // premise: with the feature on the radio is the session's source
    expect((await connectArgs(expAllOn))?[corrSrcKey], corrSrcRadio);
    for (final off in [
      const <String, Object>{}, // never turned on
      {...expAllOn, "exp_on": false}, // the master off
      {...expAllOn, "exp_usb_radio": false}, // its own switch off
    ]) {
      final a = await connectArgs(off);
      for (final k in [corrSrcKey, radioNameKey, radioVidKey, radioPidKey]) {
        expect(a?.containsKey(k), isFalse, reason: "$k is not sent while the feature is off: the service then uses NTRIP as before");
      }
    }
  });

  // R12-A3: an imported settings file said "Settings imported." while the map kept the old base
  // map and the compass switches their old state until the app was started again (the app reads
  // them into notifiers once at start; theme, font and language were applied, these were not).
  testWidgets('R12-A3: an imported base map and compass choice show at once', (tester) async {
    await start({});
    for (final k in [prefMapBase, prefMapCustomUrl, prefMapCustomCredit, prefSkyCompass, prefMapCompass]) {
      await app.prefService.remove(k);
    }
    mapBaseReset();
    addTearDown(mapBaseReset);
    mapBaseLoad(app.prefService); // as main() does at start
    compassPrefsLoad(app.prefService);
    addTearDown(() => compassPrefsLoad(app.prefService));
    expect(mapBase.value, baseOsm);
    await tester.pumpWidget(inApp(const SettingsTransferSection()));
    fp.settingsPick = {
      "text": jsonEncode({
        "app": settingsFileApp,
        "kind": settingsFileKind,
        "version": 1,
        "settings": {prefMapBase: baseUsgs, prefSkyCompass: true, prefMapCompass: true},
      })
    };
    await tester.tap(find.byKey(const ValueKey("settings_import")));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey("import_go")));
    await tester.pumpAndSettle();
    expect(find.text("Settings imported."), findsOneWidget);
    expect(app.prefService.get(prefMapBase), baseUsgs, reason: "premise: stored");
    expect(mapBase.value, baseUsgs, reason: "the map draws the imported base now");
    expect(skyCompass.value, isTrue);
    expect(mapCompass.value, isTrue);
    // an own tile address too
    const url = "https://tiles.example.org/{z}/{x}/{y}.png";
    fp.settingsPick = {
      "text": jsonEncode({
        "app": settingsFileApp,
        "kind": settingsFileKind,
        "version": 1,
        "settings": {prefMapBase: baseCustom, prefMapCustomUrl: url, prefMapCustomCredit: "Example", prefSkyCompass: false, prefMapCompass: false},
      })
    };
    await tester.tap(find.byKey(const ValueKey("settings_import")));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey("import_go")));
    await tester.pumpAndSettle();
    expect((mapBase.value, mapCustomUrl.value, mapCustomCredit.value), (baseCustom, url, "Example"));
    expect((skyCompass.value, mapCompass.value), (false, false));
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('R12-A4: a shown recording the layer sheet does not list can still be removed alone', (tester) async {
    await start({});
    final dir = Directory.systemTemp.createTempSync("r12a4");
    addTearDown(() {
      mapLayers.value = const [];
      dir.deleteSync(recursive: true);
    });
    app.log_dir = dir.path;
    // 14 recordings: the sheet lists the newest sheetRecordingsMax (12)
    for (var d = 1; d <= 14; d++) {
      final n = "2026-12-${d.toString().padLeft(2, "0")}_10-00-00_track.gpx";
      File("${dir.path}/$n")
        ..writeAsStringSync("<gpx></gpx>")
        ..setLastModifiedSync(DateTime(2026, 12, d, 10));
    }
    const oldest = "2026-12-01_10-00-00_track.gpx";
    const newest = "2026-12-14_10-00-00_track.gpx";
    // as "Show on map" on the Recorded files page leaves them
    mapLayers.value = [
      MapLayer("${dir.path}/$oldest", oldest, true, 0, LayerFormat.gpx, LayerData.empty),
      MapLayer("${dir.path}/$newest", newest, true, 1, LayerFormat.gpx, LayerData.empty),
    ];
    tester.view.physicalSize = const Size(412, 3000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(MaterialApp(home: Scaffold(body: SingleChildScrollView(child: const LayerFilesSection()))));
    for (var i = 0; i < 20; i++) {
      await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 20)));
      await tester.pump();
    }
    expect(find.text(newest), findsOneWidget, reason: "premise: the sheet lists the newest recordings");
    expect(find.textContaining("2 older recordings"), findsOneWidget, reason: "premise: two are not listed");
    expect(find.text(oldest), findsOneWidget, reason: "a layer on the map has a row to remove it");
    await tester.tap(find.text(oldest));
    await tester.pump();
    expect(mapLayers.value.map((l) => l.name), [newest], reason: "only that layer is removed");
    expect(find.text(oldest), findsNothing);
    await tester.pumpWidget(const SizedBox());
  });
}
