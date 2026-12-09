// The Receiver data page's pure part: what the Java tap hands over (rx_tap.java), the lines the
// page keeps, counts and rates per sentence, and the bytes a send puts on the wire.
// No IO, clock or channel here: tests run it from plain values.
//
// The lines hold positions. They live in memory only and are never written to the trace
// (no dlog of a line, a command or a file name).
import 'dart:typed_data';
import 'l10n.dart';

/// Lines the page keeps (the oldest go first).
const int rxLinesMax = 2000;

/// How often the page asks the Java tap for new lines.
const int rxPollMs = 250;

/// Sentence ids counted one by one; more go to "other".
const int rxIdsMax = 64;

/// Seconds the rate is averaged over.
const int rxRateWindowS = 10;

/// Longest text line, hex input and picked file the page sends (rx_tap.SEND_MAX is 64 KB).
const int rxTextMax = 512;
const int rxHexMax = 4096;
const int rxSendFileMax = 64 * 1024;

/// A raw file goes out in parts of this size, [rxSendGapMs] apart, so a slow serial link and
/// the link's write queue (256 buffers, shared with corrections) are not flooded.
const int rxFilePartBytes = 1024;
const int rxSendGapMs = 100;

/// One line from the receiver, as rx_frames.item.
class RxLine {
  final String kind; // nmea text ubx rtcm qstarz bin decoded
  final String id;
  final String text;
  final String info;
  final int ts; // wall-clock ms of the read
  final int cs; // NMEA checksum: 1 ok, -1 wrong, 0 none
  final int n; // bytes on the wire
  const RxLine(this.kind, this.id, this.text, {this.info = "", this.ts = 0, this.cs = 0, this.n = 0});
}

/// One poll's answer.
class RxPoll {
  final List<RxLine> lines;
  final int droppedBytes;
  final int droppedLines;
  final bool connected;
  final bool writable;
  const RxPoll(this.lines, {this.droppedBytes = 0, this.droppedLines = 0, this.connected = false, this.writable = false});
}

int _int(Object? v) => v is int ? v : 0;
String _str(Object? v) => v is String ? v : "";

/// The tap's answer (rx_tap.poll_map); null when it is not one. Lines without kind or text
/// are skipped, never thrown.
RxPoll? rxPollFrom(Object? r) {
  if (r is! Map) {
    return null;
  }
  final raw = r["lines"];
  final lines = <RxLine>[];
  if (raw is List) {
    for (final l in raw) {
      if (l is! Map) {
        continue;
      }
      final kind = _str(l["k"]), text = _str(l["t"]);
      if (kind.isEmpty || text.isEmpty) {
        continue;
      }
      final id = _str(l["id"]);
      lines.add(RxLine(kind, id.isEmpty ? "?" : id, text, info: _str(l["i"]), ts: _int(l["ts"]), cs: _int(l["cs"]), n: _int(l["n"])));
    }
  }
  return RxPoll(lines,
      droppedBytes: _int(r["dropped_bytes"]),
      droppedLines: _int(r["dropped_lines"]),
      connected: r["connected"] == true,
      writable: r["writable"] == true);
}

/// The lines the page keeps: at most [cap], newest last; [total] counts every line added.
class RxRing {
  final int cap;
  final List<RxLine> lines = [];
  int total = 0;
  RxRing([this.cap = rxLinesMax]);

  void addAll(List<RxLine> l) {
    lines.addAll(l);
    total += l.length;
    if (lines.length > cap) {
      lines.removeRange(0, lines.length - cap); // once per poll, not per line
    }
  }

  void clear() {
    lines.clear();
    total = 0;
  }
}

/// One sentence id's count and rate, for the chips.
class RxIdCount {
  final String id;
  final int count;
  final double rate; // lines per second over the last [rxRateWindowS] s
  const RxIdCount(this.id, this.count, this.rate);
}

class _IdStat {
  int count = 0;
  final List<int> buckets = List.filled(rxRateWindowS, 0);
  int sec = 0; // the last second a bucket was moved to
  int firstSec = 0;
}

/// Counts and rates per sentence id; [nowMs] is a monotonic clock (Stopwatch), never wall time.
class RxStats {
  final Map<String, _IdStat> _ids = {};

  static const other = "other";

  void _advance(_IdStat s, int sec) {
    if (sec <= s.sec) {
      return;
    }
    final steps = sec - s.sec > rxRateWindowS ? rxRateWindowS : sec - s.sec;
    for (var k = 1; k <= steps; k++) {
      s.buckets[(s.sec + k) % rxRateWindowS] = 0;
    }
    s.sec = sec;
  }

