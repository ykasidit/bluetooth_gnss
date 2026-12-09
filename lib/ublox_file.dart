// u-center configuration files for the u-blox card: read, checked whole, turned into UBX frames
// sent one at a time with the card's ACK wait (ubxRun). Pure: no IO, clock or channel.
//
// Source for the format: "u-center User guide" (UBX-13005250, R30), section 9.4.2 "Editing
// configuration file": the first line holds the version of the receiver the configuration is
// from (a MON-VER record); every other line is "<class>-<message> - <hex bytes>", the bytes being
// class and id (2), payload length (2, little-endian) and the payload; no sync characters and no
// checksum (u-center adds them). The same tool saves Generation 9 receivers' configuration as
// such records too: CFG-VALGET answers (UBX-18010854 / UBX-22008968: version 1, layer 0 RAM /
// 1 BBR / 2 flash / 7 default, position, then key + value pairs), which this reader sends as the
// CFG-VALSET of the same keys into that layer (version 0, layer bit 0x01 / 0x02 / 0x04). That
// conversion is ours: the guide does not describe how u-center sends such a record back.
// Not read: the Generation 9 "Advanced Configuration" save (section 5.2.7.2: a "readable text
// file" of key names and values); the guide does not describe its format and the key names
// need the receiver's own key table.

import 'l10n.dart';
import 'rx_data_logic.dart';
import 'ublox_cfg.dart';

/// Largest file read (a u-center M8 file is a few kilobytes).
const int ubxFileMaxBytes = 256 * 1024;

/// Most messages sent from one file.
const int ubxFileMaxMsgs = 1000;

/// Longest line read (a full CFG-VALGET answer of 64 eight-byte keys is about 2300 characters).
const int ubxFileLineMax = 8192;

/// Most problems listed; the rest are counted.
const int ubxFileProblemsMax = 30;

const int clsMon = 0x0a, idMonVer = 0x04, idCfgValget = 0x8b, idCfgRst = 0x04, idCfgPrt = 0x00;

/// CFG message ids by name, from "u-blox 8 / u-blox M8 Receiver description including protocol
/// specification" (UBX-13003221) and the F9 interface descriptions (VALSET / VALGET / VALDEL).
/// A CFG name not listed is taken on its class byte alone and marked so.
const Map<String, int> ubxCfgIds = {
  "CFG-PRT": 0x00, "CFG-MSG": 0x01, "CFG-INF": 0x02, "CFG-RST": 0x04, "CFG-DAT": 0x06,
  "CFG-RATE": 0x08, "CFG-CFG": 0x09, "CFG-RXM": 0x11, "CFG-ANT": 0x13, "CFG-SBAS": 0x16,
  "CFG-NMEA": 0x17, "CFG-USB": 0x1b, "CFG-ODO": 0x1e, "CFG-NAVX5": 0x23, "CFG-NAV5": 0x24,
  "CFG-TP5": 0x31, "CFG-RINV": 0x34, "CFG-ITFM": 0x39, "CFG-PM2": 0x3b, "CFG-TMODE2": 0x3d,
  "CFG-GNSS": 0x3e, "CFG-LOGFILTER": 0x47, "CFG-TXSLOT": 0x53, "CFG-PWR": 0x57, "CFG-HNR": 0x5c,
  "CFG-ESRC": 0x60, "CFG-DOSC": 0x61, "CFG-SMGR": 0x62, "CFG-GEOFENCE": 0x69, "CFG-DGNSS": 0x70,
  "CFG-TMODE3": 0x71, "CFG-PMS": 0x86, "CFG-VALSET": 0x8a, "CFG-VALGET": 0x8b, "CFG-VALDEL": 0x8c,
  "CFG-SLAS": 0x8d, "CFG-BATCH": 0x93,
};

/// Gen 9 keys that change a port's baud rate (CFG-UART1-BAUDRATE, CFG-UART2-BAUDRATE).
const Set<int> _baudKeys = {0x40520001, 0x40530001};

