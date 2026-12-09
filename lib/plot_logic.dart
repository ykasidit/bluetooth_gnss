// The session track and the position samples behind the precision plot: bounded rings fed from
// the engine events, and the statistics (mean, standard deviation east / north / up, DRMS,
// CEP50 / CEP95, the 95 % error ellipse) computed from them. Pure: no clock, no IO, no widgets;
// times come in as the receiver's fix time (ms), so tests and the long run drive it directly.
// Positions here never reach the trace: nothing in this file logs.
import 'dart:collection';
import 'dart:math' as math;
import 'dart:typed_data';

/// Track points kept for the map: an hour at one point a second (Drogger GPS keeps 1800).
const trackMax = 3600;

/// At most one track point a second.
const trackMinGapMs = 1000;

/// A receiver standing still adds a point only after it moved this far, or [trackStillMs] passed.
const trackMinMoveM = 1.0;
const trackStillMs = 30000;

/// No fix for longer than this (link lost, tunnel) starts a new line: the map does not draw a
/// straight line over the gap.
const trackBreakMs = 5000;

/// The longest step between fixes taken as a receiver's own interval (as sendRhythmMaxMs).
const fixRhythmMaxMs = 30000;

/// How long a step between two fixes (receiver time) may be before it is a gap:
/// [trackBreakMs], or two of the receiver's own intervals and a second for a slower receiver.
/// The interval is the shorter of the two steps before this one ([prevDtMs], [prev2DtMs];
/// 0 = none, a step over [fixRhythmMaxMs] is a stop and tells nothing).
/// A receiver set to one fix every 10 s had every fix taken as a gap: no line on the map and
/// a Trip distance of 0 for the whole drive (R24-A1).
int fixBreakFor(int prevDtMs, int prev2DtMs) {
  var r = 0;
  for (final d in [prevDtMs, prev2DtMs]) {
    if (d > 0 && d <= fixRhythmMaxMs && (r == 0 || d < r)) {
      r = d;
    }
  }
  final slow = 2 * r + 1000;
  return r > 0 && slow > trackBreakMs ? slow : trackBreakMs;
}

/// Position samples for the precision plot: an hour at 10 Hz, 10 hours at 1 Hz.
const samplesMax = 36000;

/// Mean Earth radius (IUGG), metres: the plot spans metres, so a sphere is exact enough
/// (the difference to the ellipsoid's local radii is under 0.4 %).
const earthRadiusM = 6371008.8;

/// Chi-square with 2 degrees of freedom at 95 %, square root: scales a 1-sigma ellipse to 95 %.
const ellipse95 = 2.4477468;

/// Fix types by GGA quality number (as `fixQualityText`), used to colour and filter samples.
const fixNames = ["No fix", "Autonomous", "DGNSS", "PPS", "RTK fixed", "RTK float", "Dead reckoning", "Manual", "Simulation"];
const fixRtkFixed = 4;
const fixRtkFloat = 5;

/// The GGA quality as a number 0..8, or -1 when unknown: an int, its text, or the Rust parser's
/// FixType name ("Gps", "FloatRtk", ...).
int fixIndex(Object? q) {
  if (q is int) {
    return q >= 0 && q < fixNames.length ? q : -1;
  }
  if (q is! String || q.isEmpty) {
    return -1;
  }
  final n = int.tryParse(q);
  if (n != null) {
    return n >= 0 && n < fixNames.length ? n : -1;
  }
  const byName = {"invalid": 0, "gps": 1, "dgps": 2, "pps": 3, "rtk": 4, "floatrtk": 5, "estimated": 6, "manual": 7, "simulation": 8};
  return byName[q.toLowerCase()] ?? -1;
}

/// Metres east and north of [lat0]/[lon0] (local tangent plane, equirectangular).
(double, double) enOf(double lat, double lon, double lat0, double lon0) {
  const k = earthRadiusM * math.pi / 180;
  var dLon = lon - lon0;
  if (dLon > 180) {
    dLon -= 360;
  } else if (dLon < -180) {
    dLon += 360;
  }
  return (dLon * k * math.cos(lat0 * math.pi / 180), (lat - lat0) * k);
}

