// What the corrections stream carries and why RTK is not fixed (WP14, pure: values in, texts out).
// The stream summary comes from the service's ntrip_status (Java rtcm_summary: systems and bands
// from the MSM signal masks, station position from 1005/1006); the receiver side from the
// satellites it uses (GSV/GSA), its GGA quality and age of corrections. Each hint is one cause
// and one thing to do, as Eos Tools Pro's RTK status shows them. No widgets, no IO.
import 'dart:math' as math;

import 'gnss_view.dart' show Sat;
import 'ntrip_logic.dart' show distanceKm, durationText, kmText;
import 'l10n.dart';
import 'recording_logic.dart' show sizeText;

/// Rtcm_summary.SYSTEMS order (the screen lists them so).
const streamSysOrder = ["GPS", "GLONASS", "Galileo", "SBAS", "QZSS", "BeiDou", "NavIC"];

/// GSV talker -> the system name the stream summary uses.
const talkerSys = {"GP": "GPS", "GL": "GLONASS", "GA": "Galileo", "GB": "BeiDou", "GQ": "QZSS", "GI": "NavIC"};

class StreamSystem {
  final String name;
  final List<String> bands;
  final int msm; // highest MSM level seen, 0 = legacy 1001-1012 only
  const StreamSystem(this.name, this.bands, this.msm);
}

/// The systems in the stream, in a fixed order; anything malformed is skipped.
List<StreamSystem> streamSystems(Object? systems) {
  if (systems is! Map) {
    return const [];
  }
  final out = <StreamSystem>[];
  for (final name in streamSysOrder) {
    final e = systems[name];
    if (e is! Map) {
      continue;
    }
    final b = e["bands"], m = e["msm"];
    out.add(StreamSystem(name, b is List ? [for (final x in b) if (x is String) x] : const [], m is int ? m : 0));
  }
  return out;
}

/// "GPS  L1, L2, L5 (MSM7)"; legacy messages are named so.
String streamSystemLine(StreamSystem s) {
  final bands = s.bands.isEmpty ? "-" : s.bands.join(", ");
  return "${s.name}  $bands (${s.msm > 0 ? "MSM${s.msm}" : tr("legacy messages")})";
}

/// The station and other messages a stream may carry, by message type: label and value.
List<(String, String)> streamExtras(Object? types, {required bool glonass}) {
  final t = <int>{};
  if (types is Map) {
    for (final k in types.keys) {
      final n = int.tryParse("$k");
      if (n != null) {
        t.add(n);
      }
    }
  }
  if (t.isEmpty) {
    return const [];
  }
  String has(List<int> ids) {
    final seen = [for (final i in ids) if (t.contains(i)) "$i"];
    return seen.isEmpty ? tr("not sent") : seen.join(", ");
  }

  return [
    (tr("Station position"), has(const [1005, 1006])),
    (tr("Antenna description"), has(const [1007, 1008, 1033])),
    if (glonass) (tr("GLONASS biases"), has(const [1230])),
  ];
}

/// The systems the receiver uses in its fix (satellites marked used), as stream names.
Set<String> receiverSystemsUsed(List<Sat> sats) => {
      for (final s in sats)
        if (s.used && talkerSys.containsKey(s.sys)) talkerSys[s.sys]!
    };

/// Km between the stream's station and the receiver, or null when either is unknown.
double? baseDistanceKm(Map<Object?, Object?> status, Object? lat, Object? lon) {
  final bl = status["base_lat"], bo = status["base_lon"];
  if (bl is! num || bo is! num || lat is! num || lon is! num) {
    return null;
  }
  if (!lat.isFinite || !lon.isFinite || lat.abs() > 90 || lon.abs() > 180) {
    return null;
  }
  return distanceKm(bl.toDouble(), bo.toDouble(), lat.toDouble(), lon.toDouble());
}

/// Since when the fix has been RTK float (ms), carried by the shell from one call to the next.
int? floatSinceStep(int? since, int fix, int nowMs) => fix == 5 ? (since ?? nowMs) : null;

/// Thresholds; the numbers stated so a hint can name them.
const staleDataS = 10; // no stream data for this long while connected
const rxAgeOldS = 30; // the receiver's own age of corrections
const notUsedAfterS = 60; // data flowing this long, the fix still autonomous
const floatLongS = 300; // RTK float this long
const farBaseKm = 30.0; // station farther than this

class RtkInputs {
  final bool on; // corrections switched on for the session
  final bool radio; // the source is a USB serial radio (WP16), not a caster
  final bool miles; // the base distance in miles (a feet unit is chosen)
  final bool connected;
  final int? upS, lastDataS;
  final List<StreamSystem> stream;
  final Set<String> rxUsed;
  final int fix; // GGA quality 0..8, -1 unknown
  final int? floatS;
  final double? baseKm, rxAgeS;
  const RtkInputs({
    required this.on,
    this.radio = false,
    this.miles = false,
    required this.connected,
    this.upS,
    this.lastDataS,
    this.stream = const [],
    this.rxUsed = const {},
    this.fix = -1,
    this.floatS,
    this.baseKm,
    this.rxAgeS,
  });
}

