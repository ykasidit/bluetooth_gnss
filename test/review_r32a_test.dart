// Review round R32, reviewer A: R31-A re-read (every path that writes "waiting" or empties
// the last event mid-session) and the Bluetooth Classic road trip read again, EN and JA.
// Cells in support/r27a_table.dart.
// R32-A1: while the receiver reports "no fix" every epoch (a tunnel), the fix badge in the
// title bar was drawn and read as an old value: "Fix: No fix, last known, not current",
// grey instead of the warning colour. The receiver says so this second; only once its
// epochs stop is the word a last known one.
// R32-A2: before the first epoch of a session (and after every reconnect) the badge was read
// as "Fix: not known yet, last known, not current": nothing is known, so nothing is last known.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/fix_badge.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/r27a_table.dart';

void main() {
  test("R32-A1: the fix word is this moment's while epochs arrive, with or without a fix", () {
    for (final s in SendState.values) {
      expect(fixWordLive((s, 0)), sendIsLive(s) || s == SendState.noFix || s == SendState.notSent, reason: s.name); // notSent: R33-A1
    }
  });
  test('R32-A2: an unknown fix is not a last known one', () {
    for (final lang in [langEn, langJa]) {
      langActive.value = lang;
      for (final q in [null, "", -1, "garbage"]) {
        expect(fixBadgeOf(q, false).spoken, fixBadgeOf(q, true).spoken, reason: "$lang $q");
        expect(fixBadgeOf(q, false).live, isFalse);
      }
      expect(fixBadgeOf(1, false).spoken, isNot(fixBadgeOf(1, true).spoken), reason: "premise: a known fix has both forms");
    }
    langActive.value = langEn;
  });
  for (final everyMs in r27aRates) {
    testWidgets('R32-A1 table: fix_islands, one epoch every $everyMs ms (en)', (tester) => r27aCell(tester, "fix_islands", everyMs, langEn));
  }
  testWidgets('R32-A1 table: one_void, one epoch every 1000 ms (ja, text 1.5)', (tester) => r27aCell(tester, "one_void", 1000, langJa, text: 1.5));
  testWidgets('R32-A1 table: void_silence, one epoch every 1000 ms (en): old once the epochs stop',
      (tester) => r27aCell(tester, "void_silence", 1000, langEn));
}
