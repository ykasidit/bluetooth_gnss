// WP2: coordinate format, UTM, feet, local time (lib/coord_format.dart).
import 'package:bluetooth_gnss/coord_format.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  test('decimal degrees unchanged: 7 decimals and the hemisphere', () {
    expect(latFmt(48.1173, CoordFormat.dd), ("48.1173000", "N"));
    expect(lonFmt(-11.5166667, CoordFormat.dd), ("11.5166667", "W"));
    expect(latFmt(-0.0000001, CoordFormat.dd).$2, "S");
  });

  test('DM and DMS', () {
    expect(latFmt(48.1173, CoordFormat.dm), ("48° 07.03800'", "N"));
    expect(latFmt(48.1173, CoordFormat.dms), ("48° 07' 02.280\"", "N"));
    expect(lonFmt(-122.5, CoordFormat.dms), ("122° 30' 00.000\"", "W"));
    expect(latFmt(-33.85678, CoordFormat.dm), ("33° 51.40680'", "S"));
  });

  test('rounding carries: never 60 seconds or 60 minutes', () {
    // 0.9999999999 deg = 0 deg 59' 59.99999964"
    expect(latFmt(0.9999999999, CoordFormat.dms), ("1° 00' 00.000\"", "N"));
    expect(latFmt(0.9999999999, CoordFormat.dm), ("1° 00.00000'", "N"));
    // 10 deg 59' 59.9996" -> 11 deg 00' 00.000"
    expect(latFmt(10 + 59 / 60 + 59.9996 / 3600, CoordFormat.dms), ("11° 00' 00.000\"", "N"));
    expect(lonFmt(179.99999999, CoordFormat.dms), ("180° 00' 00.000\"", "E"));
  });

  test('unknown and out of range stay unknown', () {
    for (final f in CoordFormat.values) {
      expect(latFmt(null, f), ("-", ""));
      expect(latFmt(double.nan, f), ("-", ""));
      expect(latFmt(91.0, f), ("-", ""));
      expect(lonFmt(-180.5, f), ("-", ""));
      expect(lonFmt("12.5", f), ("-", ""));
    }
    expect(coordFormatOf("garbage"), CoordFormat.dd);
    expect(coordFormatOf(null), CoordFormat.dd);
    expect(coordFormatOf("dms"), CoordFormat.dms);
  });

  test('copy / share text', () {
    expect(positionText(48.1173, 11.5166667, CoordFormat.dd), "48.1173000,11.5166667");
    expect(positionText(48.1173, -11.5, CoordFormat.dm), "48° 07.03800' N, 11° 30.00000' W");
    expect(positionText(null, 11.5, CoordFormat.dms), "");
    expect(positionText(double.infinity, 11.5, CoordFormat.dd), "");
  });

  test('UTM: reference values', () {
    // the zone 31 central meridian at the equator
    var u = utmOf(0.0, 3.0)!;
    expect(u.zoneText, "31N");
    expect(u.easting, closeTo(500000.0, 0.001));
    expect(u.northing, closeTo(0.0, 0.001));
    // 0 N 0 E: the widely published 31N 166021.44 0.00
    u = utmOf(0.0, 0.0)!;
    expect(u.easting, closeTo(166021.443, 0.01));
    // 45 N on a central meridian: 0.9996 x the WGS84 meridian arc (4984944.378 m)
    u = utmOf(45.0, 9.0)!;
    expect(u.zoneText, "32T");
    expect(u.northing, closeTo(4982950.400, 0.01));
    // south: false northing 10 000 km, symmetric about the equator
    final s = utmOf(-45.0, 9.0)!;
    expect(s.northing, closeTo(10000000 - 4982950.400, 0.01));
    expect(s.zoneText, "32G");
    // east and west of a central meridian are mirror images
    final e = utmOf(30.0, 4.0)!, w = utmOf(30.0, 2.0)!;
    expect(e.easting - 500000, closeTo(500000 - w.easting, 0.001));
    expect(e.northing, closeTo(w.northing, 0.001));
  });

  test('UTM zone edges, Norway and Svalbard', () {
    expect(utmZone(0, -180), 1);
    expect(utmZone(0, 180), 60);
    expect(utmZone(0, 5.9999), 31);
    expect(utmZone(0, 6), 32);
    // Norway: 32V is widened west to 3 E
    expect(utmZone(60, 4), 32);
    expect(utmZone(60, 2.9), 31);
    expect(utmZone(64, 4), 31, reason: "64 N is band W, no exception");
    expect(utmZone(55.9, 4), 31);
    // Svalbard: 31X 33X 35X 37X only
    expect(utmZone(78, 8.9), 31);
    expect(utmZone(78, 9), 33);
    expect(utmZone(78, 20.9), 33);
    expect(utmZone(78, 21), 35);
    expect(utmZone(78, 33), 37);
    expect(utmZone(78, 42), 38);
    expect(utmZone(71.9, 9), 32);
    expect(utmOf(84.0, 10)!.zoneText, "33X");
    expect(utmOf(72.0, 10)!.band, "X");
    expect(utmOf(-80.0, 10)!.band, "C");
    expect(utmOf(60.0, 4.0)!.zoneText, "32V");
  });

  test('UTM outside its grid or unknown: none', () {
    expect(utmOf(84.01, 0), isNull);
    expect(utmOf(-80.01, 0), isNull);
    expect(utmOf(null, 0), isNull);
    expect(utmOf(double.nan, 0), isNull);
    expect(utmOf(0, 181), isNull);
    expect(utmOf("1", 0), isNull);
  });

  test('metres and feet', () {
    expect(lenText(100.0, LenUnit.metric, 1), ("100.0", "m"));
    expect(lenText(0.3048, LenUnit.feet, 2), ("1.00", "ft"));
    expect(lenText(-12.0, LenUnit.feet, 1), ("-39.4", "ft"));
    expect(lenText(null, LenUnit.feet, 1), ("-", "ft"));
    expect(lenText(double.nan, LenUnit.metric, 1), ("-", "m"));
    expect(lenUnitOf("feet"), LenUnit.feet);
    expect(lenUnitOf("x"), LenUnit.metric);
  });

  test('UTC and local time', () {
    final ms = DateTime.utc(2026, 12, 6, 14, 29, 58, 260).millisecondsSinceEpoch;
    expect(timeOfDayText(ms, TimeRef.utc), "14:29:58.26");
    expect(dateText(ms, TimeRef.utc), "2026-12-06");
    final local = DateTime.fromMillisecondsSinceEpoch(ms);
    expect(timeOfDayText(ms, TimeRef.local), startsWith("${local.hour.toString().padLeft(2, "0")}:"));
    expect(dateText(ms, TimeRef.local), "${local.year}-${local.month.toString().padLeft(2, "0")}-${local.day.toString().padLeft(2, "0")}");
    expect(timeOfDayText(null, TimeRef.local), "-");
    expect(timeOfDayText(0, TimeRef.utc), "-");
    expect(dateText(-5, TimeRef.local), "-");
    expect(timeLabel(TimeRef.local), "Local time");
    expect(timeRefOf("local"), TimeRef.local);
    expect(timeRefOf(null), TimeRef.utc);
  });
}
