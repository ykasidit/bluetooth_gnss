// Review round R26, reviewer A: R25-A re-read (which epochs are "without a fix", what the
// screen learns from them) through the real App over the fake Java side, and the map's hint
// over an old marker.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/mock_options_logic.dart';
import 'package:bluetooth_gnss/session_plot.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';
import 'support/r22a_drive.dart';
import 'support/r24a_drive.dart';

const _off = "Not sending to Android - turned off in Settings";

/// One epoch, then [afterMs] on the clock and the app's 2 s tick.
Future<void> _epoch(R22aDrive d, R24aClock c, int afterMs, {bool valid = true, bool off = false, bool refused = false}) async {
  final ev = r24aEv(d, c, valid: valid, off: off, hz: 0.1, sats: true);
  if (refused) {
    ev["mock_location_set_ts"] = 0; // a valid fix no provider took
    ev.remove("intent_pos_broadcast_ts");
  }
  d.fp.send(ev);
  await d.tester.pump(const Duration(milliseconds: 100));
  d.simT += 10;
  c.skewMs += afterMs;
  await d.wait(2);
}

/// A receiver with one epoch every 10 s (each 0.5 s late); [gap] is its one epoch without a
/// sent position: "void" (no fix) or "refused" (a valid fix no provider took).
Future<void> _slowGap(R22aDrive d, R24aClock c, {required String gap, required bool off}) async {
  await r24aConnect(d, prefs: off ? {prefMockSend: false} : const {});
  if (off) {
    d.fp.sessionInfo = {...?d.fp.sessionInfo, "mock": {prefMockSend: false}};
  }
  final head = off ? _off : "Sending location to your apps";
  for (var i = 0; i < 4; i++) {
    await _epoch(d, c, 10400, off: off);
    c.skewMs += 100;
  }
  await _epoch(d, c, 10400, off: off);
  d.step = "slow_before";
  d.has(d.t(head), "10.4 s after a fix of a receiver that sends one every 10 s");
  r24aLive(d, "10.4 s after a fix of a 10 s receiver");
  c.skewMs += 100;
  // its one epoch without a sent position, on time
  await _epoch(d, c, 10500, valid: gap != "void", off: off, refused: gap == "refused");
  await d.mark("slow_${gap}_epoch");
  // and on: the receiver still sends one epoch every 10 s, each position is this moment's
  // until the next one is due
  for (var i = 0; i < 3; i++) {
    await _epoch(d, c, 9400, off: off);
    d.step = "slow_after_${gap}_$i";
    final why = "9.4 s after fix ${i + 1} that followed a 10 s receiver's epoch without a sent position ($gap)";
    d.has(d.t(head), why);
    d.hasNot(d.t("No new position from the receiver"), why);
    r24aLive(d, why);
    c.skewMs += 1100;
  }
  d.check(!sessionTrack.pts.last.newSeg, "a 10 s step after the receiver's own epoch without a fix is a gap on the map");
  // negative: it really stops (two missed epochs and a second)
  c.skewMs += 12500;
  await d.wait(2);
  await d.mark("slow_${gap}_stopped");
  d.has(d.t("No new position from the receiver"), "23 s after the last fix of a 10 s receiver");
  d.check(!positionIsLive(), "the map's marker is drawn live 23 s after the last fix of a 10 s receiver");
}

Widget _inApp(Widget child) => PrefService(service: app.prefService, child: MaterialApp(home: Scaffold(body: child)));

