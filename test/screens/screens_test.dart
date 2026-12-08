// Screenshots and video frames of the real screens over the fake Java side, for review.
// Off unless SCREENS_OUT is given:
//   flutter test test/screens/screens_test.dart --dart-define=SCREENS_OUT=/abs/dir
// Fonts: the app's B612 / IBM Plex from assets/fonts, Roboto and Material Icons from the Flutter SDK cache (no CJK font: Japanese shows boxes).
@Tags(['screens'])
library;

import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/help_screen.dart';
import 'package:bluetooth_gnss/log_viewer.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/mock_guide.dart';
import 'package:bluetooth_gnss/receiver_picker.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import '../support/fake_platform.dart';

const outDir = String.fromEnvironment('SCREENS_OUT');
const glo = "00:11:22:33:44:55";
final rootKey = GlobalKey();

Future<void> loadFonts(WidgetTester tester) async {
  final root = Platform.environment['FLUTTER_ROOT'] ?? "/opt/sdk/flutter";
  final dir = "$root/bin/cache/artifacts/material_fonts";
  // one loader and one runAsync per file: several fonts in one load never finished
  for (final (family, file) in const [
    ("Roboto", "Roboto-Regular.ttf"),
    ("Roboto", "Roboto-Medium.ttf"),
    ("Roboto", "Roboto-Bold.ttf"),
    ("MaterialIcons", "MaterialIcons-Regular.otf"),
  ]) {
    final fl = FontLoader(family)..addFont(Future.value(ByteData.sublistView(File("$dir/$file").readAsBytesSync())));
    await tester.runAsync(fl.load);
  }
  // the app's own fonts (Settings > Look > Font)
  for (final (family, file) in const [
    ("B612", "B612-Regular.ttf"),
    ("B612", "B612-Bold.ttf"),
    ("IBM Plex Sans", "IBMPlexSans-Regular.ttf"),
    ("IBM Plex Sans", "IBMPlexSans-Medium.ttf"),
    ("IBM Plex Sans", "IBMPlexSans-Bold.ttf"),
  ]) {
    final fl = FontLoader(family)..addFont(Future.value(ByteData.sublistView(File("assets/fonts/$file").readAsBytesSync())));
    await tester.runAsync(fl.load);
  }
}

