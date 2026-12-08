// Review round 1, competitor parity and UX (Dec 2026). Each test failed on 4621d29 first.
import 'package:bluetooth_gnss/channels.dart';
import 'dart:io';

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/gnss_view.dart';
import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/status_view.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/ntrip_profiles.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

void main() {
  late FakePlatform fp;
  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    mockStatusReset();
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs(prefs);
    for (final k in [...profilePrefs.values, profilesKey, activeKey, 'use_ntrip', 'disable_ntrip', 'ref_lat_lon']) {
      if (!prefs.containsKey(k)) {
        await app.prefService.remove(k);
      }
    }
    await app.prefService.setDefaultValues(app.appDefaults);
  }

  Widget inApp(Widget child) => PrefService(service: app.prefService, child: MaterialApp(home: Scaffold(body: child)));

  // Checked, no finding (passes on 4621d29): the blank choices in the ntrip_* screenshots came
  // from a profile list an earlier shot left behind, not from the app.
  testWidgets('R1-U1 checked: the NTRIP choices in Settings show their current value', (tester) async {
    await start({'use_ntrip': true, 'disable_ntrip': false, 'ntrip_host': 'caster.example', 'ntrip_port': '2101', 'ntrip_mountpoint': 'MP'});
    await ensureProfiles(app.prefService);
    tester.view.physicalSize = const Size(800, 6000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(inApp(const SettingsScreen()));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    final shown = find.byType(Text).evaluate().map((e) => (e.widget as Text).data ?? '').toList();
    await tester.pumpWidget(const SizedBox());
    expect(shown, contains("NTRIP caster"), reason: 'Source type');
    expect(shown, contains("NTRIP 1.0"), reason: 'NTRIP version (a stream set up before keeps 1.0)');
    expect(shown, contains("The receiver's position"), reason: 'Position sent');
    expect(shown, contains("29 s"), reason: 'Send every');
  });

  // A text drawn in fewer pixels than its longest word needs is broken inside a word.
  void wholeWords(WidgetTester tester, Finder f, String what) {
    final p = tester.renderObject<RenderParagraph>(f);
    expect(p.size.width + 0.5, greaterThanOrEqualTo(p.getMinIntrinsicWidth(double.infinity)), reason: '$what is broken inside a word');
  }

  void oneLine(WidgetTester tester, Finder f, String what) {
    final p = tester.renderObject<RenderParagraph>(f);
    expect(p.size.width + 0.5, greaterThanOrEqualTo(p.getMaxIntrinsicWidth(double.infinity)), reason: '$what wraps');
  }

  Widget phone(Widget child, {double w = 360}) => PrefService(
      service: app.prefService,
      child: MaterialApp(theme: themeFor("navy"), home: Scaffold(body: Center(child: SizedBox(width: w - 24, child: child)))));

  // R1-U2: on a 360 px phone a degrees-minutes-seconds longitude took 60 % of the row and the
  // label was drawn "Longitu" / "de" (also "Mean lo" / "ngitude", "Configur" / "ed with")
  testWidgets('R1-U2 a readout label is never broken inside a word by a long value', (tester) async {
    await start();
    for (final (label, value) in const [
      ("Longitude", "179° 59' 29.305\""),
      ("Mean longitude", "11° 31' 00.120\""),
      ("Configured with", "CFG-RATE / CFG-MSG"),
      ("mockProvider", "BluetoothGNSS"),
    ]) {
      await tester.pumpWidget(phone(Readout(label, value, unit: "W")));
      wholeWords(tester, find.text(label), label);
      // and the value still has its share of the row
      expect(tester.getSize(find.text(value)).width, greaterThan(80));
    }
    // a short value changes nothing: it keeps its own width, the label the rest
    await tester.pumpWidget(phone(const Readout("Speed", "29.1", unit: "mph")));
    oneLine(tester, find.text("29.1"), "a short value");
    await tester.pumpWidget(const SizedBox());
  });

  // R1-U3: the satellite table's header read "C/" "N0" and "Use" "d" at 360 px
  testWidgets('R1-U3 the satellite table header keeps its words whole on a narrow phone', (tester) async {
    await start();
    await tester.pumpWidget(phone(const SatTable([Sat("GL", 68, 13, 40, 27, true), Sat("GP", 3, 2, 3, 22, false)])));
    for (final h in const ["No.", "Elev", "Azim", "C/N0", "Used"]) {
      oneLine(tester, find.text(h), 'header "$h"');
    }
    // and a system's name is whole, not "GLON..."
    oneLine(tester, find.text("GLONASS"), 'the system name');
    expect(tester.takeException(), isNull);
    await tester.pumpWidget(const SizedBox());
  });

  // R1-U4: Settings > Look > Coordinate format: the chosen "Deg min sec (48 07' 02.3")" wrapped
  // onto a second line across the field's underline at 360 px
  testWidgets('R1-U4 the chosen coordinate format is one line in Settings on a narrow phone', (tester) async {
    await start({'coord_format': 'dms'});
    tester.view.physicalSize = const Size(360, 6000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: const Scaffold(body: SettingsScreen()))));
    await tester.pump();
    final chosen = find.textContaining("Deg min sec");
    expect(chosen, findsOneWidget);
    oneLine(tester, chosen, "the chosen format");
    await tester.pumpWidget(const SizedBox());
    await app.prefService.set('coord_format', 'dd');
  });

  // R1-U5: on 640x360 with large text the DEMO warning ended at "Use this only to": an
  // AlertDialog with a plain Text does not scroll, and the rest could not be reached
  testWidgets('R1-U5 a confirmation that does not fit the screen scrolls', (tester) async {
    await start({'source': 'demo', 'demo_mock': false});
    tester.view.physicalSize = const Size(640, 360);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(PrefService(
        service: app.prefService,
        child: MaterialApp(
            theme: themeFor("navy"),
            builder: (c, child) => MediaQuery(data: MediaQuery.of(c).copyWith(textScaler: const TextScaler.linear(1.5)), child: child!),
            home: const Scaffold(body: SingleChildScrollView(child: DemoSettings())))));
    await tester.pump();
    await tester.ensureVisible(find.byType(Switch).last);
    await tester.tap(find.byType(Switch).last);
    await tester.pumpAndSettle();
    final dialog = find.byType(AlertDialog);
    expect(dialog, findsOneWidget);
    expect(find.descendant(of: dialog, matching: find.byType(Scrollable)), findsWidgets, reason: 'the warning cannot be scrolled');
    expect(tester.takeException(), isNull);
    await tester.tap(find.text("Cancel"));
    await tester.pumpAndSettle();
    await tester.pumpWidget(const SizedBox());
  });

  // R1-P1: a BLE receiver's Battery Service level reaches the Receiver details, and leaves
  // when the service stops sending it (unknown is "-", never the old number).
  testWidgets('R1-P1 the receiver battery row follows the event', (tester) async {
    await start({"target_bdaddr": "00:11:22:33:44:55"});
    tester.view.physicalSize = const Size(600, 6000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final java = JavaSide();
    Map<String, Object?> ev([Map<String, Object?> extra = const {}]) {
      final now = DateTime.now().millisecondsSinceEpoch;
      return java.event(100, now, now)..addAll(extra);
    }

    Future<void> send(Map<String, Object?> e) async {
      fp.send(e);
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
    }

    fp.btConnected = true;
    await tester.pumpWidget(const app.App());
    await checkConnectState();
    await tester.pump(const Duration(milliseconds: 300));
    await send(ev());
    await checkConnectState();
    await tester.pump(const Duration(milliseconds: 300));
    await expandAll(tester);
    await send(ev({"rx_battery_pct": 87}));
    final title = find.text("Receiver battery (%)");
    final has = title.evaluate().isNotEmpty;
    final shown = has ? rowValue(tester, "Receiver battery (%)") : "";
    await send(ev());
    final after = has ? rowValue(tester, "Receiver battery (%)") : "";
    fp.btConnected = false;
    isBtConnected.value = false;
    await tester.pumpWidget(const SizedBox());
    expect(has, isTrue, reason: 'no row for the receiver battery');
    expect(shown, "87");
    expect(after, isNot(contains("87")), reason: 'an old level stays on screen');
  });

  test('R1-U5 every confirmation with a plain text scrolls (sources)', () {
    final bad = <String>[];
    for (final f in Directory('lib').listSync().whereType<File>().where((f) => f.path.endsWith('.dart'))) {
      final l = f.readAsLinesSync();
      for (var i = 0; i < l.length; i++) {
        if (!l[i].contains('AlertDialog(')) {
          continue;
        }
        final head = l.sublist(i, (i + 6).clamp(0, l.length)).join('\n');
        if (head.contains('content: Text(') && !head.contains('scrollable: true')) {
          bad.add('${f.path}:${i + 1}');
        }
      }
    }
    expect(bad, isEmpty);
  });
}