bool _isLatLon(double lat, double lon) => lat.isFinite && lon.isFinite && lat.abs() <= 90 && lon.abs() <= 180 && !(lat == 0 && lon == 0);

// ---------------------------------------------------------------- track

class TrackPt {
  final double lat;
  final double lon;
  final int ms;

  /// First point after a gap: the line restarts here.
  final bool newSeg;
  const TrackPt(this.lat, this.lon, this.ms, this.newSeg);
}

class TrackState {
  final ListQueue<TrackPt> pts = ListQueue<TrackPt>();

  /// Fix time of the last fix seen (taken or not), -1 = none yet.
  int lastFixMs = -1;

  /// The two steps before the last fix (receiver time), 0 = none: the receiver's interval ([fixBreakFor]).
  int prevDtMs = 0, prev2DtMs = 0;

  /// An epoch without a fix came since the last fix ([trackNoFix]).
  bool noFixSince = false;
}

/// A receiver time that stood this long over arriving fixes does not move (two events of one
/// epoch arrive together, and the slowest receiver's next epoch has a new time).
const fixTimeStuckMs = 3000;

/// The time a fix joins the track, Trip and samples with: the receiver's [tsMs], or the
/// phone's clock [nowMs] when that time cannot order fixes - it has no date (the parser's -1)
/// or has stood since [sinceMs] for [fixTimeStuckMs]. Such a receiver's map had no line and
/// its Trip distance stayed 0 while the marker moved (R29-A1). Returns (the receiver time
/// seen, the phone's clock when it was first seen, the time to use).
(int, int, int) fixTimeStep(int rawMs, int sinceMs, int tsMs, int nowMs) {
  if (tsMs <= 0) {
    return (tsMs, nowMs, nowMs);
  }
  if (tsMs != rawMs) {
    return (tsMs, nowMs, tsMs);
  }
  return (rawMs, sinceMs, nowMs - sinceMs >= fixTimeStuckMs ? nowMs : tsMs);
}

/// A receiver time this far ahead of what the phone's clock saw pass is a changed date (the
/// receiver learned the week between two fixes), not a gap: a link loss passes on both
/// clocks, and a DEMO file's own gaps (replayed at one epoch a second) are shorter.
const fixTimeJumpMs = 86400000;

/// One timeline for the track, Trip and samples ([fixClockStep]).
class FixClock {
  /// [fixTimeStep]'s state.
  int raw = 0, since = 0;

  /// The phone's clock orders the fixes now; any fix seen yet.
  bool phone = false, any = false;

  /// Added to the clock in use, so the timeline goes on over a change of clock.
  int off = 0;

  /// The last time given and the phone's clock it belongs to (a receiver time that repeats
  /// keeps the moment it was first seen).
  int lastUse = 0, lastNow = 0;
}

/// The time a fix joins the track, Trip and samples with: [fixTimeStep]'s, on ONE timeline.
/// Where the clock in use changes (the receiver's time stands or has no date, then moves
/// again; its date changes by more than [fixTimeJumpMs]) the timeline goes on by what the
/// phone's clock saw pass, never by the difference of the two clocks: Trip session time and
/// the samples' span had jumped by years for an old stamp, and a date that arrived behind
/// the phone's clock dropped every sample and cut the line (R30-A1, R30-A2). A receiver
/// whose time orders its fixes gets exactly its own time, gaps and steps back included.
int fixClockStep(FixClock c, int tsMs, int nowMs) {
  final (raw, since, use) = fixTimeStep(c.raw, c.since, tsMs, nowMs);
  final phone = tsMs <= 0 || use != tsMs;
  final first = since == nowMs; // this receiver time was not seen before
  c.raw = raw;
  c.since = since;
  final passed = nowMs > c.lastNow ? nowMs - c.lastNow : 0;
  if (c.any && (phone != c.phone || (!phone && first && use + c.off - c.lastUse > passed + fixTimeJumpMs))) {
    c.off = c.lastUse + passed - use;
  }
  c.phone = phone;
  c.any = true;
  final out = use + c.off;
  if (phone || first) {
    c.lastUse = out;
    c.lastNow = nowMs;
  }
  return out;
}

