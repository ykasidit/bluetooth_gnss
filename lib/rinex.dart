// RINEX 3.04 observation file from the u-blox raw measurements in a recording's raw receiver
// data file (WP18). Pure: bytes in, text out; no widgets, no IO, no clock (the creation time is
// given). The isolate job that reads and writes the files is rinex_export.dart.
//
// Sources:
// - RINEX The Receiver Independent Exchange Format, Version 3.04 (IGS / RTCM-SC104, 23 Nov
//   2018), Appendix Tables A1-A3 (header records, epoch and observation records), section 5.1
//   and Tables 4-10 (observation codes), section 9.1 (SYS / PHASE SHIFT left blank when the
//   alignment is unknown).
// - u-blox ZED-F9P Interface Description (UBX-18010854): UBX-RXM-RAWX (class 0x02, id 0x15:
//   rcvTow R8, week U2, leapS I1, numMeas U1, recStat X1, 3 reserved; then 32 bytes per
//   measurement: prMes R8, cpMes R8, doMes R4, gnssId U1, svId U1, sigId U1, freqId U1,
//   locktime U2 ms, cno U1 dBHz, prStdev, cpStdev, doStdev, trkStat X1 (bit 0 pseudorange
//   valid, bit 1 carrier phase valid, bit 2 half cycle valid, bit 3 half cycle subtracted),
//   reserved), little-endian, Fletcher-8 checksum; the GNSS and signal identifier table.
//
// Not written: a navigation file (the broadcast orbits from UBX-RXM-SFRBX need each system's
// subframe decoding and parity rules, not done here), the receiver clock offset, the approximate
// position (optional for moving platforms; and the file stays a list of measurements).
import 'dart:math' as math;
import 'dart:typed_data';

const int ubxSync1 = 0xB5, ubxSync2 = 0x62;
const int rawxClass = 0x02, rawxId = 0x15;
const int ubxMaxPayload = 16 + 32 * 255; // the largest RAWX; anything longer is not a frame start

/// One UBX frame.
class UbxFrame {
  final int cls, id;
  final Uint8List payload;
  const UbxFrame(this.cls, this.id, this.payload);
}

/// Incremental UBX framer over a byte stream with other data between frames (NMEA text, the
/// recording's marker lines). The buffer holds at most one frame.
class UbxScan {
  final BytesBuilder _buf = BytesBuilder(copy: false);
  Uint8List _pending = Uint8List(0);
  int badChecksum = 0;
  int frames = 0;
}

int _u16(Uint8List b, int o) => b[o] | (b[o + 1] << 8);

/// Frames completed by [chunk]; bytes of a frame not yet complete wait in [s].
List<UbxFrame> ubxFeed(UbxScan s, List<int> chunk) {
  s._buf.add(s._pending);
  s._buf.add(chunk);
  final b = s._buf.takeBytes();
  final out = <UbxFrame>[];
  var i = 0;
  while (i < b.length) {
    if (b[i] != ubxSync1) {
      i++;
      continue;
    }
    if (i + 6 > b.length) {
      break; // the header is not complete yet
    }
    if (b[i + 1] != ubxSync2) {
      i++;
      continue;
    }
    final len = _u16(b, i + 4);
    if (len > ubxMaxPayload) {
      i++;
      continue;
    }
    if (i + 8 + len > b.length) {
      break;
    }
    var a = 0, c = 0;
    for (var k = i + 2; k < i + 6 + len; k++) {
      a = (a + b[k]) & 0xff;
      c = (c + a) & 0xff;
    }
    if (a != b[i + 6 + len] || c != b[i + 7 + len]) {
      s.badChecksum++;
      i++;
      continue;
    }
    out.add(UbxFrame(b[i + 2], b[i + 3], Uint8List.sublistView(b, i + 6, i + 6 + len)));
    s.frames++;
    i += 8 + len;
  }
  s._pending = Uint8List.fromList(Uint8List.sublistView(b, math.min(i, b.length)));
  return out;
}

class RawxMeas {
  final double pr, cp, dopp;
  final int gnssId, svId, sigId, freqId, lockMs, cno, trk;
  const RawxMeas(this.pr, this.cp, this.dopp, this.gnssId, this.svId, this.sigId, this.freqId, this.lockMs, this.cno, this.trk);
  bool get prValid => trk & 1 != 0;
  bool get cpValid => trk & 2 != 0;
  bool get halfCycValid => trk & 4 != 0;
}