void main() {
  // R26-A1: R25-A2 forgot the receiver's interval at every epoch without a sent position, so
  // a receiver with one epoch every 10 s was "No new position from the receiver" (tiles and
  // marker dimmed) 3 s after each of the next two fixes, for 7 s of every 10, although every
  // epoch came on time. The interval is the gap between epochs, sent or not.
  for (final gap in ["void", "refused"]) {
    for (final off in [false, true]) {
      if (off && gap == "refused") {
        continue; // nothing is offered to a provider with sending off
      }
      for (final (lang, scale) in [(langEn, 1.0), (langJa, 1.5)]) {
        testWidgets('R26-A1 a 10 s receiver after its own epoch without a sent position ($gap${off ? ", sending off" : ""}, $lang, text $scale)',
            (tester) async {
          tester.view.physicalSize = const Size(360, 640);
          tester.view.devicePixelRatio = 1.0;
          tester.platformDispatcher.textScaleFactorTestValue = scale;
          addTearDown(tester.view.reset);
          addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
          final d = R22aDrive(tester, lang);
          final c = R24aClock();
          final real = clockMs;
          clockMs = c.now;
          try {
            await d.drive(() => _slowGap(d, c, gap: gap, off: off));
          } finally {
            clockMs = real;
          }
          expect(d.problems, isEmpty, reason: d.problems.join("\n"));
        });
      }
    }
  }

  // R26-A2: the map's hint over an old marker said "no new fix is being sent" also with "Send
  // positions to Android" off, where no fix is ever sent (the R25-A known item).
  for (final send in [false, true]) {
    for (final lang in [langEn, langJa]) {
      testWidgets('R26-A2 the map hint over an old marker, sending ${send ? "on" : "off"} ($lang)', (tester) async {
        final fp = FakePlatform()..install();
        addTearDown(fp.uninstall);
        await initPrefs({"target_bdaddr": "00:11:22:33:44:55", prefMockSend: send});
        langActive.value = lang;
        addTearDown(() => langActive.value = langEn);
        mockStatusReset();
        addTearDown(mockStatusReset);
        sessionMock.value = null;
        tester.view.physicalSize = const Size(360, 640);
        tester.view.devicePixelRatio = 1;
        addTearDown(tester.view.reset);
        var skew = 0;
        final real = clockMs;
        clockMs = () => DateTime.now().millisecondsSinceEpoch + skew;
        addTearDown(() => clockMs = real);
        final sub = initEventChannels();
        addTearDown(sub.cancel);
        isBtConnected.value = true;
        addTearDown(() => isBtConnected.value = false);
        await tester.pumpWidget(_inApp(const MapScreen()));
        final now = clockMs();
        fp.send({
          "lat": 13.7,
          "lon": 100.5,
          "mock_location_base_lat": 13.7,
          "mock_location_base_lon": 100.5,
          "mock_location_set_ts": send ? now : 0,
          "mock_location_system_ts": now,
          if (!send) "mock_send_off": true,
        });
        await tester.pump(const Duration(milliseconds: 100));
        await tester.pump(const Duration(milliseconds: 100));
        final sent = tr("Last known position: no new fix is being sent");
        expect(find.text(tr("Long press the map to move the position for a test")), findsOneWidget);
        // the receiver goes silent with the link up
        skew = 20000;
        mockStatusTick(clockMs());
        await tester.pump(const Duration(milliseconds: 100));
        expect(positionIsLive(), isFalse);
        if (send) {
          expect(find.text(sent), findsOneWidget);
          // R26-A3: positions arrive again but no provider takes them: the marker follows
          // them, it is not a "last known" position
          skew = 0;
          for (var i = 1; i <= 2; i++) {
            fp.send({"lat": 13.7 + i * 0.001, "lon": 100.5, "mock_location_base_lat": 13.7 + i * 0.001, "mock_location_base_lon": 100.5, "mock_location_set_ts": 0});
            await tester.pump(const Duration(milliseconds: 100));
          }
          await tester.pump(const Duration(milliseconds: 100));
          expect(mapExternalDevPos.value!.latitude, closeTo(13.702, 1e-9));
          expect(find.textContaining(tr("Last known position: no new fix is being sent").split(":").first), findsNothing,
              reason: "the marker moves with each position: only the sending fails");
          const en = "This position is not sent: Android did not take it";
          expect(find.text(tr(en)), findsOneWidget);
          expect(tr(en) == en, lang == langEn, reason: "the Japanese text");
        } else {
          expect(find.text(sent), findsNothing, reason: "nothing is ever sent with sending off");
          const en = "Last known position: no new position is arriving";
          expect(find.text(tr(en)), findsOneWidget);
          expect(tr(en) == en, lang == langEn, reason: "the Japanese text");
        }
      });
    }
  }
}
