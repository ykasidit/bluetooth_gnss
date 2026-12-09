// Review round R27, reviewer A: the whole send-freshness rule as one table through the real
// App over the fake Java side. The cells are in support/r27a_table.dart (R28-A adds rows and
// columns to them in review_r28a_test.dart).
import 'package:bluetooth_gnss/l10n.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/r27a_table.dart';

const _notTaken = "Android did not take the position - nothing is sent";

void main() {
  for (final row in r27aRows) {
    for (final everyMs in r27aRates) {
      for (final lang in [langEn, if (row == "refused" && everyMs == 1000) langJa]) {
        testWidgets('R27-A table: $row, one epoch every $everyMs ms ($lang)', (tester) => r27aCell(tester, row, everyMs, lang));
      }
    }
  }

  // The headline over a valid fix Android did not take (the R26-A known item): the Japanese text.
  test('R27-A2 the not-taken headline and status line have their Japanese', () {
    langActive.value = langJa;
    addTearDown(() => langActive.value = langEn);
    for (final en in [_notTaken, "NOT SENT - Android did not take the position"]) {
      expect(tr(en), isNot(en));
    }
  });
}