void main() {
  testWidgets('screens', (tester) async {
    if (outDir.isEmpty) {
      markTestSkipped("set --dart-define=SCREENS_OUT=/abs/dir");
      return;
    }
    Directory(outDir).createSync(recursive: true);
    debugPrint("SHOT fonts");
    await loadFonts(tester);
    debugPrint("SHOT fonts done");
    tester.view.physicalSize = const Size(1080, 2340);
    tester.view.devicePixelRatio = 2.625;
    addTearDown(tester.view.reset);
    final tmp = Directory.systemTemp.createTempSync("btgnss_screens");
    addTearDown(() => tmp.deleteSync(recursive: true));
    final fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    fp.traceFile = File("${tmp.path}/app_trace.txt")..writeAsStringSync("");
    app.log_dir = tmp.path;
    await initPrefs({});
    await app.prefService.remove("target_bdaddr");
    await app.prefService.setDefaultValues(app.appDefaults);
    await app.migrateNtripSwitch(app.prefService);
    fp.bdMap = {glo: "Garmin GLO 2", "66:77:88:99:AA:BB": "Earbuds", "12:34:56:78:9A:BC": "Car audio"};
    fp.bdClass = {"66:77:88:99:AA:BB": 0x0400, "12:34:56:78:9A:BC": 0x0400};
    fp.permissionsMissing = ["android.permission.BLUETOOTH_CONNECT", "android.permission.ACCESS_FINE_LOCATION"];
    fp.mockApp = false;
    fp.devOptions = false;
    fp.deviceInfo = {"manufacturer": "samsung", "brand": "samsung", "model": "SM-S921B", "release": "16", "sdk": 36, "props": <String, String>{}};

    var n = 0;
    Future<void> shot(String name) async {
      debugPrint("SHOT $name");
      await tester.pump();
      final el = find.byKey(rootKey).evaluate().single;
      await tester.runAsync(() async {
        final img = await captureImage(el);
        final bd = await img.toByteData(format: ui.ImageByteFormat.png);
        n++;
        File("$outDir/${n.toString().padLeft(2, '0')}_$name.png").writeAsBytesSync(bd!.buffer.asUint8List());
        img.dispose();
      });
    }

    Future<void> wait(double secs) async {
      for (var i = 0; i < (secs * 4).round(); i++) {
        await tester.pump(const Duration(milliseconds: 250));
      }
      await settleIo(tester, 2);
    }

    Future<void> tap(Finder f) async {
      await tester.ensureVisible(f);
      await tester.pump();
      await tester.tap(f);
      await wait(1);
    }

    var brightness = Brightness.light;
    Widget root() => RepaintBoundary(key: rootKey, child: const app.App());
    tester.platformDispatcher.platformBrightnessTestValue = brightness;
    addTearDown(tester.platformDispatcher.clearPlatformBrightnessTestValue);
    await tester.pumpWidget(root());
    debugPrint("SHOT pumped");
    await wait(3);
    debugPrint("SHOT waited");
    await shot("first_run_setup");

    await tap(find.widgetWithText(FilledButton, "Allow"));
    fp.permissionsMissing = [];
    await wait(3);
    await shot("setup_choose_receiver");

    await tap(find.widgetWithText(FilledButton, "Choose"));
    await shot("receiver_picker");
    await tap(find.text("Garmin GLO 2"));
    await wait(3);
    await shot("setup_mock_app");

    await tap(find.text("Show me how"));
    await wait(1);
    await shot("mock_guide_samsung_s24");
    await tester.drag(find.byType(Scrollable).last, const Offset(0, -900));
    await wait(1);
    await shot("mock_guide_samsung_s24_bottom");
    await tester.drag(find.byType(Scrollable).last, const Offset(0, 900));
    await wait(1);

    fp.devOptions = true;
    await wait(3);
    await shot("mock_guide_step2");
    fp.mockApp = true;
    await wait(3);
    await shot("mock_guide_done");
    await tap(find.widgetWithText(FilledButton, "Back"));

    fp.lastEndReason = "Lost the connection to Garmin GLO 2. Is it still switched on and in range?";
    fp.lastEndTs = DateTime.now().millisecondsSinceEpoch - 600000;
    await wait(3);
    await shot("ready_after_link_loss");

    await tap(find.text("Connect to Garmin GLO 2"));
    await wait(1);
    await shot("connecting");

    fp.connecting = false;
    fp.btConnected = true;
    await wait(3);
    await shot("connected_waiting_for_data");
    final js = JavaSide()..sendSats = true;
    final t0 = DateTime.now().millisecondsSinceEpoch;
    for (var i = 0; i < 4; i++) {
      final now = DateTime.now().millisecondsSinceEpoch;
      fp.send(js.event(100.0 + i, t0 + i * 1000, now));
      await tester.pump(const Duration(milliseconds: 250));
    }
    await shot("connected_sending");
    await tester.ensureVisible(find.text("Receiver details"));
    await tester.pump(const Duration(milliseconds: 400));
    await tester.tap(find.text("Receiver details"));
    await tester.pump(const Duration(milliseconds: 600));
    await tester.drag(find.byType(Scrollable).first, const Offset(0, -500));
    await tester.pump(const Duration(milliseconds: 400));
    await shot("connected_receiver_details");
    await tester.drag(find.byType(Scrollable).first, const Offset(0, 3000));
    await tester.pump(const Duration(milliseconds: 400));
    await tester.ensureVisible(find.text("Receiver details"));
    await tester.tap(find.text("Receiver details"));
    await tester.pump(const Duration(milliseconds: 400));
    await tester.drag(find.byType(Scrollable).first, const Offset(0, 5000));
    await tester.pump(const Duration(milliseconds: 400));
    // the receiver goes quiet: stale after 3 s
    await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 3500)));
    await wait(2.5);
    await shot("connected_stale");
    final v = js.event(105, t0 + 5000, DateTime.now().millisecondsSinceEpoch)..["status"] = "Invalid";
    fp.send(v);
    await tester.pump(const Duration(milliseconds: 300));
    await shot("connected_no_fix");
    for (var i = 0; i < 3; i++) {
      fp.send(js.event(106.0 + i, t0 + 6000 + i * 1000, DateTime.now().millisecondsSinceEpoch));
      await tester.pump(const Duration(milliseconds: 250));
    }

    await openMenuItem(tester, "Full-screen map");
    await wait(1);
    await tester.longPressAt(const Offset(200, 500));
    await wait(1);
    await shot("map_offset_confirm");
    await tap(find.widgetWithText(FilledButton, "Move it"));
    await wait(1);
    await shot("map_offset_banner");

    await openMenuItem(tester, "Connect");
    await wait(1);
    await shot("connected_offset_banner");
    await tap(find.text("Remove offset"));

    for (final sec in ["Signal levels", "Sky view", "Corrections (NTRIP)"]) {
      await openMenuItem(tester, sec);
      await wait(1);
      await shot("section_${sec.split(" ").first.toLowerCase()}");
    }
    for (final f in ["plex", "roboto"]) {
      app.fontId.value = f; // Settings > Look > Font
      await wait(1);
      await openMenuItem(tester, "Position");
      await wait(1);
      await shot("font_$f");
    }
    app.fontId.value = "b612";
    await wait(1);

    await openMenuItem(tester, "Settings");
    await wait(1);
    await shot("settings");
    await app.prefService.set("ntrip_host", "caster.example.org");
    await app.prefService.set("ntrip_port", "2101");
    final settingsList = find.descendant(of: find.byType(PrefPage), matching: find.byType(Scrollable)).first;
    await tester.scrollUntilVisible(find.text("Use RTK corrections (NTRIP)"), 200, scrollable: settingsList);
    await tap(find.text("Use RTK corrections (NTRIP)"));
    await tester.scrollUntilVisible(find.widgetWithText(OutlinedButton, "Test"), 200, scrollable: settingsList);
    await tap(find.widgetWithText(OutlinedButton, "Test"));
    fp.sendSettings({
      "callback_src": "get_mountpoint_list",
      "callback_payload": [
        "STR;DEMO1;Demo;RTCM 3.2;1005(10);2;GPS+GLO;SNIP;XXX;0.0;0.0;1;0;sNTRIP;none;B;N;0;",
        "STR;DEMO2;Demo;RTCM 3.2;1005(10);2;GPS+GLO;SNIP;XXX;0.0;0.0;1;0;sNTRIP;none;B;N;0;",
      ],
    });
    await wait(1);
    await shot("settings_ntrip_test");

    await openMenuItem(tester, "Connect");
    await tap(find.byTooltip("Open navigation menu"));
    await wait(1);
    await shot("menu");
    await tap(find.text("Help"));
    await shot("help");
    await tester.pageBack();
    await wait(1);

    app.themeId.value = "light"; // Settings > Look > Light
    await wait(1);
    for (var i = 0; i < 3; i++) {
      fp.send(js.event(120.0 + i, t0 + 20000 + i * 1000, DateTime.now().millisecondsSinceEpoch));
      await tester.pump(const Duration(milliseconds: 250));
    }
    await shot("light_connected");
    app.themeId.value = "navy";
    await wait(1);

    // the guide for other makers
    for (final d in [
      {"manufacturer": "samsung", "brand": "samsung", "model": "SM-A556E", "release": "15", "sdk": 35},
      {"manufacturer": "Xiaomi", "brand": "Redmi", "model": "23129RAA4G", "release": "14", "sdk": 34, "props": {"ro.mi.os.version.name": "OS1.0"}},
      {"manufacturer": "Amazon", "brand": "Amazon", "model": "KFRASWI", "release": "11", "sdk": 30},
      {"manufacturer": "SHARP", "brand": "SHARP", "model": "SH-53D", "release": "14", "sdk": 34},
      {"manufacturer": "Fairphone", "brand": "Fairphone", "model": "FP5", "release": "14", "sdk": 34},
    ]) {
      fp.deviceInfo = {"props": <String, String>{}, ...d};
      fp.mockApp = false;
      fp.devOptions = false;
      final nav = tester.state<NavigatorState>(find.byType(Navigator).first);
      unawaitedPush(nav);
      await wait(1.5);
      await shot("mock_guide_${(d["manufacturer"] as String).toLowerCase()}");
      nav.pop();
      await wait(1);
    }
    fp.mockApp = true;
    await tester.pumpWidget(const SizedBox());
    await wait(1);
  });

  testWidgets('log and help, small phone and landscape', (tester) async {
    if (outDir.isEmpty) {
      markTestSkipped("set --dart-define=SCREENS_OUT=/abs/dir");
      return;
    }
    Directory(outDir).createSync(recursive: true);
    await loadFonts(tester);
    await logHelpShots(tester, outDir);
  });

  testWidgets('connection reach: picker scan + DEMO, settings, DEMO status and map', (tester) async {
    if (outDir.isEmpty) {
      markTestSkipped("set --dart-define=SCREENS_OUT=/abs/dir");
      return;
    }
    Directory(outDir).createSync(recursive: true);
    await loadFonts(tester);
    await reachShots(tester, outDir);
  });
}