class RawxEpoch {
  final double tow;
  final int week, leapS, recStat;
  final List<RawxMeas> meas;
  const RawxEpoch(this.tow, this.week, this.leapS, this.recStat, this.meas);
}

/// The RAWX payload; null when its length does not match numMeas or the time is not usable.
RawxEpoch? rawxDecode(Uint8List p) {
  if (p.length < 16) {
    return null;
  }
  final bd = ByteData.sublistView(p);
  final n = p[11];
  if (p.length != 16 + 32 * n) {
    return null;
  }
  final tow = bd.getFloat64(0, Endian.little);
  final week = bd.getUint16(8, Endian.little);
  if (!tow.isFinite || tow < 0 || tow >= 604800 || week == 0) {
    return null;
  }
  final m = <RawxMeas>[];
  for (var k = 0; k < n; k++) {
    final o = 16 + 32 * k;
    m.add(RawxMeas(bd.getFloat64(o, Endian.little), bd.getFloat64(o + 8, Endian.little), bd.getFloat32(o + 16, Endian.little), p[o + 20], p[o + 21],
        p[o + 22], p[o + 23], bd.getUint16(o + 24, Endian.little), p[o + 26], p[o + 30]));
  }
  return RawxEpoch(tow, week, bd.getInt8(10), p[12], m);
}

/// The RINEX satellite system letter of a u-blox gnssId; null for IMES and unknown ids.
String? rinexSys(int gnssId) => switch (gnssId) {
      0 => "G",
      1 => "S",
      2 => "E",
      3 => "C",
      5 => "J",
      6 => "R",
      7 => "I",
      _ => null,
    };

/// The RINEX 3.04 band + attribute of a u-blox signal; null when not known here.
String? rinexCode(int gnssId, int sigId) => switch ((gnssId, sigId)) {
      (0, 0) => "1C", // GPS L1C/A
      (0, 3) => "2L", // L2 CL
      (0, 4) => "2S", // L2 CM
      (0, 6) => "5I",
      (0, 7) => "5Q",
      (1, 0) => "1C", // SBAS L1C/A
      (2, 0) => "1C", // Galileo E1 C
      (2, 1) => "1B", // E1 B
      (2, 3) => "5I", // E5a
      (2, 4) => "5Q",
      (2, 5) => "7I", // E5b
      (2, 6) => "7Q",
      (2, 8) => "6B", // E6
      (2, 9) => "6C",
      (3, 0) || (3, 1) => "2I", // BeiDou B1I D1 / D2
      (3, 2) || (3, 3) => "7I", // B2I
      (3, 4) || (3, 10) => "6I", // B3I
      (3, 5) => "1P", // B1C pilot
      (3, 6) => "1D", // B1C data
      (3, 7) => "5P", // B2a pilot
      (3, 8) => "5D", // B2a data
      (5, 0) => "1C", // QZSS L1C/A
      (5, 1) => "1Z", // L1S
      (5, 4) => "2S",
      (5, 5) => "2L",
      (5, 8) => "5I",
      (5, 9) => "5Q",
      (6, 0) => "1C", // GLONASS L1OF
      (6, 2) => "2C", // L2OF
      (7, 0) => "5A", // NavIC L5 A
      _ => null,
    };

/// "G05" and so on; null when the number does not fit a RINEX satellite number.
String? rinexSat(int gnssId, int svId) {
  final s = rinexSys(gnssId);
  if (s == null) {
    return null;
  }
  final n = s == "S" ? svId - 100 : svId; // SBAS PRN 120-158 = S20-S58
  if (n < 1 || n > 99) {
    return null;
  }
  return "$s${n.toString().padLeft(2, "0")}";
}

const List<String> _sysOrder = ["G", "R", "E", "C", "J", "I", "S"];

/// What the first pass learns; the header is written from it.
class RinexScan {
  final Map<String, Set<String>> codes = {}; // system -> signal codes seen
  final Map<int, int> gloK = {}; // GLONASS slot -> frequency number
  RawxEpoch? first, last;
  int epochs = 0, badEpochs = 0, unknownSignals = 0;
}

