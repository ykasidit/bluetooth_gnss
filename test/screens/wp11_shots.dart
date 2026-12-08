// Screenshots of WP11 (map and plots): the position scatter page (scatter, statistics, deviation
// over time, stored points), the map with the session track and a stored point, and the map's
// layers sheet, at 360x640, 640x360 and 1280x720 with text at 1.5 (navy), and 360x640 light.
// Called from screens_test.dart (SCREENS_OUT).
import 'dart:io';
import 'dart:math' as math;
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/plot_logic.dart';
import 'package:bluetooth_gnss/plot_screen.dart';
import 'package:bluetooth_gnss/session_plot.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';
import 'package:pref/pref.dart';

import '../support/fake_platform.dart';

Future<void> wp11Shots(WidgetTester tester, String outDir) async {
  final fp = FakePlatform()..install();
  addTearDown(fp.uninstall);
  await initPrefs({});
  await app.prefService.remove(storedPointsKey);
  storedPointsForget();
  const lat0 = 48.1173, lon0 = 11.5167;
  const mLat = 1 / (earthRadiusM * math.pi / 180);
  final mLon = mLat / math.cos(lat0 * math.pi / 180);
  final rnd = math.Random(11);
  double g() => math.sqrt(-2 * math.log(1 - rnd.nextDouble())) * math.cos(2 * math.pi * rnd.nextDouble());
  sessionPlotReset();
  // 5 min at 10 Hz of an RTK rover on a pole: float for the first minute, then fixed
  var ms = 1700000000000;
  for (var i = 0; i < 3000; i++) {
    final fixd = i > 600;
    final sd = fixd ? 0.008 : 0.06;
    sessionPlotFeed({
      "ANY_rmc_ts": ms += 100,
      "status": "Valid",
      "lat": lat0 + (sd * g() + (fixd ? 0 : 0.03)) * mLat,
      "lon": lon0 + sd * 1.6 * g() * mLon,
      "alt": 520.0 + sd * 2 * g(),
      "alt_type": "ellipsoidal",
      "ANY_fix_quality": fixd ? 4 : 5,
    });
  }
  await storedPointsAdd(app.prefService, storedFrom(plotStats(sessionSamples, onlyFix: fixRtkFixed)!, ms, sessionHeightRef));
  // a walk for the track: 20 minutes, a point a second, a gap in the middle
  final walk = <Map<String, dynamic>>[];
  for (var i = 0; i < 1200; i++) {
    if (i > 500 && i < 560) {
      ms += 1000; // no fix for a minute: the line breaks
      continue;
    }
    final a = i / 1200 * 2 * math.pi;
    walk.add({
      "ANY_rmc_ts": ms += 1000,
      "status": "Valid",
      "lat": lat0 + (120 * math.sin(a) - 40) * mLat,
      "lon": lon0 + 200 * (1 - math.cos(a)) * mLon,
      "alt": 520.0,
    });
  }
  for (final e in walk) {
    // the track only: the scatter shows the rover standing still
    trackAdd(sessionTrack, e["lat"] as double, e["lon"] as double, e["ANY_rmc_ts"] as int);
  }
  trackVersion.value++;
  for (final (w, h, look) in const [(360.0, 640.0, "navy"), (640.0, 360.0, "navy"), (1280.0, 720.0, "navy"), (360.0, 640.0, "light")]) {
    tester.view.physicalSize = Size(w * 2, h * 2);
    tester.view.devicePixelRatio = 2;
    tester.platformDispatcher.textScaleFactorTestValue = 1.5;
    final key = GlobalKey();
    Future<void> shot(String name) async {
      await tester.pump();
      await tester.runAsync(() async {
        final img = await captureImage(find.byKey(key).evaluate().single);
        final bd = await img.toByteData(format: ui.ImageByteFormat.png);
        File("$outDir/wp11_${name}_${w.round()}x${h.round()}_$look.png").writeAsBytesSync(bd!.buffer.asUint8List());
        img.dispose();
      });
    }

    Widget wrap(Widget home) =>
        PrefService(service: app.prefService, child: RepaintBoundary(key: key, child: MaterialApp(theme: themeFor(look), home: home)));
    await tester.pumpWidget(wrap(const PlotPage()));
    await tester.pump(const Duration(milliseconds: 300));
    await shot("scatter_top");
    final list = find.byType(Scrollable).first;
    for (final (i, label) in const ["Statistics", "Deviation from the mean over time", "Stored points"].indexed) {
      await tester.scrollUntilVisible(find.text(label.toUpperCase()), 200, scrollable: list);
      await tester.pump(const Duration(milliseconds: 300));
      await shot("scatter_${i + 1}");
    }
    final p = walk.last;
    mapExternalDevPos.value = LatLng(p["lat"] as double, p["lon"] as double);
    await tester.pumpWidget(wrap(const MapPage()));
    await tester.pump(const Duration(milliseconds: 300));
    // the whole walk on screen
    final st = tester.state<MapScreenState>(find.byType(MapScreen));
    st.mapController.move(LatLng(lat0, lon0 + 200 * mLon), 16);
    await tester.pump(const Duration(milliseconds: 300));
    await shot("map_track");
    await tester.tap(find.byTooltip("Map layers"));
    await tester.pumpAndSettle();
    await shot("map_layers");
    await tester.ensureVisible(find.text("Stored points"));
    await tester.pumpAndSettle();
    await shot("map_layers_2");
    await tester.pumpWidget(const SizedBox());
  }
  mapExternalDevPos.value = null;
  sessionPlotReset();
  tester.view.reset();
  tester.platformDispatcher.clearTextScaleFactorTestValue();
}