  void add(String id, int nowMs) {
    final key = _ids.containsKey(id) || _ids.length < rxIdsMax ? id : other;
    final sec = nowMs ~/ 1000;
    final s = _ids.putIfAbsent(key, () => _IdStat()
      ..sec = sec
      ..firstSec = sec);
    _advance(s, sec);
    s.count++;
    s.buckets[sec % rxRateWindowS]++;
  }

  void addAll(List<RxLine> l, int nowMs) {
    for (final x in l) {
      add(x.id, nowMs);
    }
  }

  void clear() => _ids.clear();

  /// Every id, sorted, with its count and rate at [nowMs].
  List<RxIdCount> snapshot(int nowMs) {
    final sec = nowMs ~/ 1000;
    final out = <RxIdCount>[];
    for (final e in _ids.entries) {
      _advance(e.value, sec);
      final seen = sec - e.value.firstSec + 1;
      final window = seen < rxRateWindowS ? seen : rxRateWindowS;
      var sum = 0;
      for (var k = 0; k < window; k++) {
        sum += e.value.buckets[(sec - k) % rxRateWindowS];
      }
      out.add(RxIdCount(e.key, e.value.count, sum / window));
    }
    out.sort((a, b) => a.id.compareTo(b.id));
    return out;
  }
}

/// The lines a filter lets through: an empty set lets all through.
List<RxLine> rxFiltered(List<RxLine> lines, Set<String> ids) =>
    ids.isEmpty ? lines : [for (final l in lines) if (ids.contains(l.id)) l];

String _two(int v) => v.toString().padLeft(2, "0");

String rxTime(int ms) {
  final t = DateTime.fromMillisecondsSinceEpoch(ms);
  return "${_two(t.hour)}:${_two(t.minute)}:${_two(t.second)}.${t.millisecond.toString().padLeft(3, "0")}";
}

/// One line as shown and shared: NMEA and text as sent, frames with their name, the decoded
/// summary after it.
String rxLineText(RxLine l) {
  final body = switch (l.kind) {
    "nmea" => l.cs < 0 ? tr("{text}  (wrong checksum)", {"text": l.text}) : l.text,
    "text" => l.text,
    "decoded" => "${l.id}: ${l.text}",
    _ => "${l.id}  ${l.text}",
  };
  return l.info.isEmpty ? body : "$body\n    ${l.id}: ${l.info}";
}

/// Bytes of a frame shown on the page's line; a whole frame (kept for a tap's decoding, up to
/// rx_frames.HEX_DECODE_MAX) is cut here as rx_frames.HEX_MAX cuts the others.
const int rxHexShown = 64;

/// The hex text cut to [rxHexShown] bytes, the rest counted as rx_frames.hex counts it.
String rxHexCut(String hex) {
  var body = hex.trim();
  var more = 0;
  final m = RegExp(r"\s*\.\.\.\s*\(\+(\d+) bytes\)\s*$").firstMatch(body);
  if (m != null) {
    more = int.tryParse(m.group(1)!) ?? 0;
    body = body.substring(0, m.start);
  }
  final parts = body.split(" ");
  if (parts.length <= rxHexShown) {
    return hex;
  }
  return "${parts.take(rxHexShown).join(" ")} ... (+${parts.length - rxHexShown + more} bytes)";
}

/// The line as the page shows it: binary frames cut to [rxHexShown] bytes.
String rxViewText(RxLine l) => (l.kind == "ubx" || l.kind == "rtcm")
    ? rxLineText(RxLine(l.kind, l.id, rxHexCut(l.text), info: l.info, ts: l.ts, cs: l.cs, n: l.n))
    : rxLineText(l);

/// The lines as a text file, one per line with the phone's time of the read.
String rxShareText(List<RxLine> lines) {
  final sb = StringBuffer();
  for (final l in lines) {
    sb.writeln("${rxTime(l.ts)}  ${rxLineText(l)}");
  }
  return sb.toString();
}

String rxShareName(DateTime t) => "receiver_data_${t.year}${_two(t.month)}${_two(t.day)}-${_two(t.hour)}${_two(t.minute)}.txt";

// ---- sending ----

/// What a send gives: the bytes, or why not.
class RxBytes {
  final Uint8List? bytes;
  final String? error;
  const RxBytes.ok(Uint8List b)
      : bytes = b,
        error = null;
  const RxBytes.no(String e)
      : bytes = null,
        error = e;
}

/// The NMEA checksum of a sentence: XOR of the characters between the leading $ / ! and *.
String nmeaChecksum(String sentence) {
  var x = 0;
  final end = sentence.contains("*") ? sentence.indexOf("*") : sentence.length;
  for (var i = 1; i < end; i++) {
    x ^= sentence.codeUnitAt(i);
  }
  return x.toRadixString(16).toUpperCase().padLeft(2, "0");
}