void rinexScanEpoch(RinexScan s, RawxEpoch e) {
  var any = false;
  for (final m in e.meas) {
    final sat = rinexSat(m.gnssId, m.svId);
    final code = rinexCode(m.gnssId, m.sigId);
    if (sat == null || code == null) {
      s.unknownSignals++;
      continue;
    }
    any = true;
    s.codes.putIfAbsent(sat[0], () => <String>{}).add(code);
    if (m.gnssId == 6 && m.freqId <= 13) {
      s.gloK[m.svId] = m.freqId - 7;
    }
  }
  if (!any) {
    return;
  }
  if (s.last != null && _secs(e) <= _secs(s.last!)) {
    return; // the second pass skips it too
  }
  s.first ??= e;
  s.last = e;
  s.epochs++;
}

double _secs(RawxEpoch e) => e.week * 604800.0 + e.tow;

/// The observation types of a system, in header order: per signal C, L, D, S.
List<String> rinexTypes(RinexScan s, String sys) {
  final codes = (s.codes[sys] ?? const <String>{}).toList()..sort();
  return [for (final c in codes) for (final t in const ["C", "L", "D", "S"]) "$t$c"];
}

String _line(String content, String label) => "${content.padRight(60).substring(0, 60)}$label\n";

String _i(int v, int w) => v.toString().padLeft(w);

/// Calendar GPS time of an epoch: (y, mo, d, h, mi, whole seconds, 1e-7 s units).
(int, int, int, int, int, int, int) rinexTime(int week, double tow) {
  var whole = tow.floor();
  var frac = ((tow - whole) * 1e7).round();
  if (frac >= 10000000) {
    whole += 1;
    frac -= 10000000;
  }
  final t = DateTime.utc(1980, 1, 6).add(Duration(seconds: week * 604800 + whole));
  return (t.year, t.month, t.day, t.hour, t.minute, t.second, frac);
}

String _secField(int sec, int frac, int width) => "$sec.${frac.toString().padLeft(7, "0")}".padLeft(width);

String _two(int v) => v.toString().padLeft(2, "0");

/// The header, from the first pass; [created] is the file's creation time (UTC).
String rinexHeader(RinexScan s, DateTime created) {
  final systems = [for (final y in _sysOrder) if (s.codes.containsKey(y)) y];
  final b = StringBuffer();
  b.write(_line("${"3.04".padLeft(9)}${" " * 11}${"OBSERVATION DATA".padRight(20)}${systems.length == 1 ? systems.first : "M"}", "RINEX VERSION / TYPE"));
  final c = created.toUtc();
  b.write(_line("${"Bluetooth GNSS".padRight(20)}${"".padRight(20)}${c.year}${_two(c.month)}${_two(c.day)} ${_two(c.hour)}${_two(c.minute)}${_two(c.second)} UTC",
      "PGM / RUN BY / DATE"));
  b.write(_line("FROM UBX-RXM-RAWX IN THE RAW RECEIVER DATA FILE", "COMMENT"));
  b.write(_line("MARKER TYPE NOT KNOWN: THE RECEIVER MAY HAVE BEEN MOVING", "COMMENT"));
  b.write(_line("UNKNOWN", "MARKER NAME"));
  b.write(_line("", "OBSERVER / AGENCY"));
  b.write(_line("", "REC # / TYPE / VERS"));
  b.write(_line("", "ANT # / TYPE"));
  b.write(_line("${"0.0000".padLeft(14)}${"0.0000".padLeft(14)}${"0.0000".padLeft(14)}", "ANTENNA: DELTA H/E/N"));
  for (final y in systems) {
    final t = rinexTypes(s, y);
    for (var k = 0; k < t.length; k += 13) {
      final part = t.sublist(k, math.min(k + 13, t.length)).map((x) => " $x").join();
      b.write(_line(k == 0 ? "$y  ${_i(t.length, 3)}$part" : "      $part", "SYS / # / OBS TYPES"));
    }
  }
  b.write(_line("DBHZ", "SIGNAL STRENGTH UNIT"));
  for (final (e, label) in [(s.first, "TIME OF FIRST OBS"), (s.last, "TIME OF LAST OBS")]) {
    if (e == null) {
      continue;
    }
    final (y, mo, d, h, mi, sec, frac) = rinexTime(e.week, e.tow);
    b.write(_line("${_i(y, 6)}${_i(mo, 6)}${_i(d, 6)}${_i(h, 6)}${_i(mi, 6)}${_secField(sec, frac, 13)}     GPS", label));
  }
  for (final y in systems) {
    b.write(_line(y, "SYS / PHASE SHIFT")); // alignment not known: code and values left blank (9.1)
  }
  final slots = s.gloK.keys.toList()..sort();
  if (slots.isEmpty) {
    b.write(_line(_i(0, 3), "GLONASS SLOT / FRQ #"));
  }
  for (var k = 0; k < slots.length; k += 8) {
    final part = [for (final n in slots.sublist(k, math.min(k + 8, slots.length))) "R${_two(n)} ${_i(s.gloK[n]!, 2)} "].join();
    b.write(_line(k == 0 ? "${_i(slots.length, 3)} $part" : "    $part", "GLONASS SLOT / FRQ #"));
  }
  b.write(_line("", "GLONASS COD/PHS/BIS")); // not known: blank
  b.write(_line("", "END OF HEADER"));
  return b.toString();
}

