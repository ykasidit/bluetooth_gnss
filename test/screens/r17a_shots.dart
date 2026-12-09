// Review round R17-A screenshots: the pages the R15-A road trip does not open, through the
// real App over the fake Java side, in the R15-A configurations (EN / JA, 360x640 and 1280x720,
// text 1.0 and 1.5): Settings from top to bottom (experimental features on), the corrections
// profile dialogs, the stream chooser (list and map), Share, Output status, the settings
// import confirmation, Help; then connected with a u-blox receiver past its GPS week
// rollover and three alarms: the main screen from top to bottom and the Receiver data page.
// A layout exception does not stop the run: it is printed as "R17A EXC <config> <step>".
import 'dart:convert';
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/text_fit.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/help_screen.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_layers.dart';
import 'package:bluetooth_gnss/ntrip_profiles.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart' show ensureProfiles;
import 'package:bluetooth_gnss/rx_data_screen.dart';
import 'package:bluetooth_gnss/settings_file.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
import 'package:bluetooth_gnss/status_logic.dart' show gpsEraMs;
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/fake_platform.dart';
import '../support/shot_helpers.dart';
import 'r15a_shots.dart' show r15aConfigs;
import 'wp10_shots.dart' show loadCjkFont;

const _glo = "00:11:22:33:44:55";
const _only = int.fromEnvironment('R17A_ONLY', defaultValue: -1);
const _table = [
  "STR;BKK1;Bangkok;RTCM 3.2;1005(10),1077(1);2;GPS+GLO+GAL;SNIP;THA;13.75;100.50;1;0;sNTRIP;none;B;N;5000;",
  "STR;CHIBA;Chiba;RTCM 3.3;1005(10),1074(1);2;GPS+QZS;SNIP;JPN;35.60;140.10;1;0;sNTRIP;none;B;N;5000;",
  "STR;TOKYO_VRS_RTCM32_MSM7;Tokyo;RTCM 3.2;1004(1),1012(1);2;GPS+GLO+GAL+BDS+QZS;SAPOS;JPN;35.68;139.76;1;1;sNTRIP;none;B;N;5000;",
  "STR;NOPOS;Somewhere;RTCM 3.2;1005(10);2;GPS;SNIP;DEU;;;1;0;sNTRIP;none;B;N;5000;",
];

