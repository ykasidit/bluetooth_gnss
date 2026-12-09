// Review round R14, reviewer B (Dart logic, state and privacy). Each R14-Bn test fails on
// 4f359e4 for the reason in its comment.
import 'dart:convert';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/plot_logic.dart';
import 'package:bluetooth_gnss/session_plot.dart';
import 'package:bluetooth_gnss/settings_file.dart';
import 'package:bluetooth_gnss/settings_transfer.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

String fileOf(Map<String, Object?> settings) =>
    jsonEncode({"app": settingsFileApp, "kind": settingsFileKind, "version": 1, "settings": settings});

StoredPoint pt(double lat, int at) => StoredPoint(
    lat: lat, lon: 100.5, alt: 12.0, heightRef: "ellipsoidal", n: 10, spanS: 10, sdE: 0.1, sdN: 0.1, sdU: 0.2, cep95: 0.3, fix: "RTK fixed", atMs: at);

String pointsJson(List<StoredPoint> l) => jsonEncode([for (final x in l) storedToJson(x)]);

void main() {
  late FakePlatform fp;

  Future<void> start(Map<String, Object> prefs) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    connectStatus.value = "";
    granted_perm = false;
    mockStatusReset();
    sessionReceiverName.value = "";
    sessionSeen = false;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": glo, "source": "bt", ...prefs});
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
  }

  // R14-B1: four stored settings have no switch on any page (ble_gap_scan_mode, ble_uart_mode,
  // ble_qstarz_mode, check_settings_location), yet a settings file, a link or a device manager
  // could set them. ble_gap_scan_mode = true makes the setup checklist say "Receiver:
  // EcoDroidGPS broadcast mode" as done whatever receiver is (not) chosen, the service ignores
  // it, and nothing on screen turns it off again.
  testWidgets('R14-B1 a setting without a switch is not exported, not managed, and only false is taken', (tester) async {
    const keys = ['ble_gap_scan_mode', 'ble_uart_mode', 'ble_qstarz_mode', 'check_settings_location'];
    for (final k in keys) {
      final on = settingsImport(fileOf({k: true, 'reconnect': true}));
      expect(on.ok, isFalse, reason: "$k = true from a file: no page shows it or turns it off again");
      expect(on.values, isEmpty, reason: "whole or not at all");
      expect(managedCheck({k: true}).ok, isFalse, reason: "$k from a device manager");
      expect(managedKeys, isNot(contains(k)));
      expect(appRestrictionsXml(), isNot(contains('"$k"')));
      // "off" is taken: it is the way back for a phone that has it on
      final off = settingsImport(fileOf({k: false}));
      expect(off.ok, isTrue, reason: "${off.refused}");
      expect(off.values[k], isFalse);
      // garbage is still refused, not crashed on
      for (final bad in <Object?>["true", 1, null, <Object>[]]) {
        expect(settingsImport(fileOf({k: bad})).ok, isFalse, reason: "$k = $bad");
      }
    }
    await start({'ble_gap_scan_mode': true, 'check_settings_location': true});
    final out = settingsExport(app.prefService.get, private: true)["settings"] as Map;
    for (final k in keys) {
      expect(out.containsKey(k), isFalse, reason: "$k has no switch: it does not travel");
    }
    expect(out['reconnect'], isFalse, reason: "premise: the other settings travel");
    await app.prefService.set('ble_gap_scan_mode', false);
    await app.prefService.set('check_settings_location', false);
  });

  // the visible part of R14-B1: with no receiver chosen, a file that brings the mode must not
  // turn the checklist's receiver step to done
  testWidgets('R14-B1 a settings file cannot mark the receiver step done', (tester) async {
    await start({'ble_gap_scan_mode': false});
    final p = app.prefService;
    await p.set('target_bdaddr', "");
    granted_perm = true;
    final read = settingsImport(fileOf({'ble_gap_scan_mode': true}));
    if (read.ok) {
      await storeSettings(p, read.values);
    }
    await checkConnectState();
    final rows = checklist.value.where((r) => r.id == CheckId.receiver).toList();
    expect(rows, isNotEmpty, reason: "premise: the checklist reached the receiver step");
    expect(rows.first.title, isNot(contains("broadcast")), reason: "no receiver is chosen: the step is not done");
    expect(rows.first.mark, CheckMark.todo);
    await p.set('ble_gap_scan_mode', false);
    await p.set('target_bdaddr', glo);
  });

  // R14-B2: "Use RTK corrections" on screen is use_ntrip; the service reads disable_ntrip. A
  // file carrying both in conflict was stored as written: the screen said corrections on while
  // the service read them as off (or the reverse, a caster login sent while the screen says off).
  testWidgets('R14-B2 use_ntrip and disable_ntrip from a file never disagree', (tester) async {
    await start({'use_ntrip': false, 'disable_ntrip': true});
    final p = app.prefService;
    for (final use in [true, false]) {
      final read = settingsImport(fileOf({'disable_ntrip': use, 'use_ntrip': use}));
      expect(read.ok, isTrue, reason: "${read.refused}");
      expect(read.values['use_ntrip'], use, reason: "the switch the person sees wins");
      expect(read.values['disable_ntrip'], !use, reason: "the confirmation shows what will be stored");
      await storeSettings(p, read.values);
      expect(p.get('use_ntrip'), use);
      expect(p.get('disable_ntrip'), !use, reason: "the service reads this one");
    }
    // a device manager's set too
    final m = managedCheck({'use_ntrip': true, 'disable_ntrip': true});
    expect(m.ok, isTrue);
    expect(m.values['disable_ntrip'], isFalse);
    // either one alone is still followed by the other (as before)
    await storeSettings(p, settingsImport(fileOf({'disable_ntrip': true})).values);
    expect((p.get('use_ntrip'), p.get('disable_ntrip')), (false, true));
    await storeSettings(p, settingsImport(fileOf({'use_ntrip': true})).values);
    expect((p.get('use_ntrip'), p.get('disable_ntrip')), (true, false));
    // an agreeing pair is left alone
    final same = settingsImport(fileOf({'use_ntrip': false, 'disable_ntrip': true}));
    expect((same.values['use_ntrip'], same.values['disable_ntrip']), (false, true));
  });

  // R14-B3: the stored points are read once per run into a notifier (the map's markers, the
  // scatter page's list) and every Store / Delete writes that copy back. Points imported with a
  // settings file after the map or scatter page was opened were not shown, and the next Store
  // wrote the old copy over them: the imported points were lost.
  testWidgets('R14-B3 stored points from a settings file are shown and kept', (tester) async {
    final old = pt(13.1, 1000), in1 = pt(14.1, 2000), in2 = pt(14.2, 3000);
    await start({storedPointsKey: pointsJson([old])});
    final p = app.prefService;
    storedPointsLoad(p); // the map or the scatter page was opened
    expect(storedPoints.value.map((x) => x.lat), [13.1], reason: "premise: read once in this run");

    final read = settingsImport(fileOf({storedPointsKey: pointsJson([in1, in2])}));
    expect(read.ok, isTrue, reason: "${read.refused}");
    await storeSettings(p, read.values);
    expect(storedPoints.value.map((x) => x.lat), [14.1, 14.2], reason: "the map and the list show the imported points");

    expect(await storedPointsAdd(p, pt(15.0, 4000)), isTrue);
    final kept = storedPointsParse(p.get<Object>(storedPointsKey)).map((x) => x.lat).toList();
    expect(kept, [14.1, 14.2, 15.0], reason: "a Store after the import keeps the imported points");

    // a file without points changes nothing here
    await storeSettings(p, settingsImport(fileOf({'reconnect': true})).values);
    expect(storedPoints.value.length, 3);
    await p.set('reconnect', false);
    await p.remove(storedPointsKey);
  });
}
