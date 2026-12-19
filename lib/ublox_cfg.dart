// u-blox receiver configuration: the frames the "u-blox receiver" card sends and how their
// answers are read. Pure: no IO, clock or channel; the card (ublox_card.dart) sends through
// the Receiver data page's path (rxSend, kind "ublox") and reads ACKs from its tap.
//
// Sources followed (u-blox interface descriptions):
// - Legacy (protocol < 27: u-blox 6, 7, 8 / M8): "u-blox 8 / u-blox M8 Receiver description
//   including protocol specification v15-23.01" (UBX-13003221): UBX-CFG-RATE (0x06 0x08, 6 bytes:
//   measRate ms, navRate cycles, timeRef), UBX-CFG-MSG (0x06 0x01, 3 bytes: msgClass, msgID,
//   rate on the current port), UBX-CFG-CFG (0x06 0x09, 13 bytes: clearMask, saveMask, loadMask,
//   deviceMask), UBX-ACK-ACK / ACK-NAK (0x05 0x01 / 0x00, 2 bytes: class and id answered).
//   Protocol 23.01 is the last M8 one; it has no configuration database.
// - Generation 9 and later (protocol >= 27: F9, M9, M10): "ZED-F9P Interface Description"
//   (UBX-18010854) and "u-blox F9 HPG 1.32 Interface Description" (UBX-22008968):
//   UBX-CFG-VALSET (0x06 0x8A: version 0, layers, 2 reserved, then key U4 + value pairs),
//   CFG-RATE-MEAS 0x30210001 (U2 ms), CFG-RATE-NAV 0x30210002 (U2), CFG-MSGOUT-NMEA_ID_GSA /
//   GSV / GST and CFG-MSGOUT-PUBX_ID_POLYP per port (U1 rate per epoch), and UBX-CFG-CFG
//   (still in these descriptions) to copy RAM into battery-backed memory and flash.
// The MON-VER extension "PROTVER=" gives the protocol version (clearevo_engine status_fields.rs);
// u-blox 6 and 7 send none (or "PROTVER 14.00" with a blank), so no version = legacy.
import 'dart:typed_data';

import 'rx_data_logic.dart';
import 'l10n.dart';

/// Which set of configuration messages a receiver takes.
enum UbxGen { legacy, valset, unknown }

/// The first protocol version with the configuration database (UBX-CFG-VALSET).
const int ubxValsetProtver = 27;

/// How long one write waits for its ACK-ACK / ACK-NAK (u-blox answers within one second).
const int ubxAckWaitMs = 2000;

/// How often the card asks the tap for the answer while it waits.
const int ubxAckPollMs = 100;

/// Most keys in one CFG-VALSET (the interface descriptions allow 64).
const int ubxValsetKeysMax = 64;

/// The rates the card offers.
const List<int> ubxRatesHz = [1, 5, 10];

/// The card is shown only for a receiver that answered MON-VER: the rx_* keys came from it.
bool ubxCardVisible(Map<String, dynamic> v) =>
    ["rx_fw", "rx_hw", "rx_model", "rx_protver"].any((k) => v[k] is String && (v[k] as String).isNotEmpty);

/// "27.31" -> (27, 31); "18" -> (18, 0); anything else null.
(int, int)? ubxProtver(Object? s) {
  if (s is! String) {
    return null;
  }
  final m = RegExp(r'^\s*(\d{1,3})(?:\.(\d{1,3}))?\s*$').firstMatch(s);
  if (m == null) {
    return null;
  }
  return (int.parse(m.group(1)!), m.group(2) == null ? 0 : int.parse(m.group(2)!));
}

/// The message set for a receiver: by its protocol version; none reported = legacy (u-blox 6 / 7);
/// a version text that is not a number = unknown (nothing is offered).
UbxGen ubxGenOf(Object? protver) {
  if (protver == null || (protver is String && protver.trim().isEmpty)) {
    return UbxGen.legacy;
  }
  final p = ubxProtver(protver);
  if (p == null) {
    return UbxGen.unknown;
  }
  return p.$1 >= ubxValsetProtver ? UbxGen.valset : UbxGen.legacy;
}

// ---- frames ----

const int clsCfg = 0x06, idCfgMsg = 0x01, idCfgRate = 0x08, idCfgCfg = 0x09, idCfgValset = 0x8a;
const int clsAck = 0x05, idAckNak = 0x00, idAckAck = 0x01;