/// The receiver sent an epoch without a fix (void RMC): the step to the next fix is not its
/// interval. Fixes 8 s apart with void epochs between them (a 1 Hz receiver whose fix comes
/// and goes) had made 17 s the gap limit, and the map drew lines over the stretches without
/// a fix (R25-A1).
void trackNoFix(TrackState s) {
  s.noFixSince = true;
}

/// Feeds one fix; true when a point was added (the map redraws only then).
/// A fix time that goes back (a receiver reset, a new day bug) restarts the line, as a gap does.
bool trackAdd(TrackState s, double lat, double lon, int ms) {
  if (!_isLatLon(lat, lon)) {
    return false;
  }
  final step = s.lastFixMs >= 0 && ms > s.lastFixMs ? ms - s.lastFixMs : 0;
  final gap = s.lastFixMs < 0 || ms < s.lastFixMs || step > fixBreakFor(s.prevDtMs, s.prev2DtMs);
  s.lastFixMs = ms;
  s.prev2DtMs = s.prevDtMs;
  s.prevDtMs = s.noFixSince ? 0 : step;
  s.noFixSince = false;
  if (!gap && s.pts.isNotEmpty) {
    final last = s.pts.last;
    final dt = ms - last.ms;
    if (dt < trackMinGapMs) {
      return false;
    }
    final (e, n) = enOf(lat, lon, last.lat, last.lon);
    if (dt < trackStillMs && e * e + n * n < trackMinMoveM * trackMinMoveM) {
      return false;
    }
  }
  s.pts.addLast(TrackPt(lat, lon, ms, gap));
  while (s.pts.length > trackMax) {
    s.pts.removeFirst();
  }
  return true;
}

void trackClear(TrackState s) {
  s.pts.clear();
  s.lastFixMs = -1;
  s.prevDtMs = 0;
  s.prev2DtMs = 0;
  s.noFixSince = false;
}

/// The track as lines: a new list at each gap.
List<List<TrackPt>> trackSegments(Iterable<TrackPt> pts) {
  final out = <List<TrackPt>>[];
  for (final p in pts) {
    if (p.newSeg || out.isEmpty) {
      out.add([p]);
    } else {
      out.last.add(p);
    }
  }
  return out;
}

// ---------------------------------------------------------------- samples

/// A ring of position samples: fix time, lat, lon, height (NaN = unknown) and fix type, in
/// typed arrays so 36000 samples are 1.2 MB and nothing is allocated per sample.
class SampleRing {
  final Float64List ms = Float64List(samplesMax);
  final Float64List lat = Float64List(samplesMax);
  final Float64List lon = Float64List(samplesMax);
  final Float64List alt = Float64List(samplesMax);
  final Int8List fix = Int8List(samplesMax);
  int start = 0; // index of the oldest
  int length = 0;
}

int _at(SampleRing r, int i) => (r.start + i) % samplesMax;

/// Adds one valid fix. Returns false (nothing kept) for a position that is not one, or a fix
/// time older than the newest sample (the ring stays in time order; a receiver that went back
/// in time starts over).
bool sampleAdd(SampleRing r, double lat, double lon, double alt, int fix, int ms) {
  if (!_isLatLon(lat, lon)) {
    return false;
  }
  if (r.length > 0) {
    final newest = r.ms[_at(r, r.length - 1)];
    if (ms == newest) {
      return false; // the same epoch again (GGA and RMC events)
    }
    if (ms < newest) {
      sampleClear(r);
    }
  }
  final i = r.length < samplesMax ? _at(r, r.length) : r.start;
  if (r.length < samplesMax) {
    r.length++;
  } else {
    r.start = (r.start + 1) % samplesMax;
  }
  r.ms[i] = ms.toDouble();
  r.lat[i] = lat;
  r.lon[i] = lon;
  r.alt[i] = alt.isFinite ? alt : double.nan;
  r.fix[i] = fix < 0 || fix >= fixNames.length ? -1 : fix;
  return true;
}

