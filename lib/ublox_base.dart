// u-blox base station setup and reading settings back (WP17, experimental feature
// "ublox_base"). Pure: frames, plans and the decoding of answers; no IO, clock or channel.
// The card (ublox_base_view.dart) sends through the Receiver data page's path (rxSend, kind
// "ublox_base", refused by the service while the feature is off) and reads the answers from
// the same tap. Answers are read only up to the tap's 64 shown bytes (rx_frames.HEX_MAX), so
// every poll here is sized to be answered within them.
//
// Sources followed (u-blox interface descriptions; key ids and message layouts checked
// against pyubx2 1.4.2, BSD-3, ubxtypes_configdb.py / ubxtypes_get.py / ubxtypes_poll.py):
// - Legacy (protocol < 27, M8 time / high precision receivers): "u-blox 8 / u-blox M8 Receiver
//   description including protocol specification" (UBX-13003221): UBX-CFG-TMODE3 (0x06 0x71,
//   40 bytes: version, reserved, flags (bits 0-7 mode 0 disabled / 1 survey-in / 2 fixed, bit 8
//   lla), ecefXOrLat I4 (1e-7 deg), ecefYOrLon I4, ecefZOrAlt I4 (cm), three HP I1 (1e-9 deg /
//   0.1 mm), reserved, fixedPosAcc U4 (0.1 mm), svinMinDur U4 (s), svinAccLimit U4 (0.1 mm),
//   8 reserved), UBX-CFG-MSG for RTCM 3 (class 0xF5: 1005 0x05, 1074 0x4A, 1084 0x54, 1094 0x5E,
//   1124 0x7C, 1230 0xE6) and RXM-RAWX (0x02 0x15) / RXM-SFRBX (0x02 0x13); the poll of
//   CFG-MSG (2 bytes) answered with 8 bytes (rate per port: I2C, UART1, UART2, USB, SPI, -),
//   the poll of CFG-RATE answered with 6 bytes, the poll of CFG-TMODE3 with its 40 bytes.
//   Receivers before the time / high precision M8 (u-blox 6, 7, plain M8) have no TMODE3 and
//   answer NAK.
// - Generation 9 and later (protocol >= 27): "ZED-F9P Interface Description" (UBX-18010854):
//   CFG-TMODE-* keys (MODE 0x20030001, POS_TYPE 0x20030002, LAT 0x40030009, LON 0x4003000A,
//   HEIGHT 0x4003000B, LAT_HP 0x2003000C, LON_HP 0x2003000D, HEIGHT_HP 0x2003000E,
//   FIXED_POS_ACC 0x4003000F, SVIN_MIN_DUR 0x40030010, SVIN_ACC_LIMIT 0x40030011),
//   CFG-MSGOUT-RTCM_3X_TYPExxxx / RXM_RAWX / RXM_SFRBX per port (UART1, UART2, USB), and
//   UBX-CFG-VALGET (0x06 0x8B poll: version 0, layer, position U2, keys; answer: version 1,
//   layer, position, then key + value pairs).
// - UBX-NAV-SVIN (0x01 0x3B, 40 bytes): version, 3 reserved, iTOW, dur (s), meanX/Y/Z I4,
//   three HP I1, reserved, meanAcc U4 (0.1 mm), obs U4, valid U1, active U1, 2 reserved.
// A typed fixed position goes into the frame and onto the screen only; never into a pref or
// the trace (ubxLogText names messages and sizes).
import 'dart:typed_data';

import 'l10n.dart';
import 'rx_data_logic.dart';
import 'ublox_cfg.dart';

const int idCfgTmode3 = 0x71, idCfgValget = 0x8b;
const int clsNav = 0x01, idNavSvin = 0x3b;
const int clsRxm = 0x02, idRxmRawx = 0x15, idRxmSfrbx = 0x13;
const int clsRtcm3 = 0xf5;

// Gen 9 keys
const int keyTmodeMode = 0x20030001, keyTmodePosType = 0x20030002;
const int keyTmodeLat = 0x40030009, keyTmodeLon = 0x4003000a, keyTmodeHeight = 0x4003000b;
const int keyTmodeLatHp = 0x2003000c, keyTmodeLonHp = 0x2003000d, keyTmodeHeightHp = 0x2003000e;
const int keyTmodeFixedPosAcc = 0x4003000f, keyTmodeSvinMinDur = 0x40030010, keyTmodeSvinAccLimit = 0x40030011;

