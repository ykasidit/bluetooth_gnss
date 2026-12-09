// The fix type in the AppBar of every page while a session is connected (WP15): short words,
// the StatusColors of the app's look, one TalkBack sentence. fixBadgeOf is the pure part.
// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';

import 'app_theme.dart';
import 'channels.dart' show sendStateNotifier, valuesLive;
import 'connect.dart';
import 'connect_screen_connected.dart' show liveParams;
import 'l10n.dart';
import 'plot_logic.dart' show fixIndex;
import 'status_logic.dart' show fixQualityOf;
import 'ui_logic.dart' show SendState, fixQualityText;

/// How the badge is drawn: [best] RTK fixed, [good] any other position fix, [bad] no position
/// (no fix, dead reckoning, manual, simulation), [none] nothing known yet.
enum FixTone { best, good, bad, none }

class FixBadgeModel {
  final String word; // short, for the AppBar
  final String spoken; // TalkBack
  final FixTone tone;
  final bool live;
  const FixBadgeModel(this.word, this.spoken, this.tone, this.live);
}

/// The badge for a GGA fix quality ([fixQualityOf]); [live] false greys it ("last known").
FixBadgeModel fixBadgeOf(Object? q, bool live) {
  final i = fixIndex(q);
  final (word, tone) = switch (i) {
    0 => (tr("NO FIX"), FixTone.bad),
    1 => ("GNSS", FixTone.good),
    2 => ("DGNSS", FixTone.good),
    3 => ("PPS", FixTone.good),
    4 => (tr("RTK FIX"), FixTone.best),
    5 => (tr("FLOAT"), FixTone.good),
    6 => (tr("DR"), FixTone.bad),
    7 => (tr("MANUAL"), FixTone.bad),
    8 => (tr("SIM"), FixTone.bad),
    _ => ("-", FixTone.none),
  };
  final full = i < 0 ? tr("not known yet") : fixQualityText(i);
  // nothing known is not a "last known" value (a session's start, after each reconnect: R32-A2)
  final spoken = live || i < 0 ? tr("Fix: {fix}", {"fix": full}) : tr("Fix: {fix}, last known, not current", {"fix": full});
  return FixBadgeModel(word, spoken, tone, live);
}

/// The fix word is this moment's while epochs arrive, also epochs without a fix: in a tunnel
/// "No fix" was read as "last known, not current" and drawn grey (R32-A1). [SendState.noFix]
/// ages to waiting once the epochs stop.
bool fixWordLive((SendState, double) v) => valuesLive(v) || v.$1 == SendState.noFix;

/// The fix type while a session is connected; nothing otherwise. Put in an AppBar's actions.
class FixBadge extends StatelessWidget {
  const FixBadge({super.key});

  @override
  Widget build(BuildContext context) {
    return ValueListenableBuilder<ConnectState>(
      valueListenable: connectState,
      builder: (context, st, _) => st != ConnectState.Connected
          ? const SizedBox.shrink()
          : liveParams(["ANY_fix_quality", "fix_quality"], // liveParams listens to the send state: this builder runs at each change of it
              (context, v, _) => _chip(context, fixBadgeOf(fixQualityOf(v), fixWordLive(sendStateNotifier.value)))),
    );
  }

  Widget _chip(BuildContext context, FixBadgeModel m) {
    final cs = Theme.of(context).colorScheme;
    final sc = statusColors(context);
    final (bg, fg) = !m.live || m.tone == FixTone.none
        ? (Colors.transparent, cs.onSurfaceVariant)
        : switch (m.tone) {
            FixTone.best => (sc.okContainer, sc.onOkContainer),
            FixTone.good => (cs.secondaryContainer, cs.onSecondaryContainer),
            _ => (Colors.transparent, sc.warn),
          };
    return Semantics(
      container: true,
      label: m.spoken,
      excludeSemantics: true,
      child: Padding(
        padding: const EdgeInsets.symmetric(horizontal: 4),
        child: Center(
          child: Container(
            padding: const EdgeInsets.symmetric(horizontal: 8, vertical: 3),
            decoration: BoxDecoration(
              color: bg,
              borderRadius: BorderRadius.circular(6),
              border: Border.all(color: fg, width: 1.2),
            ),
            // never two lines in an AppBar: a large text size shrinks the word
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: 96),
              child: FittedBox(
                fit: BoxFit.scaleDown,
                child: Text(m.word, maxLines: 1, style: TextStyle(color: fg, fontWeight: FontWeight.w700, fontSize: 13, letterSpacing: 0.3)),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