void sampleClear(SampleRing r) {
  r.start = 0;
  r.length = 0;
}

/// Statistics over a window of samples. East / north / up are metres from the mean.
class PlotStats {
  final int n;
  final int spanMs;
  final double meanLat;
  final double meanLon;

  /// Mean height of the samples that had one, and how many did; null when none.
  final double? meanAlt;
  final int nAlt;
  final double? sdE;
  final double? sdN;
  final double? sdU;
  final double? drms;
  final double? cep50;
  final double? cep95;
  final double maxH;

  /// 1-sigma error ellipse: semi-axes in metres, major axis direction in degrees from north.
  final double? ellA;
  final double? ellB;
  final double? ellDeg;

  /// Samples per fix type (index as [fixNames]; the last slot = unknown).
  final List<int> byFix;

  /// Per sample in the window, oldest first: east, north, up (NaN = no height), fix, ms.
  final Float64List e;
  final Float64List nn;
  final Float64List u;
  final Int8List fix;
  final Float64List ms;
  const PlotStats({
    required this.n,
    required this.spanMs,
    required this.meanLat,
    required this.meanLon,
    required this.meanAlt,
    required this.nAlt,
    required this.sdE,
    required this.sdN,
    required this.sdU,
    required this.drms,
    required this.cep50,
    required this.cep95,
    required this.maxH,
    required this.ellA,
    required this.ellB,
    required this.ellDeg,
    required this.byFix,
    required this.e,
    required this.nn,
    required this.u,
    required this.fix,
    required this.ms,
  });
}

/// The p-th fraction (0..1] of sorted values, nearest rank: half / 95 % of the points are at
/// most this far from the mean.
double rankOf(List<double> sorted, double p) {
  final k = (p * sorted.length).ceil().clamp(1, sorted.length);
  return sorted[k - 1];
}