/// Base modes (legacy flags bits 0-7, Gen 9 CFG-TMODE-MODE).
const int tmodeOff = 0, tmodeSurveyIn = 1, tmodeFixed = 2;

/// An output message of the base: its legacy class / id and its Gen 9 keys per port.
class UbxOut {
  final String name;
  final int cls, msgId;
  final Map<UbxPort, int> keys;
  const UbxOut(this.name, this.cls, this.msgId, this.keys);
}

Map<UbxPort, int> _ports(int uart1) => {UbxPort.uart1: uart1, UbxPort.uart2: uart1 + 1, UbxPort.usb: uart1 + 2};

/// RTCM 3 a base sends: station position (1005), MSM4 GPS / GLONASS / Galileo / BeiDou, and
/// the GLONASS code-phase biases (1230).
final List<UbxOut> ubxBaseRtcm = [
  UbxOut("RTCM 1005", clsRtcm3, 0x05, _ports(0x209102be)),
  UbxOut("RTCM 1074", clsRtcm3, 0x4a, _ports(0x2091035f)),
  UbxOut("RTCM 1084", clsRtcm3, 0x54, _ports(0x20910364)),
  UbxOut("RTCM 1094", clsRtcm3, 0x5e, _ports(0x20910369)),
  UbxOut("RTCM 1124", clsRtcm3, 0x7c, _ports(0x2091036e)),
  UbxOut("RTCM 1230", clsRtcm3, 0xe6, _ports(0x20910304)),
];

/// Raw measurements for post-processing.
final List<UbxOut> ubxRawOut = [
  UbxOut("RXM-RAWX", clsRxm, idRxmRawx, _ports(0x209102a5)),
  UbxOut("RXM-SFRBX", clsRxm, idRxmSfrbx, _ports(0x20910232)),
];

// ---- limits of what the card offers ----

const int svinMinDurMinS = 10, svinMinDurMaxS = 7 * 24 * 3600;
const double svinAccMinM = 0.01, svinAccMaxM = 100;
const double fixedAccMinM = 0.0001, fixedAccMaxM = 100;
const double heightMinM = -1000, heightMaxM = 10000;

/// Metres to the 0.1 mm units of the accuracy fields, or null outside [min]..[max].
int? _tenthMm(double m, double min, double max) {
  if (!m.isFinite || m < min || m > max) {
    return null;
  }
  return (m * 10000).round();
}

/// A value of [deg] degrees split as the interface wants it: 1e-7 degrees plus 1e-9 degrees
/// (-99..99, the same sign), as (main, hp).
(int, int) degSplit(double deg) {
  final e9 = (deg * 1e9).round();
  final main = e9 ~/ 100; // truncates toward zero: the rest keeps the sign
  return (main, e9 - main * 100);
}

/// A height in metres as cm plus 0.1 mm (-99..99, the same sign), as (cm, hp).
(int, int) heightSplit(double m) {
  final t = (m * 10000).round(); // 0.1 mm
  final cm = t ~/ 100;
  return (cm, t - cm * 100);
}

/// A typed fixed base position, checked.
class UbxBasePos {
  final double lat, lon, heightM, accM;
  const UbxBasePos(this.lat, this.lon, this.heightM, this.accM);
}

/// The fields of the Fixed position form; null when one is not a number in range. Height is
/// above the ellipsoid (what TMODE3 takes in LLA mode).
UbxBasePos? ubxBasePosOf(String lat, String lon, String h, String acc) {
  double? n(String s) {
    // ASCII blanks only: Dart's trim() also takes a no-break or full-width space
    final m = RegExp(r'^ *([+-]?[0-9]+(\.[0-9]+)?) *$').firstMatch(s);
    return m == null ? null : double.tryParse(m.group(1)!);
  }

  final la = n(lat), lo = n(lon), he = n(h), ac = n(acc);
  if (la == null || lo == null || he == null || ac == null) {
    return null;
  }
  if (la < -90 || la > 90 || lo < -180 || lo > 180 || he < heightMinM || he > heightMaxM || ac < fixedAccMinM || ac > fixedAccMaxM) {
    return null;
  }
  return UbxBasePos(la, lo, he, ac);
}

