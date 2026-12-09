// Fields of a binary frame on the Receiver data page, decoded when the person taps its line
// (WP15). UBX: NAV-PVT, NAV-SAT, MON-VER, ACK-ACK / ACK-NAK; RTCM 3: the header (type,
// reference station), MSM satellite / signal / cell counts, 1005 / 1006 station coordinates.
// Field names are the protocols' own (u-blox interface descriptions UBX-13003221 / UBX-18010854;
// RTCM 10403 data fields DF002...); they stay as they are in every language.
//
// Pure: the line's hex text in, rows out; never throws on truncated or garbage input. What is
// decoded is shown on the screen only: never logged (it holds positions).
import 'dart:math' as math;

import 'l10n.dart';

/// Bytes of a hex line as rx_frames.hex writes it ("B5 62 01 07 ... (+44 bytes)"): the bytes
/// shown and how many more the frame had (0 = whole). Null when the text is not hex.
(List<int>, int)? hexBytes(String text) {
  var t = text.trim();
  var more = 0;
  final m = RegExp(r"\s*\.\.\.\s*\(\+(\d+) bytes\)\s*$").firstMatch(t);
  if (m != null) {
    more = int.tryParse(m.group(1)!) ?? 0;
    t = t.substring(0, m.start);
  }
  if (t.isEmpty) {
    return null;
  }
  final out = <int>[];
  for (final p in t.split(RegExp(r"\s+"))) {
    if (p.length != 2) {
      return null;
    }
    final v = int.tryParse(p, radix: 16);
    if (v == null) {
      return null;
    }
    out.add(v);
  }
  return (out, more);
}

class RxDecoded {
  final String title;
  final List<(String, String)> rows;
  final List<String> notes;
  const RxDecoded(this.title, this.rows, [this.notes = const []]);
}

// ---------------------------------------------------------------- little-endian readers (UBX)

int _u1(List<int> b, int o) => b[o];
int _i1(List<int> b, int o) => b[o] >= 128 ? b[o] - 256 : b[o];
int _u2(List<int> b, int o) => b[o] | b[o + 1] << 8;
int _i2(List<int> b, int o) {
  final v = _u2(b, o);
  return v >= 0x8000 ? v - 0x10000 : v;
}

int _u4(List<int> b, int o) => b[o] | b[o + 1] << 8 | b[o + 2] << 16 | b[o + 3] << 24;
int _i4(List<int> b, int o) {
  final v = _u4(b, o);
  return v >= 0x80000000 ? v - 0x100000000 : v;
}

String _chars(List<int> b, int o, int n) {
  final s = StringBuffer();
  for (var k = o; k < o + n && k < b.length; k++) {
    final c = b[k];
    if (c == 0) {
      break;
    }
    s.writeCharCode(c >= 0x20 && c < 0x7f ? c : 0x3f);
  }
  return s.toString().trim();
}

const _gnssIds = {0: "G", 1: "S", 2: "E", 3: "C", 4: "I", 5: "J", 6: "R", 7: "N"}; // RINEX letters

String _fixType(int v) => switch (v) {
      0 => "0 no fix",
      1 => "1 dead reckoning",
      2 => "2 2D",
      3 => "3 3D",
      4 => "4 GNSS + dead reckoning",
      5 => "5 time only",
      _ => "$v",
    };

String _carr(int flags) => switch ((flags >> 6) & 3) {
      0 => "0 none",
      1 => "1 float",
      2 => "2 fixed",
      _ => "3",
    };