class RtkHint {
  final String id, cause, action;
  const RtkHint(this.id, this.cause, this.action);
}

/// The hints that apply now, most basic first; empty when nothing is wrong or nothing is known.
List<RtkHint> rtkHints(RtkInputs i) {
  if (!i.on) {
    return const [];
  }
  if (!i.connected) {
    return [
      RtkHint("none", tr("No corrections are arriving"),
          i.radio
              ? tr("Check that the radio is plugged in and allowed, and that it receives the base.")
              : tr("Check the caster, stream and login in Settings, and that the phone has internet."))
    ];
  }
  final out = <RtkHint>[];
  final flowing = i.lastDataS != null && i.lastDataS! < staleDataS;
  if (i.lastDataS != null && i.lastDataS! >= staleDataS) {
    out.add(i.radio
        ? RtkHint("stale", tr("The radio sends nothing for {dur}", {"dur": durationText(i.lastDataS!)}),
            tr("The radio is open but receives nothing: check the base, its range and the radio's channel and speed."))
        : RtkHint("stale", tr("The caster sends nothing for {dur}", {"dur": durationText(i.lastDataS!)}),
            tr("The stream is connected but empty: its base may be offline. Try again later or choose another stream.")));
  }
  final rtk = i.fix == 4;
  if (flowing && i.rxAgeS != null && i.rxAgeS! > rxAgeOldS) {
    out.add(RtkHint("rx_old", tr("The receiver's corrections are {s} s old", {"s": i.rxAgeS!.round()}),
        tr("Data arrives here but the receiver does not apply it: check that it takes RTCM 3 on the port this app writes to.")));
  }
  final streamSys = {for (final s in i.stream) s.name};
  final rxSys = i.rxUsed.difference(const {"SBAS"});
  if (streamSys.isNotEmpty && rxSys.isNotEmpty) {
    final common = rxSys.intersection(streamSys);
    final missing = [for (final s in streamSysOrder) if (rxSys.contains(s) && !streamSys.contains(s)) s];
    if (common.isEmpty) {
      out.add(RtkHint("no_common", tr("The stream has no data for the systems the receiver uses ({sys})", {"sys": missing.join(", ")}),
          tr("Choose a stream that carries them, or turn on in the receiver a system the stream carries.")));
    } else if (missing.isNotEmpty && !rtk) {
      out.add(RtkHint("missing", tr("The stream has no data for {sys}", {"sys": missing.join(", ")}),
          tr("Those satellites do not count for RTK. A stream that carries them adds them.")));
    }
  }
  if (flowing && (i.upS ?? 0) >= notUsedAfterS && i.fix == 1 && i.rxAgeS == null) {
    out.add(RtkHint("not_used", tr("Corrections arrive but the receiver's fix is still autonomous"),
        tr("Check that the receiver takes RTCM 3 input on the port this app writes to and that its RTK mode is on. Some receivers need this set with the maker's tool.")));
  }
  if (i.fix == 5 && (i.floatS ?? 0) >= floatLongS) {
    out.add(RtkHint("float", tr("RTK float for {dur}", {"dur": durationText(i.floatS!)}),
        tr("A fixed solution needs a clear view of the sky and a nearby base. Move away from buildings and trees, and check the base distance.")));
  }
  if (!rtk && i.baseKm != null && i.baseKm! > farBaseKm) {
    out.add(RtkHint("far", tr("The base station is {km} away", {"km": kmText(i.baseKm!, miles: i.miles)}),
        tr("The farther the base, the slower and less likely an RTK fix. A nearer stream or a network (VRS) stream helps.")));
  }
  return out;
}

/// Seconds, rounded down, for the float clock; null before it started.
int? floatSeconds(int? since, int nowMs) => since == null ? null : math.max(0, (nowMs - since) ~/ 1000);

/// The session rows WP14 adds under the corrections counters: the phone position's state, the
/// caster kept over a lost receiver link, the wait between tries, and the file.
List<(String, String)> correctionsLinkRows(Map<Object?, Object?> s, {required bool connected}) {
  final out = <(String, String)>[];
  final g = s["gga_reason"];
  if (g is String && g.isNotEmpty) {
    out.add((tr("Position to the caster"), trFrom(g)));
  }
  final away = s["kept_away_s"], dropped = s["dropped_away_bytes"];
  if (away is int) {
    out.add((tr("Receiver link"), tr("lost {dur} ago; caster kept up to 10 min", {"dur": durationText(away)})));
    if (dropped is int && dropped > 0) {
      out.add((tr("Not sent meanwhile"), sizeText(dropped))); // "2.5 MB", not a raw byte count (R13-A10)
    }
  }
  final retry = s["retry_s"];
  if (!connected && retry is int && retry > 0) {
    out.add((tr("Next try"), tr("{dur} after the last one", {"dur": durationText(retry)})));
  }
  if (s["rec_rtcm"] == true) {
    out.add((tr("Saved to a file"), tr("Yes, with the recording")));
  }
  return out;
}