void _u32(List<int> p, int v) {
  for (var i = 0; i < 4; i++) {
    p.add((v >> (8 * i)) & 0xff);
  }
}

/// UBX-CFG-TMODE3 (legacy): [mode] with the LLA position (fixed) and the survey-in limits.
Uint8List? cfgTmode3({required int mode, UbxBasePos? pos, int svinMinDurS = 0, double svinAccM = 0}) {
  if (mode < tmodeOff || mode > tmodeFixed || (mode == tmodeFixed && pos == null)) {
    return null;
  }
  int acc = 0, limit = 0, dur = 0;
  if (mode == tmodeSurveyIn) {
    final l = _tenthMm(svinAccM, svinAccMinM, svinAccMaxM);
    if (l == null || svinMinDurS < svinMinDurMinS || svinMinDurS > svinMinDurMaxS) {
      return null;
    }
    limit = l;
    dur = svinMinDurS;
  }
  var lat = (0, 0), lon = (0, 0), h = (0, 0);
  if (mode == tmodeFixed) {
    final a = _tenthMm(pos!.accM, fixedAccMinM, fixedAccMaxM);
    if (a == null) {
      return null;
    }
    acc = a;
    lat = degSplit(pos.lat);
    lon = degSplit(pos.lon);
    h = heightSplit(pos.heightM);
  }
  final flags = mode | (mode == tmodeFixed ? 0x100 : 0);
  final p = <int>[0, 0, flags & 0xff, flags >> 8];
  _u32(p, lat.$1);
  _u32(p, lon.$1);
  _u32(p, h.$1);
  p.addAll([lat.$2 & 0xff, lon.$2 & 0xff, h.$2 & 0xff, 0]);
  _u32(p, acc);
  _u32(p, dur);
  _u32(p, limit);
  p.addAll(List.filled(8, 0));
  return ubxFrame(clsCfg, idCfgTmode3, p);
}

/// The CFG-VALSET pairs of a base mode (Gen 9). Signed values as their two's complement.
List<UbxKv>? tmodeKeys({required int mode, UbxBasePos? pos, int svinMinDurS = 0, double svinAccM = 0}) {
  switch (mode) {
    case tmodeOff:
      return const [UbxKv(keyTmodeMode, tmodeOff)];
    case tmodeSurveyIn:
      final l = _tenthMm(svinAccM, svinAccMinM, svinAccMaxM);
      if (l == null || svinMinDurS < svinMinDurMinS || svinMinDurS > svinMinDurMaxS) {
        return null;
      }
      return [const UbxKv(keyTmodeMode, tmodeSurveyIn), UbxKv(keyTmodeSvinMinDur, svinMinDurS), UbxKv(keyTmodeSvinAccLimit, l)];
    case tmodeFixed:
      if (pos == null) {
        return null;
      }
      final a = _tenthMm(pos.accM, fixedAccMinM, fixedAccMaxM);
      if (a == null) {
        return null;
      }
      final lat = degSplit(pos.lat), lon = degSplit(pos.lon), h = heightSplit(pos.heightM);
      return [
        const UbxKv(keyTmodeMode, tmodeFixed),
        const UbxKv(keyTmodePosType, 1), // LLA
        UbxKv(keyTmodeLat, lat.$1 & 0xffffffff),
        UbxKv(keyTmodeLon, lon.$1 & 0xffffffff),
        UbxKv(keyTmodeHeight, h.$1 & 0xffffffff),
        UbxKv(keyTmodeLatHp, lat.$2 & 0xff),
        UbxKv(keyTmodeLonHp, lon.$2 & 0xff),
        UbxKv(keyTmodeHeightHp, h.$2 & 0xff),
        UbxKv(keyTmodeFixedPosAcc, a),
      ];
    default:
      return null;
  }
}

String get _ramNote => tr("The change is made in the receiver's working memory: it is lost at power off unless you save to the receiver's flash.");

