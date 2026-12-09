// Review round R33, reviewer A: R32-A re-read (fixWordLive, the unknown-fix badge wording, EN
// and JA, TalkBack) and its four known items decided. Cells in support/r27a_table.dart.
// R33-A1: while valid fixes arrive that Android does not take (notSent), the fix badge read
// "Fix: Autonomous, last known, not current", the Position section said "Last known" over a
// latitude that moved every epoch, and the tiles were drawn as old values. The fix is this
// epoch's; only once the epochs stop are the values the last known ones (the headline stays).
// R33-A2: in a tunnel the Fix tile and the status line's "Fix No fix" were drawn as an old
// value beside a badge that (since R32-A1) says "NO FIX" as this moment's.
// R33-A3: in a tunnel the "Sent:" rows showed the last sent fix's time and position as
// current values under "NOT SENT - receiver has no fix" (R22-A's rule: a value that arrives
// only with some events is drawn as old when they stop).
// R33-A4: after the receiver was switched off and on, the map preview said "No position yet"
// over a session with a track; it now uses the full-screen map's "Waiting for the receiver's
// position".
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/fix_badge.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/r27a_table.dart';

void main() {
  test('R33-A1: a fix Android did not take is this moment\'s until the epochs stop', () {
    const now = 1700000000000;
    Map<String, dynamic> ev(int shown, [int? gap]) => {"status": "Valid", "mock_location_set_ts": 0, "shown_ms": shown, "send_gap_ms": gap};
    final fresh = sendState(ev(now - 2900), now);
    expect(fresh, (SendState.notSent, 0.0));
    expect(valuesLive(fresh), isTrue);
    expect(fixWordLive(fresh), isTrue);
    final gone = sendState(ev(now - 3000), now);
    expect(gone.$1, SendState.notSent, reason: "the headline stays true of the last position (R28-A)");
    expect(gone.$2, 3.0);
    expect(valuesLive(gone), isFalse);
    expect(fixWordLive(gone), isFalse);
    // a slow receiver: two of its intervals and a second
    expect(valuesLive(sendState(ev(now - 20900, 10000), now)), isTrue);
    expect(valuesLive(sendState(ev(now - 21000, 10000), now)), isFalse);
    // an event without an arrival time (never from the app) is not called old
    expect(sendState({"status": "Valid", "mock_location_set_ts": 0}, now), (SendState.notSent, 0.0));
    for (final s in SendState.values) {
      if (s != SendState.notSent) {
        expect(valuesLive((s, 0)), sendIsLive(s), reason: s.name);
        expect(valuesLive((s, 7)), sendIsLive(s), reason: s.name);
        expect(fixWordLive((s, 7)), sendIsLive(s) || s == SendState.noFix, reason: s.name);
      }
    }
  });
  for (final everyMs in r27aRates) {
    testWidgets('R33-A1 table: refused, one epoch every $everyMs ms (en)', (tester) => r27aCell(tester, "refused", everyMs, langEn));
  }
  testWidgets('R33-A1 table: refused, one epoch every 1000 ms (ja, text 1.5)', (tester) => r27aCell(tester, "refused", 1000, langJa, text: 1.5));
  testWidgets('R33-A1 table: refused_silence, one epoch every 5000 ms (en, the app\'s own check)',
      (tester) => r27aCell(tester, "refused_silence", 5000, langEn, appTick: true));
  testWidgets('R33-A2 table: fix_islands, one epoch every 1000 ms (en)', (tester) => r27aCell(tester, "fix_islands", 1000, langEn));
  testWidgets('R33-A2 table: void_silence, one epoch every 10000 ms (ja)', (tester) => r27aCell(tester, "void_silence", 10000, langJa));
  for (final everyMs in r27aRates) {
    testWidgets('R33-A3 table: sent_rows, one epoch every $everyMs ms (en)', (tester) => r27aCell(tester, "sent_rows", everyMs, langEn));
  }
  for (final lang in [langEn, langJa]) {
    testWidgets('R33-A4 table: reconnect_preview, one epoch every 1000 ms ($lang)', (tester) => r27aCell(tester, "reconnect_preview", 1000, lang));
  }
}