/// One message of the file, ready to send.
class UbxFileMsg {
  final int line; // 1-based line of the file
  final String name; // as the file names it
  final UbxCmd cmd;
  final String note; // shown under its bytes, "" for none
  const UbxFileMsg(this.line, this.name, this.cmd, this.note);
}

/// The file read whole: the messages, or the problems (nothing is sent while there is one).
class UbxFileRead {
  final List<UbxFileMsg> msgs;
  final List<String> problems; // at most [ubxFileProblemsMax]
  final int moreProblems;
  final String? madeFor; // the first MON-VER record's software and hardware version
  const UbxFileRead(this.msgs, this.problems, this.moreProblems, this.madeFor);
  bool get ok => problems.isEmpty && msgs.isNotEmpty;
}

final RegExp _record = RegExp(r'^([A-Za-z0-9]+)-([A-Za-z0-9_]+)\s+-\s+(.*)$');
final RegExp _gen9Text = RegExp(r'^(\[|(RAM|BBR|Flash|Default)\s+CFG-)', caseSensitive: false);
final RegExp _hexByte = RegExp(r'^[0-9A-Fa-f]{2}$');

String _cstr(List<int> b) {
  final end = b.indexOf(0);
  final s = end < 0 ? b : b.sublist(0, end);
  return String.fromCharCodes(s.where((c) => c >= 0x20 && c <= 0x7e)).trim();
}

/// The version a MON-VER payload names (swVersion 30 chars, hwVersion 10 chars); null if short.
String? ubxMonVerText(List<int> payload) {
  if (payload.length < 40) {
    return null;
  }
  final sw = _cstr(payload.sublist(0, 30)), hw = _cstr(payload.sublist(30, 40));
  return sw.isEmpty && hw.isEmpty ? null : "$sw / $hw";
}

/// Key + value pairs after a 4-byte CFG-VALSET / VALGET header: their count, or null when a key
/// has no valid size or the bytes do not end on a value.
(int, bool)? _keys(List<int> p) {
  var i = 4, n = 0;
  var baud = false;
  while (i < p.length) {
    if (i + 4 > p.length) {
      return null;
    }
    final key = p[i] | (p[i + 1] << 8) | (p[i + 2] << 16) | (p[i + 3] << 24);
    final size = ubxKeyBytes(key);
    if (size == null || i + 4 + size > p.length) {
      return null;
    }
    baud = baud || _baudKeys.contains(key);
    i += 4 + size;
    n++;
  }
  return (n, baud);
}

String get _baudNote => tr("Changes a port's settings: if it changes the speed of the port the phone uses, the receiver stops answering on this link (u-center user guide, 9.4.1).");