/// Survey-in: the receiver averages its own position for at least [minDurS] seconds and until
/// its accuracy is within [accM], then sends corrections from that position.
UbxPlan? ubxPlanSurveyIn(UbxGen gen, int minDurS, double accM) {
  final title = tr("Start survey-in");
  final detail = tr("The receiver averages its own position for at least {s} s and until it is within {m} m, then uses it as the base position. {ramNote}",
      {"s": minDurS, "m": accM, "ramNote": _ramNote});
  switch (gen) {
    case UbxGen.legacy:
      final f = cfgTmode3(mode: tmodeSurveyIn, svinMinDurS: minDurS, svinAccM: accM);
      return f == null ? null : UbxPlan(title, "UBX-CFG-TMODE3: $detail", [UbxCmd("CFG-TMODE3", f, clsCfg, idCfgTmode3)]);
    case UbxGen.valset:
      final k = tmodeKeys(mode: tmodeSurveyIn, svinMinDurS: minDurS, svinAccM: accM);
      final f = k == null ? null : cfgValset(layerRam, k);
      return f == null ? null : UbxPlan(title, "UBX-CFG-VALSET (RAM): $detail", [UbxCmd("CFG-VALSET", f, clsCfg, idCfgValset)]);
    case UbxGen.unknown:
      return null;
  }
}

/// Fixed base: the typed position is the base position.
UbxPlan? ubxPlanFixed(UbxGen gen, UbxBasePos pos) {
  final title = tr("Use the fixed position");
  final detail = tr("The receiver takes the typed position (latitude, longitude, height above the ellipsoid) as its own, with the stated accuracy, and sends corrections from it. A wrong position shifts every rover that uses these corrections by the same error. {ramNote}",
      {"ramNote": _ramNote});
  switch (gen) {
    case UbxGen.legacy:
      final f = cfgTmode3(mode: tmodeFixed, pos: pos);
      return f == null ? null : UbxPlan(title, "UBX-CFG-TMODE3: $detail", [UbxCmd("CFG-TMODE3", f, clsCfg, idCfgTmode3)]);
    case UbxGen.valset:
      final k = tmodeKeys(mode: tmodeFixed, pos: pos);
      final f = k == null ? null : cfgValset(layerRam, k);
      return f == null ? null : UbxPlan(title, "UBX-CFG-VALSET (RAM): $detail", [UbxCmd("CFG-VALSET", f, clsCfg, idCfgValset)]);
    case UbxGen.unknown:
      return null;
  }
}

/// Base mode off: the receiver is a rover again.
UbxPlan? ubxPlanBaseOff(UbxGen gen) {
  final title = tr("Turn base mode off");
  final detail = tr("The receiver works as a rover again (time mode disabled). {ramNote}", {"ramNote": _ramNote});
  switch (gen) {
    case UbxGen.legacy:
      return UbxPlan(title, "UBX-CFG-TMODE3: $detail", [UbxCmd("CFG-TMODE3", cfgTmode3(mode: tmodeOff)!, clsCfg, idCfgTmode3)]);
    case UbxGen.valset:
      return UbxPlan(title, "UBX-CFG-VALSET (RAM): $detail", [UbxCmd("CFG-VALSET", cfgValset(layerRam, tmodeKeys(mode: tmodeOff)!)!, clsCfg, idCfgValset)]);
    case UbxGen.unknown:
      return null;
  }
}

UbxPlan? _outPlan(UbxGen gen, List<UbxOut> msgs, bool on, UbxPort port, String title, String what) {
  final rate = on ? 1 : 0;
  final names = [for (final m in msgs) m.name].join(", ");
  switch (gen) {
    case UbxGen.legacy:
      return UbxPlan(
          title,
          tr("UBX-CFG-MSG: {names} {state}, on the port the phone is connected to. {what} {ramNote}",
              {"names": names, "state": on ? tr("every position") : tr("off"), "what": what, "ramNote": _ramNote}),
          [for (final m in msgs) UbxCmd("CFG-MSG ${m.name}", cfgMsgLegacy(m.cls, m.msgId, rate)!, clsCfg, idCfgMsg)]);
    case UbxGen.valset:
      return UbxPlan(
          title,
          tr("UBX-CFG-VALSET (RAM): {names} {state} on {port}. {what} {ramNote}",
              {"names": names, "state": on ? tr("every position") : tr("off"), "port": ubxPortLabels[port], "what": what, "ramNote": _ramNote}),
          [UbxCmd("CFG-VALSET", cfgValset(layerRam, [for (final m in msgs) UbxKv(m.keys[port]!, rate)])!, clsCfg, idCfgValset)]);
    case UbxGen.unknown:
      return null;
  }
}

