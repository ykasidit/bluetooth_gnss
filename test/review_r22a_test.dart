// Review round R22, reviewer A: the owner's road trip with a Bluetooth Classic NMEA receiver
// (experimental features off), driven end to end through the real App over the fake Java side
// (test/support/r22a_drive.dart). Every step's status block, tiles and rows are checked for the
// state it is in. Kept as the regression test of the whole trip, English and Japanese.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/l10n.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/r22a_drive.dart';

const _dump = String.fromEnvironment('R22A_DUMP');

void main() {
  // R22-A1: the service sends the rates only with a position event, measured over 5 s
  test('R22-A1 a rate is unknown once no event carried one for 5 s, and kept until then', () {
    paramMapSubscribe("rx_rate_hz");
    paramMapSubscribe("rx_bytes_per_s");
    paramMap["rx_rate_hz"]!.value = 1.0;
    paramMap["rx_bytes_per_s"]!.value = 482.0;
    rateAtMs = 100000;
    rateTick(100000 + rateStaleMs);
    expect(paramMap["rx_rate_hz"]!.value, 1.0, reason: "a 5 s fix interval keeps its rate");
    rateTick(100000 + rateStaleMs + 1);
    expect(paramMap["rx_rate_hz"]!.value, isNull);
    expect(paramMap["rx_bytes_per_s"]!.value, isNull);
    // no rate this session: nothing to clear, nothing written
    paramMap["rx_rate_hz"]!.value = 2.0;
    rateTick(900000);
    expect(paramMap["rx_rate_hz"]!.value, 2.0);
    paramMap.clear();
    rateAtMs = 0;
  });

  for (final lang in [langEn, langJa]) {
    testWidgets('R22-A the road trip end to end, every state true on screen ($lang)', (tester) async {
      tester.view.physicalSize = const Size(360, 640);
      tester.view.devicePixelRatio = 1.0;
      addTearDown(tester.view.reset);
      final d = R22aDrive(tester, lang, dumpDir: _dump.isEmpty ? null : _dump);
      await d.drive();
      expect(d.problems, isEmpty, reason: d.problems.join("\n"));
    });
  }
}
