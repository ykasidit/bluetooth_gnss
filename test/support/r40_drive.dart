// Review round R40: a receiver that sends fixes but no GSV, through the real App over the fake
// Java side with the R24-A clock (the regression test and the shot script run the same drive).
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/instrument.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'r22a_drive.dart';
import 'r24a_drive.dart';

const r40Waiting = "Waiting for satellite data. The receiver must send GSV sentences; some send them only once it has a fix.";
const r40NoGsv =
    "Your receiver is sending positions but no satellite list (GSV sentences). Signal levels and the sky view need GSV; some receivers can turn it on in their own app or settings.";
const r40UsedNote = "Satellites used in the fix, from the receiver's GSA sentences. Signal levels and positions in the sky need GSV.";

/// One epoch of a receiver that sends GGA + RMC + GSA: no GSV count, no list, the GSA's PRNs.
Map<String, Object?> _ev(R22aDrive d, R24aClock c, {bool valid = true, bool gsv = false, Object? used = const {"GP": [25, 2, 12, 5, 29], "GL": [66, 81]}, double hz = 1.0}) {
  final ev = r24aEv(d, c, valid: valid, hz: hz, sats: gsv);
  if (!gsv) {
    ev.removeWhere((k, _) => k.endsWith("_GSV_count"));
  }
  if (used != null && valid) {
    ev["used_prns"] = used;
    ev["used_prns_v"] = 1;
  }
  return ev;
}

Future<void> _epochs(R22aDrive d, R24aClock c, int n, {int everyMs = 1000, bool valid = true, bool gsv = false, Object? used = const {"GP": [25, 2, 12, 5, 29], "GL": [66, 81]}}) async {
  for (var i = 0; i < n; i++) {
    d.simT += everyMs / 1000;
    c.skewMs += everyMs;
    d.fp.send(_ev(d, c, valid: valid, gsv: gsv, used: used, hz: 1000 / everyMs));
    await d.tester.pump(const Duration(milliseconds: 50));
  }
}

List<String> _chips(WidgetTester tester) => [
      for (final e in find.descendant(of: find.byKey(const ValueKey("used_prns")), matching: find.byType(Text)).evaluate()) (e.widget as Text).data ?? "",
    ];

/// The whole drive with the moved clock installed.
Future<void> r40Drive(R22aDrive d) async {
  final c = R24aClock();
  clockMs = c.now;
  try {
    await d.drive(() => _noGsvDrive(d, c));
  } finally {
    clockMs = () => DateTime.now().millisecondsSinceEpoch;
  }
}

Future<void> _noGsvDrive(R22aDrive d, R24aClock c) async {
  final tester = d.tester;
  await r24aConnect(d);
  d.step = "first_fixes";
  await _epochs(d, c, 5);
  await d.wait(2);
  d.has(d.t(r40Waiting), "5 s after the first fix: GSV may still come");
  d.hasNot(d.t(r40NoGsv), "5 s after the first fix");
  d.check(find.byKey(const ValueKey("used_prns")).evaluate().isEmpty, "the GSA list is shown before the verdict");

  d.step = "no_gsv";
  await _epochs(d, c, 8);
  await d.wait(2);
  await d.mark("no_gsv");
  d.has(d.t("Sending location to your apps"), "premise: fixes are being sent");
  d.hasNot(d.t(r40Waiting), "13 s of fixes and no GSV");
  d.check(find.byKey(const ValueKey("no_gsv_signals")).evaluate().length == 1, "Signal levels does not say the receiver sends no GSV");
  d.check(find.byKey(const ValueKey("no_gsv_sky")).evaluate().length == 1, "Sky view does not say the receiver sends no GSV");
  d.check(tester.widget<Text>(find.byKey(const ValueKey("no_gsv_signals"))).data == d.t(r40NoGsv), "the sentence is not the translated one");
  d.has(d.t(r40UsedNote), "with a GSA list");
  final chips = _chips(tester).join(" ").replaceAll(RegExp(r"\s+"), " ");
  d.check(chips.contains("GPS 5 2 5 12 25 29") && chips.contains("GLONASS 2 66 81"), "the satellites used are not listed per system, ascending: $chips");
  d.check(find.byType(SignalBars).evaluate().isEmpty && find.byType(SkyPlot).evaluate().isEmpty, "bars or a sky plot without GSV");
  d.hasNot(d.t("No satellite positions yet (elevation and azimuth come from GSV)."), "the sky view's waiting line beside the verdict");
  // nothing is cut or overflows at 360 px
  final ex = tester.takeException();
  d.check(ex == null, "layout: $ex");
  for (final e in find.descendant(of: find.byKey(const ValueKey("used_prns")), matching: find.byType(Text)).evaluate()) {
    final box = e.renderObject;
    d.check(box is RenderBox && box.size.width <= 360, "a chip is wider than the screen");
  }

  // the receiver's GSA stops naming satellites (the parser leaves the key out): the list goes
  d.step = "gsa_gone";
  await _epochs(d, c, 2, used: null);
  await d.wait(0.5);
  d.check(find.byKey(const ValueKey("used_prns")).evaluate().isEmpty, "the list of a GSA that no longer counts is still shown");
  d.has(d.t(r40NoGsv), "still no GSV");
  await _epochs(d, c, 2);

  // the fix is lost: the sentence about "sending positions" is not said over no positions
  d.step = "fix_lost";
  await _epochs(d, c, 3, valid: false);
  await d.wait(0.5);
  d.hasNot(d.t(r40NoGsv), "after epochs without a fix");
  d.has(d.t(r40Waiting), "after epochs without a fix");
  await _epochs(d, c, 13);
  await d.wait(0.5);
  d.has(d.t(r40NoGsv), "13 s of fixes again");

  // the receiver goes silent: the verdict ages out with the positions
  d.step = "silent";
  c.skewMs += 8000;
  await d.wait(2.5);
  d.hasNot(d.t(r40NoGsv), "8 s after the last position");

  // GSV starts (turned on in the receiver): the normal bars and sky plot, for good
  d.step = "gsv_starts";
  await _epochs(d, c, 13);
  await d.wait(0.5);
  d.has(d.t(r40NoGsv), "premise: the verdict is back");
  await _epochs(d, c, 2, gsv: true);
  await d.wait(0.5);
  await d.mark("gsv_started");
  d.hasNot(d.t(r40NoGsv), "after a satellite list arrived");
  d.check(find.byKey(const ValueKey("used_prns")).evaluate().isEmpty, "the GSA text list beside the bars");
  d.check(find.byType(SignalBars).evaluate().length == 1, "no signal bars after GSV started");
  d.check(find.byType(SkyPlot).evaluate().length == 1, "no sky plot after GSV started");
  // and a later gap in GSV is "Last known", never the no-GSV sentence
  await _epochs(d, c, 15);
  await d.wait(2.5);
  d.hasNot(d.t(r40NoGsv), "GSV was seen in this session");
  d.has(d.t("Last known"), "15 s without a list");
}

