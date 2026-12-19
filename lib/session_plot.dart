// The shell around plot_logic.dart: the session's track and position samples fed from the
// engine events (channels.dart), cleared when a session starts, and the stored points kept in
// the preferences. Memory only for the track and samples; nothing here is logged (positions).
import 'dart:convert';

// ignore: deprecated_member_use -- pref and flutter_map still take package:flutter/material types; material_ui ones do not mix
import 'package:flutter/material.dart';
import 'package:pref/pref.dart';

import 'channels.dart' show viewTap;
import 'plot_logic.dart';
import 'status_logic.dart';
import 'trip_logic.dart';

final TrackState sessionTrack = TrackState();
final SampleRing sessionSamples = SampleRing();

/// The session's trip figures (WP15); memory only, cleared with the track.
final TripState sessionTrip = TripState();

/// Bumped at most once a second of fix time while the trip changes (the dashboard listens).
final ValueNotifier<int> tripVersion = ValueNotifier(0);
int _tripNotifiedMs = -1;

/// Bumped when the track gained a point or was cleared (at most once a second of fix time).
final ValueNotifier<int> trackVersion = ValueNotifier(0);

/// Bumped at most once a second of fix time while samples arrive: the plot recomputes on it,
/// and only while it is open.
final ValueNotifier<int> samplesVersion = ValueNotifier(0);
int _samplesNotifiedMs = -1;

/// How the service sent the height ("ellipsoidal" / "orthometric"), for a stored point.
String sessionHeightRef = "";

/// Map layers the person switched (kept for the run).
final ValueNotifier<bool> showTrack = ValueNotifier(true);
final ValueNotifier<bool> showStoredPoints = ValueNotifier(true);

double? _d(Object? v) => v is double ? v : (v is int ? v.toDouble() : null);

/// The timeline the fixes join the track, Trip and samples on ([fixClockStep]).
FixClock _fixClock = FixClock();

/// One engine event. The track takes the position the map draws (with a test offset, as the
/// marker); the samples take the receiver's own position (before any offset), so a stored
/// point is where the antenna is. A void fix ("Invalid") adds nothing.
/// [nowMs]: the phone's clock at the event's arrival (the engine-event handler gives it);
/// without it the receiver's time is used as it is.
void sessionPlotFeed(Map<String, dynamic> ev, {int? nowMs}) {
  final raw = ev["ANY_rmc_ts"];
  if (ev["status"] == "Invalid") {
    // an epoch without a fix: the step over it is not the receiver's interval (R25-A1)
    trackNoFix(sessionTrack);
    tripNoFix(sessionTrip);
    return;
  }
  if (raw is! int) {
    return;
  }
  final lat = _d(ev["lat"]), lon = _d(ev["lon"]);
  if (lat == null || lon == null) {
    return;
  }
  var ts = raw;
  if (nowMs != null) {
    ts = fixClockStep(_fixClock, raw, nowMs);
  }
  if (trackAdd(sessionTrack, lat, lon, ts)) {
    trackVersion.value++;
  }
  final bLat = _d(ev["mock_location_base_lat"]) ?? lat, bLon = _d(ev["mock_location_base_lon"]) ?? lon;
  final alt = _d(ev["mock_location_base_alt"]) ?? _d(ev["alt"]) ?? double.nan;
  final at = ev["alt_type"];
  if (at is String && at != sessionHeightRef) {
    sessionHeightRef = at;
  }
  tripStep(sessionTrip, ts, bLat, bLon,
      alt: alt.isNaN ? null : alt,
      speed: _d(ev["speed_m_s"]),
      accH: _d(ev["accuracy_h_m"]) ?? _d(ev["mock_location_set_accuracy"]),
      accV: _d(ev["accuracy_v_m"]));
  if (_tripNotifiedMs < 0 || ts - _tripNotifiedMs >= 1000 || ts < _tripNotifiedMs) {
    _tripNotifiedMs = ts;
    tripVersion.value++;
  }
  if (sampleAdd(sessionSamples, bLat, bLon, alt, fixIndex(fixQualityOf(ev)), ts) &&
      (_samplesNotifiedMs < 0 || ts - _samplesNotifiedMs >= 1000 || ts < _samplesNotifiedMs)) {
    _samplesNotifiedMs = ts;
    samplesVersion.value++;
  }
}

/// A new session: no track or samples from the last one.
void sessionPlotReset() {
  _fixClock = FixClock();
  trackClear(sessionTrack);
  sampleClear(sessionSamples);
  _samplesNotifiedMs = -1;
  sessionHeightRef = "";
  tripClear(sessionTrip);
  _tripNotifiedMs = -1;
  trackVersion.value++;
  samplesVersion.value++;
  tripVersion.value++;
  viewTap?.call("reset_plot", null, 0);
}

void sessionTrackClear() {
  trackClear(sessionTrack);
  trackVersion.value++;
  viewTap?.call("clear_track", null, 0);
}

void sessionSamplesClear() {
  sampleClear(sessionSamples);
  _samplesNotifiedMs = -1;
  samplesVersion.value++;
  viewTap?.call("clear_samples", null, 0);
}

// ---------------------------------------------------------------- stored points

/// Preference key of the stored points (JSON list). Masked in the settings log (secretSettings).
const storedPointsKey = "stored_points";

final ValueNotifier<List<StoredPoint>> storedPoints = ValueNotifier(const []);
bool _storedLoaded = false;

/// Reads the stored points once per run; damaged entries are left out.
void storedPointsLoad(BasePrefService p) {
  if (_storedLoaded) {
    return;
  }
  _storedLoaded = true;
  storedPoints.value = storedPointsParse(p.get<Object>(storedPointsKey));
}

/// The list was stored from a settings file: the copy read earlier in this run is replaced
/// (R14-B3: the map kept the old points and the next Store wrote them over the imported ones).
void storedPointsReload(BasePrefService p) {
  _storedLoaded = true;
  storedPoints.value = storedPointsParse(p.get<Object>(storedPointsKey));
}

List<StoredPoint> storedPointsParse(Object? raw) {
  if (raw is! String || raw.isEmpty) {
    return const [];
  }
  try {
    final l = jsonDecode(raw);
    if (l is! List) {
      return const [];
    }
    return [for (final o in l.take(storedPointsMax)) storedFromJson(o)].whereType<StoredPoint>().toList();
  } catch (_) {
    return const [];
  }
}

Future<void> _save(BasePrefService p, List<StoredPoint> l) async {
  storedPoints.value = List.unmodifiable(l);
  await p.set(storedPointsKey, jsonEncode([for (final x in l) storedToJson(x)]));
}

/// False when [storedPointsMax] are stored already (nothing is dropped to make room).
Future<bool> storedPointsAdd(BasePrefService p, StoredPoint pt) async {
  storedPointsLoad(p);
  if (storedPoints.value.length >= storedPointsMax) {
    return false;
  }
  await _save(p, [...storedPoints.value, pt]);
  return true;
}

Future<void> storedPointsDelete(BasePrefService p, int i) async {
  storedPointsLoad(p);
  final l = [...storedPoints.value];
  if (i >= 0 && i < l.length) {
    l.removeAt(i);
    await _save(p, l);
  }
}

Future<void> storedPointsClear(BasePrefService p) async {
  await _save(p, const []);
}

/// Tests: forget what was read.
void storedPointsForget() {
  _storedLoaded = false;
  storedPoints.value = const [];
}
