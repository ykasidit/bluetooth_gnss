// Review round R19-A screenshots: a DEMO road trip (a replay shown here only, as the service's
// setMock DEMO branch reports it since R18-B) through the real App over the fake Java side:
// picker with its source chips, connect, every section of the main screen with the advanced
// rows open, the map and its layers sheet, recording, Stop, Recorded files (menu, share GPX),
// the Log page, Disconnect. `R19A_ONLY=index` takes one configuration.
// A layout exception does not stop the run: it is printed as "R19A EXC <config> <step>".
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_layers.dart';
import 'package:bluetooth_gnss/text_fit.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/fake_platform.dart';
import '../support/shot_helpers.dart';
import 'wp10_shots.dart' show loadCjkFont;

const _stamp = "2026-12-09_08-12-40";
const _csvHead = "time,lat,lon,alt,gnss_time,hdop,vdop,accuracy,vaccuracy,n_sats,speed_m_s,bearing,segment";

const r19aConfigs = [
  (langEn, 360.0, 640.0, 1.0),
  (langJa, 360.0, 640.0, 1.0),
  (langEn, 360.0, 640.0, 1.5),
  (langJa, 360.0, 640.0, 1.5),
];
const _only = int.fromEnvironment('R19A_ONLY', defaultValue: -1);

String _csv(int n) {
  final b = StringBuffer("$_csvHead\n");
  for (var i = 0; i < n; i++) {
    final s = (i % 60).toString().padLeft(2, "0"), m = (12 + i ~/ 60).toString().padLeft(2, "0");
    b.write("2026-12-09 08:$m:$s.000,${35.6586 + i * 2e-5},${139.7454 + i * 1e-5},40.0,2026-12-09T08:$m:$s.000Z,0.9,1.2,3.0,5.0,9,12.5,24.0,1\n");
  }
  return b.toString();
}

/// One event of a DEMO replay shown here only: the parser's keys, then what setMock's DEMO
/// branch and put_accuracy / put_log_files add (bluetooth_gnss_service.java, R18-B1).
Map<String, Object?> demoLocalEvent(JavaSide js, double simT, int gnssMs, int nowMs) {
  final m = js.event(simT, gnssMs, nowMs);
  final r = truthAt(simT);
  for (final k in const [
    "mock_location_system_ts", "mock_location_gnss_ts", "mock_location_timestamp_use_system_time", "mock_location_base_ts",
    "mock_timestamp_offset_secs", "mock_lat_offset_meters", "mock_lon_offset_meters", "mock_alt_offset_meters",
    "mock_location_set_lat", "mock_location_set_lon", "mock_location_set_vaccuracy", "mock_location_set_alt",
    "mock_location_set_bearing", "intent_pos_broadcast_ts", "location_from_talker", "alt_type",
  ]) {
    m.remove(k);
  }
  m["lat"] = r.lat;
  m["lon"] = r.lon;
  m["alt"] = f32(r.altMsl);
  m["hdop"] = f32(r.hdop);
  m["mock_location_set_ts"] = 0;
  m["mock_demo_not_sent"] = true;
  return m;
}

