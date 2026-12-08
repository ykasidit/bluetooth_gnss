// WP11 map and plots, the pure part: the bounded session track, the sample ring and the
// precision statistics (mean, sd E/N/U, DRMS, CEP50/95, error ellipse), stored points.
import 'dart:convert';
import 'dart:math' as math;

import 'package:bluetooth_gnss/plot_logic.dart';
import 'package:flutter_test/flutter_test.dart';

const lat0 = 48.1173, lon0 = 11.5167;
const mLat = 1 / (earthRadiusM * math.pi / 180); // degrees per metre north

double mLon(double lat) => mLat / math.cos(lat * math.pi / 180);

void main() {
  group('track', () {
    test('one point a second at most, a still receiver every 30 s, moving one per second', () {
      final s = TrackState();
      expect(trackAdd(s, lat0, lon0, 0), isTrue);
      expect(s.pts.single.newSeg, isTrue, reason: "the first point starts a line");
      // 10 Hz, standing still: nothing until 30 s
      var added = 0;
      for (var ms = 100; ms < 30000; ms += 100) {
        if (trackAdd(s, lat0, lon0, ms)) added++;
      }
      expect(added, 0);
      expect(trackAdd(s, lat0, lon0, 30000), isTrue);
      // 10 Hz, moving 10 m/s north: one point a second
      added = 0;
      for (var i = 1; i <= 100; i++) {
        if (trackAdd(s, lat0 + i * mLat, lon0, 30000 + i * 100)) added++;
      }
      expect(added, 10);
      expect(s.pts.where((p) => p.newSeg).length, 1);
    });

    test('a gap over 5 s or time going back starts a new line', () {
      final s = TrackState();
      trackAdd(s, lat0, lon0, 0);
      trackAdd(s, lat0 + 5 * mLat, lon0, 1000);
      expect(trackAdd(s, lat0 + 10 * mLat, lon0, 7000), isTrue);
      expect(s.pts.last.newSeg, isTrue);
      expect(trackAdd(s, lat0 + 20 * mLat, lon0, 500), isTrue, reason: "the receiver's clock went back");
      expect(s.pts.last.newSeg, isTrue);
      final segs = trackSegments(s.pts);
      expect(segs.map((l) => l.length).toList(), [2, 1, 1]);
    });

    test('bounded: a day at 10 Hz on the move keeps 3600 points, the newest', () {
      final s = TrackState();
      for (var i = 0; i < 24 * 3600 * 10; i += 7) {
        trackAdd(s, lat0 + (i % 50000) * mLat, lon0, i * 100);
      }
      expect(s.pts.length, trackMax);
      expect(s.pts.last.ms, greaterThan(24 * 3600 * 1000 - 2000));
    });

    test('not a position: NaN, out of range, 0/0 are refused', () {
      final s = TrackState();
      for (final (la, lo) in [(double.nan, 1.0), (1.0, double.infinity), (91.0, 0.5), (1.0, 181.0), (0.0, 0.0)]) {
        expect(trackAdd(s, la, lo, 0), isFalse);
      }
      expect(s.pts, isEmpty);
      trackAdd(s, lat0, lon0, 0);
      trackClear(s);
      expect(s.pts, isEmpty);
      expect(s.lastFixMs, -1);
    });
  });

  group('samples and statistics', () {
    test('a known cloud: mean, sd E/N/U, DRMS, CEP, ellipse', () {
      final r = SampleRing();
      // four points 1 m east / west and 2 m north / south of the centre, heights 10 +- 3
      final pts = [(1.0, 0.0, 13.0), (-1.0, 0.0, 7.0), (0.0, 2.0, 13.0), (0.0, -2.0, 7.0)];
      for (var i = 0; i < pts.length; i++) {
        final (e, n, h) = pts[i];
        expect(sampleAdd(r, lat0 + n * mLat, lon0 + e * mLon(lat0), h, 4, i * 100), isTrue);
      }
      final s = plotStats(r)!;
      expect(s.n, 4);
      expect(s.spanMs, 300);
      expect(s.meanLat, closeTo(lat0, 1e-9));
      expect(s.meanLon, closeTo(lon0, 1e-9));
      expect(s.meanAlt, closeTo(10, 1e-9));
      // sample sd (n-1): east sqrt(2/3), north sqrt(8/3), up sqrt(36/3)
      expect(s.sdE, closeTo(math.sqrt(2 / 3), 1e-4));
      expect(s.sdN, closeTo(math.sqrt(8 / 3), 1e-4));
      expect(s.sdU, closeTo(math.sqrt(12), 1e-9));
      expect(s.drms, closeTo(math.sqrt(10 / 3), 1e-4));
      expect(s.cep50, closeTo(1, 1e-4), reason: "two of four points within 1 m");
      expect(s.cep95, closeTo(2, 1e-4));
      expect(s.maxH, closeTo(2, 1e-4));
      expect(s.ellA, closeTo(s.sdN!, 1e-4), reason: "major axis = north");
      expect(s.ellB, closeTo(s.sdE!, 1e-4));
      expect(s.ellDeg! % 180, anyOf(closeTo(0, 0.01), closeTo(180, 0.01)));
      expect(s.byFix[4], 4);
      expect(mainFix(s.byFix), "RTK fixed");
    });

    test('a tilted line: the ellipse points along it (north-east = 45 deg)', () {
      final r = SampleRing();
      for (var i = -5; i <= 5; i++) {
        sampleAdd(r, lat0 + i * mLat, lon0 + i * mLon(lat0), double.nan, 1, (i + 5) * 1000);
      }
      final s = plotStats(r)!;
      expect(s.ellDeg, closeTo(45, 0.01));
      expect(s.ellB, closeTo(0, 1e-3));
      expect(s.meanAlt, isNull, reason: "no height: unknown, not 0");
      expect(s.sdU, isNull);
      expect(s.nAlt, 0);
    });

    test('a random cloud: empirical CEP50 near the Rayleigh value 1.1774 sigma, CEP95 near 2.4477', () {
      final r = SampleRing();
      final rnd = math.Random(7);
      double g() => math.sqrt(-2 * math.log(1 - rnd.nextDouble())) * math.cos(2 * math.pi * rnd.nextDouble());
      for (var i = 0; i < 20000; i++) {
        sampleAdd(r, lat0 + 0.02 * g() * mLat, lon0 + 0.02 * g() * mLon(lat0), 500 + 0.03 * g(), 4, i * 100);
      }
      final s = plotStats(r)!;
      expect(s.sdE, closeTo(0.02, 0.0007));
      expect(s.sdN, closeTo(0.02, 0.0007));
      expect(s.sdU, closeTo(0.03, 0.001));
      expect(s.cep50, closeTo(1.1774 * 0.02, 0.001));
      expect(s.cep95, closeTo(2.4477 * 0.02, 0.002));
      expect(s.meanAlt, closeTo(500, 0.002));
    });

    test('window and fix filter; one sample has no spread', () {
      final r = SampleRing();
      for (var i = 0; i < 600; i++) {
        sampleAdd(r, lat0 + (i % 3) * mLat, lon0, 1, i < 300 ? 5 : 4, i * 1000);
      }
      expect(plotStats(r)!.n, 600);
      expect(plotStats(r, windowMs: 60000)!.n, 61, reason: "the newest and the 60 s before it");
      expect(plotStats(r, onlyFix: fixRtkFloat)!.n, 300);
      expect(plotStats(r, onlyFix: 2), isNull);
      final one = SampleRing();
      sampleAdd(one, lat0, lon0, 1, -1, 0);
      final s = plotStats(one)!;
      expect(s.n, 1);
      expect(s.sdE, isNull, reason: "one sample has no standard deviation: unknown");
      expect(s.cep95, isNull);
      expect(s.byFix.last, 1, reason: "unknown fix type counted apart");
      expect(plotStats(SampleRing()), isNull);
    });

    test('ring: bounded at 36000, oldest dropped, same epoch once, time going back starts over', () {
      final r = SampleRing();
      for (var i = 0; i < samplesMax + 500; i++) {
        sampleAdd(r, lat0, lon0 + i * 1e-9, 1, 1, i * 100);
      }
      expect(r.length, samplesMax);
      final s = plotStats(r)!;
      expect(s.ms.first, 500 * 100.0);
      expect(s.ms.last, (samplesMax + 499) * 100.0);
      expect(sampleAdd(r, lat0, lon0, 1, 1, (samplesMax + 499) * 100), isFalse, reason: "same epoch");
      expect(sampleAdd(r, lat0, lon0, 1, 1, 5), isTrue);
      expect(r.length, 1, reason: "the receiver's clock went back: a new series");
      expect(sampleAdd(r, double.nan, lon0, 1, 1, 10), isFalse);
      expect(sampleAdd(r, 0, 0, 1, 1, 10), isFalse);
      expect(r.length, 1);
    });

    test('across the antimeridian and near the pole: no 360 degree jumps', () {
      final r = SampleRing();
      sampleAdd(r, 10, 179.9999999, 0, 1, 0);
      sampleAdd(r, 10, -179.9999999, 0, 1, 100);
      final s = plotStats(r)!;
      expect(s.maxH, lessThan(0.05));
      expect(s.meanLon.abs(), closeTo(180, 1e-6));
    });

    test('fix types from every form the parser sends', () {
      expect(fixIndex(4), 4);
      expect(fixIndex("5"), 5);
      expect(fixIndex("FloatRtk"), 5);
      expect(fixIndex("Rtk"), 4);
      expect(fixIndex("Gps"), 1);
      expect(fixIndex(9), -1);
      expect(fixIndex("x"), -1);
      expect(fixIndex(null), -1);
      expect(fixIndex(""), -1);
      expect(fixIndex(2.0), -1);
    });

    test('plot radius: plain numbers around the 95 % circle', () {
      expect(niceUp(0.013), 0.02);
      expect(niceUp(0.2), closeTo(0.2, 1e-12));
      expect(niceUp(3.1), 5);
      expect(niceUp(7), 10);
      expect(thin(10, 20), List.generate(10, (i) => i));
      final t = thin(36000, 500);
      expect(t.length, 500);
      expect(t.first, 0);
      expect(t.last, 35999);
    });
  });

  group('stored points', () {
    test('from the mean, through JSON and back, and the CSV', () {
      final r = SampleRing();
      for (var i = 0; i < 10; i++) {
        sampleAdd(r, lat0 + (i.isEven ? 1 : -1) * 0.01 * mLat, lon0, 520.5, 4, i * 1000);
      }
      final p = storedFrom(plotStats(r)!, DateTime.utc(2026, 12, 8, 10).millisecondsSinceEpoch, "ellipsoidal");
      final back = storedFromJson(jsonDecode(jsonEncode(storedToJson(p))))!;
      expect(back.lat, closeTo(lat0, 1e-10));
      expect(back.alt, closeTo(520.5, 1e-9));
      expect(back.n, 10);
      expect(back.spanS, 9);
      expect(back.fix, "RTK fixed");
      final csv = storedCsv([back]);
      expect(csv.split("\n").first, startsWith("time_utc,lat,lon,height_m,height_ref,samples"));
      expect(csv, contains("2026-12-08T10:00:00.000Z,48.117300000,11.516700000,520.500,ellipsoidal,10,9,"));
    });

    test('damaged entries are skipped, never thrown', () {
      for (final bad in [null, 3, "x", [], {"lat": 1}, {"lat": "1", "lon": 2, "n": 1, "at_ms": 0}, {"lat": 95.0, "lon": 2.0, "n": 1, "at_ms": 0},
        {"lat": 1.0, "lon": 2.0, "n": 0, "at_ms": 0}, {"lat": 1.0, "lon": 2.0, "n": 3}]) {
        expect(storedFromJson(bad), isNull, reason: "$bad");
      }
      final ok = storedFromJson({"lat": 1.0, "lon": 2.0, "n": 3, "at_ms": 0, "alt": "x", "fix": 7, "span_s": -4})!;
      expect(ok.alt, isNull);
      expect(ok.fix, "-");
      expect(ok.spanS, 0);
      expect(ok.heightRef, "");
    });
  });
}
