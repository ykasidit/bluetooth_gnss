// Alarms (WP3), Dart side: the settings sent to the service, the presets, the active-alarm
// row from alarm_status (through the real method channel) and Silence. The decisions are
// Java's (test_alarms.java).
import 'package:bluetooth_gnss/alarm_logic.dart';
import 'package:bluetooth_gnss/alarm_view.dart';
import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/coord_format.dart';
import 'package:bluetooth_gnss/main.dart' as app;
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

void main() {
  Object? Function(String) getter(Map<String, Object?> m) => (k) => m[k];

  group("alarm settings to the service", () {
    test("defaults: every alarm off, told by sound, vibration and notification, once", () {
      final a = alarmArgs(getter(alarmDefaults));
      expect(alarmsOn(a), 0);
      expect(a["alarm_link"], false);
      expect(a["alarm_acc_m"], 0.0);
      expect(a["alarm_sound"], true);
      expect(a["alarm_vibrate"], true);
      expect(a["alarm_notify"], true);
      expect(a["alarm_repeat"], false);
      expect(a.containsKey("alarm_acc_cm"), isFalse, reason: "the service reads metres");
    });

    test("values: centimetres become metres, only offered thresholds pass", () {
      final a = alarmArgs(getter({"alarm_link": true, "alarm_nofix_s": 10, "alarm_acc_cm": 5, "alarm_pdop": "4", "alarm_sats_min": 6}));
      expect(a["alarm_link"], true);
      expect(a["alarm_nofix_s"], 10);
      expect(a["alarm_acc_m"], 0.05);
      expect(a["alarm_pdop"], 4, reason: "a number stored as text is read");
      expect(a["alarm_sats_min"], 6);
      expect(alarmsOn(a), 5);
    });

    test("garbage, negative or not offered = off, never a crash", () {
      final a = alarmArgs(getter({
        "alarm_link": "yes",
        "alarm_nofix_s": -5,
        "alarm_rtk_notfixed_s": 7,
        "alarm_ntrip_down_s": "abc",
        "alarm_corr_age_s": 1e9,
        "alarm_acc_cm": 3,
        "alarm_pdop": null,
        "alarm_sats_min": 99,
        "alarm_sound": 1,
      }));
      expect(alarmsOn(a), 0);
      expect(a["alarm_link"], false);
      expect(a["alarm_sound"], true, reason: "not a bool: the default");
    });

    test("presets: each matches itself, a hand change matches none, sound choices stay", () {
      for (final p in alarmPresets) {
        final prefs = <String, Object?>{...alarmDefaults, "alarm_sound": false, ...p.values};
        expect(presetMatching(getter(prefs)), p.id, reason: p.id);
        expect(alarmArgs(getter(prefs))["alarm_sound"], false, reason: "a preset leaves the sound choice");
      }
      expect(presetMatching(getter({...alarmDefaults, "alarm_pdop": 6})), isNull);
      final nav = alarmPresets.firstWhere((p) => p.id == "nav");
      expect(alarmsOn(alarmArgs(getter({...alarmDefaults, ...nav.values}))), 1, reason: "Navigation = link lost only");
      final rtk = alarmPresets.firstWhere((p) => p.id == "rtk");
      expect(rtk.values["alarm_rtk_lost"], true);
      expect(rtk.values["alarm_ntrip_down_s"], 30);
      for (final p in alarmPresets) {
        for (final e in p.values.entries) {
          expect(alarmDefaults.containsKey(e.key), isTrue, reason: "${p.id} sets an unknown key ${e.key}");
        }
      }
    });

    test("labels", () {
      expect(secsLabel(0), "Off");
      expect(secsLabel(30), "30 s");
      expect(secsLabel(120), "2 min");
      expect(accLabel(5, LenUnit.metric), "5 cm");
      expect(accLabel(100, LenUnit.metric), "1 m");
      expect(accLabel(500, LenUnit.metric), "5 m");
      expect(accLabel(100, LenUnit.feet), "3.3 ft");
      expect(accLabel(5, LenUnit.feet), "0.16 ft");
      expect(countLabel(0), "Off");
    });
  });

  group("alarm_status from the service", () {
    test("parsed; malformed entries skipped, capped at 16", () {
      final st = parseAlarmStatus({
        "active": [
          {"id": "link", "text": "Receiver link lost", "since_ms": 1000, "flaps": 0, "flapping": false},
          {"id": "nofix", "text": 5, "since_ms": 1000},
          "junk",
          {"id": "pdop", "text": "PDOP above 4", "since_ms": "x"},
          {"id": "sats", "text": "Fewer than 6 satellites used", "since_ms": 2000, "flaps": 3, "flapping": true},
        ],
        "silenced": true,
      });
      expect(st.active.map((a) => a.id), ["link", "sats"]);
      expect(st.silenced, isTrue);
      expect(st.active[1].flapping, isTrue);
      expect(parseAlarmStatus(null), AlarmStatus.none);
      expect(parseAlarmStatus("x"), AlarmStatus.none);
      expect(parseAlarmStatus({"active": "x", "silenced": true}), AlarmStatus.none, reason: "silenced with nothing shown is nothing");
      final many = parseAlarmStatus({
        "active": [for (var i = 0; i < 40; i++) {"id": "a$i", "text": "t", "since_ms": i}],
      });
      expect(many.active.length, 16);
    });

    test("since text: UTC clock and the age", () {
      final since = DateTime.utc(2026, 12, 8, 14, 3, 10).millisecondsSinceEpoch;
      expect(sinceText(since, since + 125000, TimeRef.utc), "since 14:03:10 UTC (2 min 5 s)");
      expect(sinceText(since, since + 4000, TimeRef.utc), "since 14:03:10 UTC (4 s)");
      expect(sinceText(since, since + 3 * 3600000 + 60000, TimeRef.utc), "since 14:03:10 UTC (3 h 1 min)");
      expect(sinceText(since, since - 5000, TimeRef.utc), "since 14:03:10 UTC (0 s)", reason: "a clock behind is not negative");
      const a = ActiveAlarm("corr_age", "Corrections older than 10 s", 0, 4, true);
      expect(alarmDetail(a, 0, TimeRef.utc), contains("comes and goes (4 times)"));
    });
  });

  group("on screen", () {
    late FakePlatform fp;

    Future<void> start(WidgetTester tester) async {
      alarmStatus.value = AlarmStatus.none;
      alarmClock.value = 0;
      fp = FakePlatform()..install();
      addTearDown(fp.uninstall);
      await initPrefs({...alarmDefaults, "time_ref": "utc"});
      tester.view.physicalSize = const Size(412, 3000);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
    }

    Widget inLook(Widget child) => PrefService(
        service: app.prefService,
        child: MaterialApp(theme: themeFor("navy"), home: Scaffold(body: SingleChildScrollView(child: child))));

    testWidgets("the row: nothing, then what and since when, Silence asks the service", (tester) async {
      await start(tester);
      await tester.pumpWidget(inLook(const AlarmRow()));
      await pollAlarms();
      await tester.pump();
      expect(find.byKey(const ValueKey('alarm_row')), findsNothing);

      final since = DateTime.now().millisecondsSinceEpoch - 65000;
      fp.alarmStatusMap = {
        "active": [
          {"id": "link", "text": "Receiver link lost", "since_ms": since, "flaps": 0, "flapping": false},
        ],
        "silenced": false,
      };
      await pollAlarms();
      await tester.pump();
      expect(find.byKey(const ValueKey('alarm_row')), findsOneWidget);
      expect(find.text("ALARM - Receiver link lost"), findsOneWidget);
      expect(find.textContaining("UTC (1 min 5 s)"), findsOneWidget);

      await tester.tap(find.text("Silence"));
      await tester.pump();
      await tester.pump();
      expect(fp.calls["alarm_silence"], 1);
      expect(find.text("Silenced until a new alarm starts"), findsOneWidget);
      expect(find.text("Silence"), findsNothing);

      fp.alarmStatusMap = {"active": <Object?>[], "silenced": false};
      await pollAlarms();
      await tester.pump();
      expect(find.byKey(const ValueKey('alarm_row')), findsNothing, reason: "gone when the service clears it");
    });

    testWidgets("a failing alarm_status keeps the screen and writes no line per poll", (tester) async {
      await start(tester);
      fp.alarmStatusMap = {"active": "garbage"};
      await tester.pumpWidget(inLook(const AlarmRow()));
      for (var i = 0; i < 50; i++) {
        await pollAlarms();
      }
      await tester.pump();
      expect(find.byKey(const ValueKey('alarm_row')), findsNothing);
      expect(fp.dlogCount, 0);
    });

    testWidgets("Settings > Alarms: a preset sets the thresholds and sends them to the service once", (tester) async {
      await start(tester);
      await tester.pumpWidget(inLook(const AlarmSettings()));
      expect(find.text("No alarm is on."), findsOneWidget);
      await tester.tap(find.byKey(const ValueKey('alarm_preset_rtk')));
      await tester.pumpAndSettle();
      expect(app.prefService.get<bool>('alarm_rtk_lost'), isTrue);
      expect(app.prefService.get<int>('alarm_acc_cm'), 5);
      final sent = fp.lastArgs["set_alarms"];
      expect(sent, isA<Map<Object?, Object?>>());
      final m = sent as Map<Object?, Object?>;
      expect(m["alarm_rtk_lost"], true);
      expect(m["alarm_acc_m"], 0.05);
      expect(m["alarm_ntrip_down_s"], 30);
      expect(fp.calls["set_alarms"], 1, reason: "one push per preset, not one per key");
      expect(find.text("6 alarms are on."), findsOneWidget);
      final chip = tester.widget<ChoiceChip>(find.byKey(const ValueKey('alarm_preset_rtk')));
      expect(chip.selected, isTrue);

      await tester.tap(find.byKey(const ValueKey('alarm_preset_off')));
      await tester.pumpAndSettle();
      expect(alarmsOn(alarmArgs(app.prefService.get)), 0);
      expect((fp.lastArgs["set_alarms"] as Map<Object?, Object?>)["alarm_link"], false);
    });

    testWidgets("connect sends the alarm settings with the connect args (boot and Tasker starts read them)", (tester) async {
      await start(tester);
      await initPrefs({"alarm_link": true, "alarm_nofix_s": 30, "target_bdaddr": "00:11:22:33:44:55"});
      await connect();
      final args = fp.lastArgs["connect"];
      expect(args, isA<Map<Object?, Object?>>());
      final m = args as Map<Object?, Object?>;
      expect(m["alarm_link"], true);
      expect(m["alarm_nofix_s"], 30);
      expect(m.containsKey("alarm_repeat"), isTrue);
    });
  });
}