/// Statistics of the samples whose fix time is within [windowMs] of the newest (0 = all), and
/// of fix type [onlyFix] when it is >= 0. Null when no sample qualifies.
PlotStats? plotStats(SampleRing r, {int windowMs = 0, int onlyFix = -1}) {
  if (r.length == 0) {
    return null;
  }
  final newest = r.ms[_at(r, r.length - 1)];
  final idx = <int>[];
  for (var i = 0; i < r.length; i++) {
    final j = _at(r, i);
    if (windowMs > 0 && newest - r.ms[j] > windowMs) {
      continue;
    }
    if (onlyFix >= 0 && r.fix[j] != onlyFix) {
      continue;
    }
    idx.add(j);
  }
  final n = idx.length;
  if (n == 0) {
    return null;
  }
  // offsets from the first sample first: degrees around 1e2 lose centimetres when squared
  final lat0 = r.lat[idx.first], lon0 = r.lon[idx.first];
  final e = Float64List(n), nn = Float64List(n), u = Float64List(n), ms = Float64List(n);
  final fx = Int8List(n);
  var se = 0.0, sn = 0.0, su = 0.0;
  var nAlt = 0;
  final byFix = List<int>.filled(fixNames.length + 1, 0);
  for (var k = 0; k < n; k++) {
    final j = idx[k];
    final (de, dn) = enOf(r.lat[j], r.lon[j], lat0, lon0);
    e[k] = de;
    nn[k] = dn;
    se += de;
    sn += dn;
    u[k] = r.alt[j];
    if (!u[k].isNaN) {
      su += u[k];
      nAlt++;
    }
    fx[k] = r.fix[j];
    ms[k] = r.ms[j];
    byFix[r.fix[j] < 0 ? fixNames.length : r.fix[j]]++;
  }
  final me = se / n, mn = sn / n;
  final mu = nAlt > 0 ? su / nAlt : double.nan;
  var cee = 0.0, cnn = 0.0, cen = 0.0, cuu = 0.0;
  final dist = List<double>.filled(n, 0);
  var maxH = 0.0;
  for (var k = 0; k < n; k++) {
    e[k] -= me;
    nn[k] -= mn;
    cee += e[k] * e[k];
    cnn += nn[k] * nn[k];
    cen += e[k] * nn[k];
    if (!u[k].isNaN) {
      u[k] -= mu;
      cuu += u[k] * u[k];
    }
    dist[k] = math.sqrt(e[k] * e[k] + nn[k] * nn[k]);
    if (dist[k] > maxH) {
      maxH = dist[k];
    }
  }
  dist.sort();
  // back to degrees from the first sample (inverse of enOf)
  const k = earthRadiusM * math.pi / 180;
  final meanLat = lat0 + mn / k;
  var meanLon = lon0 + me / (k * math.cos(lat0 * math.pi / 180));
  if (meanLon > 180) {
    meanLon -= 360;
  } else if (meanLon < -180) {
    meanLon += 360;
  }
  double? sdE, sdN, sdU, drms, ellA, ellB, ellDeg, cep50, cep95;
  if (n >= 2) {
    final vee = cee / (n - 1), vnn = cnn / (n - 1), ven = cen / (n - 1);
    sdE = math.sqrt(vee);
    sdN = math.sqrt(vnn);
    drms = math.sqrt(vee + vnn);
    // eigenvalues of [[vee, ven], [ven, vnn]]
    final tr = vee + vnn, det = vee * vnn - ven * ven;
    final disc = math.sqrt(math.max(0, tr * tr / 4 - det));
    final l1 = tr / 2 + disc, l2 = math.max(0.0, tr / 2 - disc);
    ellA = math.sqrt(l1);
    ellB = math.sqrt(l2);
    // major axis direction: atan2(east, north) of the eigenvector, folded to 0..180
    final deg = 0.5 * math.atan2(2 * ven, vnn - vee) * 180 / math.pi;
    ellDeg = (deg + 180) % 180;
    cep50 = rankOf(dist, 0.5);
    cep95 = rankOf(dist, 0.95);
  }
  if (nAlt >= 2) {
    sdU = math.sqrt(cuu / (nAlt - 1));
  }
  return PlotStats(
    n: n,
    spanMs: (ms[n - 1] - ms[0]).round(),
    meanLat: meanLat,
    meanLon: meanLon,
    meanAlt: nAlt > 0 ? mu : null,
    nAlt: nAlt,
    sdE: sdE,
    sdN: sdN,
    sdU: sdU,
    drms: drms,
    cep50: cep50,
    cep95: cep95,
    maxH: maxH,
    ellA: ellA,
    ellB: ellB,
    ellDeg: ellDeg,
    byFix: byFix,
    e: e,
    nn: nn,
    u: u,
    fix: fx,
    ms: ms,
  );
}

/// The plot's half-width in metres: the 95 % circle (or the farthest point when that is
/// small) with room around it, rounded up to 1 / 2 / 5 x 10^k so ring labels are plain numbers.
double plotRadiusM(PlotStats s) {
  final want = math.max(s.cep95 ?? 0, s.maxH * 0.6) * 1.25;
  return niceUp(math.max(want, 0.01));
}

double niceUp(double v) {
  final p = math.pow(10, (math.log(v) / math.ln10).floor()).toDouble();
  for (final m in const [1.0, 2.0, 5.0, 10.0]) {
    if (m * p >= v - 1e-12) {
      return m * p;
    }
  }
  return 10 * p;
}

/// At most [max] indexes spread evenly over 0..n-1, always the last: the time chart draws
/// a few hundred points from an hour at 10 Hz.
List<int> thin(int n, int max) {
  if (n <= max) {
    return List<int>.generate(n, (i) => i);
  }
  final out = <int>[];
  final step = (n - 1) / (max - 1);
  for (var i = 0; i < max; i++) {
    out.add((i * step).round());
  }
  return out;
}

// ---------------------------------------------------------------- stored points

/// Points the person stored from the plot (the mean of a window), kept across runs.
const storedPointsMax = 200;

class StoredPoint {
  final double lat;
  final double lon;
  final double? alt;

  /// "ellipsoidal" / "orthometric" as the service sent the height, "" when it did not say.
  final String heightRef;
  final int n;
  final int spanS;
  final double? sdE;
  final double? sdN;
  final double? sdU;
  final double? cep95;