/// The WP8 screens at a small phone, on its side and a tablet, text at 1.5.
Future<void> reachShots(WidgetTester tester, String outDir) async {
  final fp = FakePlatform()..install();
  addTearDown(fp.uninstall);
  await initPrefs({"reconnect_interval_secs": 30, "reconnect_max_tries": 10, "open_app": "net.osmand", "open_app_label": "OsmAnd"});
  await app.prefService.setDefaultValues(app.appDefaults);
  fp.bdMap = {glo: "Garmin GLO 2"};
  fp.bleScanAnswer = {
    "devices": [
      {"addr": "C0:FF:EE:00:00:01", "name": "GNSS LE 1", "nus": true, "rssi": -60},
      {"addr": "C0:FF:EE:00:00:02", "name": "Qstarz BL-1000GT", "nus": false, "rssi": -75},
    ],
  };
  final sub = initEventChannels();
  addTearDown(sub.cancel);
  for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
    tester.view.physicalSize = Size(w * 2, h * 2);
    tester.view.devicePixelRatio = 2;
    final key = GlobalKey();
    Future<void> shot(String name) async {
      await tester.pump();
      await tester.runAsync(() async {
        final img = await captureImage(find.byKey(key).evaluate().single);
        final bd = await img.toByteData(format: ui.ImageByteFormat.png);
        File("$outDir/${name}_${w.round()}x${h.round()}.png").writeAsBytesSync(bd!.buffer.asUint8List());
        img.dispose();
      });
    }

    Future<void> io([int n = 6]) => settleIo(tester, n);
    Widget wrap(Widget home) => PrefService(
        service: app.prefService,
        child: RepaintBoundary(
            key: key,
            child: MaterialApp(
                theme: themeFor("navy"),
                builder: (c, child) =>
                    MediaQuery(data: MediaQuery.of(c).copyWith(textScaler: const TextScaler.linear(1.5)), child: child!),
                home: home)));
    await tester.pumpWidget(wrap(const Scaffold(body: SafeArea(child: ReceiverPicker()))));
    await io();
    final list = find.byType(Scrollable).last;
    await tester.scrollUntilVisible(find.text("Scan for Bluetooth LE receivers"), 200, scrollable: list);
    await tester.tap(find.text("Scan for Bluetooth LE receivers"));
    await io();
    await tester.scrollUntilVisible(find.text("Try a DEMO (no receiver)"), 200, scrollable: list);
    await io(2);
    await shot("reach_picker_scan_demo");

    fp.usbDevices = [
      {"name": "/dev/bus/usb/001/004", "vendor_id": 4292, "product_id": 60016, "product_name": "Dual GNSS",
        "has_permission": true, "cdc": false, "chip": "cp210x", "ports": 2},
    ];
    await tester.pumpWidget(wrap(Scaffold(body: SafeArea(child: ReceiverPicker(key: UniqueKey())))));
    await io();
    await tester.tap(find.text("USB"));
    await io();
    await shot("reach_usb_list");
    await tester.tap(find.text("Dual GNSS"));
    await io();
    await tester.pump(const Duration(milliseconds: 400)); // the dialog's fade-in
    await shot("reach_usb_port");
    await tester.tapAt(const Offset(2, 2));
    await io();

    await tester.pumpWidget(wrap(Scaffold(
        appBar: AppBar(title: const Text("Settings")),
        body: const SingleChildScrollView(child: Column(children: [ReachSettings(), DemoSettings()])))));
    await io();
    await shot("reach_settings");
    await tester.ensureVisible(find.byType(Switch).last);
    await io(2);
    await shot("reach_settings_demo");
    await tester.tap(find.byType(Switch).last);
    await io();
    await tester.pump(const Duration(milliseconds: 400)); // the dialog's fade-in
    await shot("reach_demo_mock_warning");
    await tester.tap(find.text("Cancel"));
    await io();

    await app.prefService.set("source", "demo");
    demoSession.value = "local";
    isBtConnected.value = true;
    fp.send({"lat": 51.4779, "lon": -0.0015, "mock_location_set_ts": 0, "mock_demo_not_sent": true});
    await tester.pumpWidget(wrap(const Scaffold(body: SingleChildScrollView(child: SendStatusBlock()))));
    await io();
    await shot("reach_demo_status");
    await tester.pumpWidget(wrap(const MapPage()));
    await io();
    await shot("reach_demo_map");
    isBtConnected.value = false;
    demoSession.value = "";
    await app.prefService.remove("source");
    await tester.pumpWidget(const SizedBox());
    await io(4);
  }
  tester.view.reset();
}

