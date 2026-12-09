// Texts that stay whole on a 360 dp phone with large text (R13-A): a heading or a button label
// wraps between words, it is never cut with "..." or shrunk to a few pixels.
// ignore: deprecated_member_use -- as the rest of lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';

import 'l10n.dart';

/// Where a Japanese text may break when it does not fit one line. Japanese has no spaces, so
/// Flutter breaks it after any character and can leave one character alone on the last line.
/// Each list joins to the text's translation (a test checks it).
const Map<String, List<String>> jaPhrases = {
  "Turn off all experimental features": ["試験的な機能を", "すべて", "オフにする"],
  "Recorded files": ["記録した", "ファイル"],
  "Experimental features": ["試験的な", "機能"],
  "Choose a stream:": ["ストリームを", "選択:"],
  "Let Android use your receiver": ["Android が", "受信機を", "使えるようにする"],
  "Position scatter": ["位置の", "散布図"],
  "Receiver data": ["受信機の", "データ"],
};

/// The translated text as the pieces it may break between (one piece: breaks as the text does).
List<String> trPhrases(String en, [Map<String, Object?> args = const {}]) {
  final whole = tr(en, args);
  final p = langActive.value == langJa ? jaPhrases[en] : null;
  return p != null && p.join() == whole ? p : [whole];
}

/// A text that breaks only between its phrases ([trPhrases]); read out as one text.
class PhraseText extends StatelessWidget {
  final List<String> parts;
  final TextStyle? style;
  const PhraseText(this.parts, {super.key, this.style});

  @override
  Widget build(BuildContext context) {
    if (parts.length == 1) {
      return Text(parts.single, style: style, softWrap: true, overflow: TextOverflow.visible);
    }
    return Semantics(
      label: parts.join(),
      child: ExcludeSemantics(
        child: Wrap(children: [for (final s in parts) Text(s, style: style, softWrap: true, overflow: TextOverflow.visible)]),
      ),
    );
  }
}

/// A section heading of the Settings page: wraps instead of ending in "..." (PrefTitle's
/// default text style is one line with an ellipsis).
Widget headingText(String en) => PhraseText(trPhrases(en));

/// A page title in an AppBar: one line where it fits; else it wraps between words or phrases
/// and is scaled only as far as the toolbar's height needs. Never an ellipsis.
class WrapTitle extends StatelessWidget {
  final List<String> parts;
  const WrapTitle(this.parts, {super.key});

  @override
  Widget build(BuildContext context) {
    return LayoutBuilder(builder: (context, c) {
      final tp = TextPainter(
          text: TextSpan(text: parts.join(), style: DefaultTextStyle.of(context).style),
          textDirection: TextDirection.ltr,
          textScaler: MediaQuery.textScalerOf(context),
          maxLines: 1)
        ..layout();
      final fits = tp.width <= c.maxWidth;
      tp.dispose();
      if (fits || !c.maxWidth.isFinite) {
        return Text(parts.join(), maxLines: 1, softWrap: false, overflow: TextOverflow.visible);
      }
      // a word or phrase wider than the title's place is scaled, never broken inside (R15-A4)
      var widest = 0.0;
      for (final part in parts) {
        for (final w in part.split(" ")) {
          final wp = TextPainter(
              text: TextSpan(text: w, style: DefaultTextStyle.of(context).style),
              textDirection: TextDirection.ltr,
              textScaler: MediaQuery.textScalerOf(context),
              maxLines: 1)
            ..layout();
          if (wp.width > widest) widest = wp.width;
          wp.dispose();
        }
      }
      final width = widest > c.maxWidth ? widest + 1 : c.maxWidth;
      // an AppBar lays its title out with no height limit and clips it: the limit is set here
      return ConstrainedBox(
        constraints: BoxConstraints(maxHeight: AppBarTheme.of(context).toolbarHeight ?? kToolbarHeight),
        child: FittedBox(
          fit: BoxFit.scaleDown,
          alignment: Alignment.centerLeft,
          child: ConstrainedBox(
            constraints: BoxConstraints(maxWidth: width),
            child: DefaultTextStyle.merge(
              style: const TextStyle(height: 1.1),
              textHeightBehavior: const TextHeightBehavior(applyHeightToFirstAscent: false, applyHeightToLastDescent: false),
              child: PhraseText(parts),
            ),
          ),
        ),
      );
    });
  }
}