/// Reads a u-center configuration file. Blank lines and lines starting with "#" are skipped.
UbxFileRead ubxFileRead(String text) {
  final problems = <String>[];
  var more = 0;
  void bad(String p) {
    if (problems.length < ubxFileProblemsMax) {
      problems.add(p);
    } else {
      more++;
    }
  }

  if (text.length > ubxFileMaxBytes) {
    return UbxFileRead(const [], [tr("The file is larger than {kb} KB.", {"kb": ubxFileMaxBytes ~/ 1024})], 0, null);
  }
  final msgs = <UbxFileMsg>[];
  String? madeFor;
  var records = 0;
  final lines = text.split("\n");
  for (var i = 0; i < lines.length; i++) {
    final no = i + 1;
    final l = lines[i].replaceAll("\r", "").trim();
    if (l.isEmpty || l.startsWith("#")) {
      continue;
    }
    if (l.length > ubxFileLineMax) {
      bad(tr("Line {no}: longer than {max} characters.", {"no": no, "max": ubxFileLineMax}));
      continue;
    }
    if (_gen9Text.hasMatch(l)) {
      bad(tr("Line {no}: Generation 9 settings by key name are not read. Save the configuration with u-center's Tools > GNSS Configuration instead (one hex record per line).", {"no": no}));
      continue;
    }
    final m = _record.firstMatch(l);
    if (m == null) {
      bad(tr("Line {no}: not a u-center record (NAME - hex bytes).", {"no": no}));
      continue;
    }
    final grp = m.group(1)!.toUpperCase(), name = "$grp-${m.group(2)!.toUpperCase()}";
    final toks = m.group(3)!.trim().split(RegExp(r'\s+'));
    final b = <int>[];
    String? notHex;
    for (final t in toks) {
      if (!_hexByte.hasMatch(t)) {
        notHex = t;
        break;
      }
      b.add(int.parse(t, radix: 16));
    }
    if (notHex != null) {
      bad(tr("Line {no}: \"{t}\" is not a hex byte (two digits 0-9, A-F).", {"no": no, "t": notHex.length > 12 ? "${notHex.substring(0, 12)}..." : notHex}));
      continue;
    }
    if (b.length < 4) {
      bad(tr("Line {no}: too short for a u-blox message (class, id and two length bytes).", {"no": no}));
      continue;
    }
    final len = b[2] | (b[3] << 8);
    if (len != b.length - 4) {
      bad(tr("Line {no}: the length bytes say {len}, the line has {n} payload bytes.", {"no": no, "len": len, "n": b.length - 4}));
      continue;
    }
    final cls = b[0], id = b[1];
    final p = b.sublist(4);
    records++;
    if (grp == "MON") {
      if (cls != clsMon) {
        bad(tr("Line {no}: {name} but the bytes are class 0x{cls}.", {"no": no, "name": name, "cls": _h(cls)}));
      } else if (name == "MON-VER" && id == idMonVer) {
        madeFor ??= ubxMonVerText(p); // the version line: shown, never sent
      } else {
        bad(tr("Line {no}: {name} is not a configuration message; only CFG messages are sent.", {"no": no, "name": name}));
      }
      continue;
    }
    if (grp != "CFG") {
      bad(tr("Line {no}: {name} is not a configuration message; only CFG messages are sent.", {"no": no, "name": name}));
      continue;
    }
    if (cls != clsCfg) {
      bad(tr("Line {no}: {name} but the bytes are class 0x{cls}.", {"no": no, "name": name, "cls": _h(cls)}));
      continue;
    }
    final known = ubxCfgIds[name];
    if (known != null && known != id) {
      bad(tr("Line {no}: {name} is id 0x{want}, the bytes say 0x{id}.", {"no": no, "name": name, "want": _h(known), "id": _h(id)}));
      continue;
    }
    if (known == null && ubxCfgIds.containsValue(id)) {
      final real = ubxCfgIds.entries.firstWhere((e) => e.value == id).key;
      bad(tr("Line {no}: the bytes are {real}, the line names {name}.", {"no": no, "real": real, "name": name}));
      continue;
    }
    if (id == idCfgRst) {
      bad(tr("Line {no}: CFG-RST restarts the receiver and is not answered; it is not sent from a file.", {"no": no}));
      continue;
    }
    if (p.isEmpty) {
      bad(tr("Line {no}: {name} without a payload is a question to the receiver, not a setting.", {"no": no, "name": name}));
      continue;
    }
    var note = known == null ? tr("Name not in the app's list: only its class (CFG) was checked.") : "";
    var sendId = id;
    var payload = p;
    if (id == idCfgValget && p[0] != 1) {
      bad(tr("Line {no}: a CFG-VALGET question, not an answer with values.", {"no": no}));
      continue;
    }
    if (id == idCfgValget || id == idCfgValset) {
      final keys = _keys(p);
      if (keys == null) {
        bad(tr("Line {no}: the key and value bytes do not add up.", {"no": no}));
        continue;
      }
      if (keys.$1 == 0 || keys.$1 > ubxValsetKeysMax) {
        bad(tr("Line {no}: {n} keys; a message takes 1 to {max}.", {"no": no, "n": keys.$1, "max": ubxValsetKeysMax}));
        continue;
      }
      if (id == idCfgValget) {
        final layer = switch (p[1]) { 0 => layerRam, 1 => layerBbr, 2 => layerFlash, _ => 0 };
        if (layer == 0) {
          bad(tr("Line {no}: values of layer {l} (the receiver's defaults) cannot be written.", {"no": no, "l": p[1]}));
          continue;
        }
        payload = [0, layer, 0, 0, ...p.sublist(4)];
        sendId = idCfgValset;
        note = tr("Sent as CFG-VALSET into {layer}: {n} keys.", {"layer": _layerName(layer), "n": keys.$1});
      } else if (p[0] > 1 || p[1] == 0 || (p[1] & ~0x07) != 0) {
        bad(tr("Line {no}: CFG-VALSET with a version or layers the receivers do not take.", {"no": no}));
        continue;
      }
      if (keys.$2) {
        note = note.isEmpty ? _baudNote : "$note $_baudNote";
      }
    } else if (id == idCfgPrt) {
      note = note.isEmpty ? _baudNote : "$note $_baudNote";
    }
    if (msgs.length >= ubxFileMaxMsgs) {
      bad(tr("More than {max} messages.", {"max": ubxFileMaxMsgs}));
      break;
    }
    final shown = sendId == id ? name : "CFG-VALSET";
    msgs.add(UbxFileMsg(no, name, UbxCmd(shown, ubxFrame(clsCfg, sendId, payload), clsCfg, sendId), note));
  }
  if (records == 0 && problems.isEmpty) {
    bad(tr("No u-center records in the file."));
  } else if (msgs.isEmpty && problems.isEmpty) {
    bad(tr("The file has no CFG messages to send."));
  }
  return UbxFileRead(problems.isEmpty ? msgs : const [], problems, more, madeFor);
}

