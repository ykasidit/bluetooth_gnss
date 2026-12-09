// The language tests' source scan: texts a person reads that are not inside tr().
// Four places make a literal "read by a person":
//  1. it is (part of) what a Text(...) shows or what tooltip: / labelText: / ... names - through
//     interpolations, `? :` and continuation lines;
//  2. it is a value in a tr() call's arguments ({"mount": empty ? "(choose later)" : mount});
//  3. it sits beside a tr() call in the same bracket ((tr("Rate"), "$rate B/s"));
//  4. it is passed straight to a function that elsewhere takes a tr() text (len("CEP95", x)).
import 'dart:io';

import 'dart_literals.dart';

final _named = RegExp(
    r'^\s*(?:tooltip|labelText|hintText|helperText|label|semanticLabel|semanticsLabel|content|message|subtitle|title)\s*:');
// an English word: three letters or more with a lower-case run; "UTC", "HDOP", "B/s", "Hz" are not
final _word = RegExp(r'[A-Za-z]*[a-z]{2,}[A-Za-z]*');
// pref keys, event keys, ids, file endings, permission names: one token, no blank
final _keyLike = RegExp(r'^(?:[a-z0-9_./:#-]*|[A-Za-z0-9]+(?:[_.][A-Za-z0-9]+)+)$');

/// Words that are the same in every language: names of systems, products and units.
const sameInEveryLanguage = {"Galileo", "BeiDou", "NavIC", "Bluetooth", "English", "hex", "mph", "min", "ntrip", "user", "host", "GeoJSON"};

bool hasEnglish(String words) {
  for (final m in _word.allMatches(words)) {
    final w = m.group(0)!;
    if (w.length >= 3 && !sameInEveryLanguage.contains(w)) {
      return true;
    }
  }
  return false;
}

/// A value compared or matched, not shown: `"port in use" =>`, `== "x"`, `case "x":`.
bool _matched(String s, Lit l) {
  if (s.startsWith(RegExp(r'\s*=>'), l.end)) {
    return true;
  }
  final from = l.pos > 12 ? l.pos - 12 : 0;
  return RegExp(r'(?:[=!]=|\bcase)\s*$').hasMatch(s.substring(from, l.pos));
}

/// The other branch of a `? :` around the literal is a tr() text.
bool _otherBranchIsTr(String s, Lit l) {
  if (s.startsWith(RegExp(r'\s*:\s*(?:tr|toastTr)\('), l.end)) {
    return true;
  }
  final from = l.pos > 400 ? l.pos - 400 : 0;
  return RegExp(r'\?\s*(?:tr|toastTr)\([^;]*\)\s*:\s*$').hasMatch(s.substring(from, l.pos));
}

/// Callees whose arguments are never shown as they are: logs, keys, lookups.
const _notShown = {"dlog", "logError", "errorLogText", "print", "debugPrint", "RegExp", "ValueKey", "Key", "trFrom", "trFromIn", "menuName"};

class VisibleLit {
  final String where; // file:line
  final String text; // the literal without interpolations, trimmed
  final String rule;
  const VisibleLit(this.where, this.text, this.rule);
  @override
  String toString() => "$where [$rule]: $text";
}

bool _mapKey(String s, Lit l) {
  var j = l.end;
  while (j < s.length && " \n\t".contains(s[j])) {
    j++;
  }
  if (j >= s.length || s[j] != ":") {
    return false;
  }
  var k = l.pos - 1;
  while (k >= 0 && " \n\t".contains(s[k])) {
    k--;
  }
  return k >= 0 && (s[k] == "{" || s[k] == ",");
}

/// The first bracket around [f] that is not an interpolation.
Frame? _beside(Frame? f) {
  while (f != null && f.name == r"${") {
    f = f.parent;
  }
  return f;
}

List<VisibleLit> visibleLiteralsIn(String path, String s, Set<String> takesTr) {
  final out = <VisibleLit>[];
  for (final l in dartLiterals(s)) {
    final words = l.words.trim();
    if (!hasEnglish(words) || _matched(s, l)) {
      continue;
    }
    final keyLike = !l.text.contains("\u0000") && _keyLike.hasMatch(words);
    final owner = ownerFrame(l.frame);
    if (owner != null && trNames.contains(owner.name)) {
      continue; // a tr() key
    }
    if (insideCall(l.frame, _notShown)) {
      continue;
    }
    String? rule;
    if (insideCall(l.frame, trNames)) {
      if (owner != null && owner.name == "{" && trNames.contains(owner.parent?.name) && !_mapKey(s, l)) {
        rule = "tr argument";
      }
    } else if (owner != null && owner.name == "Text" || owner != null && owner.isCall && _named.hasMatch(s.substring(l.argStart, l.pos))) {
      rule = "shown";
    } else if (!keyLike && (_beside(l.frame)?.hasTr ?? false)) {
      rule = "beside tr()";
    } else if (!keyLike && owner != null && takesTr.contains(owner.name)) {
      rule = "to ${owner.name}()";
    } else if (!keyLike && _otherBranchIsTr(s, l)) {
      rule = "other branch is tr()";
    }
    if (rule != null) {
      out.add(VisibleLit("$path:${l.line}", words, rule));
    }
  }
  return out;
}

/// Names of functions called somewhere in [sources] with a tr() text as a direct argument.
Set<String> calleesTakingTr(Iterable<String> sources) {
  final out = <String>{};
  for (final s in sources) {
    final seen = <int>{};
    for (final l in dartLiterals(s)) {
      // every tr() call holds a key literal: walk up from it
      for (Frame? f = l.frame; f != null; f = f.parent) {
        if (!seen.add(f.id)) {
          break;
        }
        if (f.hasTr && f.isCall && !trNames.contains(f.name) && !f.name.contains(".") && f.name != "if" && f.name != "for" && f.name != "while" && f.name != "switch" && f.name != "return") {
          out.add(f.name);
        }
      }
    }
  }
  return out;
}

Map<String, String> libSources() {
  final out = <String, String>{};
  for (final f in Directory("lib").listSync(recursive: true).whereType<File>()) {
    if (!f.path.endsWith(".dart") || f.path.contains("/src/rust/") || f.path.endsWith("main_batray.dart") || f.path.endsWith("l10n_ja.dart")) {
      continue;
    }
    out[f.path] = f.readAsStringSync();
  }
  return out;
}

List<VisibleLit> visibleLiteralsOutsideTr() {
  final src = libSources();
  final takes = calleesTakingTr(src.values);
  return [for (final e in src.entries) ...visibleLiteralsIn(e.key, e.value, takes)];
}
