// Review round R31, reviewer A: R30-A re-read (FixClock, tripStep's same-epoch return, the
// GGA-only note after an aged epoch without a fix) against R30-B's service (a GGA-only
// receiver is told after 11 s; an RMC slower than 10 s gets early notes between its first
// two RMC). Cells in support/r27a_table.dart.
// R31-A1: R30-A4 forgets the last RMC epoch when a GGA-only note follows it; when the notes
// stopped too (the receiver went silent between two slow RMC, or its GGA ended), the state
// fell back to a session start's "waiting" and the marker of the earlier epochs was drawn as
// this moment's position, with "Long press the map to move the position for a test".
import 'package:bluetooth_gnss/l10n.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/r27a_table.dart';

void main() {
  for (final everyMs in r27aRates) {
    testWidgets('R31-A1 table: void_then_gga then silence, one epoch every $everyMs ms (en)', (tester) => r27aCell(tester, "void_then_gga", everyMs, langEn));
  }
  testWidgets("R31-A1 table: void_then_gga then silence, one epoch every 10000 ms (ja, text 1.5, the app's own 2 s check)",
      (tester) => r27aCell(tester, "void_then_gga", 10000, langJa, text: 1.5, appTick: true));
}
