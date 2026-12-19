// Phase 3 (docs/phase3_spec.md): the view-state vectors. Records what reaches the event-stream
// half of the app (engine events, the 2 s state ticks, the two resets) during a drive through
// the real App, and the state that half derives after each input; replays inputs through the
// same Dart functions without the App. The Rust view module replays the same files.
import 'dart:convert';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart' show mockLocationSetStatus;
import 'package:bluetooth_gnss/fix_badge.dart' show fixWordLive;
import 'package:bluetooth_gnss/map_screen.dart' show mapExternalDevPos, mapExternalDevPosOri, positionIsLive;
import 'package:bluetooth_gnss/mock_options.dart' show mockHeldKmh;
import 'package:bluetooth_gnss/plot_logic.dart';
import 'package:bluetooth_gnss/session_plot.dart';
import 'package:bluetooth_gnss/status_logic.dart' show absentIsUnknown;
import 'package:bluetooth_gnss/trip_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';

/// Keys the handler writes or clears that an event does not always carry.
const _fixedKeys = ["ALL_GGA_count", "ALL_RMC_count", "rx_rate_hz", "rx_bytes_per_s", ...absentIsUnknown];

/// Wall-clock values (ms since 1970) are moved so a drive's first input is at [viewBase]: the
/// files then do not change with the day they were made. Differences are kept.
const viewBase = 1700000000000;
bool _isWall(int v) => v >= 1000000000000 && v <= 4000000000000;

/// One input: "event" (with ev and now), "tick" (now), "reset_status", "reset_plot".
class ViewInput {
  final String kind;
  final Map<String, dynamic>? ev;
  final int now;
  const ViewInput(this.kind, this.ev, this.now);
  Map<String, dynamic> toJson() => {"kind": kind, if (ev != null) "ev": viewJsonSafe(ev!), "now": now};
}

/// JSON with Dart's int / double kept apart: a double that is whole gets a type tag, because
/// the handler tests `is double` (jsonEncode writes 1.0 as 1.0, but other tools may not).
Object? tagged(Object? v) {
  if (v is double) {
    if (!v.isFinite) {
      return {"\$f": v.isNaN ? "nan" : (v > 0 ? "inf" : "-inf")};
    }
    return v == v.truncateToDouble() ? {"\$f": v} : v;
  }
  if (v is Map) {
    return {for (final e in v.entries) e.key.toString(): tagged(e.value)};
  }
  if (v is List) {
    return [for (final x in v) tagged(x)];
  }
  return v;
}

Object? untagged(Object? v) {
  if (v is Map) {
    if (v.length == 1 && v.containsKey("\$f")) {
      final f = v["\$f"];
      return switch (f) { "nan" => double.nan, "inf" => double.infinity, "-inf" => double.negativeInfinity, _ => (f as num).toDouble() };
    }
    return <String, dynamic>{for (final e in v.entries) e.key.toString(): untagged(e.value)};
  }
  if (v is List) {
    return [for (final x in v) untagged(x)];
  }
  return v;
}

Object? _shift(Object? v, int d) {
  if (v is int) {
    return _isWall(v) ? v + d : v;
  }
  if (v is Map) {
    return <String, dynamic>{for (final e in v.entries) e.key.toString(): _shift(e.value, d)};
  }
  if (v is List) {
    return [for (final x in v) _shift(x, d)];
  }
  return v;
}

class ViewRecorder {
  final inputs = <ViewInput>[];
  final live = <Map<String, dynamic>>[];
  final _keys = <String>{..._fixedKeys};

  void start() {
    viewFreshState(); // a fresh process: no track or session from the test before (one isolate runs them all)
    for (final k in _keys) {
      paramMap.putIfAbsent(k, () => ValueNotifier<dynamic>(''));
    }
    viewTap = (kind, ev, now) {
      // the drives clear paramMap at their start: keep every key subscribed, as the replay does
      if (kind == "event_in") {
        _keys.addAll(ev!.keys);
      }
      for (final k in _keys) {
        paramMap.putIfAbsent(k, () => ValueNotifier<dynamic>(''));
      }
      if (kind == "event_in") {
        return;
      }
      inputs.add(ViewInput(kind, ev == null ? null : Map<String, dynamic>.of(ev), now));
      live.add(viewSnapshot(_keys));
    };
  }

  void stop() => viewTap = null;

  /// Inputs moved to [viewBase] (see [_isWall]).
  List<ViewInput> shifted() {
    final first = inputs.where((i) => i.now != 0).map((i) => i.now).firstOrNull ?? viewBase;
    final d = viewBase - first;
    return [for (final i in inputs) ViewInput(i.kind, i.ev == null ? null : _shift(i.ev, d) as Map<String, dynamic>, i.now == 0 ? 0 : i.now + d)];
  }
}

/// What the Rust view state is given for an event: JSON, so a NaN or infinite double arrives as
/// null (Java view_feed writes them so); the replay feeds Dart the same (review P3-6).
Map<String, dynamic> viewJsonSafe(Map<String, dynamic> ev) {
  Object? safe(Object? v) => v is double && !v.isFinite
      ? null
      : v is Map
          ? <String, dynamic>{for (final e in v.entries) e.key.toString(): safe(e.value)}
          : v is List
              ? [for (final x in v) safe(x)]
              : v;
  return safe(ev) as Map<String, dynamic>;
}

