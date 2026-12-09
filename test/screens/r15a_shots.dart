// Review round R15-A screenshots: the owner's road trip through the real App over the fake Java
// side, in English and Japanese, phone 360x640 and tablet 1280x720, text 1.0 and 1.5, navy and
// light. First run (checklist, picker, mock guide), connect, fixes with recording (CSV + GPX),
// corrections and the Navigation alarm preset, every section, the map with its layers sheet,
// a tunnel (link lost, Connecting, link back), Stop, Recorded files (menu, share, rename, show
// on map), the Log page (Mark problem, Report sheet, Send the log file), Disconnect.
// A layout exception does not stop the run: it is printed as "R15A EXC <config> <step>".
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/text_fit.dart';
import 'package:bluetooth_gnss/alarm_logic.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_layers.dart';
import 'package:bluetooth_gnss/ntrip_profiles.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart' show ensureProfiles;
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/fake_platform.dart';
import '../support/shot_helpers.dart';
import 'wp10_shots.dart' show loadCjkFont;

const _glo = "00:11:22:33:44:55";
const _stamp = "2026-12-09_08-12-40";
const _csvHead = "time,lat,lon,alt,gnss_time,hdop,vdop,accuracy,vaccuracy,n_sats,speed_m_s,bearing,segment";

/// (language, width, height, text scale, look); `R15A_ONLY=index` takes one of them.
const r15aConfigs = [
  (langEn, 360.0, 640.0, 1.0, "navy"),
  (langJa, 360.0, 640.0, 1.5, "navy"),
  (langJa, 360.0, 640.0, 1.0, "light"),
  (langEn, 360.0, 640.0, 1.5, "light"),
  (langEn, 1280.0, 720.0, 1.0, "light"),
  (langJa, 1280.0, 720.0, 1.5, "navy"),
  (langJa, 1280.0, 720.0, 1.0, "navy"),
  (langEn, 1280.0, 720.0, 1.5, "navy"),
];
const _only = int.fromEnvironment('R15A_ONLY', defaultValue: -1);

String _csv(int n) {
  final b = StringBuffer("$_csvHead\n");
  for (var i = 0; i < n; i++) {
    final s = (i % 60).toString().padLeft(2, "0"), m = (12 + i ~/ 60).toString().padLeft(2, "0");
    b.write("2026-12-09 08:$m:$s.000,${35.6586 + i * 2e-5},${139.7454 + i * 1e-5},40.0,2026-12-09T08:$m:$s.000Z,0.9,1.2,3.0,5.0,9,12.5,24.0,1\n");
  }
  return b.toString();
}

String _gpx(int n) {
  final b = StringBuffer('<?xml version="1.0" encoding="UTF-8"?>\n<gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">\n<trk>\n<trkseg>\n');
  for (var i = 0; i < n; i++) {
    b.write('<trkpt lat="${(35.6586 + i * 2e-5).toStringAsFixed(9)}" lon="${(139.7454 + i * 1e-5).toStringAsFixed(9)}"></trkpt>\n');
  }
  b.write("</trkseg>\n</trk>\n</gpx>\n");
  return b.toString();
}

