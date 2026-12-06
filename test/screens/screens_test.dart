// Screenshots and video frames of the real screens over the fake Java side, for review.
// Off unless SCREENS_OUT is given:
//   flutter test test/screens/screens_test.dart --dart-define=SCREENS_OUT=/abs/dir
// Fonts: Roboto and Material Icons from the Flutter SDK cache (no CJK font: Japanese shows boxes).
@Tags(['screens'])
library;

import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/mock_guide.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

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
    fp.deviceInfo = {"manufacturer": "vivo", "brand": "iQOO", "model": "I2405", "release": "16", "sdk": 36, "props": <String, String>{}};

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
    await shot("mock_guide_iqoo");
    await tester.drag(find.byType(Scrollable).last, const Offset(0, -900));
    await wait(1);
    await shot("mock_guide_iqoo_bottom");
    await tester.drag(find.byType(Scrollable).last, const Offset(0, 900));
    await wait(1);

    // the walkthrough: stills and video frames, 10 per second
    Future<void> film(String name, {required bool unlock}) async {
      await tap(unlock ? find.text("Show me").first : find.text("Show me").last);
      final frames = Directory("$outDir/video_$name")..createSync(recursive: true);
      for (var i = 0; i < 140; i++) {
        final el = find.byKey(rootKey).evaluate().single;
        await tester.runAsync(() async {
          final img = await captureImage(el);
          final bd = await img.toByteData(format: ui.ImageByteFormat.png);
          File("${frames.path}/f${i.toString().padLeft(4, '0')}.png").writeAsBytesSync(bd!.buffer.asUint8List());
          img.dispose();
        });
        if (i == 30 || i == 75) {
          await shot("walkthrough_${name}_$i");
        }
        await tester.pump(const Duration(milliseconds: 100));
      }
      await tap(find.widgetWithText(TextButton, "Close"));
    }

    await film("unlock_iqoo", unlock: true);
    fp.devOptions = true;
    await wait(3);
    await film("mock_iqoo", unlock: false);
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
    final js = JavaSide();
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

    await tap(find.descendant(of: find.byType(NavigationBar), matching: find.text("Map")));
    await wait(1);
    await tester.longPressAt(const Offset(200, 500));
    await wait(1);
    await shot("map_offset_confirm");
    await tap(find.widgetWithText(FilledButton, "Move it"));
    await wait(1);
    await shot("map_offset_banner");

    await tap(find.descendant(of: find.byType(NavigationBar), matching: find.text("Connect")));
    await shot("connected_offset_banner");
    await tap(find.text("Remove offset"));

    await tap(find.descendant(of: find.byType(NavigationBar), matching: find.text("Settings")));
    await shot("settings");
    await app.prefService.set("ntrip_host", "caster.example.org");
    await app.prefService.set("ntrip_port", "2101");
    final settingsList = find.ancestor(of: find.text("Receiver accuracy, CEP (m)"), matching: find.byType(Scrollable)).first;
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

    await tap(find.descendant(of: find.byType(NavigationBar), matching: find.text("Connect")));
    await tap(find.byType(PopupMenuButton<String>));
    await shot("menu");
    await tap(find.text("Help"));
    await shot("help");
    await tester.pageBack();
    await wait(1);

    tester.platformDispatcher.platformBrightnessTestValue = Brightness.dark;
    await wait(1);
    for (var i = 0; i < 3; i++) {
      fp.send(js.event(120.0 + i, t0 + 20000 + i * 1000, DateTime.now().millisecondsSinceEpoch));
      await tester.pump(const Duration(milliseconds: 250));
    }
    await shot("dark_connected");
    tester.platformDispatcher.platformBrightnessTestValue = Brightness.light;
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
}

void unawaitedPush(NavigatorState nav) {
  // ignore: discarded_futures -- the route is popped by the caller
  nav.push(MaterialPageRoute<void>(builder: (_) => const MockGuideScreen()));
}
