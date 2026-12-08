// Screenshots of the WP2 status readouts (fix type and rates on the status block, accuracy with
// its source, DMS / UTM / feet / local time, the satellite table, receiver model and firmware,
// the Look settings) at 360x640, 640x360 and 1280x720 with text at 1.5. Called from
// screens_test.dart (SCREENS_OUT).
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/fake_platform.dart';

Future<void> wp2Shots(WidgetTester tester, String outDir) async {
  const glo = "00:11:22:33:44:55";
  for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
    paramMap.clear();
    mockStatusReset();
    connectState.value = ConnectState.Loading;
    final fp = FakePlatform()..install();
    fp.bdMap = {glo: "Garmin GLO 2"};
    await initPrefs({"target_bdaddr": glo, "coord_format": "dms", "len_unit": "feet", "time_ref": "local"});
    await app.prefService.setDefaultValues(app.appDefaults);
    tester.view.physicalSize = Size(w * 2, h * 2);
    tester.view.devicePixelRatio = 2;
    tester.platformDispatcher.textScaleFactorTestValue = 1.5;
    final key = GlobalKey();
    Future<void> shot(String name) async {
      await tester.pump();
      await tester.runAsync(() async {
        final img = await captureImage(find.byKey(key).evaluate().single);
        final bd = await img.toByteData(format: ui.ImageByteFormat.png);
        File("$outDir/wp2_${name}_${w.round()}x${h.round()}.png").writeAsBytesSync(bd!.buffer.asUint8List());
        img.dispose();
      });
    }

    Future<void> settle() async {
      for (var i = 0; i < 4; i++) {
        await tester.pump(const Duration(milliseconds: 250));
      }
    }

    fp.btConnected = true;
    await tester.pumpWidget(RepaintBoundary(key: key, child: const app.App()));
    await checkConnectState();
    await settle();
    final js = JavaSide()..sendSats = true;
    final t0 = DateTime.now().millisecondsSinceEpoch;
    var n = 0;
    // the parser repeats these keys in every RMC event; rows in a folded tile listen once built
    Future<void> feed() async {
      final now = DateTime.now().millisecondsSinceEpoch;
      fp.send(js.event(100.0 + n, t0 + n * 1000, now)
        ..addAll({
          "ANY_fix_quality": "Rtk", "rx_rate_hz": 10.0, "rx_bytes_per_s": 1840.0,
          "accuracy_h_m": 0.014, "mock_location_set_accuracy": 0.014, "accuracy_h_src": "GST", "accuracy_v_m": 0.022, "accuracy_v_src": "GST", "accuracy_3d_m": 0.026,
          "gst_rms": 0.21, "gst_lat_sd": 0.010, "gst_lon_sd": 0.010, "gst_alt_sd": 0.022, "diff_age_s": 1.0, "diff_station": 31,
          "rx_model": "ZED-F9P", "rx_fw": "HPG 1.32", "rx_hw": "00190000", "rx_protver": "27.31", "rx_pkts": 52310, "rx_bad": 4,
        }));
      n++;
      await tester.pump(const Duration(milliseconds: 250));
    }

    for (var i = 0; i < 3; i++) {
      await feed();
    }
    await checkConnectState();
    await settle();
    await shot("top");
    await openMenuItem(tester, "Position");
    await settle();
    await shot("position");
    await tester.scrollUntilVisible(find.text("Accuracy from"), 200, scrollable: find.byType(Scrollable).first);
    await settle();
    await shot("accuracy");
    await openMenuItem(tester, "Signal levels");
    await settle();
    await tester.ensureVisible(find.text("Satellite table"));
    await tester.tap(find.text("Satellite table"));
    await feed();
    await settle();
    await tester.scrollUntilVisible(find.text("System"), 200, scrollable: find.byType(Scrollable).first);
    await settle();
    await shot("sat_table");
    await tester.scrollUntilVisible(find.text("Receiver details"), 300, scrollable: find.byType(Scrollable).first);
    await tester.tap(find.text("Receiver details"));
    await settle();
    await feed();
    await tester.scrollUntilVisible(find.text("Receiver model"), 200, scrollable: find.byType(Scrollable).first);
    await settle();
    await shot("receiver_details");
    await openMenuItem(tester, "Settings");
    await settle();
    await tester.scrollUntilVisible(find.text("Coordinate format"), 200, scrollable: find.byType(Scrollable).last);
    await settle();
    await shot("settings_look");
    fp.btConnected = false;
    isBtConnected.value = false;
    await tester.pumpWidget(const SizedBox());
    await settle();
    fp.uninstall();
  }
  tester.platformDispatcher.clearTextScaleFactorTestValue();
  tester.view.reset();
}