/// UBX-CFG-RATE (legacy): measurement period for [hz], one navigation solution per
/// measurement, time reference GPS (1, the receivers' default). Null for a rate not offered.
Uint8List? cfgRateLegacy(int hz) {
  if (!ubxRatesHz.contains(hz)) {
    return null;
  }
  final ms = 1000 ~/ hz;
  return ubxFrame(clsCfg, idCfgRate, [ms & 0xff, ms >> 8, 1, 0, 1, 0]);
}

/// UBX-CFG-MSG (legacy, 3-byte form): [rate] per epoch on the port this message arrives on.
Uint8List? cfgMsgLegacy(int msgClass, int msgId, int rate) {
  if (msgClass < 0 || msgClass > 0xff || msgId < 0 || msgId > 0xff || rate < 0 || rate > 0xff) {
    return null;
  }
  return ubxFrame(clsCfg, idCfgMsg, [msgClass, msgId, rate]);
}

/// UBX-CFG-CFG save: the current configuration (every section of saveMask 0x1F1F: ports,
/// messages, INF, navigation, receiver manager, and the M8 sections 8-12) into [deviceMask]
/// (bit 0 battery-backed RAM, 1 flash, 2 EEPROM, 4 SPI flash). Clear and load masks 0.
Uint8List cfgCfgSave(int deviceMask) {
  const save = 0x1f1f;
  return ubxFrame(clsCfg, idCfgCfg, [0, 0, 0, 0, save & 0xff, save >> 8, 0, 0, 0, 0, 0, 0, deviceMask & 0xff]);
}

/// Save masks: legacy receivers may hold the configuration in any of these; Gen 9 has BBR and flash.
const int ubxSaveDevLegacy = 0x17; // BBR, flash, EEPROM, SPI flash
const int ubxSaveDevGen9 = 0x03; // BBR, flash

/// CFG-VALSET layers.
const int layerRam = 0x01, layerBbr = 0x02, layerFlash = 0x04;

/// One configuration key and its value. The key's size is in its bits 28-30:
/// 1 = one bit (sent as a byte), 2 = one byte, 3 = two, 4 = four, 5 = eight.
class UbxKv {
  final int key;
  final int value;
  const UbxKv(this.key, this.value);
}

/// Bytes a key's value takes on the wire; null for a size id that is not one.
int? ubxKeyBytes(int key) => switch ((key >> 28) & 0x7) {
      1 || 2 => 1,
      3 => 2,
      4 => 4,
      5 => 8,
      _ => null,
    };

/// UBX-CFG-VALSET: [kv] into [layers]; null when a key has no valid size, a value does not
/// fit it, there are no keys or more than [ubxValsetKeysMax], or the layers are none or unknown.
Uint8List? cfgValset(int layers, List<UbxKv> kv) {
  if (kv.isEmpty || kv.length > ubxValsetKeysMax || layers <= 0 || (layers & ~0x07) != 0) {
    return null;
  }
  final p = <int>[0, layers, 0, 0];
  for (final e in kv) {
    final n = ubxKeyBytes(e.key);
    if (n == null || e.key < 0 || e.key > 0xffffffff || e.value < 0) {
      return null;
    }
    if (n < 8 && e.value >= (1 << (8 * n))) {
      return null;
    }
    if ((e.key >> 28) & 0x7 == 1 && e.value > 1) {
      return null;
    }
    for (var i = 0; i < 4; i++) {
      p.add((e.key >> (8 * i)) & 0xff);
    }
    for (var i = 0; i < n; i++) {
      p.add((e.value >> (8 * i)) & 0xff);
    }
  }
  return ubxFrame(clsCfg, idCfgValset, p);
}

const int keyRateMeas = 0x30210001, keyRateNav = 0x30210002;

/// The port a Gen 9 output key is for. The app cannot tell which port the phone is on.
enum UbxPort { uart1, uart2, usb }

const Map<UbxPort, String> ubxPortLabels = {UbxPort.uart1: "UART1", UbxPort.uart2: "UART2", UbxPort.usb: "USB"};

/// A message the card can turn on or off: its legacy class / id and its Gen 9 keys per port.
class UbxMsg {
  final String id; // gsa gsv gst pubx
  final String name;
  final String what;
  final int cls, msgId;
  final Map<UbxPort, int> keys;
  const UbxMsg(this.id, this.name, this.what, this.cls, this.msgId, this.keys);
}

