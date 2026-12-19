// Review round R40: a receiver that sends fixes but no GSV (the owner's third phone trace:
// "Signal levels and Sky view just say waiting for data, although it already has fixes").
// R40-2: the sections say so; R40-3: the satellites used in the fix from GSA are listed;
// a receiver whose GSV starts later gets the normal bars and sky plot. English and Japanese
// at 360 px through the real App (the R24-A drive and its clock).
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/gnss_view.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/settings_file.dart';
import 'package:bluetooth_gnss/text_fit.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/r22a_drive.dart';
import 'support/r24a_drive.dart';
import 'support/r40_drive.dart';

void main() {
  test('R40-3 parseUsedPrns keeps systems and numbers it knows, bounded', () {
    expect(parseUsedPrns(null), isEmpty);
    expect(parseUsedPrns("GP"), isEmpty);
    expect(parseUsedPrns({"GP": "2,5"}), isEmpty);
    expect(parseUsedPrns({"XX": [1, 2], "GN": [3]}), isEmpty, reason: "unknown systems");
    final r = parseUsedPrns({
      "GL": [81, 66, 66],
      "GP": [12, 2, 0, -1, 1000, 2.5, "7", null, 5],
      "GA": <Object?>[],
    });
    expect(r.length, 2);
    expect(r[0].$1, "GP");
    expect(r[0].$2, [2, 5, 12]);
    expect(r[1].$1, "GL");
    expect(r[1].$2, [66, 81]);
    final many = parseUsedPrns({"GA": [for (var i = 1; i <= 500; i++) i]});
    expect(many.single.$2.length, maxUsedPrns);
    expect(sameUsedPrns(r, parseUsedPrns({"GP": [5, 2, 12], "GL": [66, 81]})), isTrue);
    expect(sameUsedPrns(r, parseUsedPrns({"GP": [5, 2, 12]})), isFalse);
    expect(sameUsedPrns(r, parseUsedPrns({"GP": [5, 2, 13], "GL": [66, 81]})), isFalse);
  });

  test('R40-2 noGsvStep: fixes for 10 s (or three of a slow receiver own epochs), no GSV, no break', () {
    // 1 Hz: at the 11th fix (10 s after the first)
    var s = (0, 0, 0, false);
    for (var i = 0; i <= 12; i++) {
      final (at, _, n, v) = noGsvStep(s.$1, s.$3, true, false, 1000000 + i * 1000, 1000);
      s = (at, 0, n, v);
      expect(v, i >= 10, reason: "fix $i");
    }
    // one fix every 10 s: after two intervals and a second, so at the fourth fix
    s = (0, 0, 0, false);
    for (var i = 0; i <= 4; i++) {
      final (at, _, n, v) = noGsvStep(s.$1, s.$3, true, false, 1000000 + i * 10000, 10000);
      s = (at, 0, n, v);
      expect(v, i >= 3, reason: "slow fix $i");
    }
    // two fixes 10 s apart are not "arriving for a while"
    expect(noGsvStep(1000000, 1, true, false, 1010000, null).$4, isFalse);
    // an epoch without a fix or a GSV ends the run; a clock set back starts it again
    expect(noGsvStep(1000000, 20, false, false, 1020000, 1000), (0, 0, 0, false));
    expect(noGsvStep(1000000, 20, true, true, 1020000, 1000), (0, 0, 0, false));
    expect(noGsvStep(1000000, 20, true, false, 900000, 1000), (900000, 900000, 1, false));
    expect(noGsvAfterFor(null), 10000);
    expect(noGsvAfterFor(1000), 10000);
    expect(noGsvAfterFor(10000), 21000);
  });

  test('R40 texts: Japanese entries, phrases join to the title, the setting is stored and sent', () {
    for (final en in [r40NoGsv, r40UsedNote, "Ask the receiver for satellite data when it sends none"]) {
      expect(jaText[en], isNotNull, reason: en);
    }
    const title = "Ask the receiver for satellite data when it sends none";
    expect(jaPhrases[title]!.join(), jaText[title]);
    expect(settingSpecs.containsKey(askGsvPref), isTrue);
    expect(app.appDefaults[askGsvPref], isTrue);
    // hedged, and no maker of the person's receiver is named
    expect(r40NoGsv.contains("some receivers"), isTrue);
  });

  for (final lang in [langEn, langJa]) {
    for (final scale in [1.0, 1.5]) {
      testWidgets('R40-2 R40-3 fixes without GSV: the sections say so and list the GSA satellites ($lang, text $scale)', (tester) async {
        tester.view.physicalSize = const Size(360, 640);
        tester.view.devicePixelRatio = 1.0;
        tester.platformDispatcher.textScaleFactorTestValue = scale;
        addTearDown(tester.view.reset);
        addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
        final d = R22aDrive(tester, lang);
        await r40Drive(d);
        expect(d.problems, isEmpty, reason: d.problems.join("\n"));
      });
    }
  }

  testWidgets('R40-5 the setting is on by default, goes with the connect args and can be turned off', (tester) async {
    final d = R22aDrive(tester, langEn);
    await d.drive(() async {
      await r24aConnect(d);
      expect(d.fp.lastConnectArgs?[askGsvPref], isTrue, reason: "default on");
      expect(reachArgs(app.prefService)[askGsvPref], isTrue);
      await app.prefService.set(askGsvPref, false);
      expect(reachArgs(app.prefService)[askGsvPref], isFalse);
      await app.prefService.set(askGsvPref, true);
    });
    expect(d.problems, isEmpty, reason: d.problems.join("\n"));
  });
}
