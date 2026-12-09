// Review round R28, reviewer A: the R27-A table (support/r27a_table.dart) with the rows and
// columns it lacked.
// Rows: a stop followed by another rate, silence after an epoch without a fix (R28-A1: the
// "no fix" headline and advice stood for good over a receiver that sent nothing), silence
// after fixes Android did not take, a receiver that sends GGA but no RMC (noRmcStaleFor).
// Columns: Japanese at text 1.5 (1 Hz and one epoch every 10 s), and the clock tick as the
// app's own 2 s check instead of a direct mockStatusTick. Cells also read the full-screen
// map's hint over the marker (oldPositionHint).
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/r27a_table.dart';

void main() {
  for (final row in r28aRows) {
    for (final everyMs in r27aRates) {
      testWidgets('R28-A table: $row, one epoch every $everyMs ms (en)', (tester) => r27aCell(tester, row, everyMs, langEn));
    }
  }
  for (final row in [...r27aRows, ...r28aRows]) {
    for (final everyMs in [1000, 10000]) {
      testWidgets('R28-A table: $row, one epoch every $everyMs ms (ja, text 1.5)', (tester) => r27aCell(tester, row, everyMs, langJa, text: 1.5));
      testWidgets("R28-A table: $row, one epoch every $everyMs ms (en, the app's own 2 s check)",
          (tester) => r27aCell(tester, row, everyMs, langEn, appTick: true));
    }
  }

  // the pure rule behind R28-A1, with its negative cases
  test('R28-A1 sendState: "no fix" holds only while epochs without a fix arrive', () {
    const at = 1000000;
    Map<String, dynamic> ev(int? gap) => {"status": "Invalid", "shown_ms": at, "send_gap_ms": gap};
    for (final (gap, lim) in [(null, 3000), (100, 3000), (1000, 3000), (5500, 12000), (10500, 22000), (40000, 3000)]) {
      expect(sendState(ev(gap), at + lim - 1).$1, SendState.noFix, reason: "gap $gap");
      expect(sendState(ev(gap), at + lim), (SendState.waiting, lim / 1000.0), reason: "gap $gap");
    }
    // no arrival time known: as before, never a throw
    expect(sendState({"status": "Invalid"}, at + 999999).$1, SendState.noFix);
    expect(sendState({"status": "Invalid", "shown_ms": "x"}, at).$1, SendState.noFix);
    // the phone's clock set back: not aged
    expect(sendState(ev(1000), at - 60000).$1, SendState.noFix);
  });
}