/// A UBX frame (sync, class, id, length, payload, checksum) as bytes.
RxDecoded? decodeUbx(List<int> b, int more) {
  if (b.length < 6 || b[0] != 0xb5 || b[1] != 0x62) {
    return null;
  }
  final cls = b[2], id = b[3], len = _u2(b, 4);
  final notes = <String>[];
  final rows = <(String, String)>[
    ("class / id", "0x${cls.toRadixString(16).padLeft(2, "0")} / 0x${id.toRadixString(16).padLeft(2, "0")}"),
    ("length", "$len"),
  ];
  final whole = more == 0 && b.length == len + 8;
  if (whole) {
    var a = 0, c = 0;
    for (var k = 2; k < 6 + len; k++) {
      a = (a + b[k]) & 0xff;
      c = (c + a) & 0xff;
    }
    rows.add((tr("Checksum"), a == b[6 + len] && c == b[7 + len] ? tr("OK") : tr("wrong")));
  } else {
    notes.add(tr("Only part of this frame was kept on the page: fields past it are not shown."));
  }
  final p = b.sublist(6, math.min(b.length, 6 + len));
  bool has(int n) => p.length >= n;
  String title = "UBX";
  if (cls == 0x01 && id == 0x07) {
    title = "UBX NAV-PVT";
    if (has(24)) {
      rows.addAll([
        ("iTOW", "${_u4(p, 0)} ms"),
        ("UTC", "${_u2(p, 4)}-${_two(p[6])}-${_two(p[7])} ${_two(p[8])}:${_two(p[9])}:${_two(p[10])}"),
        ("valid", "0x${p[11].toRadixString(16).padLeft(2, "0")}"),
        ("tAcc", "${_u4(p, 12)} ns"),
        ("fixType", _fixType(p[20])),
        ("gnssFixOK", "${p[21] & 1}"),
        ("diffSoln", "${(p[21] >> 1) & 1}"),
        ("carrSoln", _carr(p[21])),
        ("numSV", "${p[23]}"),
      ]);
    }
    if (has(48)) {
      rows.addAll([
        ("lon", "${(_i4(p, 24) / 1e7).toStringAsFixed(7)} deg"),
        ("lat", "${(_i4(p, 28) / 1e7).toStringAsFixed(7)} deg"),
        ("height", "${(_i4(p, 32) / 1000).toStringAsFixed(3)} m"),
        ("hMSL", "${(_i4(p, 36) / 1000).toStringAsFixed(3)} m"),
        ("hAcc", "${(_u4(p, 40) / 1000).toStringAsFixed(3)} m"),
        ("vAcc", "${(_u4(p, 44) / 1000).toStringAsFixed(3)} m"),
      ]);
    }
    if (has(78)) {
      rows.addAll([
        ("gSpeed", "${(_i4(p, 60) / 1000).toStringAsFixed(3)} m/s"),
        ("headMot", "${(_i4(p, 64) / 1e5).toStringAsFixed(5)} deg"),
        ("sAcc", "${(_u4(p, 68) / 1000).toStringAsFixed(3)} m/s"),
        ("pDOP", (_u2(p, 76) / 100).toStringAsFixed(2)),
      ]);
    }
  } else if (cls == 0x01 && id == 0x35) {
    title = "UBX NAV-SAT";
    if (has(8)) {
      final n = p[5];
      rows.addAll([("iTOW", "${_u4(p, 0)} ms"), ("version", "${p[4]}"), ("numSvs", "$n")]);
      for (var k = 0; k < n && has(8 + 12 * k + 12); k++) {
        final o = 8 + 12 * k;
        final flags = _u4(p, o + 8);
        final sv = "${_gnssIds[p[o]] ?? "gnssId ${p[o]} "}${_two(p[o + 1])}";
        rows.add((
          sv,
          "cno ${_u1(p, o + 2)}  elev ${_i1(p, o + 3)}  azim ${_i2(p, o + 4)}  prRes ${(_i2(p, o + 6) / 10).toStringAsFixed(1)}"
              "  qualityInd ${flags & 7}  svUsed ${(flags >> 3) & 1}"
        ));
      }
    }
  } else if (cls == 0x0a && id == 0x04) {
    title = "UBX MON-VER";
    if (has(40)) {
      rows.add(("swVersion", _chars(p, 0, 30)));
      rows.add(("hwVersion", _chars(p, 30, 10)));
      for (var o = 40; o + 30 <= p.length; o += 30) {
        rows.add(("extension", _chars(p, o, 30)));
      }
    }
  } else if (cls == 0x05 && (id == 0x01 || id == 0x00)) {
    title = id == 1 ? "UBX ACK-ACK" : "UBX ACK-NAK";
    if (has(2)) {
      rows.add(("clsID / msgID", "0x${p[0].toRadixString(16).padLeft(2, "0")} / 0x${p[1].toRadixString(16).padLeft(2, "0")}"));
    }
  } else {
    notes.add(tr("Fields of this message are not decoded here; its bytes are on the line."));
  }
  return RxDecoded(title, rows, notes);
}

String _two(int v) => v.toString().padLeft(2, "0");

// ---------------------------------------------------------------- RTCM 3 (big-endian bits)

/// Bits [from, from + n) of [b] as an unsigned number (n <= 52); null past the end.
int? _bits(List<int> b, int from, int n) {
  if (from + n > b.length * 8) {
    return null;
  }
  var v = 0;
  for (var k = from; k < from + n; k++) {
    v = v * 2 + ((b[k >> 3] >> (7 - (k & 7))) & 1);
  }
  return v;
}

int? _sbits(List<int> b, int from, int n) {
  final v = _bits(b, from, n);
  if (v == null) {
    return null;
  }
  final half = math.pow(2, n - 1).toInt();
  return v >= half ? v - 2 * half : v;
}

int _crc24q(List<int> b, int n) {
  var crc = 0;
  for (var i = 0; i < n; i++) {
    crc ^= b[i] << 16;
    for (var k = 0; k < 8; k++) {
      crc <<= 1;
      if (crc & 0x1000000 != 0) {
        crc ^= 0x1864cfb;
      }
    }
  }
  return crc & 0xffffff;
}

/// The GNSS of an MSM message number (1071-1137), and its MSM kind 1-7; null otherwise.
(String, int)? msmOf(int type) {
  if (type < 1071 || type > 1137) {
    return null;
  }
  final kind = type % 10;
  if (kind < 1 || kind > 7) {
    return null;
  }
  final sys = switch ((type - 1070) ~/ 10) {
    0 => "GPS",
    1 => "GLONASS",
    2 => "Galileo",
    3 => "SBAS",
    4 => "QZSS",
    5 => "BeiDou",
    6 => "NavIC",
    _ => null,
  };
  return sys == null ? null : (sys, kind);
}

