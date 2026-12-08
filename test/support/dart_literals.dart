// A small reader of Dart source for the language tests: every string literal with the brackets
// around it, so a test can tell a text a person reads (inside Text(...), beside a tr() call,
// in a tr() argument) from a log line or a key. Not a parser: it knows comments, strings with
// interpolation and bracket nesting, which is what "where does this literal sit" needs.

/// One open bracket: a call `name(`, a plain `(`, `[`, `{`, or a string interpolation `${`.
class Frame {
  final int id;
  final String name; // callee for a call, else the bracket itself; r"${" for an interpolation
  final Frame? parent;
  int argStart; // where the argument being read began (after the bracket or the last comma)
  bool hasTr = false; // a tr() / toastTr() call sits directly in this bracket
  Frame(this.id, this.name, this.parent, this.argStart);

  bool get isCall => name != "(" && name != "[" && name != "{" && name != r"${";
}

class Lit {
  final int pos;
  final int line;
  final String text; // the literal's own characters; each interpolation is one \u0000
  final Frame? frame; // innermost bracket around it
  final int argStart; // start of the argument it is in, within ownerFrame(frame)
  final int end; // just after the closing quote
  const Lit(this.pos, this.line, this.text, this.frame, this.argStart, this.end);

  /// The text without interpolations.
  String get words => text.replaceAll("\u0000", " ");
}

const trNames = {"tr", "toastTr"};

class _Lexer {
  final String s;
  final List<Lit> lits = [];
  int _ids = 0;
  _Lexer(this.s);

  static final _callee = RegExp(r'([A-Za-z_][A-Za-z0-9_.]*)\s*$');
  static final _ident = RegExp(r'[A-Za-z_]\w*');

  bool _at(String t, int i) => s.startsWith(t, i);

  /// Reads code from [i] inside [top] until the bracket that closes it; returns the index after.
  int code(int i, Frame? top, String? until) {
    Frame? cur = top;
    while (i < s.length) {
      final c = s[i];
      if (_at("//", i)) {
        final j = s.indexOf("\n", i);
        i = j < 0 ? s.length : j;
        continue;
      }
      if (_at("/*", i)) {
        final j = s.indexOf("*/", i);
        i = j < 0 ? s.length : j + 2;
        continue;
      }
      if (c == '"' || c == "'") {
        final raw = i > 0 && s[i - 1] == "r" && (i < 2 || !RegExp(r'\w').hasMatch(s[i - 2]));
        i = string(i, cur, raw);
        continue;
      }
      if (c == "(" || c == "[" || c == "{") {
        var name = c;
        if (c == "(") {
          final from = i > 80 ? i - 80 : 0;
          final m = _callee.firstMatch(s.substring(from, i));
          if (m != null) {
            name = m.group(1)!;
          }
        }
        if (trNames.contains(name)) {
          cur?.hasTr = true;
        }
        cur = Frame(_ids++, name, cur, i + 1);
        i++;
        continue;
      }
      if (c == ")" || c == "]" || c == "}") {
        if (identical(cur, top)) {
          if (c == until) {
            return i + 1;
          }
          i++;
          continue;
        }
        cur = cur!.parent;
        i++;
        continue;
      }
      if (c == "," && cur != null) {
        cur.argStart = i + 1;
      }
      i++;
    }
    return i;
  }

  int string(int i, Frame? frame, bool raw) {
    final start = i;
    final q = s[i];
    final ql = _at(q * 3, i) ? 3 : 1;
    i += ql;
    final b = StringBuffer();
    final argStart = ownerFrame(frame)?.argStart ?? 0;
    while (i < s.length) {
      if (_at(q * ql, i)) {
        i += ql;
        break;
      }
      final c = s[i];
      if (!raw && c == r"\") {
        final n = s[i + 1];
        if (n == "u" && i + 6 <= s.length && s[i + 2] != "{") {
          b.writeCharCode(int.parse(s.substring(i + 2, i + 6), radix: 16));
          i += 6;
          continue;
        }
        b.write(n == "n" ? "\n" : n);
        i += 2;
        continue;
      }
      if (!raw && c == r"$") {
        if (s[i + 1] == "{") {
          b.write("\u0000");
          final f = Frame(_ids++, r"${", frame, argStart);
          i = code(i + 2, f, "}");
          if (f.hasTr) {
            frame?.hasTr = true;
          }
          continue;
        }
        final m = _ident.matchAsPrefix(s, i + 1);
        if (m != null) {
          b.write("\u0000");
          i = m.end;
          continue;
        }
      }
      b.write(c);
      i++;
    }
    lits.add(Lit(start, "\n".allMatches(s.substring(0, start)).length + 1, b.toString(), frame, argStart, i));
    return i;
  }
}

/// Every string literal of [source], those inside interpolations included, in source order
/// of their end.
List<Lit> dartLiterals(String source) {
  final l = _Lexer(source);
  l.code(0, null, null);
  return l.lits;
}

/// The bracket a literal belongs to for "what reads it": interpolations and plain parentheses
/// are looked through, so `Text("${n == 1 ? "a" : "b"}")` has both words in Text's bracket.
Frame? ownerFrame(Frame? f) {
  while (f != null && (f.name == r"${" || f.name == "(")) {
    f = f.parent;
  }
  return f;
}

/// True when [f] or a bracket around it is a call of one of [names].
bool insideCall(Frame? f, Set<String> names) {
  for (; f != null; f = f.parent) {
    if (names.contains(f.name)) {
      return true;
    }
  }
  return false;
}