List<UbxMsg> get ubxMsgs => [
  UbxMsg("gst", "GST", tr("accuracy estimate (sent to Android as the accuracy)"), 0xf0, 0x07,
      {UbxPort.uart1: 0x209100d4, UbxPort.uart2: 0x209100d5, UbxPort.usb: 0x209100d6}),
  UbxMsg("gsv", "GSV", tr("satellites in view (signal levels, sky view)"), 0xf0, 0x03,
      {UbxPort.uart1: 0x209100c5, UbxPort.uart2: 0x209100c6, UbxPort.usb: 0x209100c7}),
  UbxMsg("gsa", "GSA", tr("satellites used and DOP"), 0xf0, 0x02,
      {UbxPort.uart1: 0x209100c0, UbxPort.uart2: 0x209100c1, UbxPort.usb: 0x209100c2}),
  UbxMsg("pubx", "PUBX,00", tr("u-blox position with horizontal and vertical accuracy"), 0xf1, 0x00,
      {UbxPort.uart1: 0x209100ed, UbxPort.uart2: 0x209100ee, UbxPort.usb: 0x209100ef}),
];

UbxMsg? ubxMsgById(String id) {
  for (final m in ubxMsgs) {
    if (m.id == id) {
      return m;
    }
  }
  return null;
}

/// One frame to send and the class / id its ACK names.
class UbxCmd {
  final String name; // CFG-RATE, CFG-MSG, CFG-VALSET, CFG-CFG
  final Uint8List bytes;
  final int cls, id;
  const UbxCmd(this.name, this.bytes, this.cls, this.id);
}

/// What the person asked for, as the frames to send; null when [gen] offers nothing.
class UbxPlan {
  final String title; // "Output rate 5 Hz"
  final String detail; // for the confirmation
  final List<UbxCmd> cmds;
  const UbxPlan(this.title, this.detail, this.cmds);
}

String get _ramNote => tr("The change is made in the receiver's working memory: it is lost at power off unless you save to the receiver's flash.");

UbxPlan? ubxPlanRate(UbxGen gen, int hz) {
  if (!ubxRatesHz.contains(hz)) {
    return null;
  }
  final title = tr("Output rate {hz} Hz", {"hz": hz});
  switch (gen) {
    case UbxGen.legacy:
      return UbxPlan(title, tr("UBX-CFG-RATE: one position every {hz} ms. {ramNote}", {"hz": 1000 ~/ hz, "ramNote": _ramNote}),
          [UbxCmd("CFG-RATE", cfgRateLegacy(hz)!, clsCfg, idCfgRate)]);
    case UbxGen.valset:
      final b = cfgValset(layerRam, [UbxKv(keyRateMeas, 1000 ~/ hz), const UbxKv(keyRateNav, 1)])!;
      return UbxPlan(title, tr("UBX-CFG-VALSET (RAM): CFG-RATE-MEAS {hz} ms, CFG-RATE-NAV 1. {ramNote}", {"hz": 1000 ~/ hz, "ramNote": _ramNote}),
          [UbxCmd("CFG-VALSET", b, clsCfg, idCfgValset)]);
    case UbxGen.unknown:
      return null;
  }
}

UbxPlan? ubxPlanMsg(UbxGen gen, String msgId, bool on, UbxPort port) {
  final m = ubxMsgById(msgId);
  if (m == null) {
    return null;
  }
  final title = on ? tr("{name} on", {"name": m.name}) : tr("{name} off", {"name": m.name});
  switch (gen) {
    case UbxGen.legacy:
      return UbxPlan(
          title,
          tr("UBX-CFG-MSG: {name} ({what}) {off}, on the port the phone is connected to. {ramNote}", {"name": m.name, "what": m.what, "off": on ? tr("every position") : tr("off"), "ramNote": _ramNote}),
          [UbxCmd("CFG-MSG", cfgMsgLegacy(m.cls, m.msgId, on ? 1 : 0)!, clsCfg, idCfgMsg)]);
    case UbxGen.valset:
      final key = m.keys[port]!;
      return UbxPlan(
          title,
          tr("UBX-CFG-VALSET (RAM): {name} ({what}) {off} on {port} (key 0x{padLeft}). {ramNote}", {"name": m.name, "what": m.what, "off": on ? tr("every position") : tr("off"), "port": ubxPortLabels[port], "padLeft": key.toRadixString(16).toUpperCase().padLeft(8, "0"), "ramNote": _ramNote}),
          [UbxCmd("CFG-VALSET", cfgValset(layerRam, [UbxKv(key, on ? 1 : 0)])!, clsCfg, idCfgValset)]);
    case UbxGen.unknown:
      return null;
  }
}