  /// The fix type most samples had, its name.
  final String fix;

  /// Phone time it was stored (ms since epoch, UTC).
  final int atMs;
  const StoredPoint({
    required this.lat,
    required this.lon,
    required this.alt,
    required this.heightRef,
    required this.n,
    required this.spanS,
    required this.sdE,
    required this.sdN,
    required this.sdU,
    required this.cep95,
    required this.fix,
    required this.atMs,
  });
}

String mainFix(List<int> byFix) {
  var best = -1, bestN = 0;
  for (var i = 0; i < byFix.length; i++) {
    if (byFix[i] > bestN) {
      bestN = byFix[i];
      best = i;
    }
  }
  return best < 0 || best >= fixNames.length ? "-" : fixNames[best];
}

StoredPoint storedFrom(PlotStats s, int nowMs, String heightRef) => StoredPoint(
      lat: s.meanLat,
      lon: s.meanLon,
      alt: s.meanAlt,
      heightRef: s.meanAlt == null ? "" : heightRef,
      n: s.n,
      spanS: (s.spanMs / 1000).round(),
      sdE: s.sdE,
      sdN: s.sdN,
      sdU: s.sdU,
      cep95: s.cep95,
      fix: mainFix(s.byFix),
      atMs: nowMs,
    );

Map<String, Object?> storedToJson(StoredPoint p) => {
      "lat": p.lat,
      "lon": p.lon,
      "alt": p.alt,
      "height_ref": p.heightRef,
      "n": p.n,
      "span_s": p.spanS,
      "sd_e": p.sdE,
      "sd_n": p.sdN,
      "sd_u": p.sdU,
      "cep95": p.cep95,
      "fix": p.fix,
      "at_ms": p.atMs,
    };

const int _dateMaxMs = 8640000000000000; // DateTime's range, ms either side of 1970

double? _optD(Object? v) => v is num && v.isFinite ? v.toDouble() : null;

/// A stored point read back; null for anything that is not one (a hand-edited or damaged
/// preferences file must not stop the page).
StoredPoint? storedFromJson(Object? o) {
  if (o is! Map) {
    return null;
  }
  final lat = _optD(o["lat"]), lon = _optD(o["lon"]);
  final n = o["n"], at = o["at_ms"];
  // a time DateTime cannot hold would throw where the point is shown or shared
  if (lat == null || lon == null || !_isLatLon(lat, lon) || n is! int || n < 1 || at is! int || at < -_dateMaxMs || at > _dateMaxMs) {
    return null;
  }
  final span = o["span_s"], fix = o["fix"], ref = o["height_ref"];
  return StoredPoint(
    lat: lat,
    lon: lon,
    alt: _optD(o["alt"]),
    heightRef: ref is String && (ref == "ellipsoidal" || ref == "orthometric") ? ref : "",
    n: n,
    spanS: span is int && span >= 0 ? span : 0,
    sdE: _optD(o["sd_e"]),
    sdN: _optD(o["sd_n"]),
    sdU: _optD(o["sd_u"]),
    cep95: _optD(o["cep95"]),
    fix: fix is String && fix.length <= 40 ? fix : "-",
    atMs: at,
  );
}

/// CSV of stored points (decimal degrees, metres), for Share.
String storedCsv(List<StoredPoint> pts) {
  String f(double? v, int d) => v == null ? "" : v.toStringAsFixed(d);
  final b = StringBuffer("time_utc,lat,lon,height_m,height_ref,samples,span_s,sd_east_m,sd_north_m,sd_up_m,cep95_m,fix\n");
  for (final p in pts) {
    final t = DateTime.fromMillisecondsSinceEpoch(p.atMs, isUtc: true).toIso8601String();
    b.writeln("$t,${p.lat.toStringAsFixed(9)},${p.lon.toStringAsFixed(9)},${f(p.alt, 3)},${p.heightRef},${p.n},${p.spanS},"
        "${f(p.sdE, 4)},${f(p.sdN, 4)},${f(p.sdU, 4)},${f(p.cep95, 4)},${p.fix}");
  }
  return b.toString();
}