/// Log page (Report sheet, packing dialog) and Help on a small phone and on its side.
Future<void> logHelpShots(WidgetTester tester, String outDir) async {
  final tmp = Directory.systemTemp.createTempSync("btgnss_loghelp");
  addTearDown(() => tmp.deleteSync(recursive: true));
  final fp = FakePlatform()..install();
  addTearDown(fp.uninstall);
  final trace = File("${tmp.path}/app_trace.txt");
  final sb = StringBuffer();
  for (var i = 0; i < 1200000; i++) {
    sb.write("12-08 10:00:${(i % 60).toString().padLeft(2, "0")}.$i D:btgnss: watch: rx ${i * 37 % 9973} B, parser ok, line $i\n");
  }
  trace.writeAsStringSync(sb.toString()); // about 90 MB: the packing dialog stays up long enough to see
  fp.traceFile = trace;
  await initPrefs({});
  for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0)]) {
    tester.view.physicalSize = Size(w * 2, h * 2);
    tester.view.devicePixelRatio = 2;
    final key = GlobalKey();
    Future<void> shot(String name) async {
      await tester.pump();
      await tester.runAsync(() async {
        final img = await captureImage(find.byKey(key).evaluate().single);
        final bd = await img.toByteData(format: ui.ImageByteFormat.png);
        File("$outDir/${name}_${w.round()}x${h.round()}.png").writeAsBytesSync(bd!.buffer.asUint8List());
        img.dispose();
      });
    }

    Future<void> io([int n = 12]) => settleIo(tester, n);
    Widget wrap(Widget home) => RepaintBoundary(key: key, child: MaterialApp(theme: themeFor("navy"), home: home));
    await tester.pumpWidget(wrap(const HelpScreen()));
    await io(2);
    await shot("help_top");
    await tester.scrollUntilVisible(find.text("Open battery optimization"), 200);
    await io(2);
    await shot("help_battery");
    await tester.pumpWidget(wrap(Scaffold(appBar: AppBar(title: const Text("Log")), body: LogViewerXtermPage(filePath: trace.path))));
    await io();
    await shot("log_page");
    await tester.tap(find.text("Report"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    await shot("log_report_sheet");
    await tester.tap(find.text("Send the log file"));
    for (var i = 0; i < 2000 && find.textContaining("Compressing the log: 1").evaluate().isEmpty; i++) {
      await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 2)));
      await tester.pump();
    }
    await tester.pump(const Duration(milliseconds: 400)); // the sheet's exit and the dialog's fade-in
    await shot("log_packing");
    if (find.text("Cancel").evaluate().isNotEmpty) {
      await tester.tap(find.text("Cancel"));
    }
    await io();
    await tester.pumpWidget(const SizedBox());
    await io(4);
  }
  tester.view.reset();
}

void unawaitedPush(NavigatorState nav) {
  // ignore: discarded_futures -- the route is popped by the caller
  nav.push(MaterialPageRoute<void>(builder: (_) => const MockGuideScreen()));
}