String _h(int v) => v.toRadixString(16).toUpperCase().padLeft(2, "0");

String _layerName(int layer) => switch (layer) {
      layerRam => tr("working memory (RAM)"),
      layerBbr => tr("battery-backed memory (BBR)"),
      _ => tr("flash"),
    };

/// The plan the card runs: one command per message, in file order.
UbxPlan ubxFilePlan(UbxFileRead r) => UbxPlan(tr("Configuration file"), "", [for (final m in r.msgs) m.cmd]);

/// The card's result line, naming the file line where it stopped.
String ubxFileOutcomeText(UbxFileRead r, UbxOutcome o) {
  final n = r.msgs.length;
  switch (o.result) {
    case UbxResult.accepted:
      return tr("Configuration file: all {n} messages accepted by the receiver.", {"n": n});
    case UbxResult.refused:
    case UbxResult.noAnswer:
      final m = r.msgs[(o.sent - 1).clamp(0, n - 1)];
      final why = o.result == UbxResult.refused
          ? tr("refused by the receiver (NAK)")
          : tr("no answer within {s} s", {"s": ubxAckWaitMs ~/ 1000});
      return tr("Configuration file: line {line} ({name}) {why}. Stopped there: {ok} of {n} messages were accepted before it.", {"line": m.line, "name": m.name, "why": why, "ok": o.sent - 1, "n": n});
    case UbxResult.notSent:
      final m = r.msgs[o.sent.clamp(0, n - 1)];
      return tr("Configuration file: line {line} not sent: {why}", {"line": m.line, "why": rxSendStatusText(o.sendStatus, 0)});
  }
}

/// The trace line: counts and the line number, never bytes or names from the file.
String ubxFileLogText(UbxFileRead r, UbxOutcome o) {
  final n = r.msgs.length;
  final bytes = r.msgs.fold<int>(0, (a, m) => a + m.cmd.bytes.length);
  final at = o.result == UbxResult.notSent ? o.sent : o.sent - 1;
  final line = n == 0 ? 0 : r.msgs[at.clamp(0, n - 1)].line;
  return "u-blox config file: $n messages ($bytes bytes): ${switch (o.result) {
    UbxResult.accepted => "all accepted",
    UbxResult.refused => "refused at line $line after ${o.sent - 1} accepted",
    UbxResult.noAnswer => "no answer at line $line after ${o.sent - 1} accepted",
    UbxResult.notSent => "not sent at line $line (${o.sendStatus})",
  }}";
}