final RegExp _endsWithChecksum = RegExp(r'\*[0-9A-Fa-f]{2}$');

/// A typed line as bytes: optional NMEA checksum, optional CR LF.
RxBytes rxTextBytes(String input, {required bool checksum, required bool crlf}) {
  var s = input.trimRight();
  if (s.isEmpty) {
    return RxBytes.no(tr("Type a line to send."));
  }
  if (s.length > rxTextMax) {
    return RxBytes.no(tr("The line is longer than {rxTextMax} characters.", {"rxTextMax": rxTextMax}));
  }
  if (s.codeUnits.any((c) => c < 0x20 || c > 0x7e)) {
    return RxBytes.no(tr("Only plain ASCII characters can be sent as text."));
  }
  if (checksum) {
    if (!s.startsWith(r"$") && !s.startsWith("!")) {
      return RxBytes.no(tr("An NMEA checksum needs a line that starts with \$ or !."));
    }
    if (!_endsWithChecksum.hasMatch(s)) {
      if (s.contains("*")) {
        return RxBytes.no(tr("The line has a * but no two-digit checksum after it."));
      }
      s = "$s*${nmeaChecksum(s)}";
    }
  }
  if (crlf) {
    s = "$s\r\n";
  }
  return RxBytes.ok(Uint8List.fromList(s.codeUnits));
}

/// u-blox checksum (8-bit Fletcher) over class, id, length and payload.
List<int> ubxChecksum(List<int> body) {
  var a = 0, b = 0;
  for (final v in body) {
    a = (a + (v & 0xff)) & 0xff;
    b = (b + a) & 0xff;
  }
  return [a, b];
}

/// A whole UBX frame: sync, class, id, length, payload, checksum.
Uint8List ubxFrame(int cls, int id, List<int> payload) {
  final body = [cls & 0xff, id & 0xff, payload.length & 0xff, (payload.length >> 8) & 0xff, ...payload];
  return Uint8List.fromList([0xb5, 0x62, ...body, ...ubxChecksum(body)]);
}

final RegExp _hexJunk = RegExp(r'0[xX]|[\s,:;]');
final RegExp _hexOnly = RegExp(r'^[0-9A-Fa-f]*$');

/// Hex digits as bytes ("B5 62 0A 04", "b5620a04", "0xB5,0x62"); with [ubx], the input is a
/// UBX frame without its checksum (B5 62 class id length payload) and the checksum is added.
RxBytes rxHexBytes(String input, {bool ubx = false}) {
  final s = input.replaceAll(_hexJunk, "");
  if (s.isEmpty) {
    return RxBytes.no(tr("Type the bytes to send, in hex."));
  }
  if (!_hexOnly.hasMatch(s)) {
    return RxBytes.no(tr("Only hex digits (0-9, A-F) and spaces can be sent as hex."));
  }
  if (s.length.isOdd) {
    return RxBytes.no(tr("Hex needs two digits per byte."));
  }
  final b = <int>[for (var i = 0; i < s.length; i += 2) int.parse(s.substring(i, i + 2), radix: 16)];
  if (b.length > rxHexMax) {
    return RxBytes.no(tr("More than {rxHexMax} bytes.", {"rxHexMax": rxHexMax}));
  }
  if (ubx) {
    if (b.length < 6 || b[0] != 0xb5 || b[1] != 0x62) {
      return RxBytes.no(tr("A u-blox message starts B5 62, then class, id and two length bytes."));
    }
    final len = b[4] | (b[5] << 8);
    if (len != b.length - 6) {
      return RxBytes.no(tr("The length bytes say {len} payload bytes; there are {b}.", {"len": len, "b": b.length - 6}));
    }
    return RxBytes.ok(Uint8List.fromList([...b, ...ubxChecksum(b.sublist(2))]));
  }
  return RxBytes.ok(Uint8List.fromList(b));
}

/// How the bytes about to be sent read: printable ASCII as is, CR / LF named, else hex.
String rxPreview(Uint8List b) {
  if (b.every((c) => (c >= 0x20 && c <= 0x7e) || c == 13 || c == 10)) {
    return String.fromCharCodes(b).replaceAll("\r", "<CR>").replaceAll("\n", "<LF>");
  }
  return [for (final c in b) c.toRadixString(16).toUpperCase().padLeft(2, "0")].join(" ");
}

/// A picked file, cut into what goes on the wire.
class RxSendPlan {
  final List<Uint8List> parts;
  final int bytes;
  final String what; // for the confirmation, e.g. "12 u-blox CFG messages ..."
  const RxSendPlan(this.parts, this.bytes, this.what);
}

