// Septentrio receiver setup (WP17, experimental feature "septentrio"). Pure: the ASCII
// commands the page offers and how the receiver's replies are read; no IO, clock or channel.
// The page (septentrio_view.dart) shows each command's exact text before Send, sends it
// through the Receiver data page's path (rxSend, kind "septentrio", refused by the service
// while the feature is off) and reads the reply from the same tap.
//
// Sources followed. Septentrio's own command reference ("mosaic-X5 Reference Guide") could not
// be downloaded when this was written (the site answered 403), so every command here is one
// Septentrio's own software sends or a published configuration guide prints:
// - Septentrio's ROS driver (septentrio_gnss_driver, BSD-3, communication_core.cpp /
//   telegram.hpp): "sdio, <port>, <input>, <output>" (setDataInOut), "sno, Stream<n>, <port>,
//   GGA+RMC+..., sec1" (setNMEAOutput), "spm, Rover, all, auto" (setPVTMode), commands ended
//   with a carriage return; replies start "$R:" or "$R!" (accepted, the command echoed) and
//   "$R?" (refused, with the reason).
// - A mosaic-X5 base configuration guide (01aero, docs.01aero.com): "setPVTMode, Static, ,
//   auto" (survey), "setStaticPosGeodetic, Geodetic1, <lat>, <lon>, <height>" with
//   "setPVTMode, Static, , Geodetic1" (fixed), "setDataInOut, <port>, auto, RTCMv3" and
//   "setRTCMv3Output, <port>, RTCM1006+RTCM1033+RTCM1074+RTCM1084+RTCM1094+RTCM1124+RTCM1230",
//   "eccf, Current, Boot" (save the configuration).
// "$R;" is read as accepted too (the reply form of a command that has its own reply text).
// A typed base position goes onto the screen and into the command only; never into a pref or
// the trace (septLogText names commands and results).
import 'dart:convert';
import 'dart:typed_data';

import 'l10n.dart';
import 'rx_data_logic.dart';

/// Receiver connectors the commands may name (the port the phone is on, or another one).
const List<String> septPorts = ["COM1", "COM2", "COM3", "COM4", "USB1", "USB2"];

/// NMEA output intervals: once a second, 5 a second, 10 a second.
const List<String> septIntervals = ["sec1", "msec200", "msec100"];

/// The NMEA sentences the rover preset asks for.
const String septNmeaSentences = "GGA+RMC+GSA+GSV+GST";

/// RTCM 3 a base sends (as in the configuration guide).
const String septRtcmMessages = "RTCM1006+RTCM1033+RTCM1074+RTCM1084+RTCM1094+RTCM1124+RTCM1230";

/// How long the page waits for each reply.
const int septReplyWaitMs = 3000;
const int septPollMs = 100;

/// One command: its text as sent (without the carriage return) and what it does.
class SeptCmd {
  final String name;
  final String text;
  const SeptCmd(this.name, this.text);
}

/// A preset: the commands sent one after another, each after the previous one's reply.
class SeptPlan {
  final String title;
  final String detail;
  final List<SeptCmd> cmds;
  const SeptPlan(this.title, this.detail, this.cmds);
}

String get _saveNote => tr("Changes last until the receiver restarts unless you save them (Save the configuration).");

bool _port(String p) => septPorts.contains(p);

/// The bytes of one command: its ASCII text and a carriage return.
Uint8List septBytes(SeptCmd c) => Uint8List.fromList([...ascii.encode(c.text), 0x0d]);

/// Rover: positions computed as a moving receiver, with every method it has.
SeptPlan septPlanRover() => SeptPlan(tr("Rover mode"), "${tr("The receiver computes a moving position with every method it has (RTK when corrections arrive).")} $_saveNote",
    const [SeptCmd("setPVTMode", "spm, Rover, all, auto")]);

/// NMEA to [port] at [interval].
SeptPlan? septPlanNmea(String port, String interval) {
  if (!_port(port) || !septIntervals.contains(interval)) {
    return null;
  }
  return SeptPlan(tr("NMEA output"),
      "${tr("Stream 1 sends {sentences} to {port}, {rate}.", {"sentences": septNmeaSentences.replaceAll("+", ", "), "port": port, "rate": septIntervalText(interval)})} $_saveNote",
      [SeptCmd("setNMEAOutput", "sno, Stream1, $port, $septNmeaSentences, $interval")]);
}