UbxPlan? ubxPlanSave(UbxGen gen) {
  final dev = switch (gen) {
    UbxGen.legacy => ubxSaveDevLegacy,
    UbxGen.valset => ubxSaveDevGen9,
    UbxGen.unknown => null,
  };
  if (dev == null) {
    return null;
  }
  return UbxPlan(
      tr("Save to the receiver's flash"),
      tr("UBX-CFG-CFG: the receiver's whole current configuration is written to its battery-backed memory and flash, so it is kept after power off. That includes settings made by other apps. A receiver without flash keeps it only while its backup battery lasts, or refuses."),
      [UbxCmd("CFG-CFG", cfgCfgSave(dev), clsCfg, idCfgCfg)]);
}

/// Hex as the confirmation shows it.
String ubxHex(Uint8List b) => [for (final c in b) c.toRadixString(16).toUpperCase().padLeft(2, "0")].join(" ");

// ---- answers ----

/// An ACK-ACK (true) or ACK-NAK (false) and the class / id it answers.
class UbxAck {
  final bool ack;
  final int cls, id;
  const UbxAck(this.ack, this.cls, this.id);
}

/// The ACK in one tap line (rx_frames: kind "ubx", text = the frame in hex, checksum already
/// checked by the framer); null for every other line or a malformed one.
UbxAck? ubxAckOf(RxLine l) {
  if (l.kind != "ubx") {
    return null;
  }
  final parts = l.text.trim().split(RegExp(r'\s+'));
  if (parts.length != 10) {
    return null;
  }
  final b = <int>[];
  for (final p in parts) {
    final v = p.length == 2 ? int.tryParse(p, radix: 16) : null;
    if (v == null) {
      return null;
    }
    b.add(v);
  }
  if (b[0] != 0xb5 || b[1] != 0x62 || b[2] != clsAck || (b[3] != idAckAck && b[3] != idAckNak) || b[4] != 2 || b[5] != 0) {
    return null;
  }
  final ck = ubxChecksum(b.sublist(2, 8));
  if (ck[0] != b[8] || ck[1] != b[9]) {
    return null;
  }
  return UbxAck(b[3] == idAckAck, b[6], b[7]);
}

enum UbxResult { accepted, refused, noAnswer, notSent }

/// The answer to [cmd] among [lines]: the first ACK naming its class and id; null when none yet.
UbxResult? ubxAnswer(List<RxLine> lines, UbxCmd cmd) {
  for (final l in lines) {
    final a = ubxAckOf(l);
    if (a != null && a.cls == cmd.cls && a.id == cmd.id) {
      return a.ack ? UbxResult.accepted : UbxResult.refused;
    }
  }
  return null;
}

/// The outcome of a plan, for the card and the trace.
class UbxOutcome {
  final UbxResult result;
  final int sent; // frames sent
  final String sendStatus; // rx_send's answer when not sent
  const UbxOutcome(this.result, this.sent, {this.sendStatus = "sent"});
}

/// The card's result line.
String ubxOutcomeText(String title, UbxOutcome o) => switch (o.result) {
      UbxResult.accepted => tr("{title}: accepted by the receiver (ACK).", {"title": title}),
      UbxResult.refused => tr("{title}: refused by the receiver (NAK). It does not take this setting.", {"title": title}),
      UbxResult.noAnswer => tr("{title}: sent, no answer within {ubxAckWaitMs} s. The receiver may not take it.", {"title": title, "ubxAckWaitMs": ubxAckWaitMs ~/ 1000}),
      UbxResult.notSent => "$title: ${rxSendStatusText(o.sendStatus, 0)}",
    };

/// The trace line: message names and sizes only.
String ubxLogText(UbxPlan p, UbxOutcome o) {
  final what = [for (final c in p.cmds) c.name].join("+");
  final n = p.cmds.fold<int>(0, (a, c) => a + c.bytes.length);
  return "u-blox config: $what ($n bytes): ${switch (o.result) {
    UbxResult.accepted => "accepted",
    UbxResult.refused => "refused",
    UbxResult.noAnswer => "no answer",
    UbxResult.notSent => "not sent (${o.sendStatus})",
  }}";
}

/// The receiver port a Gen 9 output key goes to by default: USB for a USB link, else UART1.
UbxPort ubxDefaultPort(String source) => source == "usb" ? UbxPort.usb : UbxPort.uart1;
