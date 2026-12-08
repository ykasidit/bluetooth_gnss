// The app's languages: English (the source text) and Japanese. Every text a person reads goes
// through tr(), keyed by its English text, so an edit stays "string -> tr(string)" and a missing
// translation shows English, never a blank. Log lines, trace text, pref and intent keys never go
// through tr(): they stay English ASCII in every language (test/l10n_test.dart checks both).
// Not gen_l10n: many texts are made in pure logic files without a BuildContext, and a table keyed
// by the English text keeps other work packages' merges mechanical.
import 'dart:ui' as ui;

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';

import 'l10n_ja.dart';

const langAuto = "auto";
const langEn = "en";
const langJa = "ja";
const List<String> langChoices = [langAuto, langEn, langJa];
const List<Locale> appLocales = [Locale('en'), Locale('ja')];

/// The person's choice in Settings > Look (pref `app_lang`).
final ValueNotifier<String> langPref = ValueNotifier(langAuto);

/// The language in use: the choice, or for "auto" the phone's first language we have.
final ValueNotifier<String> langActive = ValueNotifier(langEn);

/// "auto" follows the phone's language list: the first one we have wins, else English.
String resolveLang(String? pref, List<String> phoneLangs) {
  if (pref == langEn || pref == langJa) {
    return pref!;
  }
  for (final l in phoneLangs) {
    if (l == langJa) {
      return langJa;
    }
    if (l == langEn) {
      return langEn;
    }
  }
  return langEn;
}

List<String> phoneLanguages() {
  final d = ui.PlatformDispatcher.instance;
  final ls = d.locales.map((l) => l.languageCode).toList();
  return ls.isEmpty ? [d.locale.languageCode] : ls;
}

/// Re-resolves after a change of the choice or of the phone's languages.
void applyLang([List<String>? phoneLangs]) {
  langActive.value = resolveLang(langPref.value, phoneLangs ?? phoneLanguages());
}

/// The text in the active language. [en] is the English text with {name} placeholders.
String tr(String en, [Map<String, Object?> args = const {}]) => trIn(langActive.value, en, args);

String trIn(String lang, String en, [Map<String, Object?> args = const {}]) {
  String s = en;
  if (lang == langJa) {
    s = jaText[en] ?? en;
  }
  if (args.isEmpty) {
    return s;
  }
  return s.replaceAllMapped(_ph, (m) {
    final k = m.group(1)!;
    return args.containsKey(k) ? "${args[k]}" : m.group(0)!;
  });
}

final RegExp _ph = RegExp(r'\{([a-zA-Z0-9_]+)\}');

/// The placeholder names in [s], sorted.
List<String> placeholders(String s) => (_ph.allMatches(s).map((m) => m.group(1)!).toSet().toList()..sort());

/// A text made elsewhere (the Java service's end reasons, Android's own messages): a key of the
/// table, or a key whose {placeholders} match the text; else the text as it came.
String trFrom(String text) => trFromIn(langActive.value, text);

String trFromIn(String lang, String text) {
  if (lang != langJa) {
    return text;
  }
  final whole = jaText[text];
  if (whole != null) {
    return whole;
  }
  for (final p in _patterns()) {
    final m = p.re.firstMatch(text);
    if (m == null) {
      continue;
    }
    final args = <String, Object?>{};
    for (var i = 0; i < p.names.length; i++) {
      final a = m.group(i + 1)!;
      args[p.names[i]] = jaText[a] ?? a; // one level: "your receiver" inside a sentence
    }
    return trIn(lang, p.key, args);
  }
  return text;
}

class _Pattern {
  final String key;
  final RegExp re;
  final List<String> names;
  const _Pattern(this.key, this.re, this.names);
}

List<_Pattern>? _patternCache;

// keys with placeholders that are only in the table for texts made elsewhere
List<_Pattern> _patterns() => _patternCache ??= [
      for (final k in jaFromElsewhere)
        _Pattern(
          k,
          RegExp("^${k.split(_ph).map(RegExp.escape).join("(.+?)")}\$", dotAll: true),
          [for (final m in _ph.allMatches(k)) m.group(1)!],
        ),
    ];

/// Rebuilds every element once the language changed: texts come from tr(), not from an
/// inherited widget, so a const widget would otherwise keep the old language until it rebuilt.
void rebuildAllForLang() {
  final root = WidgetsBinding.instance.rootElement;
  if (root == null) {
    return;
  }
  void mark(Element e) {
    e.markNeedsBuild();
    e.visitChildren(mark);
  }

  root.visitChildren(mark);
}

/// The name of each choice in its own language, as language pickers show them.
String langChoiceText(String id) {
  switch (id) {
    case langEn:
      return "English";
    case langJa:
      return "日本語";
    default:
      return tr("Automatic (phone language)");
  }
}

/// Fallback for glyphs the chosen font lacks (B612, IBM Plex Sans and Roboto have no CJK):
/// Android's own CJK font. Flutter falls back to the system fonts by itself; naming it keeps
/// Japanese glyph shapes (not Chinese) whatever the text's locale.
const List<String> cjkFallback = ["Noto Sans CJK JP", "Noto Sans JP"];

/// Guides whose menu names are Android's own (AOSP): the generic steps and near-stock phones.
const Set<String> aospGuideIds = {"generic", "google", "sony", "sharp", "kyocera", "fcnt"};

/// A menu name as Android's Settings app shows it in the active language (AOSP strings only).
String menuName(String en) => langActive.value == langJa ? (jaMenu[en] ?? en) : en;

/// True when [menuName] has Android's own wording for [en] in every language the app offers.
bool menuNameKnown(String en) => jaMenu.containsKey(en);