/// Corrections in on [port]: RTCM 3 in, NMEA out.
SeptPlan? septPlanCorrectionsIn(String port) {
  if (!_port(port)) {
    return null;
  }
  return SeptPlan(tr("Corrections input"), "${tr("{port} takes RTCM 3 corrections in (the app's NTRIP client sends them on this link) and sends NMEA out.", {"port": port})} $_saveNote",
      [SeptCmd("setDataInOut", "sdio, $port, RTCMv3, +NMEA")]);
}

/// RTCM 3 out on [port] (a base).
SeptPlan? septPlanRtcmOut(String port) {
  if (!_port(port)) {
    return null;
  }
  return SeptPlan(tr("RTCM output"),
      "${tr("{port} sends RTCM 3 ({messages}).", {"port": port, "messages": septRtcmMessages.replaceAll("+", ", ")})} $_saveNote", [
    SeptCmd("setDataInOut", "setDataInOut, $port, auto, RTCMv3"),
    SeptCmd("setRTCMv3Output", "setRTCMv3Output, $port, $septRtcmMessages"),
  ]);
}

/// Base that surveys its own position.
SeptPlan septPlanBaseSurvey() => SeptPlan(tr("Base, own position"),
    "${tr("The receiver becomes a static base and finds its position itself (auto).")} $_saveNote", const [SeptCmd("setPVTMode", "setPVTMode, Static, , auto")]);

/// A typed base position, checked: latitude, longitude, ellipsoidal height in metres.
class SeptPos {
  final double lat, lon, h;
  const SeptPos(this.lat, this.lon, this.h);
}

SeptPos? septPosOf(String lat, String lon, String h) {
  double? n(String s) {
    // ASCII blanks only, as in ubxBasePosOf
    final m = RegExp(r'^ *([+-]?[0-9]+(\.[0-9]+)?) *$').firstMatch(s);
    return m == null ? null : double.tryParse(m.group(1)!);
  }

  final la = n(lat), lo = n(lon), he = n(h);
  if (la == null || lo == null || he == null || la < -90 || la > 90 || lo < -180 || lo > 180 || he < -1000 || he > 10000) {
    return null;
  }
  return SeptPos(la, lo, he);
}

/// Base at a typed position (stored in the receiver as Geodetic1).
SeptPlan septPlanBaseFixed(SeptPos p) => SeptPlan(tr("Base, fixed position"),
    "${tr("The receiver becomes a static base at the typed position (latitude, longitude, height above the ellipsoid). A wrong position shifts every rover that uses its corrections by the same error.")} $_saveNote", [
  SeptCmd("setStaticPosGeodetic", "setStaticPosGeodetic, Geodetic1, ${p.lat.toStringAsFixed(9)}, ${p.lon.toStringAsFixed(9)}, ${p.h.toStringAsFixed(4)}"),
  const SeptCmd("setPVTMode", "setPVTMode, Static, , Geodetic1"),
]);

/// Save the current configuration as the one the receiver starts with.
SeptPlan septPlanSave() => SeptPlan(tr("Save the configuration"),
    tr("Copies the receiver's current configuration to the one it starts with (exeCopyConfigFile Current to Boot). That includes settings made by other apps."),
    const [SeptCmd("exeCopyConfigFile", "eccf, Current, Boot")]);

String septIntervalText(String i) => switch (i) {
      "sec1" => tr("once a second"),
      "msec200" => tr("5 times a second"),
      "msec100" => tr("10 times a second"),
      _ => i,
    };

// ---- replies ----

enum SeptResult { accepted, refused, noAnswer, notSent }

/// A reply line: true = accepted ("$R:", "$R;", "$R!"), false = refused ("$R?"); null for
/// every other line.
bool? septReplyOf(String line) {
  final t = line.trimLeft();
  if (t.length < 3 || !t.startsWith(r"$R")) {
    return null;
  }
  return switch (t[2]) {
    ":" || ";" || "!" => true,
    "?" => false,
    _ => null,
  };
}

/// The reply to the command just sent among [lines] (text lines of the tap); null when none yet.
/// The page sends one command at a time after draining the tap, so the first reply is its own.
SeptResult? septAnswer(List<RxLine> lines) {
  for (final l in lines) {
    if (l.kind != "nmea" && l.kind != "text") {
      continue;
    }
    final r = septReplyOf(l.text);
    if (r != null) {
      return r ? SeptResult.accepted : SeptResult.refused;
    }
  }
  return null;
}

/// The refusal's reason as the receiver wrote it (after "$R? "), cut to 120 characters, for
/// the screen only.
String? septRefusalText(List<RxLine> lines) {
  for (final l in lines) {
    final t = l.text.trimLeft();
    if (septReplyOf(t) == false) {
      final s = t.substring(3).trim();
      return s.length > 120 ? "${s.substring(0, 120)}..." : s;
    }
  }
  return null;
}

/// The page's result line.
String septOutcomeText(String title, SeptResult r, {String sendStatus = "sent", String? reason}) => switch (r) {
      SeptResult.accepted => tr("{title}: accepted by the receiver.", {"title": title}),
      SeptResult.refused => tr("{title}: refused by the receiver: {reason}", {"title": title, "reason": reason ?? "-"}),
      SeptResult.noAnswer => tr("{title}: sent, no answer within {s} s. The receiver may not be a Septentrio, or this port does not take commands.",
          {"title": title, "s": septReplyWaitMs ~/ 1000}),
      SeptResult.notSent => "$title: ${rxSendStatusText(sendStatus, 0)}",
    };

/// The trace line: command names and the result, never the text (a position may be in it).
String septLogText(SeptPlan p, SeptResult r, int sent) =>
    "septentrio: ${[for (final c in p.cmds) c.name].join("+")} ($sent of ${p.cmds.length} sent): ${switch (r) {
      SeptResult.accepted => "accepted",
      SeptResult.refused => "refused",
      SeptResult.noAnswer => "no answer",
      SeptResult.notSent => "not sent",
    }}";
