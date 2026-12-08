// What TalkBack says for drawings and grouped rows: one sentence each, so a screen reader user
// hears a summary instead of 30 bars or dots one by one. Pure: no widgets, no IO.
import 'gnss_view.dart';
import 'l10n.dart';

/// The signal-level bars: how many satellites, how many in the fix, the strongest C/N0.
String signalSummary(List<Sat> sats) {
  if (sats.isEmpty) {
    return tr("Signal levels: no satellites yet.");
  }
  final used = sats.where((s) => s.used).length;
  final cn = [for (final s in sats) if (s.cn0 != null) s.cn0!];
  if (cn.isEmpty) {
    return tr("Signal levels: {used} of {n} satellites used in the fix, no signal measured.", {"used": used, "n": sats.length});
  }
  final best = cn.reduce((a, b) => a > b ? a : b).round();
  return tr("Signal levels: {used} of {n} satellites used in the fix, strongest {cn0} dB-Hz.", {"used": used, "n": sats.length, "cn0": best});
}

/// The sky plot: satellites with a position in the sky, and how many of them are in the fix.
String skySummary(List<Sat> sats) {
  final placed = sats.where((s) => skyXY(s) != null).toList();
  if (placed.isEmpty) {
    return tr("Sky view: no satellite positions yet.");
  }
  final used = placed.where((s) => s.used).length;
  return tr("Sky view, north up: {n} satellites placed, {used} used in the fix.", {"n": placed.length, "used": used});
}

/// One setup step: its number, title and state, then its detail.
String checkRowSpoken(int n, String title, String state, String detail) {
  final head = tr("Step {n}: {title}, {state}.", {"n": n, "title": title, "state": state});
  return detail.isEmpty ? head : "$head $detail";
}