/// RTCM 3 base output on or off.
UbxPlan? ubxPlanRtcm(UbxGen gen, bool on, UbxPort port) => _outPlan(gen, ubxBaseRtcm, on, port, on ? tr("RTCM output on") : tr("RTCM output off"),
    tr("The receiver sends these corrections only while it is a base (survey-in done or a fixed position)."));

/// Raw measurements (RAWX) and navigation data (SFRBX) on or off.
UbxPlan? ubxPlanRaw(UbxGen gen, bool on, UbxPort port) => _outPlan(gen, ubxRawOut, on, port, on ? tr("Raw data on") : tr("Raw data off"),
    tr("For post-processing: saved in the raw receiver log when it is on."));

// ---- answers ----

/// A whole UBX frame read from one tap line: (class, id, payload); null for any other line, a
/// frame the tap cut at its 64 shown bytes, or a wrong length or checksum.
(int, int, Uint8List)? ubxFrameOf(RxLine l) {
  if (l.kind != "ubx") {
    return null;
  }
  final parts = l.text.trim().split(RegExp(r'\s+'));
  if (parts.length < 8) {
    return null;
  }
  final b = <int>[];
  for (final p in parts) {
    final v = p.length == 2 ? int.tryParse(p, radix: 16) : null;
    if (v == null) {
      return null; // "... (+N bytes)" of a cut frame lands here too
    }
    b.add(v);
  }
  if (b[0] != 0xb5 || b[1] != 0x62) {
    return null;
  }
  final n = b[4] | (b[5] << 8);
  if (b.length != n + 8) {
    return null;
  }
  final ck = ubxChecksum(b.sublist(2, 6 + n));
  if (ck[0] != b[6 + n] || ck[1] != b[7 + n]) {
    return null;
  }
  return (b[2], b[3], Uint8List.fromList(b.sublist(6, 6 + n)));
}

/// A question to the receiver: the poll frame and how its answer is recognised.
class UbxQuery {
  final String name;
  final Uint8List poll;
  final int cls, id; // the answer's class and id (also what a NAK names)
  final bool Function(Uint8List payload) match;
  const UbxQuery(this.name, this.poll, this.cls, this.id, this.match);
}

/// Gen 9 keys asked per CFG-VALGET: each answer fits the tap's 64 shown bytes.
const int valgetKeysMax = 6;

/// UBX-CFG-VALGET poll of [keys] in RAM (layer 0); null for none, too many or a bad key.
Uint8List? cfgValgetPoll(List<int> keys) {
  if (keys.isEmpty || keys.length > valgetKeysMax) {
    return null;
  }
  final p = <int>[0, 0, 0, 0];
  for (final k in keys) {
    if (k < 0 || k > 0xffffffff || ubxKeyBytes(k) == null) {
      return null;
    }
    _u32(p, k);
  }
  return ubxFrame(clsCfg, idCfgValget, p);
}

/// A CFG-VALGET answer: key -> value (unsigned, as sent); null when it is not one.
Map<int, int>? decodeValget(Uint8List p) {
  if (p.length < 4 || p[0] != 1) {
    return null;
  }
  final out = <int, int>{};
  var i = 4;
  while (i < p.length) {
    if (i + 4 > p.length) {
      return null;
    }
    final k = p[i] | (p[i + 1] << 8) | (p[i + 2] << 16) | (p[i + 3] << 24);
    final n = ubxKeyBytes(k);
    if (n == null || i + 4 + n > p.length) {
      return null;
    }
    var v = 0;
    for (var j = 0; j < n; j++) {
      v |= p[i + 4 + j] << (8 * j);
    }
    out[k] = v;
    i += 4 + n;
  }
  return out;
}

int _u(Uint8List p, int at, int n) {
  var v = 0;
  for (var j = 0; j < n; j++) {
    v |= p[at + j] << (8 * j);
  }
  return v;
}

/// What a legacy CFG-TMODE3 answer says (the position is not kept: it is not shown).
class Tmode3 {
  final int mode;
  final bool lla;
  final int fixedPosAcc, svinMinDur, svinAccLimit; // 0.1 mm, s, 0.1 mm
  const Tmode3(this.mode, this.lla, this.fixedPosAcc, this.svinMinDur, this.svinAccLimit);
}