/// What the second pass carries from one epoch to the next.
class RinexWrite {
  final Map<String, int> lastLock = {}; // "G05 1C" -> lock time (ms)
  RawxEpoch? last;
  int epochs = 0, skipped = 0, phaseClipped = 0;
}

String _obs(double? v, int lli, int ssi) {
  if (v == null || !v.isFinite || v.abs() >= 1e9) {
    return " " * 16;
  }
  return "${v.toStringAsFixed(3).padLeft(14)}${lli == 0 ? " " : "$lli"}${ssi == 0 ? " " : "$ssi"}";
}

/// SSI from C/N0 in dBHz (RINEX 3.04 section 5.7: MIN(MAX(INT(sn/6),1),9)); 0 = not measured.
int rinexSsi(int cno) => cno <= 0 ? 0 : (cno ~/ 6).clamp(1, 9);

/// One epoch's records; "" when it carries nothing known or is not after the last one written.
String rinexEpoch(RinexWrite w, RinexScan s, RawxEpoch e) {
  if (w.last != null && _secs(e) <= _secs(w.last!)) {
    w.skipped++;
    return "";
  }
  final bySat = <String, Map<String, RawxMeas>>{};
  for (final m in e.meas) {
    final sat = rinexSat(m.gnssId, m.svId);
    final code = rinexCode(m.gnssId, m.sigId);
    if (sat == null || code == null) {
      continue;
    }
    bySat.putIfAbsent(sat, () => {})[code] = m;
  }
  if (bySat.isEmpty) {
    return "";
  }
  w.last = e;
  w.epochs++;
  final sats = bySat.keys.toList()..sort((a, b) => _sysOrder.indexOf(a[0]) != _sysOrder.indexOf(b[0]) ? _sysOrder.indexOf(a[0]) - _sysOrder.indexOf(b[0]) : a.compareTo(b));
  final (y, mo, d, h, mi, sec, frac) = rinexTime(e.week, e.tow);
  final b = StringBuffer("> $y ${_two(mo)} ${_two(d)} ${_two(h)} ${_two(mi)}${_secField(sec, frac, 11)}  0${_i(sats.length, 3)}\n");
  for (final sat in sats) {
    final ms = bySat[sat]!;
    final line = StringBuffer(sat);
    for (final t in rinexTypes(s, sat[0])) {
      final m = ms[t.substring(1)];
      if (m == null) {
        line.write(" " * 16);
        continue;
      }
      final ssi = rinexSsi(m.cno);
      switch (t[0]) {
        case "C":
          line.write(_obs(m.prValid ? m.pr : null, 0, ssi));
        case "L":
          var lli = 0;
          final key = "$sat ${t.substring(1)}";
          final prev = w.lastLock[key];
          if (m.cpValid) {
            if (prev != null && m.lockMs < prev) {
              lli |= 1; // lock time went back: cycle slip possible
            }
            if (!m.halfCycValid) {
              lli |= 2;
            }
            w.lastLock[key] = m.lockMs;
          } else {
            w.lastLock.remove(key);
          }
          var v = m.cpValid && m.cp.isFinite ? m.cp : null;
          if (v != null && v.abs() >= 1e9) {
            // Table A3: clip into the F14.3 range by adding or subtracting 10**9, set LLI bit 0
            v = v.remainder(1e9);
            lli |= 1;
            w.phaseClipped++;
          }
          line.write(_obs(v, lli, ssi));
        case "D":
          line.write(_obs(m.dopp, 0, ssi));
        default:
          line.write(_obs(m.cno.toDouble(), 0, 0));
      }
    }
    b.write("${line.toString().trimRight()}\n");
  }
  return b.toString();
}
