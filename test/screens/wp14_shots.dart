// WP14 screenshots: the Corrections section with the stream's systems and bands, the station
// messages, the caster kept over a lost receiver link and the RTK check; Settings with the
// phone's position as the GGA source and the corrections file switch; the course filter row.
// English and Japanese at three sizes, text 1.5. Overflow anywhere fails the test.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/corrections_view.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/mock_options.dart';
import 'package:bluetooth_gnss/mock_options_logic.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import '../support/fake_platform.dart';
import 'wp10_shots.dart' show loadCjkFont;

Future<void> wp14Shots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  final fp = FakePlatform()..install();
  addTearDown(fp.uninstall);
  await initPrefs({"source": "bt", "target_bdaddr": "AA:BB:CC:DD:EE:01", "use_ntrip": true, "ntrip_gga_src": "phone", prefMockCourseFilter: 2});
  await app.prefService.setDefaultValues(app.appDefaults);
  for (final lang in const [langEn, langJa]) {
    await setAppLang(lang);
    for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
      tester.view.physicalSize = Size(w * 2, h * 2);
      tester.view.devicePixelRatio = 2;
      final key = GlobalKey();
      Future<void> shot(String name) async {
        await tester.pump();
        await tester.runAsync(() async {
          final img = await captureImage(find.byKey(key).evaluate().single);
          final bd = await img.toByteData(format: ui.ImageByteFormat.png);
          File("$outDir/wp14_${name}_${lang}_${w.round()}x${h.round()}_text1.5.png").writeAsBytesSync(bd!.buffer.asUint8List());
          img.dispose();
        });
      }

      Future<void> io([int n = 6]) => settleIo(tester, n);
      Widget wrap(Widget body) => PrefService(
          service: app.prefService,
          child: RepaintBoundary(
              key: key,
              child: MaterialApp(
                  theme: themeFor("navy"),
                  builder: (c, child) =>
                      MediaQuery(data: MediaQuery.of(c).copyWith(textScaler: const TextScaler.linear(1.5)), child: child!),
                  home: Scaffold(appBar: AppBar(title: Text(tr("Corrections"))), body: SingleChildScrollView(child: body)))));

      // the receiver link is lost, the caster kept; the stream's summary and the RTK check
      isNtripConnected.value = true;
      ntripStatus.value = {
        "session_on": true, "type": "ntrip", "host": "caster.example.org", "port": 2101, "mount": "BKK1", "connected": true,
        "bytes": 179100, "rate_bps": 612, "up_s": 754, "last_data_s": 14.0,
        "systems": {
          "GPS": {"bands": ["L1", "L2", "L5"], "msm": 7},
          "GLONASS": {"bands": ["G1", "G2"], "msm": 7},
          "Galileo": {"bands": ["E1", "E5a", "E5b"], "msm": 7},
          "BeiDou": {"bands": ["B1I", "B2I", "B3I"], "msm": 7},
        },
        "types": {"1005": 25, "1033": 25, "1077": 750, "1087": 750, "1097": 750, "1127": 750, "1230": 25},
        "kept_away_s": 42, "dropped_away_bytes": 2400, "rec_rtcm": true,
      };
      await tester.pumpWidget(wrap(const CorrectionsDetails()));
      await io();
      await shot("corrections");

      // not connected: the phone's position not usable, the wait between tries
      isNtripConnected.value = false;
      ntripStatus.value = {
        "session_on": true, "type": "ntrip", "host": "caster.example.org", "port": 2101, "mount": "BKK1", "connected": false,
        "reason": "The caster closed the stream", "retry_s": 40,
        "gga_reason": "No phone position for the caster: while this app sends positions to Android, the phone's location is the receiver's",
      };
      await tester.pump();
      await io();
      await shot("corrections_down");

      await tester.pumpWidget(wrap(Builder(builder: (context) => Column(children: [...ntripGgaFields(context, () {}), ntripRecField()]))));
      await io();
      await shot("settings_gga_phone");

      await tester.pumpWidget(wrap(const MockOptionsSettings()));
      await io();
      await tester.ensureVisible(find.byKey(const ValueKey("mock_course_filter_menu")));
      await io(2);
      await shot("course_filter");
      await tester.tap(find.byKey(const ValueKey("mock_course_filter_menu")));
      await io();
      await tester.pump(const Duration(milliseconds: 400));
      await shot("course_filter_menu");
      await tester.tap(find.text(courseFilterLabel(3)).last);
      await io();
      await tester.pump(const Duration(milliseconds: 400));
      expect(courseFilterOf(app.prefService.get(prefMockCourseFilter)), 3);
      await app.prefService.set(prefMockCourseFilter, 2);

      await tester.pumpWidget(const SizedBox());
      await io(4);
    }
  }
  isNtripConnected.value = false;
  ntripStatus.value = const {};
  langPref.value = langAuto;
  applyLang(const ["en"]);
  tester.view.reset();
}