Tmode3? decodeTmode3(Uint8List p) {
  if (p.length != 40) {
    return null;
  }
  final flags = _u(p, 2, 2);
  return Tmode3(flags & 0xff, (flags & 0x100) != 0, _u(p, 20, 4), _u(p, 24, 4), _u(p, 28, 4));
}

/// The survey-in progress (UBX-NAV-SVIN).
class NavSvin {
  final int durS, meanAcc, obs; // s, 0.1 mm, observations
  final bool valid, active;
  const NavSvin(this.durS, this.meanAcc, this.obs, this.valid, this.active);
}

NavSvin? decodeNavSvin(Uint8List p) {
  if (p.length != 40) {
    return null;
  }
  return NavSvin(_u(p, 8, 4), _u(p, 28, 4), _u(p, 32, 4), p[36] == 1, p[37] == 1);
}

/// A legacy CFG-MSG poll answer: (class, id, rate on [port]).
(int, int, int)? decodeCfgMsg(Uint8List p, UbxPort port) {
  if (p.length != 8) {
    return null;
  }
  final at = switch (port) { UbxPort.uart1 => 3, UbxPort.uart2 => 4, UbxPort.usb => 5 };
  return (p[0], p[1], p[at]);
}

/// A legacy CFG-RATE answer: (measurement period ms, navigation rate).
(int, int)? decodeCfgRate(Uint8List p) => p.length == 6 ? (_u(p, 0, 2), _u(p, 2, 2)) : null;

/// The NAV-SVIN poll (both generations).
UbxQuery get navSvinQuery => UbxQuery("NAV-SVIN", ubxFrame(clsNav, idNavSvin, const []), clsNav, idNavSvin, (p) => p.length == 40);

/// The questions that read the base settings back. Gen 9: CFG-VALGET in groups; legacy:
/// CFG-RATE, CFG-TMODE3 and CFG-MSG of each output message.
List<UbxQuery> ubxReadbackQueries(UbxGen gen, UbxPort port) {
  switch (gen) {
    case UbxGen.valset:
      final groups = <List<int>>[
        [keyTmodeMode, keyTmodeSvinMinDur, keyTmodeSvinAccLimit, keyTmodeFixedPosAcc, keyRateMeas],
        [for (final m in ubxBaseRtcm) m.keys[port]!],
        [for (final m in ubxRawOut) m.keys[port]!],
      ];
      return [
        for (final g in groups) UbxQuery("CFG-VALGET", cfgValgetPoll(g)!, clsCfg, idCfgValget, (p) => decodeValget(p)?.keys.toSet().containsAll(g) == true)
      ];
    case UbxGen.legacy:
      return [
        UbxQuery("CFG-RATE", ubxFrame(clsCfg, idCfgRate, const []), clsCfg, idCfgRate, (p) => p.length == 6),
        UbxQuery("CFG-TMODE3", ubxFrame(clsCfg, idCfgTmode3, const []), clsCfg, idCfgTmode3, (p) => p.length == 40),
        for (final m in [...ubxBaseRtcm, ...ubxRawOut])
          UbxQuery("CFG-MSG ${m.name}", ubxFrame(clsCfg, idCfgMsg, [m.cls, m.msgId]), clsCfg, idCfgMsg, (p) => p.length == 8 && p[0] == m.cls && p[1] == m.msgId),
      ];
    case UbxGen.unknown:
      return const [];
  }
}

/// The answer to [q] among [lines]: its payload, or "nak" when the receiver refused the poll.
/// Null when neither came yet.
Object? ubxQueryAnswer(List<RxLine> lines, UbxQuery q) {
  for (final l in lines) {
    final f = ubxFrameOf(l);
    if (f != null && f.$1 == q.cls && f.$2 == q.id && q.match(f.$3)) {
      return f.$3;
    }
    final a = ubxAckOf(l);
    if (a != null && !a.ack && a.cls == q.cls && a.id == q.id) {
      return "nak";
    }
  }
  return null;
}

/// What was read back, as shown on the card.
class UbxReadback {
  int? mode, svinMinDurS, svinAccLimit, fixedAcc, measRateMs;
  final Map<String, int> rates = {}; // message name -> rate on the port
  int refused = 0, unanswered = 0;
}