Future<void> r17aShots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final rootKey = GlobalKey();
  final m = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  const share = MethodChannel("dev.fluttercommunity.plus/share");
  m.setMockMethodCallHandler(share, (call) async => "dev.fluttercommunity.plus/share/success");
  addTearDown(() => m.setMockMethodCallHandler(share, null));
  final problems = <String>[];
  final settingsFile = jsonEncode({
    "app": settingsFileApp,
    "kind": settingsFileKind,
    "version": 1,
    "settings": {
      "speed_unit": "mph", "reconnect": false, "reconnect_interval_secs": 30, "ntrip_pass": "x", "mock_hold_kmh": 3,
      "mock_lat_offset_meters": "12", "len_unit": "feet", "coord_format": "dms", "exp_usb": true, "nmea_out_lan": true,
    },
  });

  for (final (ci, (lang, w, h, scale, look)) in r15aConfigs.indexed) {
    if (_only >= 0 && ci != _only) {
      continue;
    }
    final tag = "${lang}_${w.round()}x${h.round()}_text${scale}_$look";
    final tmp = Directory.systemTemp.createTempSync("btgnss_r17a");
    final fp = FakePlatform()..install();
    app.log_dir = tmp.path;
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    mockStatusReset();
    sessionReceiverName.value = "";
    sessionSeen = false;
    mapLayers.value = const [];
    await initPrefs({
      ...expAllOn,
      prefAppLang: lang, "source": "bt", "target_bdaddr": _glo, "reconnect": true, "reconnect_interval_secs": 15,
      "log_bt_rx": true, "use_ntrip": true, "disable_ntrip": false, "ntrip_host": "caster.example.org", "ntrip_port": "2101",
      "ntrip_mountpoint": "TOKYO1", "ntrip_user": "me", "ntrip_pass": "secret",
      "len_unit": "metric", "app_theme": look, "nmea_out_server": true,
    });
    for (final k in [profilesKey, activeKey, "mock_send", "demo_mock", "mock_lat_offset_meters", "mock_lon_offset_meters", "mock_alt_offset_meters"]) {
      await app.prefService.remove(k);
    }
    await app.prefService.setDefaultValues(app.appDefaults);
    await app.migrateNtripSwitch(app.prefService);
    await ensureProfiles(app.prefService);
    app.themeId.value = look;
    fp.bdMap = {_glo: "u-blox F9P rover"};
    fp.mockApp = true;
    fp.devOptions = true;
    fp.deviceInfo = {"manufacturer": "samsung", "brand": "samsung", "model": "SM-S921B", "release": "16", "sdk": 36, "props": <String, String>{}};
    await setAppLang(lang);
    tester.platformDispatcher.textScaleFactorTestValue = scale;
    tester.view.physicalSize = Size(w * 2, h * 2);
    tester.view.devicePixelRatio = 2;

    var step = "";
    void check() {
      for (Object? e = tester.takeException(); e != null; e = tester.takeException()) {
        final line = "R17A EXC $tag $step: ${e.toString().split("\n").take(3).join(" | ")}";
        problems.add(line);
        debugPrint(line);
      }
    }

    var n = 0;
    Future<void> shot(String name) async {
      step = name;
      await tester.pump();
      check();
      final el = find.byKey(rootKey).evaluate().single;
      await tester.runAsync(() async {
        final img = await captureImage(el);
        final bd = await img.toByteData(format: ui.ImageByteFormat.png);
        n++;
        File("$outDir/r17a_${tag}_${n.toString().padLeft(2, '0')}_$name.png").writeAsBytesSync(bd!.buffer.asUint8List());
        img.dispose();
      });
    }

    Future<void> wait(double secs) async {
      for (var i = 0; i < (secs * 4).round(); i++) {
        await tester.pump(const Duration(milliseconds: 250));
      }
      await settleIo(tester, 2);
      check();
    }

    void missing(String what) {
      final line = "R17A MISSING $tag after $step: $what";
      problems.add(line);
      debugPrint(line);
    }

    Future<bool> tap(Finder f, [String what = ""]) async {
      if (f.evaluate().isEmpty) {
        missing("$what $f");
        return false;
      }
      await tester.ensureVisible(f.first);
      await tester.pump();
      await tester.tap(f.first, warnIfMissed: false);
      await wait(1);
      return true;
    }

    NavigatorState navState() => tester.state<NavigatorState>(find.byType(Navigator).first);

    Future<void> back() async {
      navState().pop();
      await wait(0.75);
    }

    Future<void> home() async {
      while (navState().canPop()) {
        await back();
      }
    }

    Future<void> menu(String en) async {
      await home();
      final label = tr(en);
      final sc = find.byType(Scaffold).first;
      if (find.byType(Drawer).evaluate().isEmpty && tester.state<ScaffoldState>(sc).hasDrawer) {
        tester.state<ScaffoldState>(sc).openDrawer();
        await wait(0.5);
      }
      final wide = !tester.state<ScaffoldState>(sc).hasDrawer;
      // a menu row is a PhraseText (R17-A5): several Texts when its Japanese has phrases
      final row = find.byWidgetPredicate((w) => w is PhraseText && w.parts.join() == label);
      final item = wide ? find.ancestor(of: row, matching: find.byType(ListTile)) : find.descendant(of: find.byType(Drawer), matching: row);
      // the permanent side menu is the first list on a wide screen; it builds its rows lazily
      final list = wide ? find.byType(Scrollable) : find.descendant(of: find.byType(Drawer), matching: find.byType(Scrollable));
      if (item.evaluate().isEmpty && list.evaluate().isNotEmpty) {
        await scrollTo(tester, item, scrollable: list.first);
      }
      await tap(item, "menu $en");
    }

    /// The page's own list: the vertical Scrollable under [root] with the most to scroll.
    ScrollPosition? listOf(Finder root) {
      ScrollPosition? best;
      for (final e in find.descendant(of: root, matching: find.byType(Scrollable)).evaluate()) {
        final p = (e as StatefulElement).state as ScrollableState;
        if (p.position.axis == Axis.vertical && p.position.hasContentDimensions && (best == null || p.position.maxScrollExtent > best.maxScrollExtent)) {
          best = p.position;
        }
      }
      return best;
    }

    /// Every screenful of the page under [root], from the top.
    Future<void> pages(String name, Finder root, {int max = 60, Future<void> Function()? each}) async {
      listOf(root)?.jumpTo(0);
      await wait(0.25);
      await shot("${name}_p00");
      for (var page = 1; page < max; page++) {
        final p = listOf(root);
        if (p == null || p.pixels >= p.maxScrollExtent - 1) {
          break;
        }
        p.jumpTo((p.pixels + p.viewportDimension * 0.85).clamp(0, p.maxScrollExtent));
        if (each != null) {
          await each();
        }
        await wait(0.25);
        await shot("${name}_p${page.toString().padLeft(2, '0')}");
      }
    }

    Finder settingsList() => find.descendant(of: find.byType(SettingsScreen), matching: find.byType(Scrollable)).first;
    Future<bool> toSetting(Finder f, String what) async {
      try {
        await scrollTo(tester, f, scrollable: settingsList());
        await wait(0.25);
        return true;
      } on StateError {
        missing(what);
        return false;
      }
    }

    Future<void> closeDialog(String en) async {
      final b = find.widgetWithText(TextButton, tr(en));
      if (b.evaluate().isNotEmpty) {
        await tester.tap(b.last, warnIfMissed: false);
      } else {
        await tester.tapAt(const Offset(3, 3));
      }
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 400));
      await wait(0.5);
    }

    await tester.pumpWidget(RepaintBoundary(key: rootKey, child: const app.App()));
    await wait(3);
    await shot("ready");

    // Settings, every section
    await menu("Settings");
    await wait(1);
    await pages("settings", find.byType(SettingsScreen));

    // the corrections profile: its dialogs, the stream chooser, Share
    if (await toSetting(find.widgetWithText(OutlinedButton, tr("Rename")), "Rename")) {
      await shot("profile_bar");
      await tap(find.widgetWithText(OutlinedButton, tr("Rename")), "Rename");
      await shot("profile_rename");
      await closeDialog("Cancel");
      await tap(find.widgetWithText(TextButton, tr("Change")).last, "profile Change");
      await shot("profile_choose");
      await closeDialog("Cancel");
      await tap(find.widgetWithText(OutlinedButton, tr("Delete")), "Delete");
      await shot("profile_delete");
      await closeDialog("Cancel");
      await tap(find.widgetWithText(OutlinedButton, tr("Import link")), "Import link");
      await shot("profile_import_link");
      await closeDialog("Cancel");
      if (await tap(find.widgetWithText(OutlinedButton, tr("Share")), "Share")) {
        await shot("profile_share");
        final close = find.byTooltip(tr("Close"));
        if (close.evaluate().isNotEmpty) {
          await tester.tap(close.first, warnIfMissed: false);
          await wait(1);
        } else {
          await closeDialog("Close");
        }
      }
    }
    if (await toSetting(find.text(tr("Choose stream...")), "Choose stream")) {
      await tap(find.text(tr("Choose stream...")), "Choose stream");
      fp.sendSettings({"callback_src": "get_mountpoint_list", "callback_payload": _table});
      await wait(1.5);
      await shot("streams");
      if (find.byKey(const ValueKey('stream_search')).evaluate().isNotEmpty) {
        await tester.enterText(find.byKey(const ValueKey('stream_search')), "tok");
        await wait(1);
        await shot("streams_search");
        await tester.enterText(find.byKey(const ValueKey('stream_search')), "");
        await wait(0.5);
      }
      if (await tap(find.byTooltip(tr("Show on a map")), "stream map")) {
        await shot("streams_map");
      }
      final cancel = find.byTooltip(tr("Cancel"));
      if (cancel.evaluate().isNotEmpty) {
        await tester.tap(cancel.first, warnIfMissed: false);
        await wait(1);
      }
    }

    // Output status
    if (await toSetting(find.text(tr("Output status")), "Output status")) {
      await tap(find.text(tr("Output status")), "Output status");
      await wait(2.5);
      await shot("output_status");
      await back();
    }

    // a settings file: the confirmation
    if (await toSetting(find.byKey(const ValueKey("settings_import")), "Import settings")) {
      await shot("settings_file");
      fp.settingsPick = {"text": settingsFile};
      await tap(find.byKey(const ValueKey("settings_import")), "Import settings");
      await wait(1);
      await shot("import_confirm");
      final dlg = find.descendant(of: find.byType(AlertDialog), matching: find.byType(Scrollable));
      if (dlg.evaluate().isNotEmpty) {
        final p = tester.state<ScrollableState>(dlg.first).position;
        if (p.maxScrollExtent > 1) {
          p.jumpTo(p.maxScrollExtent);
          await wait(0.25);
          await shot("import_confirm_end");
        }
      }
      await closeDialog("Cancel");
    }

    // Help
    await menu("Help");
    await wait(1);
    await pages("help", find.byType(HelpScreen));
    await home();

    // connected: a u-blox receiver past its GPS week rollover, three alarms
    await tap(find.text(tr("Connect to {name}", {"name": "u-blox F9P rover"})), "Connect");
    fp.connecting = false;
    fp.btConnected = true;
    fp.ntripConnected = true;
    fp.ntripCount = 420;
    fp.ntripStatusExtra = {
      "bytes": 179100, "rate_bps": 612, "up_s": 754, "last_data_s": 1, "type": "ntrip", "session_on": true,
      "host": "caster.example.org", "port": 2101, "mount": "TOKYO1", "tls": false,
      "types": {"1005": 25, "1077": 750, "1087": 750, "1097": 750, "1230": 25},
    };
    final nowMs = DateTime.now().millisecondsSinceEpoch;
    fp.alarmStatusMap = {
      "active": [
        {"id": "rtk", "text": "RTK fixed lost", "since_ms": nowMs - 42000, "flaps": 3, "flapping": true},
        {"id": "acc", "text": "Accuracy worse than 0.50 m", "since_ms": nowMs - 12000, "flaps": 0, "flapping": false},
        {"id": "corr_age", "text": "Corrections older than 10 s", "since_ms": nowMs - 8000, "flaps": 0, "flapping": false},
      ],
      "silenced": false,
    };
    final js = JavaSide()..sendSats = true;
    var simT = 100.0;
    Future<void> fixes(int count) async {
      for (var i = 0; i < count; i++) {
        final now = DateTime.now().millisecondsSinceEpoch;
        final gnss = now - gpsEraMs; // the receiver's own date, 1024 weeks back
        final ev = js.event(simT, gnss, now)
          ..addAll({
            "gnss_week_rollover": 1, "mock_location_gnss_ts": now,
            "rx_model": "ZED-F9P", "rx_fw": "HPG 1.32", "rx_hw": "00190000", "rx_protver": "27.31", "rx_rate_hz": 1.0,
          });
        fp.send(ev);
        simT += 1;
        await tester.pump(const Duration(milliseconds: 250));
      }
      check();
    }

    await wait(3);
    await fixes(6);
    await pages("main", find.byType(ConnectScreen), each: () => fixes(1));

    await menu("Receiver data");
    fp.rxLine("nmea", "GPGGA", r"$GPGGA,123519.00,4807.0381,N,01131.0002,E,1,08,0.9,545.4,M,46.9,M,,*4A", cs: 1);
    fp.rxLine("nmea", "GNRMC", r"$GNRMC,123519.00,A,4807.0381,N,01131.0002,E,0.02,,081226,,,A*6B", cs: 1);
    fp.rxLine("nmea", "GPGSV", r"$GPGSV,3,1,11,03,03,111,00,04,15,270,00,06,01,010,00,13,06,292,00*74", cs: 1);
    fp.rxLine("ubx", "UBX NAV-PVT", "B5 62 01 07 5C 00 98 A0 2F 1C EA 07 0C 08 0C 23 13 37 ...");
    fp.rxLine("ubx", "UBX ACK-ACK", "B5 62 05 01 02 00 06 01 0F 38", info: "accepted: CFG-MSG");
    fp.rxLine("nmea", "GPGGA", r"$GPGGA,123520.00,4807.0381,N,01131.0002,E,1,08,0.9,545.4,M,46.9,M,,*00", cs: -1);
    await wait(2);
    await shot("rx_data");
    await pages("rx_data", find.byType(ReceiverDataScreen), max: 6);
    await home();

    fp.sessionInfo = null;
    fp.ntripConnected = false;
    fp.ntripStatusExtra = {};
    fp.alarmStatusMap = {"active": <Object?>[], "silenced": false};
    await tap(find.byTooltip(tr("Disconnect")), "Disconnect");
    await wait(3);

    await tester.pumpWidget(const SizedBox());
    await settleIo(tester, 4);
    check();
    connectState.value = ConnectState.Loading;
    mockStatusReset();
    mapLayers.value = const [];
    mapLayerFit.value = null;
    sessionReceiverName.value = "";
    sessionSeen = false;
    await expPrefsClear(app.prefService);
    fp.uninstall();
    tmp.deleteSync(recursive: true);
  }
  langPref.value = langAuto; // no channel left to tell: the fake platform is gone
  applyLang(const ["en"]);
  app.themeId.value = "navy";
  tester.view.reset();
  debugPrint("R17A problems: ${problems.length}");
  expect(problems, isEmpty, reason: problems.join("\n"));
}