int _popcount(int v) {
  var n = 0;
  while (v > 0) {
    n += v & 1;
    v >>= 1;
  }
  return n;
}

RxDecoded? decodeRtcm(List<int> b, int more) {
  if (b.length < 3 || b[0] != 0xd3) {
    return null;
  }
  final len = ((b[1] & 3) << 8) | b[2];
  final rows = <(String, String)>[("length", "$len")];
  final notes = <String>[];
  if (more == 0 && b.length == len + 6) {
    final got = b[3 + len] << 16 | b[4 + len] << 8 | b[5 + len];
    rows.add(("CRC-24Q", _crc24q(b, 3 + len) == got ? tr("OK") : tr("wrong")));
  } else {
    notes.add(tr("Only part of this frame was kept on the page: fields past it are not shown."));
  }
  final type = _bits(b, 24, 12);
  if (type == null || len < 2) {
    return RxDecoded("RTCM3", rows, notes);
  }
  // the payload ends at its length (a frame's CRC is not payload)
  final pb = b.sublist(0, math.min(b.length, 3 + len));
  rows.add(("DF002 message number", "$type"));
  final station = _bits(pb, 36, 12);
  final msm = msmOf(type);
  if (msm != null) {
    final (sys, kind) = msm;
    if (station != null) {
      rows.add(("DF003 reference station ID", "$station"));
    }
    final epoch = sys == "GLONASS" ? _bits(pb, 51, 27) : _bits(pb, 48, 30);
    if (epoch != null) {
      rows.add((sys == "GLONASS" ? "DF034 epoch time" : "epoch time", "$epoch ms"));
    }
    final multi = _bits(pb, 78, 1);
    if (multi != null) {
      rows.add(("DF393 multiple message", "$multi"));
    }
    final satHi = _bits(pb, 97, 32), satLo = _bits(pb, 129, 32);
    final sigMask = _bits(pb, 161, 32);
    if (satHi != null && satLo != null) {
      final sats = <int>[
        for (var i = 0; i < 32; i++)
          if ((satHi >> (31 - i)) & 1 == 1) i + 1,
        for (var i = 0; i < 32; i++)
          if ((satLo >> (31 - i)) & 1 == 1) i + 33,
      ];
      rows.add(("MSM$kind $sys", tr("{n} satellites", {"n": sats.length})));
      rows.add(("DF394 satellites", sats.join(" ")));
      if (sigMask != null) {
        final sigs = [
          for (var i = 0; i < 32; i++)
            if ((sigMask >> (31 - i)) & 1 == 1) i + 1,
        ];
        rows.add(("DF395 signals", "${sigs.length}: ${sigs.join(" ")}"));
        final nCell = sats.length * sigs.length;
        if (nCell <= 64) {
          var cells = 0;
          var ok = true;
          for (var k = 0; k < nCell; k += 32) {
            final w = math.min(32, nCell - k);
            final v = _bits(pb, 193 + k, w);
            if (v == null) {
              ok = false;
              break;
            }
            cells += _popcount(v);
          }
          if (ok) {
            rows.add(("DF396 cells", "$cells"));
          }
        }
      }
    }
  } else if (type == 1005 || type == 1006) {
    if (station != null) {
      rows.add(("DF003 reference station ID", "$station"));
    }
    final itrf = _bits(pb, 48, 6);
    final x = _sbits(pb, 58, 38), y = _sbits(pb, 98, 38), z = _sbits(pb, 138, 38);
    if (itrf != null) {
      rows.add(("DF021 ITRF realization year", "$itrf"));
    }
    if (x != null && y != null && z != null) {
      rows.add(("DF025 ECEF X", "${(x / 1e4).toStringAsFixed(4)} m"));
      rows.add(("DF026 ECEF Y", "${(y / 1e4).toStringAsFixed(4)} m"));
      rows.add(("DF027 ECEF Z", "${(z / 1e4).toStringAsFixed(4)} m"));
    }
    if (type == 1006) {
      final h = _bits(pb, 176, 16);
      if (h != null) {
        rows.add(("DF028 antenna height", "${(h / 1e4).toStringAsFixed(4)} m"));
      }
    }
  } else if ((type >= 1001 && type <= 1013) || type == 1033 || type == 1230) {
    if (station != null) {
      rows.add(("DF003 reference station ID", "$station"));
    }
  } else {
    notes.add(tr("Fields of this message are not decoded here; its bytes are on the line."));
  }
  final title = msm != null ? "RTCM3 $type (MSM${msm.$2} ${msm.$1})" : "RTCM3 $type";
  return RxDecoded(title, rows, notes);
}

/// The decoded fields of a ubx / rtcm line; null for other kinds or text that is not a frame.
RxDecoded? rxDecode(String kind, String text) {
  if (kind != "ubx" && kind != "rtcm") {
    return null;
  }
  final hb = hexBytes(text);
  if (hb == null) {
    return null;
  }
  final (b, more) = hb;
  return kind == "ubx" ? decodeUbx(b, more) : decodeRtcm(b, more);
}