/// Clears everything the event-stream half holds, as a fresh process would have it.
void viewFreshState() {
  viewTap = null;
  paramMap.clear();
  mockStatusReset();
  sessionPlotReset();
}

/// Replays [inputs] from a fresh state; one snapshot per input.
List<Map<String, dynamic>> viewReplay(List<ViewInput> inputs) {
  viewFreshState();
  final keys = <String>{..._fixedKeys};
  for (final k in keys) {
    paramMap[k] = ValueNotifier<dynamic>('');
  }
  final saved = clockMs;
  final out = <Map<String, dynamic>>[];
  try {
    for (final i in inputs) {
      switch (i.kind) {
        case "event":
          for (final k in i.ev!.keys) {
            if (keys.add(k)) {
              paramMap[k] = ValueNotifier<dynamic>('');
            }
          }
          clockMs = () => i.now;
          handleEngineEvent(viewJsonSafe(i.ev!));
        case "tick":
          mockStatusTick(i.now);
        case "reset_status":
          mockStatusReset();
        case "reset_plot":
          sessionPlotReset();
        case "clear_track":
          sessionTrackClear();
        case "clear_samples":
          sessionSamplesClear();
        default:
          throw ArgumentError("unknown input ${i.kind}");
      }
      out.add(viewSnapshot(keys));
    }
  } finally {
    clockMs = saved;
  }
  return out;
}

Map<String, dynamic>? _stats(PlotStats? s) => s == null
    ? null
    : {
        "n": s.n, "span_ms": s.spanMs, "mean_lat": s.meanLat, "mean_lon": s.meanLon, "mean_alt": s.meanAlt, "n_alt": s.nAlt,
        "sd_e": s.sdE, "sd_n": s.sdN, "sd_u": s.sdU, "drms": s.drms, "cep50": s.cep50, "cep95": s.cep95, "max_h": s.maxH,
        "ell_a": s.ellA, "ell_b": s.ellB, "ell_deg": s.ellDeg, "by_fix": s.byFix,
      };

/// What the event-stream half derives, after one input.
Map<String, dynamic> viewSnapshot(Set<String> keys) {
  final (st, age) = sendStateNotifier.value;
  final pts = sessionTrack.pts;
  final trip = tripFigures(sessionTrip);
  final r = sessionSamples;
  int at(int i) => (r.start + i) % samplesMax;
  final pos = mapExternalDevPos.value, ori = mapExternalDevPosOri.value;
  return {
    "send": {"state": st.name, "age_s": age, "live": sendIsLive(st), "values_live": valuesLive((st, age)), "fix_word_live": fixWordLive((st, age)), "pvt_off": pvtOffFeature.value},
    "mock_line": mockLocationSetStatus.value,
    "held_kmh": mockHeldKmh.value,
    "position_live": positionIsLive(),
    "sats": {
      "list": [for (final s in satsInView.value) {"sys": s.sys, "prn": s.prn, "el": s.el, "az": s.az, "cn0": s.cn0, "used": s.used, "sigs": [for (final g in s.sigs) [g.$1, g.$2]]}],
      "stale": satsStale.value,
      "used_prns": [for (final u in usedPrns.value) [u.$1, u.$2]],
      "no_gsv": noGsv.value,
    },
    "pos": {
      "marker": pos == null ? null : [pos.latitude, pos.longitude],
      "antenna": ori == null ? null : [ori.latitude, ori.longitude],
      "by_sys": {for (final e in posBySys.value.entries) e.key: [e.value.latitude, e.value.longitude]},
    },
    "params": {for (final k in (keys.toList()..sort())) k: paramMap[k]?.value},
    "track": {
      "n": pts.length,
      "segments": trackSegments(pts).length,
      "last": pts.isEmpty ? null : [pts.last.lat, pts.last.lon, pts.last.ms, pts.last.newSeg],
    },
    "trip": {
      "distance_m": trip.distanceM, "session_ms": trip.sessionMs, "moving_ms": trip.movingMs, "avg_moving_speed": trip.avgMovingSpeed,
      "max_speed": trip.maxSpeed, "ascent_m": trip.ascentM, "descent_m": trip.descentM,
    },
    "samples": {
      "n": r.length,
      "last": r.length == 0 ? null : [r.lat[at(r.length - 1)], r.lon[at(r.length - 1)], r.alt[at(r.length - 1)], r.fix[at(r.length - 1)], r.ms[at(r.length - 1)]],
      "all": _stats(plotStats(r)),
      "min1": _stats(plotStats(r, windowMs: 60000)),
    },
  };
}

/// One file line: the input and what it gave.
String viewLine(ViewInput i, Map<String, dynamic> out) => jsonEncode(tagged({"in": i.toJson(), "out": out}));

(ViewInput, Map<String, dynamic>) viewParse(String line) {
  final m = untagged(jsonDecode(line)) as Map<String, dynamic>;
  final i = m["in"] as Map<String, dynamic>;
  return (ViewInput(i["kind"] as String, (i["ev"] as Map?)?.cast<String, dynamic>(), i["now"] as int), m["out"] as Map<String, dynamic>);
}
