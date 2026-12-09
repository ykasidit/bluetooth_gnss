// What TalkBack says for drawings and grouped rows: one sentence each, so a screen reader user
// hears a summary instead of 30 bars or dots one by one. Pure: no widgets, no IO.
import 'compass_logic.dart';
import 'gnss_view.dart';
import 'l10n.dart';
import 'signal_names.dart';

/// The signal-level bars: how many satellites, how many in the fix, the strongest C/N0.
String signalSummary(List<Sat> sats) {
  if (sats.isEmpty) {
    return tr("Signal levels: no satellites yet.");
  }
  final used = sats.where((s) => s.used).length;
  // every level that is drawn: the satellite's own and each band's (the satellite's own is the
  // last band the receiver listed, not its strongest; R13-A11)
  final cn = [
    for (final s in sats) ...[if (s.cn0 != null) s.cn0!, for (final (_, c) in s.sigs) c],
  ];
  if (cn.isEmpty) {
    return tr("Signal levels: {used} of {n} satellites used in the fix, no signal measured.", {"used": used, "n": sats.length});
  }
  final best = cn.reduce((a, b) => a > b ? a : b).round();
  final s = tr("Signal levels: {used} of {n} satellites used in the fix, strongest {cn0} dB-Hz.", {"used": used, "n": sats.length, "cn0": best});
  final bands = bandsPresent([for (final x in sats) for (final (id, _) in x.sigs) (x.sys, id)]);
  return bands.isEmpty ? s : "$s ${tr("Signal levels: bands {bands}.", {"bands": bands.join(", ")})}";
}

/// The sky plot: satellites with a position in the sky, and how many of them are in the fix.
String skySummary(List<Sat> sats, {double? heading}) {
  final placed = sats.where((s) => skyXY(s) != null).toList();
  if (placed.isEmpty) {
    return tr("Sky view: no satellite positions yet.");
  }
  final used = placed.where((s) => s.used).length;
  if (heading != null) {
    return tr("Sky view, turned with the phone, top {h} degrees: {n} satellites placed, {used} used in the fix.",
        {"h": headingWhole(heading), "n": placed.length, "used": used});
  }
  return tr("Sky view, north up: {n} satellites placed, {used} used in the fix.", {"n": placed.length, "used": used});
}

/// One setup step: its number, title and state, then its detail.
String checkRowSpoken(int n, String title, String state, String detail) {
  final head = tr("Step {n}: {title}, {state}.", {"n": n, "title": title, "state": state});
  return detail.isEmpty ? head : "$head $detail";
}
