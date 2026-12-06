import 'package:bluetooth_gnss/gnss_view.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  group('parseSats', () {
    test('good entries, sorted by system then PRN, used flag kept', () {
      final s = parseSats([
        {"sys": "GA", "prn": 3, "el": 40, "az": 120, "cn0": 38, "used": true},
        {"sys": "GP", "prn": 12, "el": 10.5, "az": 359.0, "cn0": 22.0, "used": false},
        {"sys": "GP", "prn": 2},
      ])!;
      expect([for (final x in s) "${x.sys}${x.prn}"], ["GP2", "GP12", "GA3"]);
      expect(s[0].el, isNull, reason: "a satellite without angles keeps them unknown");
      expect(s[1].cn0, 22.0);
      expect(s[2].used, isTrue);
    });
    test('not a list: no update; garbage entries skipped, never thrown', () {
      expect(parseSats(null), isNull);
      expect(parseSats({"a": 1}), isNull);
      final s = parseSats([
        "x",
        null,
        {"sys": "XX", "prn": 1},
        {"sys": "GP", "prn": "7"},
        {"sys": "GP", "prn": 0},
        {"sys": "GP", "prn": 5, "el": 91, "az": -1, "cn0": double.nan, "used": "yes"},
      ])!;
      expect(s.length, 1);
      expect([s[0].el, s[0].az, s[0].cn0, s[0].used], [null, null, null, false]);
    });
    test('capped at maxSats', () {
      final many = [for (var i = 1; i <= 200; i++) {"sys": "GP", "prn": i}];
      expect(parseSats(many)!.length, maxSats);
    });
  });

  test('satSummary: used and in view per system, in display order', () {
    final s = parseSats([
      {"sys": "GL", "prn": 70, "used": true},
      {"sys": "GP", "prn": 1, "used": true},
      {"sys": "GP", "prn": 2},
    ])!;
    expect(satSummary(s), [("GP", 1, 2), ("GL", 1, 1)]);
    expect(satSummary(const []), isEmpty);
  });

  test('parsePosBySys: good pairs kept, bad ones skipped', () {
    final p = parsePosBySys({
      "GN": [13.7, 100.5],
      "GP": [13.70001, 100.50001],
      "GA": [91.0, 0.0],
      "GLX": [1.0, 1.0],
      "GB": [1.0],
      "GQ": "x",
    })!;
    expect(p.keys.toList(), ["GN", "GP"]);
    expect(p["GN"]!.latitude, 13.7);
    expect(parsePosBySys([1, 2]), isNull);
  });

  test('latText / lonText: absolute value, 7 decimals, hemisphere', () {
    expect(latText(-33.8688), ("33.8688000", "S"));
    expect(latText(48.1173), ("48.1173000", "N"));
    expect(lonText(-179.99), ("179.9900000", "W"));
    expect(lonText(0.0), ("0.0000000", "E"));
    expect(latText(null), ("-", ""));
    expect(latText(double.nan), ("-", ""));
    expect(latText(95.0), ("-", ""));
  });

  test('fixed / utcText / utcDateText: unknown is "-"', () {
    expect(fixed(1.23456, 2), "1.23");
    expect(fixed(null, 2), "-");
    expect(fixed(double.infinity, 1), "-");
    final ms = DateTime.utc(2026, 12, 6, 14, 29, 58, 260).millisecondsSinceEpoch;
    expect(utcText(ms), "14:29:58.26");
    expect(utcDateText(ms), "2026-12-06");
    expect(utcText(0), "-");
    expect(utcDateText("x"), "-");
  });

  test('headingOf: only above the speed the service sends a bearing at', () {
    expect(headingOf(90.0, 2.0), 90.0);
    expect(headingOf(370.0, 2.0), 10.0);
    expect(headingOf(90.0, headingMinSpeedMs), isNull);
    expect(headingOf(90.0, 0.2), isNull);
    expect(headingOf(null, 5.0), isNull);
    expect(headingOf(double.nan, 5.0), isNull);
    expect(headingOf(90.0, null), isNull);
  });

  test('skyXY: zenith in the centre, north up, east right, below horizon hidden', () {
    final z = skyXY(const Sat("GP", 1, 90, 0, null, false))!;
    expect(z.$1.abs() < 1e-9 && z.$2.abs() < 1e-9, isTrue);
    final n = skyXY(const Sat("GP", 1, 0, 0, null, false))!;
    expect(n.$2, closeTo(1, 1e-9));
    final e = skyXY(const Sat("GP", 1, 0, 90, null, false))!;
    expect(e.$1, closeTo(1, 1e-9));
    expect(skyXY(const Sat("GP", 1, -5, 90, null, false)), isNull);
    expect(skyXY(const Sat("GP", 1, null, 90, null, false)), isNull);
  });
}