Future<void> r15aShots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final rootKey = GlobalKey();
  final m = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  const share = MethodChannel("dev.fluttercommunity.plus/share");
  m.setMockMethodCallHandler(share, (call) async => "dev.fluttercommunity.plus/share/success");
  addTearDown(() => m.setMockMethodCallHandler(share, null));
  final problems = <String>[];

  for (final (ci, (lang, w, h, scale, look)) in r15aConfigs.indexed) {
    if (_only >= 0 && ci != _only) {
      continue;
    }
    final tag = "${lang}_${w.round()}x${h.round()}_text${scale}_$look";
    final tmp = Directory.systemTemp.createTempSync("btgnss_r15a");
    final fp = FakePlatform()..install();
    fp.traceFile = File("${tmp.path}/app_trace.txt")
      ..writeAsStringSync([
        "2026-12-09 08:12:01.000 ===== Bluetooth GNSS 2026.12.091 started =====",
        "2026-12-09 08:12:01.002 device: samsung SM-S921B, Android 16 (36)",
        "2026-12-09 08:12:40.000 link: connected to Garmin GLO 2",
        "2026-12-09 08:12:41.000 fix: valid fix sent",
        "2026-12-09 08:31:07.000 link: lost, trying again every 15 s",
        "2026-12-09 08:31:52.000 link: connected after failing with the link dropped",
        "",
      ].join("\n"));
    app.log_dir = tmp.path;
    File("${tmp.path}/${_stamp}_location.csv").writeAsStringSync(_csv(300));
    File("${tmp.path}/${_stamp}_track.gpx").writeAsStringSync(_gpx(300));
    File("${tmp.path}/${_stamp}_rx.txt").writeAsBytesSync(List.filled(92000, 36));
    File("${tmp.path}/2026-12-07_17-03-02_location.csv").writeAsStringSync(_csv(120));
    File("${tmp.path}/2026-12-07_17-03-02_track.gpx").writeAsStringSync(_gpx(120));
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    mockStatusReset();
    sessionReceiverName.value = "";
    sessionSeen = false;
    mapLayers.value = const [];
    final nav = alarmPresets.firstWhere((p) => p.id == "nav");
    await initPrefs({
      prefAppLang: lang, "source": "bt", "reconnect": true, "reconnect_interval_secs": 15,
      "log_bt_rx": true, "rec_csv": true, "rec_gpx": true, "rec_raw": true,
      "use_ntrip": true, "disable_ntrip": false, "ntrip_host": "caster.example.org", "ntrip_port": "2101",
      "ntrip_mountpoint": "TOKYO1", "ntrip_user": "me", "ntrip_pass": "secret",
      "len_unit": "metric", "app_theme": look,
      for (final e in nav.values.entries) e.key: e.value,
    });
    for (final k in ["target_bdaddr", profilesKey, activeKey, "mock_send", "demo_mock", "mock_lat_offset_meters", "mock_lon_offset_meters", "mock_alt_offset_meters"]) {
      await app.prefService.remove(k);
    }
    await app.prefService.setDefaultValues(app.appDefaults);
    await app.migrateNtripSwitch(app.prefService);
    await ensureProfiles(app.prefService);
    app.themeId.value = look;
    fp.bdMap = {_glo: "Garmin GLO 2", "66:77:88:99:AA:BB": "Earbuds", "12:34:56:78:9A:BC": "Car audio"};
    fp.bdClass = {"66:77:88:99:AA:BB": 0x0400, "12:34:56:78:9A:BC": 0x0400};
    fp.permissionsMissing = ["android.permission.BLUETOOTH_CONNECT", "android.permission.ACCESS_FINE_LOCATION"];
    fp.mockApp = false;
    fp.devOptions = false;
    fp.deviceInfo = {"manufacturer": "samsung", "brand": "samsung", "model": "SM-S921B", "release": "16", "sdk": 36, "props": <String, String>{}};
    await setAppLang(lang);
    tester.platformDispatcher.textScaleFactorTestValue = scale;
    tester.view.physicalSize = Size(w * 2, h * 2);
    tester.view.devicePixelRatio = 2;

    var step = "";
    void check() {
      for (Object? e = tester.takeException(); e != null; e = tester.takeException()) {
        final line = "R15A EXC $tag $step: ${e.toString().split("\n").take(3).join(" | ")}";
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
        File("$outDir/r15a_${tag}_${n.toString().padLeft(2, '0')}_$name.png").writeAsBytesSync(bd!.buffer.asUint8List());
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

    Future<bool> tap(Finder f, [String what = ""]) async {
      if (f.evaluate().isEmpty) {
        final line = "R15A MISSING $tag after $step: $what $f";
        problems.add(line);
        debugPrint(line);
        return false;
      }
      await tester.ensureVisible(f.first);
      await tester.pump();
      await tester.tap(f.first, warnIfMissed: false);
      await wait(1);
      return true;
    }

    NavigatorState navState() => tester.state<NavigatorState>(find.byType(Navigator).first);

    Future<void> home() async {
      while (navState().canPop()) {
        navState().pop();
        await wait(0.5);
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
      final wide = !tester.state<ScaffoldState>(sc).hasDrawer; // the permanent side menu is the first list
      // a menu row is a PhraseText (R17-A5): several Texts when its Japanese has phrases
      final row = find.byWidgetPredicate((w) => w is PhraseText && w.parts.join() == label);
      final item = wide ? find.ancestor(of: row, matching: find.byType(ListTile)) : find.descendant(of: find.byType(Drawer), matching: row);
      final list = find.descendant(of: find.byType(Drawer), matching: find.byType(Scrollable));
      if (item.evaluate().isEmpty && list.evaluate().isNotEmpty) {
        await scrollTo(tester, item, scrollable: list.first);
      }
      await tap(item, "menu $en");
    }

    final js = JavaSide()..sendSats = true;
    final t0 = DateTime.now().millisecondsSinceEpoch;
    var simT = 100.0;
    var recording = true;
    Future<void> fixes(int count) async {
      for (var i = 0; i < count; i++) {
        final now = DateTime.now().millisecondsSinceEpoch;
        final ev = js.event(simT, t0 + ((simT - 100) * 1000).round(), now);
        if (recording) {
          ev["logfile_files"] = ["${_stamp}_rx.txt", "${_stamp}_location.csv", "${_stamp}_track.gpx"];
          ev["logfile_files_n_bytes"] = [92000 + n * 100, 31000, 28000];
          ev["logfile_location"] = "${_stamp}_location.csv";
          ev["logfile_location_n_bytes"] = 31000;
          ev["logfile_rx"] = "${_stamp}_rx.txt";
          ev["logfile_rx_n_bytes"] = 92000;
        }
        fp.send(ev);
        simT += 1;
        await tester.pump(const Duration(milliseconds: 250));
      }
      check();
    }

    await tester.pumpWidget(RepaintBoundary(key: rootKey, child: const app.App()));
    await wait(3);
    await shot("first_run");
    await tester.drag(find.descendant(of: find.byType(ConnectScreen), matching: find.byType(Scrollable)).first, const Offset(0, -600));
    await wait(0.5);
    await shot("first_run_lower");
    if (find.widgetWithText(FilledButton, tr("Allow")).evaluate().isNotEmpty) {
      await tap(find.widgetWithText(FilledButton, tr("Allow")), "Allow");
    }
    fp.permissionsMissing = [];
    await wait(3);
    await shot("setup_choose");
    await tap(find.widgetWithText(FilledButton, tr("Choose")), "Choose");
    await shot("picker");
    await tap(find.text("Garmin GLO 2"), "receiver");
    await wait(3);
    await shot("setup_mock");
    await tap(find.text(tr("Show me how")), "guide");
    await shot("guide");
    await tester.drag(find.byType(Scrollable).last, const Offset(0, -500));
    await wait(0.5);
    await shot("guide_2");
    await tester.drag(find.byType(Scrollable).last, const Offset(0, -3000));
    await wait(0.5);
    await shot("guide_end");
    fp.devOptions = true;
    fp.mockApp = true;
    await wait(3);
    await shot("guide_done");
    await home();
    await wait(3);
    await shot("ready");
    await tester.drag(find.descendant(of: find.byType(ConnectScreen), matching: find.byType(Scrollable)).first, const Offset(0, -600));
    await wait(0.5);
    await shot("ready_lower");

    await tap(find.text(tr("Connect to {name}", {"name": "Garmin GLO 2"})), "Connect");
    await shot("connecting");
    fp.connecting = false;
    fp.btConnected = true;
    fp.ntripConnected = true;
    fp.ntripCount = 420;
    fp.ntripStatusExtra = {
      "bytes": 179100, "rate_bps": 612, "up_s": 754, "last_data_s": 1, "type": "ntrip", "session_on": true,
      "host": "caster.example.org", "port": 2101, "mount": "TOKYO1", "tls": false,
      "types": {"1005": 25, "1077": 750, "1087": 750, "1097": 750, "1230": 25},
    };
    fp.sessionInfo = {"reconnect_secs": 15, "recording": true, "rec_paused": false, "rec_files": ["${_stamp}_rx.txt", "${_stamp}_location.csv", "${_stamp}_track.gpx"]};
    await wait(3);
    await shot("connected_waiting");
    await fixes(6);
    await shot("connected");
    // the main screen from top to bottom
    final mainList = find.descendant(of: find.byType(ConnectScreen), matching: find.byType(Scrollable)).first;
    for (var page = 1; page < 30; page++) {
      final p = tester.state<ScrollableState>(mainList).position;
      if (p.pixels >= p.maxScrollExtent - 1) {
        break;
      }
      p.jumpTo((p.pixels + p.viewportDimension * 0.85).clamp(0, p.maxScrollExtent));
      await fixes(1);
      await shot("main_p${page.toString().padLeft(2, '0')}");
    }
    tester.state<ScrollableState>(mainList).position.jumpTo(0);
    await fixes(1);

    // the full map, its layers sheet, the recording as a layer, follow
    await menu("Full-screen map");
    await fixes(2);
    await shot("map");
    await tap(find.byTooltip(tr("Map layers")), "layers");
    await settleIo(tester, 6);
    await shot("map_layers");
    final sheet = find.byType(Scrollable).last;
    for (var page = 1; page < 8; page++) {
      final p = tester.state<ScrollableState>(sheet).position;
      if (p.pixels >= p.maxScrollExtent - 1) {
        break;
      }
      p.jumpTo((p.pixels + p.viewportDimension * 0.8).clamp(0, p.maxScrollExtent));
      await wait(0.25);
      await shot("map_layers_p$page");
    }
    final layerRow = find.byKey(const ValueKey("layer ${_stamp}_track.gpx"));
    if (await tap(layerRow, "recording layer")) {
      await settleIo(tester, 8);
      await wait(0.5);
      await shot("map_layers_recording_on");
    }
    await tester.tapAt(const Offset(5, 5));
    await wait(1);
    await shot("map_with_layer");
    await tap(find.byTooltip(tr("Follow the receiver")), "follow"); // showing a layer moved the view off the receiver
    await fixes(1);
    await shot("map_follow_on");

    // a tunnel
    await home();
    fp.btConnected = false;
    fp.autoReconnecting = true;
    fp.ntripStatusExtra = {...fp.ntripStatusExtra, "kept_away_s": 12, "dropped_away_bytes": 800};
    fp.alarmStatusMap = {
      "active": [
        {"id": "link", "text": "Receiver link lost", "since_ms": DateTime.now().millisecondsSinceEpoch - 12000, "flaps": 0, "flapping": false}
      ],
      "silenced": false,
    };
    await wait(5);
    await shot("tunnel_connecting");
    fp.autoReconnecting = false;
    fp.btConnected = true;
    fp.ntripStatusExtra = {...fp.ntripStatusExtra}..remove("kept_away_s")..remove("dropped_away_bytes");
    fp.alarmStatusMap = {"active": <Object?>[], "silenced": false, "ended": "Receiver link back after 45 s"};
    await wait(3);
    await shot("tunnel_back_before_fix");
    await fixes(4);
    await shot("tunnel_back");

    // Stop the recording, then the files
    if (await tap(find.widgetWithText(OutlinedButton, tr("Stop")), "Stop")) {
      recording = false;
      fp.sessionInfo = {"reconnect_secs": 15, "recording": false, "rec_paused": false};
      await fixes(3);
      await wait(2);
      await shot("record_stopped");
    }
    await menu("Recorded files");
    await pumpUntilFound(tester, find.byType(PopupMenuButton<String>));
    await shot("files");
    // a selection: the count and its actions (R16-A2)
    if (await tap(find.byType(Checkbox).first, "select a file")) {
      await shot("files_selected");
      await tap(find.byTooltip(tr("Clear selection")), "clear selection");
    }
    Future<void> toCsv() => scrollTo(tester, find.byKey(const ValueKey("rec_menu_${_stamp}_location.csv")), scrollable: find.byType(Scrollable).last);
    await toCsv();
    await tap(find.byKey(const ValueKey("rec_menu_${_stamp}_location.csv")), "file menu");
    await shot("files_menu");
    await tap(find.text(tr("Share")).last, "Share");
    await shot("files_share_sheet");
    await tester.drag(find.byType(Scrollable).last, const Offset(0, -400));
    await wait(0.5);
    await shot("files_share_sheet_2");
    if (await tap(find.text("GPX 1.1"), "GPX 1.1")) {
      await settleIo(tester, 20);
      await wait(1);
      await shot("files_shared");
      await wait(5); // the snackbar leaves
    } else {
      await tester.tapAt(const Offset(5, 5));
      await wait(1);
    }
    await toCsv();
    await tap(find.byKey(const ValueKey("rec_menu_${_stamp}_location.csv")), "file menu");
    await tap(find.text(tr("Rename")).last, "Rename");
    await pumpUntilFound(tester, find.byKey(const ValueKey("rec_rename_field"))); // the folder is listed with real IO first
    await wait(0.5);
    await shot("files_rename");
    await tester.enterText(find.byKey(const ValueKey("rec_rename_field")), "Road trip day 1");
    await wait(0.5);
    await shot("files_rename_typed");
    await tap(find.byKey(const ValueKey("rec_rename_ok")), "Rename ok");
    await settleIo(tester, 10);
    await wait(1);
    await shot("files_renamed");
    await wait(5);
    final renamed = find.byWidgetPredicate((x) => x.key is ValueKey<String> && (x.key! as ValueKey<String>).value.startsWith("rec_menu_${_stamp}") && (x.key! as ValueKey<String>).value.endsWith("track.gpx"));
    await tester.drag(find.byType(Scrollable).last, const Offset(0, 3000));
    await wait(0.5);
    if (await tap(renamed, "renamed gpx menu")) {
      await shot("files_menu_gpx");
      await tap(find.text(tr("Show on map")).last, "Show on map");
      await settleIo(tester, 10);
      await wait(1);
      await shot("files_on_map");
    }

    // the Log page
    await menu("Log");
    await wait(2);
    await shot("log");
    await tap(find.text(tr("Mark problem")), "Mark problem");
    await wait(2);
    await shot("log_marked");
    await tap(find.text(tr("Report")), "Report");
    await shot("log_report_sheet");
    if (await tap(find.text(tr("Send the log file")), "Send the log file")) {
      await settleIo(tester, 20);
      await wait(1);
      await shot("log_sent");
    }
    await home();

    // Disconnect
    await fixes(2);
    fp.sessionInfo = null;
    fp.ntripConnected = false;
    fp.ntripStatusExtra = {};
    await tap(find.byTooltip(tr("Disconnect")), "Disconnect");
    await wait(3);
    await shot("disconnected");

    await tester.pumpWidget(const SizedBox());
    await settleIo(tester, 4);
    check();
    connectState.value = ConnectState.Loading;
    mockStatusReset();
    mapLayers.value = const [];
    mapLayerFit.value = null;
    sessionReceiverName.value = "";
    sessionSeen = false;
    fp.uninstall();
    tmp.deleteSync(recursive: true);
  }
  langPref.value = langAuto; // no channel left to tell: the fake platform is gone
  applyLang(const ["en"]);
  app.themeId.value = "navy";
  tester.view.reset();
  debugPrint("R15A problems: ${problems.length}");
  expect(problems, isEmpty, reason: problems.join("\n"));
}
