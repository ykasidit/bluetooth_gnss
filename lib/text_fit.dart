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
  // row titles and a readout label that left one character alone at 360 px, text 1.5 (R16-A1)
  "Mock location app": ["仮の現在地情報", "アプリ"],
  "Mock location app: Bluetooth GNSS": ["仮の現在地情報", "アプリ: ", "Bluetooth GNSS"],
  "Positions by system": ["衛星システム別の", "位置"],
  "Turn with the phone's compass": ["端末のコンパスで", "回転"],
  "Offline map file": ["オフライン", "地図ファイル"],
  "UTC date": ["UTC ", "の日付"],
  "Local date": ["現地の", "日付"],
  "Choose your receiver.": ["受信機を", "選択して", "ください。"], // the first-run card's heading
  "Reconnect if the link drops": ["接続が切れたら", "再接続"],
  "Connect when the device starts": ["端末の起動時に", "接続"],
  "Ask the receiver for satellite data when it sends none": ["衛星データが", "届かないときは", "受信機に", "要求する"],
  // R17-A5: titles that left one character alone at 360 px, text 1.5
  "Open an app after connecting": ["接続後に", "アプリを開く"],
  "Send positions to Android": ["Android に", "位置を送る"],
  "Nearest streams first": ["近いストリームから", "表示"],
  "NMEA Bluetooth output": ["NMEA Bluetooth ", "出力"],
  "Corrections profile": ["補正", "プロファイル"],
  "u-blox base station setup": ["u-blox ", "ベース局の", "設定"],
  "Septentrio receiver setup": ["Septentrio ", "受信機の", "設定"],
  "Septentrio receiver": ["Septentrio ", "受信機"],
  "About": ["このアプリに", "ついて"],
  "Date used": ["使用する", "日付"],
  // R18-A4: titles that broke inside a word or before one last character at 360 px, text 1.0
  "Keep the screen on while connected": ["接続中は", "画面を", "オンのままにする"],
  "Save a log of positions and receiver data": ["位置と受信機の", "データの", "ログを保存"],
  "Allow other devices on the network": ["ネットワーク上の", "他の端末を", "許可"],
  "Corrections from a USB serial radio": ["USB ", "シリアル", "無線機からの", "補正情報"],
  "NTRIP server and local caster": ["NTRIP ", "サーバーと", "ローカル", "キャスター"],
  "u-blox receivers without NMEA": ["NMEA を", "送らない ", "u-blox ", "受信機"],
  "Rename profile": ["プロファイル", "名を", "変更"],
  "Import these settings?": ["これらの", "設定を", "読み込みますか?"],
  "Sending location to your apps": ["アプリに", "位置情報を", "送信中"],
  "Unlock Developer options": ["開発者向けオプションを", "有効にする"],
};

final Map<String, List<String>> _shownPhrases = {for (final p in jaPhrases.values) p.join(): p};

/// The pieces of a text that is already translated (a checklist row's title, a readout's
/// label): its [jaPhrases] entry when it is one, else the text whole.
List<String> shownPhrases(String shown) => _shownPhrases[shown] ?? [shown];

/// A file name that wraps only before an underscore while its parts fit the line: an unbroken
/// name is cut wherever the line ends ("..._location.cs" over "v", R16-A3). The break marks are
/// not part of the text that is found or read out.
Widget fileNameText(String name, {TextStyle? style}) {
  final parts = <String>[];
  var from = 0;
  for (var i = 1; i < name.length; i++) {
    if (name.codeUnitAt(i) == 0x5F) {
      parts.add(name.substring(from, i));
      from = i;
    }
  }
  parts.add(name.substring(from));
  return Text.rich(
    TextSpan(children: [
      for (final (i, s) in parts.indexed) TextSpan(text: i == 0 ? s : "\u200B$s", semanticsLabel: s),
    ]),
    style: style,
  );
}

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

/// One choice of a dropdown. A DropdownButton gives every choice one 48 px row, in the button
/// and in its open list: a choice wider than the row shrinks on one line, it never wraps into
/// a second line the row cuts (R17-A2; every dropdown since R18-A1).
Widget choiceText(String s) =>
    FittedBox(fit: BoxFit.scaleDown, alignment: Alignment.centerLeft, child: Text(s, maxLines: 1, softWrap: false));