Future<void> r19aShots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final rootKey = GlobalKey();
  final msg = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  const share = MethodChannel("dev.fluttercommunity.plus/share");
  msg.setMockMethodCallHandler(share, (call) async => "dev.fluttercommunity.plus/share/success");
  addTearDown(() => msg.setMockMethodCallHandler(share, null));
  final problems = <String>[];

  for (final (ci, (lang, w, h, scale)) in r19aConfigs.indexed) {
    if (_only >= 0 && ci != _only) {
      continue;
    }
    final tag = "${lang}_${w.round()}x${h.round()}_text$scale";
    final tmp = Directory.systemTemp.createTempSync("btgnss_r19a");
    final fp = FakePlatform()..install();
    fp.traceFile = File("${tmp.path}/app_trace.txt")
      ..writeAsStringSync([
        "2026-12-09 08:12:01.000 ===== Bluetooth GNSS 2026.12.091 started =====",
        "2026-12-09 08:12:01.002 device: samsung SM-S921B, Android 16 (36)",
        "2026-12-09 08:12:40.000 demo: replaying the bundled file",
        "2026-12-09 08:12:40.100 link: connected to DEMO",
        "",
      ].join("\n"));
    app.log_dir = tmp.path;
    File("${tmp.path}/${_stamp}_location.csv").writeAsStringSync(_csv(300));
    File("${tmp.path}/${_stamp}_rx.txt").writeAsBytesSync(List.filled(92000, 36));
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    mockStatusReset();
    sessionReceiverName.value = "";
    sessionSeen = false;
    demoSession.value = "";
    mapLayers.value = const [];
    await initPrefs({
      prefAppLang: lang, "source": "bt", "reconnect": false,
      "log_bt_rx": true, "rec_csv": true, "rec_gpx": false, "rec_raw": true,
      "use_ntrip": false, "disable_ntrip": true, "len_unit": "metric", "app_theme": "navy",
    });
    for (final k in ["target_bdaddr", "mock_send", "demo_mock", "demo_uri", "demo_name", "mock_lat_offset_meters", "mock_lon_offset_meters", "mock_alt_offset_meters"]) {
      await app.prefService.remove(k);
    }
    await app.prefService.setDefaultValues(app.appDefaults);
    await app.migrateNtripSwitch(app.prefService);
    app.themeId.value = "navy";
    fp.bdMap = {"00:11:22:33:44:55": "Garmin GLO 2"};
    fp.permissionsMissing = [];
    fp.mockApp = false; // a DEMO shown here only needs no mock location app
    fp.devOptions = false;
    fp.deviceInfo = {"manufacturer": "samsung", "brand": "samsung", "model": "SM-S921B", "release": "16", "sdk": 36, "props": <String, String>{}};
    await setAppLang(lang);
    tester.platformDispatcher.textScaleFactorTestValue = scale;
    tester.view.physicalSize = Size(w * 2, h * 2);
    tester.view.devicePixelRatio = 2;

    var step = "";
    void check() {
      for (Object? e = tester.takeException(); e != null; e = tester.takeException()) {
        final line = "R19A EXC $tag $step: ${e.toString().split("\n").take(3).join(" | ")}";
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
        File("$outDir/r19a_${tag}_${n.toString().padLeft(2, '0')}_$name.png").writeAsBytesSync(bd!.buffer.asUint8List());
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
        final line = "R19A MISSING $tag after $step: $what $f";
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
      tester.state<ScaffoldState>(sc).openDrawer();
      await wait(0.5);
      final row = find.byWidgetPredicate((x) => x is PhraseText && x.parts.join() == label);
      final item = find.descendant(of: find.byType(Drawer), matching: row);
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
        final ev = demoLocalEvent(js, simT, t0 + ((simT - 100) * 1000).round(), now);
        if (recording) {
          ev["logfile_files"] = ["${_stamp}_rx.txt", "${_stamp}_location.csv"];
          ev["logfile_files_n_bytes"] = [92000 + n * 100, 31000];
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
    await shot("idle_no_receiver");
    await tap(find.widgetWithText(FilledButton, tr("Choose")), "Choose");
    await shot("picker_bt");
    for (final id in const ["usb", "tcp", "serial"]) {
      if (find.byKey(ValueKey("source_$id")).evaluate().isNotEmpty) {
        await tester.tap(find.byKey(ValueKey("source_$id")), warnIfMissed: false);
        await wait(0.5);
      }
    }
    await shot("picker_chips");
    final sheetList = find.byType(Scrollable).last;
    await tester.drag(sheetList, const Offset(0, -600));
    await wait(0.5);
    await shot("picker_lower");
    await tap(find.text(tr("Try a DEMO (no receiver)")), "DEMO tile");
    await wait(3);
    await shot("idle_demo");
    await tester.drag(find.descendant(of: find.byType(ConnectScreen), matching: find.byType(Scrollable)).first, const Offset(0, -600));
    await wait(0.5);
    await shot("idle_demo_lower");

    final connectBtn = find.descendant(of: find.byType(ConnectScreen), matching: find.byType(FilledButton));
    await tap(connectBtn, "Connect");
    await shot("connecting");
    fp.connecting = false;
    fp.btConnected = true;
    fp.demoSession = "local";
    fp.sessionInfo = {"reconnect_secs": 15, "recording": true, "rec_paused": false, "rec_files": ["${_stamp}_rx.txt", "${_stamp}_location.csv"]};
    await wait(3);
    await shot("connected_waiting");
    await fixes(8);
    await shot("connected");
    final mainList = find.descendant(of: find.byType(ConnectScreen), matching: find.byType(Scrollable)).first;
    // open the folded rows first so every page of the walk shows them
    for (final en in const ["Receiver details", "Sent to Android (advanced)"]) {
      final t = find.widgetWithText(ExpansionTile, tr(en));
      await scrollTo(tester, t, scrollable: mainList);
      await tester.tap(find.descendant(of: t, matching: find.text(tr(en))), warnIfMissed: false);
      await wait(0.5);
    }
    tester.state<ScrollableState>(mainList).position.jumpTo(0);
    await fixes(12);
    for (var page = 1; page < 40; page++) {
      final p = tester.state<ScrollableState>(mainList).position;
      if (p.pixels >= p.maxScrollExtent - 1) {
        break;
      }
      p.jumpTo((p.pixels + p.viewportDimension * 0.85).clamp(0, p.maxScrollExtent));
      await fixes(2);
      await shot("main_p${page.toString().padLeft(2, '0')}");
    }
    tester.state<ScrollableState>(mainList).position.jumpTo(0);
    await fixes(1);

    await menu("Full-screen map");
    await fixes(3);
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
    await tester.tapAt(const Offset(5, 5));
    await wait(1);
    await tester.longPressAt(Offset(w / 2, h / 2));
    await wait(1);
    await shot("map_long_press");
    if (find.byType(Dialog).evaluate().isNotEmpty) {
      navState().pop();
      await wait(1);
    }

    await menu("Position scatter");
    await fixes(3);
    await shot("scatter");

    await home();
    await fixes(2);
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
    final csvMenu = find.byKey(const ValueKey("rec_menu_${_stamp}_location.csv"));
    await scrollTo(tester, csvMenu, scrollable: find.byType(Scrollable).last);
    await tap(csvMenu, "file menu");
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
      await wait(5);
    } else {
      await tester.tapAt(const Offset(5, 5));
      await wait(1);
    }
    final rxMenu = find.byKey(const ValueKey("rec_menu_${_stamp}_rx.txt"));
    if (rxMenu.evaluate().isNotEmpty) {
      await tap(rxMenu, "raw file menu");
      await shot("files_menu_raw");
      await tester.tapAt(const Offset(5, 5));
      await wait(1);
    }

    await menu("Log");
    await wait(2);
    await shot("log");
    await tap(find.text(tr("Report")), "Report");
    await shot("log_report_sheet");
    await home();

    await fixes(2);
    fp.sessionInfo = null;
    fp.demoSession = null;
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
    demoSession.value = "";
    await app.prefService.set("source", "bt");
    fp.uninstall();
    tmp.deleteSync(recursive: true);
  }
  langPref.value = langAuto;
  applyLang(const ["en"]);
  tester.view.reset();
  debugPrint("R19A problems: ${problems.length}");
  expect(problems, isEmpty, reason: problems.join("\n"));
}

/// Every dropdown and popup menu of Settings opened (experimental features on), at text 1.0
/// and 1.5, EN and JA: `r19a_menus_<config>_NN.png`. R19A_ONLY takes one configuration.
Future<void> r19aMenuShots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final rootKey = GlobalKey();
  final problems = <String>[];
  for (final (ci, (lang, w, h, scale)) in r19aConfigs.indexed) {
    if (_only >= 0 && ci != _only) {
      continue;
    }
    final tag = "${lang}_${w.round()}x${h.round()}_text$scale";
    final fp = FakePlatform()..install();
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    mockStatusReset();
    sessionReceiverName.value = "";
    sessionSeen = false;
    await initPrefs({
      ...expAllOn,
      prefAppLang: lang, "source": "bt", "target_bdaddr": "00:11:22:33:44:55", "reconnect": true,
      "log_bt_rx": true, "use_ntrip": true, "disable_ntrip": false, "ntrip_host": "caster.example.org", "ntrip_port": "2101",
      "ntrip_mountpoint": "TOKYO1", "len_unit": "metric", "app_theme": "navy", "nmea_out_server": true,
    });
    await app.prefService.setDefaultValues(app.appDefaults);
    await app.migrateNtripSwitch(app.prefService);
    app.themeId.value = "navy";
    fp.bdMap = {"00:11:22:33:44:55": "Garmin GLO 2"};
    fp.mockApp = true;
    fp.devOptions = true;
    await setAppLang(lang);
    tester.platformDispatcher.textScaleFactorTestValue = scale;
    tester.view.physicalSize = Size(w * 2, h * 2);
    tester.view.devicePixelRatio = 2;
    var n = 0;
    void check(String step) {
      for (Object? e = tester.takeException(); e != null; e = tester.takeException()) {
        final line = "R19A EXC $tag menus $step: ${e.toString().split("\n").take(3).join(" | ")}";
        problems.add(line);
        debugPrint(line);
      }
    }

    Future<void> shot() async {
      await tester.pump();
      n++;
      check("$n");
      final el = find.byKey(rootKey).evaluate().single;
      await tester.runAsync(() async {
        final img = await captureImage(el);
        final bd = await img.toByteData(format: ui.ImageByteFormat.png);
        File("$outDir/r19a_menus_${tag}_${n.toString().padLeft(2, '0')}.png").writeAsBytesSync(bd!.buffer.asUint8List());
        img.dispose();
      });
    }

    Future<void> wait(double secs) async {
      for (var i = 0; i < (secs * 4).round(); i++) {
        await tester.pump(const Duration(milliseconds: 250));
      }
      await settleIo(tester, 2);
    }

    await tester.pumpWidget(RepaintBoundary(key: rootKey, child: const app.App()));
    await wait(3);
    final sc = find.byType(Scaffold).first;
    tester.state<ScaffoldState>(sc).openDrawer();
    await wait(0.5);
    final label = tr("Settings");
    final row = find.descendant(of: find.byType(Drawer), matching: find.byWidgetPredicate((x) => x is PhraseText && x.parts.join() == label));
    await scrollTo(tester, row, scrollable: find.descendant(of: find.byType(Drawer), matching: find.byType(Scrollable)).first);
    await tester.tap(row.first, warnIfMissed: false);
    await wait(2);
    bool opener(Widget x) => x is DropdownButton || x is PopupMenuButton;
    bool isOpen() => find
        .byWidgetPredicate((x) => x.runtimeType.toString().startsWith("_DropdownMenu<") || x.runtimeType.toString().startsWith("_PopupMenu<"))
        .evaluate()
        .isNotEmpty;
    ScrollPosition pos() {
      ScrollPosition? best;
      for (final e in find.byType(Scrollable).evaluate()) {
        final p = ((e as StatefulElement).state as ScrollableState).position;
        if (p.axis == Axis.vertical && (best == null || p.maxScrollExtent > best.maxScrollExtent)) {
          best = p;
        }
      }
      return best!;
    }

    final seen = <int>{};
    for (var guard = 0; guard < 400; guard++) {
      final p = pos();
      Element? next;
      for (final e in find.byWidgetPredicate(opener).evaluate()) {
        final box = e.renderObject! as RenderBox;
        final c = box.localToGlobal(box.size.center(Offset.zero));
        final id = ((c.dy + p.pixels) / 8).round() * 1000 + (c.dx / 8).round();
        if (c.dy > 90 && c.dy < h - 40 && !seen.contains(id)) {
          seen.add(id);
          next = e;
          break;
        }
      }
      if (next == null) {
        if (p.pixels >= p.maxScrollExtent - 1) {
          break;
        }
        p.jumpTo((p.pixels + p.viewportDimension * 0.4).clamp(0, p.maxScrollExtent));
        await wait(0.25);
        continue;
      }
      final box = next.renderObject! as RenderBox;
      await tester.tapAt(box.localToGlobal(box.size.center(Offset.zero)));
      await wait(0.75);
      if (isOpen()) {
        await shot();
        await tester.tapAt(const Offset(3, 3));
        await wait(0.75);
        if (isOpen()) {
          tester.state<NavigatorState>(find.byType(Navigator).first).pop();
          await wait(0.75);
        }
      }
    }
    debugPrint("R19A menus $tag: $n opened");
    await tester.pumpWidget(const SizedBox());
    await settleIo(tester, 4);
    check("end");
    connectState.value = ConnectState.Loading;
    mockStatusReset();
    await expPrefsClear(app.prefService);
    fp.uninstall();
  }
  langPref.value = langAuto;
  applyLang(const ["en"]);
  tester.view.reset();
  expect(problems, isEmpty, reason: problems.join("\n"));
}