class RxPlanOrError {
  final RxSendPlan? plan;
  final String? error;
  const RxPlanOrError.ok(RxSendPlan p)
      : plan = p,
        error = null;
  const RxPlanOrError.no(String e)
      : plan = null,
        error = e;
}

// u-center (u-blox 8 / M8 and older) "Save configuration" text: one message per line,
// "CFG-RATE - 06 08 06 00 E8 03 01 00 01 00": class, id, length, payload; no sync, no checksum
final RegExp _ucenterLine = RegExp(r'^([A-Z0-9]+-[A-Z0-9_-]+)\s+-\s+([0-9A-Fa-f]{2}(?:\s+[0-9A-Fa-f]{2})*)\s*$');

/// What a picked file sends: a u-center configuration text file becomes its CFG messages as
/// UBX frames (other lines, e.g. the MON-VER it starts with, are not sent); any other file
/// goes as it is, in [rxFilePartBytes] parts.
RxPlanOrError rxPlanFile(Uint8List data) {
  if (data.isEmpty) {
    return RxPlanOrError.no(tr("The file is empty."));
  }
  if (data.length > rxSendFileMax) {
    return RxPlanOrError.no(tr("The file is larger than 64 KB."));
  }
  final textual = data.every((c) => (c >= 0x20 && c <= 0x7e) || c == 9 || c == 10 || c == 13);
  if (textual) {
    final lines = String.fromCharCodes(data).split("\n").map((l) => l.trim()).where((l) => l.isNotEmpty).toList();
    if (lines.isNotEmpty && lines.first.startsWith("[")) {
      return RxPlanOrError.no(tr("This looks like a u-center Generation 9 configuration file ([set] / [del] sections). That format is not supported here yet."));
    }
    final matched = [for (final l in lines) _ucenterLine.firstMatch(l)];
    final n = matched.where((m) => m != null).length;
    if (n > 0) {
      final bad = matched.indexWhere((m) => m == null);
      if (bad >= 0) {
        return RxPlanOrError.no(tr("Line {bad} is not a u-center message line (NAME - hex bytes).", {"bad": bad + 1}));
      }
      final parts = <Uint8List>[];
      var skipped = 0;
      for (var i = 0; i < matched.length; i++) {
        final m = matched[i]!;
        if (!m.group(1)!.startsWith("CFG-")) {
          skipped++;
          continue;
        }
        final b = [for (final h in m.group(2)!.split(RegExp(r'\s+'))) int.parse(h, radix: 16)];
        if (b.length < 4) {
          return RxPlanOrError.no(tr("Line {i}: too short for a u-blox message.", {"i": i + 1}));
        }
        final len = b[2] | (b[3] << 8);
        if (len != b.length - 4) {
          return RxPlanOrError.no(tr("Line {i}: the length bytes say {len}, the line has {b} payload bytes.", {"i": i + 1, "len": len, "b": b.length - 4}));
        }
        parts.add(ubxFrame(b[0], b[1], b.sublist(4)));
      }
      if (parts.isEmpty) {
        return RxPlanOrError.no(tr("The file has no CFG messages to send."));
      }
      final bytes = parts.fold<int>(0, (a, p) => a + p.length);
      return RxPlanOrError.ok(RxSendPlan(parts, bytes,
          tr("{parts} u-blox CFG messages from a u-center configuration file, {bytes} bytes{sent}", {"parts": parts.length, "bytes": bytes, "sent": skipped > 0 ? tr(" ({n} other lines are not sent)", {"n": skipped}) : ""})));
    }
  }
  final parts = <Uint8List>[
    for (var i = 0; i < data.length; i += rxFilePartBytes)
      Uint8List.sublistView(data, i, i + rxFilePartBytes < data.length ? i + rxFilePartBytes : data.length)
  ];
  return RxPlanOrError.ok(RxSendPlan(parts, data.length, tr("the file as it is, {data} bytes", {"data": data.length})));
}

/// The rx_send answer (rx_tap.java) in words for the page.
String rxSendStatusText(String status, int n) => switch (status) {
      "sent" => tr("Sent {n} bytes.", {"n": n}),
      "not_connected" => tr("Not sent: the receiver is not connected."),
      "no_writes" => tr("Not sent: the app only reads from a Bluetooth LE receiver."),
      "bad_size" => tr("Not sent: nothing to send, or more than 64 KB."),
      "exp_off" => tr("Not sent: the experimental feature for these commands is turned off (Settings > Experimental features)."),
      _ => tr("Not sent."),
    };