/// Puts one answer (a payload from [ubxQueryAnswer]) of [q] into [r].
void ubxReadbackAdd(UbxReadback r, UbxGen gen, UbxPort port, UbxQuery q, Object? answer) {
  if (answer == "nak") {
    r.refused++;
    return;
  }
  if (answer is! Uint8List) {
    r.unanswered++;
    return;
  }
  if (gen == UbxGen.valset) {
    final m = decodeValget(answer) ?? const {};
    r.mode = m[keyTmodeMode] ?? r.mode;
    r.svinMinDurS = m[keyTmodeSvinMinDur] ?? r.svinMinDurS;
    r.svinAccLimit = m[keyTmodeSvinAccLimit] ?? r.svinAccLimit;
    r.fixedAcc = m[keyTmodeFixedPosAcc] ?? r.fixedAcc;
    r.measRateMs = m[keyRateMeas] ?? r.measRateMs;
    for (final o in [...ubxBaseRtcm, ...ubxRawOut]) {
      final v = m[o.keys[port]];
      if (v != null) {
        r.rates[o.name] = v;
      }
    }
    return;
  }
  if (q.id == idCfgRate) {
    r.measRateMs = decodeCfgRate(answer)?.$1;
  } else if (q.id == idCfgTmode3) {
    final t = decodeTmode3(answer);
    if (t != null) {
      r.mode = t.mode;
      r.svinMinDurS = t.svinMinDur;
      r.svinAccLimit = t.svinAccLimit;
      r.fixedAcc = t.fixedPosAcc;
    }
  } else if (q.id == idCfgMsg) {
    final d = decodeCfgMsg(answer, port);
    for (final o in [...ubxBaseRtcm, ...ubxRawOut]) {
      if (d != null && o.cls == d.$1 && o.msgId == d.$2) {
        r.rates[o.name] = d.$3;
      }
    }
  }
}

String _m(int tenthMm) => (tenthMm / 10000).toStringAsFixed(tenthMm < 1000 ? 4 : 2);

String ubxModeText(int? mode) => switch (mode) {
      null => "-",
      tmodeOff => tr("rover (base mode off)"),
      tmodeSurveyIn => tr("base, survey-in"),
      tmodeFixed => tr("base, fixed position"),
      _ => tr("unknown ({n})", {"n": mode}),
    };

String _rateText(int? n) => switch (n) {
      null => "-",
      0 => tr("off"),
      1 => tr("every position"),
      _ => tr("every {n} positions", {"n": n}),
    };

/// The card's rows (label, value) for what was read back.
List<(String, String)> ubxReadbackRows(UbxReadback r) => [
      (tr("Base mode"), ubxModeText(r.mode)),
      if (r.mode == tmodeSurveyIn) ...[
        (tr("Survey-in minimum"), r.svinMinDurS == null ? "-" : "${r.svinMinDurS} s"),
        (tr("Survey-in accuracy limit"), r.svinAccLimit == null ? "-" : "${_m(r.svinAccLimit!)} m"),
      ],
      if (r.mode == tmodeFixed) (tr("Fixed position accuracy"), r.fixedAcc == null ? "-" : "${_m(r.fixedAcc!)} m"),
      (tr("Measurement period"), r.measRateMs == null ? "-" : "${r.measRateMs} ms"),
      for (final o in [...ubxBaseRtcm, ...ubxRawOut]) (o.name, _rateText(r.rates[o.name])),
      if (r.refused > 0) (tr("Questions refused (NAK)"), "${r.refused}"),
      if (r.unanswered > 0) (tr("Questions not answered"), "${r.unanswered}"),
    ];

/// The survey-in progress as one line.
String navSvinText(NavSvin s) => s.valid
    ? tr("Survey-in done: {s} s, {n} observations, accuracy {m} m.", {"s": s.durS, "n": s.obs, "m": _m(s.meanAcc)})
    : s.active
        ? tr("Survey-in running: {s} s, {n} observations, accuracy {m} m so far.", {"s": s.durS, "n": s.obs, "m": _m(s.meanAcc)})
        : tr("Survey-in is not running.");

/// The trace line of a read-back: counts only (never values: a position may follow one day).
String ubxReadbackLogText(int asked, UbxReadback r) =>
    "u-blox base: read back $asked questions, ${asked - r.refused - r.unanswered} answered, ${r.refused} refused, ${r.unanswered} not answered";
