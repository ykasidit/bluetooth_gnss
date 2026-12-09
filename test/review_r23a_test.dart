// Review round R23, reviewer A: the Bluetooth Classic road trip's connected part once per
// kind of receiver the app's users have (test/support/r23a_drive.dart), through the real App.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/const.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/r22a_drive.dart';
import 'support/r23a_drive.dart';

const _dump = String.fromEnvironment('R23A_DUMP');

void main() {
  // R23-A1: "being sent" lasted a fixed 3 s after a position, whatever the receiver's interval.
  test('R23-A1 a sent position stays "sending" for the receiver own interval', () {
    Map<String, dynamic> ev(int gap) => {"mock_location_set_ts": 1000000, "mock_location_system_ts": 1000000, "send_gap_ms": gap};
    expect(sendState(ev(5000), 1000000 + 4900).$1, SendState.sending, reason: "4.9 s after a fix of a 5 s receiver");
    expect(sendState(ev(5000), 1000000 + 10900).$1, SendState.sending, reason: "one fix missed");
    expect(sendState(ev(5000), 1000000 + 11000).$1, SendState.stale, reason: "two intervals and a second");
    expect(mockStatusFor(ev(5000), 1000000 + 4900), startsWith(okMark));
    expect(mockStatusFor(ev(5000), 1000000 + 11000), contains("(expired)"));
    // negative: 1 Hz and faster, an unknown interval and a stop keep the 3 s rule
    for (final Object? gap in [null, 0, -5, 100, 1000, 30001, 86400000, "5000", 5000.0]) {
      expect(sendFreshFor(gap), sendFreshMs, reason: "gap $gap");
    }
    expect(sendState({"mock_location_set_ts": 1000000, "mock_location_system_ts": 1000000}, 1000000 + 3000).$1, SendState.stale);
    expect(sendState(ev(1000), 1000000 + 2900).$1, SendState.sending);
    expect(sendState(ev(1000), 1000000 + 3000).$1, SendState.stale);
    expect(sendFreshFor(1001), 3002);
    expect(sendFreshFor(30000), 61000);
  });

  test('R23-A1 the interval is learned from two gaps and kept over a stop', () {
    var s = sendGapStep(0, 0, 100000);
    expect(s, (100000, 0, null), reason: "the first position: no interval");
    s = sendGapStep(s.$1, s.$2, 105000);
    expect(s, (105000, 5000, null), reason: "one gap is not a rhythm yet (a 1 Hz receiver after a 5 s tunnel)");
    s = sendGapStep(s.$1, s.$2, 110000);
    expect(s, (110000, 5000, 5000));
    // a receiver changed to 1 Hz: the shorter of the last two gaps, at once
    s = sendGapStep(s.$1, s.$2, 111000);
    expect(s.$3, 1000);
    // a stop, the clock going back and a repeated stamp tell nothing new: what was learned
    // stays (R27-A1; R23 forgot it there)
    expect(sendGapStep(110000, 5000, 110000 + 30001, 5000), (140001, 5000, 5000));
    expect(sendGapStep(110000, 5000, 109000, 5000), (109000, 5000, 5000));
    expect(sendGapStep(110000, 5000, 110000, 1000), (110000, 5000, 1000));
    expect(sendGapStep(110000, 5000, 110000 + 30001), (140001, 5000, null), reason: "nothing was judged yet");
    expect(sendGapStep(0, 0, 100000, 5000), (100000, 0, null), reason: "a new session");
  });

  // R23-A2: the rates were cleared 5 s after the last position event, which is every interval
  // of a receiver that sends one every 5 s or more.
  test('R23-A2 a slow receiver rate stands for its own interval', () {
    expect(rateStaleFor(0.2), 11000);
    expect(rateStaleFor(0.1), 21000);
    for (final Object? hz in [null, "0.2", 0, -1.0, double.nan, double.infinity, 1.0, 10.0, 0.5, 0.03]) {
      expect(rateStaleFor(hz), rateStaleMs, reason: "rate $hz");
    }
    paramMapSubscribe("rx_rate_hz");
    paramMapSubscribe("rx_bytes_per_s");
    paramMap["rx_rate_hz"]!.value = 0.1;
    paramMap["rx_bytes_per_s"]!.value = 48.0;
    rateAtMs = 500000;
    rateTick(500000 + 10400);
    expect(paramMap["rx_rate_hz"]!.value, 0.1, reason: "10.4 s after a fix of a 10 s receiver");
    rateTick(500000 + 21001);
    expect(paramMap["rx_rate_hz"]!.value, isNull);
    expect(paramMap["rx_bytes_per_s"]!.value, isNull);
    expect(rateAtMs, 0);
    paramMap.clear();
  });

  for (final variant in r23aVariants) {
    for (final lang in [langEn, langJa]) {
      testWidgets('R23-A $variant: every state true on screen ($lang)', (tester) async {
        tester.view.physicalSize = const Size(360, 640);
        tester.view.devicePixelRatio = 1.0;
        addTearDown(tester.view.reset);
        final d = R22aDrive(tester, lang, dumpDir: _dump.isEmpty ? null : "$_dump/$variant");
        await r23aDrive(d, variant);
        expect(d.problems, isEmpty, reason: d.problems.join("\n"));
      });
    }
  }
}
