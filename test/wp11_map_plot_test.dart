// WP11 map and plots through the real channel handler and the real pages: the session track on
// the map (bounded, cleared at a new session, Clear button, test offset drawn like the puck),
// the position scatter page (statistics on screen, Store point, stored points on the map and in
// the preferences), and that none of it reaches the trace.
import 'dart:async';
import 'dart:convert';
import 'dart:math' as math;

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/plot_logic.dart';
import 'package:bluetooth_gnss/plot_screen.dart';
import 'package:bluetooth_gnss/session_plot.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";
const lat0 = 13.75, lon0 = 100.5;
const mLat = 1 / (earthRadiusM * math.pi / 180);

void main() {
  late FakePlatform fp;
  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    mockStatusReset();
    sessionPlotReset();
    storedPointsForget();
    sessionReceiverName.value = "";
    sessionSeen = false;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": glo, ...prefs});
    await app.prefService.remove(storedPointsKey);
    for (final k in ["mock_lat_offset_meters", "len_unit"]) {
      if (!prefs.containsKey(k)) {
        await app.prefService.remove(k);
      }
    }
  }

  Widget inLook(Widget child, {String look = "navy"}) => PrefService(service: app.prefService, child: MaterialApp(theme: themeFor(look), home: child));

  void size(WidgetTester tester, double w, double h, [double text = 1]) {
    tester.view.physicalSize = Size(w, h);
    tester.view.devicePixelRatio = 1;
    tester.platformDispatcher.textScaleFactorTestValue = text;
    addTearDown(tester.view.reset);
    addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  }

  /// A fix of the service: the receiver at [lat],[lon], sent with a test offset of [offLatM].
  Map<String, Object?> fix(JavaSide js, double lat, double lon, int gnssMs, {double offLatM = 0, double alt = 20}) {
    final m = js.event(100, gnssMs, gnssMs);
    final sent = lat + offLatM * mLat;
    m["mock_location_base_lat"] = lat;
    m["mock_location_base_lon"] = lon;
    m["mock_location_base_alt"] = alt;
    m["alt_type"] = "ellipsoidal";
    m["lat"] = sent;
    m["lon"] = lon;
    return m;
  }

  Future<void> done(WidgetTester tester, [StreamSubscription<dynamic>? sub]) async {
    fp.btConnected = false;
    isBtConnected.value = false;
    mapExternalDevPos.value = null;
    if (sub != null) {
      unawaited(sub.cancel());
    }
    await tester.pumpWidget(const SizedBox());
  }

  List<int> polylineLengths(WidgetTester tester) => [
        for (final l in tester.widgetList<PolylineLayer>(find.byType(PolylineLayer)))
          for (final p in l.polylines) p.points.length,
      ];

  testWidgets('the map draws the session track, one point a second of fix time, broken at a gap', (tester) async {
    await start();
    size(tester, 412, 892);
    fp.btConnected = true;
    isBtConnected.value = true;
    final sub = initEventChannels();
    await tester.pumpWidget(inLook(const MapPage()));
    final js = JavaSide();
    var ms = 1000000;
    // 10 Hz for 20 s walking north at 2 m/s, then 10 s without a fix, then 5 s more
    for (var i = 0; i < 200; i++) {
      fp.send(fix(js, lat0 + i * 0.2 * mLat, lon0, ms += 100));
    }
    ms += 10000;
    for (var i = 0; i < 50; i++) {
      fp.send(fix(js, lat0 + (200 + i) * 0.2 * mLat, lon0, ms += 100));
    }
    await tester.pump(const Duration(milliseconds: 300));
    await tester.pump(const Duration(milliseconds: 300));
    final lens = polylineLengths(tester);
    await done(tester, sub);
    expect(lens, [20, 5], reason: "two lines (the gap is not drawn), a point a second");
  });

  testWidgets('a void fix adds nothing; a new session clears the track and the samples; Clear track works', (tester) async {
    await start();
    size(tester, 412, 892);
    fp.btConnected = true;
    isBtConnected.value = true;
    final sub = initEventChannels();
    await tester.pumpWidget(inLook(const MapPage()));
    final js = JavaSide();
    var ms = 2000000;
    for (var i = 0; i < 30; i++) {
      fp.send(fix(js, lat0 + i * 2 * mLat, lon0, ms += 1000));
    }
    await tester.pump(const Duration(milliseconds: 300));
    expect(sessionTrack.pts.length, 30);
    expect(sessionSamples.length, 30);
    final v = fix(js, lat0 + 900 * mLat, lon0, ms += 1000)..["status"] = "Invalid";
    fp.send(v);
    await tester.pump();
    expect(sessionTrack.pts.length, 30, reason: "a void RMC still carries a position: not a point");
    expect(sessionSamples.length, 30);
    // the layers sheet's Clear track
    await tester.tap(find.byTooltip("Map layers"));
    await tester.pumpAndSettle();
    expect(find.textContaining("30 now"), findsOneWidget);
    await tester.ensureVisible(find.text("Clear track"));
    await tester.pumpAndSettle();
    await tester.tap(find.text("Clear track"));
    await tester.pumpAndSettle();
    expect(sessionTrack.pts, isEmpty);
    expect(sessionSamples.length, 30, reason: "the plot's samples are restarted on its own page");
    await tester.tapAt(const Offset(10, 10));
    await tester.pumpAndSettle();
    for (var i = 0; i < 5; i++) {
      fp.send(fix(js, lat0 + i * 2 * mLat, lon0, ms += 1000));
    }
    await tester.pump();
    expect(sessionTrack.pts.length, 5);
    // a new session from this page
    await disconnect();
    await checkConnectState();
    await connect();
    fp.connecting = false;
    fp.btConnected = true;
    await checkConnectState();
    await tester.pump(const Duration(milliseconds: 300));
    final after = (sessionTrack.pts.length, sessionSamples.length);
    await done(tester, sub);
    expect(after, (0, 0));
  });

  testWidgets('a session the service started (Tasker, boot) also starts a new track', (tester) async {
    await start();
    sessionTrack.pts.add(const TrackPt(lat0, lon0, 0, true));
    sampleAdd(sessionSamples, lat0, lon0, 1, 1, 0);
    fp.btConnected = true;
    await checkConnectState(); // idle -> Connected without connect(): the service's own session
    expect(connectState.value, ConnectState.Connected);
    expect(sessionTrack.pts, isEmpty);
    expect(sessionSamples.length, 0);
    fp.btConnected = false;
  });

  testWidgets('with a test offset the track is drawn where the puck is; the samples stay at the antenna', (tester) async {
    await start({"mock_lat_offset_meters": "100.0"});
    size(tester, 412, 892);
    fp.btConnected = true;
    isBtConnected.value = true;
    final sub = initEventChannels();
    await tester.pumpWidget(inLook(const MapPage()));
    final js = JavaSide();
    var ms = 3000000;
    for (var i = 0; i < 5; i++) {
      fp.send(fix(js, lat0 + i * 2 * mLat, lon0, ms += 1000, offLatM: 100));
    }
    await tester.pump(const Duration(milliseconds: 300));
    final trackLat = sessionTrack.pts.last.lat, puck = mapExternalDevPos.value!.latitude;
    final s = plotStats(sessionSamples)!;
    await done(tester, sub);
    expect(trackLat, puck);
    expect(s.meanLat, closeTo(lat0 + 4 * mLat, 1e-9), reason: "the stored point is where the antenna is, not the test offset");
  });

  testWidgets('scatter page: statistics on screen, Store point, the point on the map and in the preferences, nothing logged', (tester) async {
    await start();
    size(tester, 412, 2400);
    fp.btConnected = true;
    isBtConnected.value = true;
    final sub = initEventChannels();
    await tester.pumpWidget(inLook(const PlotPage()));
    expect(find.textContaining("No positions yet"), findsOneWidget);
    final js = JavaSide();
    var ms = 4000000;
    // a square cloud: 1 m east / west, 2 m north / south, heights 17 / 23
    final pts = [(1.0, 0.0, 23.0), (-1.0, 0.0, 17.0), (0.0, 2.0, 23.0), (0.0, -2.0, 17.0)];
    for (var i = 0; i < 40; i++) {
      final (e, n, h) = pts[i % 4];
      final m = fix(js, lat0 + n * mLat, lon0 + e * mLat / math.cos(lat0 * math.pi / 180), ms += 1000, alt: h);
      m["ANY_fix_quality"] = 4;
      fp.send(m);
    }
    await tester.pump(const Duration(milliseconds: 300));
    String ro(String label) => tester.widget<Readout>(find.ancestor(of: find.text(label), matching: find.byType(Readout)).first).value;
    expect(ro("Samples"), "40");
    expect(ro("CEP50 (half the points within)"), "1.000");
    expect(ro("CEP95 (95 % within)"), "2.000");
    expect(ro("Std. dev. up"), (3 * math.sqrt(40 / 39)).toStringAsFixed(3));
    expect(ro("Mean height"), "20.000");
    expect(ro("Mean latitude"), lat0.toStringAsFixed(7));
    expect(find.textContaining("RTK fixed 100 %"), findsOneWidget);
    expect(find.byWidgetPredicate((w) => w is CustomPaint && w.painter is ScatterPainter), findsOneWidget);
    expect(find.byWidgetPredicate((w) => w is CustomPaint && w.painter is DeviationPainter), findsOneWidget);
    // feet: the same numbers in feet
    await app.prefService.set("len_unit", "feet");
    await tester.pump();
    expect(ro("CEP95 (95 % within)"), (2 / 0.3048).toStringAsFixed(3));
    await app.prefService.set("len_unit", "metric");
    await tester.pump();
    // RTK fixed only: none are float, all stay
    await tester.tap(find.text("RTK fixed only"));
    await tester.pump();
    expect(ro("Samples"), "40");
    // a 1 min window of 40 s: the same; then store
    final dl = fp.dlogCount;
    await tester.tap(find.text("Store point"));
    await tester.pump();
    expect(find.textContaining("Stored as point 1"), findsOneWidget);
    final raw = app.prefService.get<String>(storedPointsKey)!;
    final back = storedPointsParse(raw);
    expect(back.single.lat, closeTo(lat0, 1e-9));
    expect(back.single.alt, closeTo(20, 1e-9));
    expect(back.single.heightRef, "ellipsoidal");
    expect(find.text("${lat0.toStringAsFixed(7)} N"), findsOneWidget, reason: "the stored list shows the point");
    expect(find.text("${lon0.toStringAsFixed(7)} E"), findsOneWidget);
    // nothing about it in the trace: no new line, and the key is masked if ever logged
    expect(fp.dlogCount, dl);
    expect(settingLogText(storedPointsKey, raw), "setting: $storedPointsKey = (set)");
    expect(fp.dlogTail.any((l) => l.contains("13.75") || l.contains("100.5")), isFalse);
    // restart samples
    await tester.tap(find.text("Restart samples"));
    await tester.pump();
    expect(find.textContaining("No positions yet"), findsOneWidget);
    expect(storedPoints.value.length, 1, reason: "stored points stay");
    await done(tester, sub);

    // the map shows it, numbered; deleting it from the page removes it
    mapExternalDevPos.value = const LatLng(lat0, lon0); // the map opens there
    await tester.pumpWidget(inLook(const MapPage()));
    await tester.pump();
    expect(find.byWidgetPredicate((w) => w is Semantics && w.properties.label == "Stored point 1"), findsOneWidget);
    await tester.pumpWidget(inLook(const PlotPage()));
    await tester.tap(find.byTooltip("Delete point 1"));
    await tester.pump();
    expect(storedPoints.value, isEmpty);
    expect(storedPointsParse(app.prefService.get<String>(storedPointsKey)), isEmpty);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('stored points: the cap is kept and a damaged preference does not stop the page', (tester) async {
    await start();
    await app.prefService.set(storedPointsKey, "{not json");
    storedPointsForget();
    size(tester, 412, 892);
    await tester.pumpWidget(inLook(const PlotPage()));
    expect(tester.takeException(), isNull);
    expect(storedPoints.value, isEmpty);
    final p = StoredPoint(lat: 1, lon: 2, alt: null, heightRef: "", n: 3, spanS: 2, sdE: null, sdN: null, sdU: null, cep95: null, fix: "-", atMs: 0);
    await app.prefService.set(storedPointsKey, jsonEncode([for (var i = 0; i < storedPointsMax; i++) storedToJson(p)]));
    storedPointsForget();
    storedPointsLoad(app.prefService);
    expect(storedPoints.value.length, storedPointsMax);
    expect(await storedPointsAdd(app.prefService, p), isFalse, reason: "full: nothing dropped to make room");
    expect(storedPoints.value.length, storedPointsMax);
    await tester.pumpWidget(const SizedBox());
  });

  for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
    for (final look in const ["navy", "light"]) {
      testWidgets('scatter page and map layers fit at ${w.toInt()}x${h.toInt()}, text 1.5, $look', (tester) async {
        await start();
        size(tester, w, h, 1.5);
        final js = JavaSide();
        var ms = 5000000;
        final rnd = math.Random(3);
        for (var i = 0; i < 300; i++) {
          final m = fix(js, lat0 + rnd.nextDouble() * 0.05 * mLat, lon0 + rnd.nextDouble() * 0.05 * mLat, ms += 100);
          m["ANY_fix_quality"] = i % 3 == 0 ? 5 : 4;
          sessionPlotFeed(m.cast<String, dynamic>());
        }
        await storedPointsAdd(app.prefService, storedFrom(plotStats(sessionSamples)!, 0, "ellipsoidal"));
        await tester.pumpWidget(inLook(const PlotPage(), look: look));
        await tester.pump();
        expect(tester.takeException(), isNull);
        await tester.drag(find.byType(ListView), const Offset(0, -3000));
        await tester.pump();
        expect(tester.takeException(), isNull);
        await tester.pumpWidget(inLook(const MapPage(), look: look));
        await tester.tap(find.byTooltip("Map layers"));
        await tester.pumpAndSettle();
        expect(tester.takeException(), isNull);
        await tester.ensureVisible(find.text("Stored points"));
        await tester.pumpAndSettle();
        expect(find.text("Clear track"), findsOneWidget);
        expect(tester.takeException(), isNull);
        await tester.pumpWidget(const SizedBox());
      });
    }
  }

  test('the track colour reads over the OSM map: 3:1 against its light background', () {
    // OSM's land colour #F2EFE9 and road white
    for (final bg in const [Color(0xFFF2EFE9), Color(0xFFFFFFFF), Color(0xFFAAD3DF)]) {
      expect(contrast(trackColor, bg), greaterThan(3), reason: "$bg");
    }
  });
}


double contrast(Color a, Color b) {
  final la = a.computeLuminance(), lb = b.computeLuminance();
  return (math.max(la, lb) + 0.05) / (math.min(la, lb) + 0.05);
}
