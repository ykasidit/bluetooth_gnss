// WP15 pure logic: band names, per-signal C/N0 from the parser, feet-and-inches / US survey
// feet, the fix badge, the trip figures, decoded UBX / RTCM frames, the compass maths.
// Frame samples: real messages from the pyubx2 / pyrtcm test suites (BSD-3-Clause), their
// reference decodes taken with those libraries; MON-VER is built here from pyubx2's expected
// strings (no raw sample there).
import 'dart:math' as math;

import 'package:bluetooth_gnss/alarm_logic.dart';
import 'package:bluetooth_gnss/compass_logic.dart';
import 'package:bluetooth_gnss/coord_format.dart';
import 'package:bluetooth_gnss/fix_badge.dart';
import 'package:bluetooth_gnss/gnss_view.dart';
import 'package:bluetooth_gnss/rx_data_logic.dart';
import 'package:bluetooth_gnss/rx_decode.dart';
import 'package:bluetooth_gnss/signal_names.dart';
import 'package:bluetooth_gnss/trip_logic.dart';
import 'package:flutter_test/flutter_test.dart';

const r1005 = "D3 00 13 3E D0 00 03 8A 58 D9 49 3C 87 2F 34 10 9D 07 D6 AF 48 20 5A D7 F7";
const r1077 = "D3 01 0D 43 50 00 30 AB 88 A6 00 00 05 47 58 02 00 00 00 00 20 00 80 00 7F 7F 5A 5A 5A 8A 42 1A "
    "82 5A 92 5A 38 00 00 00 00 00 0D 11 E1 A4 74 66 3A 66 E3 4C 2C B1 7E 9D F6 87 AF A0 EE FF 98 14 "
    "28 42 21 41 FC A9 FA 58 96 0A 89 4B 91 97 31 19 63 B6 04 A9 E1 46 39 6C C3 8E 65 D8 E1 AA 73 A5 "
    "1F 3F E9 79 63 97 98 C6 1F 60 29 C9 DC 6B A5 8E BC 5A 02 53 50 82 59 75 06 65 78 06 59 00 78 10 "
    "4E F8 54 00 05 B0 FA 83 90 A2 83 89 DC FC F1 6C 7C FE 57 7E 5C DB 7E 68 1C 06 C3 82 07 23 07 FA "
    "E6 70 7A F0 03 AA AA AA AA AA AA AA AA AA AA AA AA AA AA AA AA A9 3A AA AA AA A0 00 0B 42 60 AC "
    "27 09 C2 50 B4 2E 0B 82 70 88 2D 09 81 F0 B4 2E 0A 42 DF 8D C1 6B EF F7 DE B7 FA F0 18 13 27 F5 "
    "2F EA A2 4A E4 99 22 54 04 B8 19 EC B5 59 DE 73 BC 10 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
    "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 A9 74 D0";
const r1087 = "D3 00 C3 43 F0 00 4A 0A BD 66 00 00 1C 07 01 00 00 00 00 00 20 80 00 00 7F FC 8A 80 92 98 84 8C "
    "9D 9B 0A 0F 54 4A BE 82 27 D0 6E 9F C4 FA CE 00 E8 54 1E E1 FE 5A 09 C0 27 A4 15 E6 41 D7 5F 3B "
    "C1 F2 85 60 2E BE 05 A3 27 B6 A6 7D B2 79 A4 F5 9D 6C 84 8A 98 4B 45 FC 21 A6 10 57 C8 10 6F 4D "
    "FC D4 E9 FC A4 3C 00 BB 0E 01 6D CC 1E D1 B6 1F C6 0F E6 98 F1 E7 5F 34 12 36 18 12 E1 05 F0 78 "
    "14 AA AA AA A2 A8 AA AA AA A2 AA AA AA AA AA AA AA 00 02 F0 A0 2F 0A 82 F0 9C 24 08 43 00 AC 30 "
    "0A 02 90 BF FF 80 4D 0A DA 13 53 94 A7 23 FB 21 F6 11 EF 25 DD F8 7A A0 F6 B3 00 40 00 00 00 00 "
    "00 00 00 00 00 00 76 27 AF";
const r1097 = "D3 00 91 44 90 00 30 AB 88 A6 00 00 01 80 04 12 00 00 00 00 20 01 00 00 7F E9 EA 8B 29 CA 60 00 "
    "00 50 20 2B 5A F8 85 7E 75 EF E0 34 E0 1F FD 01 F4 19 7F 89 81 A5 4E 3A A5 32 7E 15 68 36 65 DC "
    "18 DD EF 59 FB 2A 9F F3 3F FD 16 51 FE 24 4B E8 E5 3B EA 9C 5C 1F 97 44 20 D2 C9 F6 FB F5 F7 B8 "
    "19 FE D1 61 FF C8 C2 AA AA AA AA AA AA AA AA AA AA AA AA A0 05 C1 88 52 15 85 61 58 5A 18 85 61 "
    "78 69 52 D2 73 83 D7 07 C9 C4 B3 80 C5 67 8A D4 E1 D2 C3 96 00 08 79";
const r1127 = "D3 01 0D 46 70 00 30 AA AD E4 00 00 01 60 09 08 84 90 00 00 20 02 00 00 2F 55 54 0C 23 F2 5A 8A "
    "A2 72 54 12 B0 00 00 00 00 00 F0 F6 A7 B7 3B 49 24 47 AA 54 A1 59 7E FD FE 37 F5 E0 10 7C E4 0D "
    "A7 BE BF DF FE 94 02 7E 68 96 0E E5 89 A7 45 19 F4 F7 51 0E 7C E2 39 81 51 91 73 C6 F9 95 F8 43 "
    "AE CB F6 F9 A3 BD 83 B5 FB 06 9B 22 86 7E B7 7D 43 CA 7F 34 A1 06 0E B2 84 59 36 FB E2 95 7E 0E "
    "36 7B 2A DC AA AA AA AA AA AA AA AA AA AA AA AA AA AA 00 2D 0A 42 A0 B4 30 0B 82 A0 BC 30 0B 02 "
    "B0 D3 AD A0 63 D4 C7 AC C2 ED 18 DC 03 62 6F 2C D1 53 96 CC BF 50 00 00 00 00 00 00 00 00 00 00 "
    "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
    "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 "
    "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 B2 58 BC";
const r1230 = "D3 00 04 4C E0 00 80 ED ED D6";
const navPvt = "B5 62 01 07 5C 00 28 E2 2A 0C E6 07 02 08 08 29 3B 37 15 00 00 00 D0 7F 05 00 05 03 EA 1F 4E 10 "
    "BA 14 95 DB 1C 13 C6 19 01 00 72 D5 00 00 AD 02 00 00 E4 01 00 00 00 00 00 00 00 00 00 00 00 00 "
    "00 00 00 00 00 00 3E B7 BA 01 0A 00 00 00 CD C1 1E 00 0F 27 00 00 22 9E 45 33 00 00 00 00 00 00 "
    "00 00 12 71";
const ack1 = "B5 62 05 01 02 00 06 01 0F 38";

String _hex(List<int> b) => b.map((x) => x.toRadixString(16).padLeft(2, "0").toUpperCase()).join(" ");

List<int> _ubx(int cls, int id, List<int> p) {
  final f = [0xb5, 0x62, cls, id, p.length & 0xff, p.length >> 8, ...p];
  var a = 0, c = 0;
  for (var k = 2; k < f.length; k++) {
    a = (a + f[k]) & 0xff;
    c = (c + a) & 0xff;
  }
  return [...f, a, c];
}

List<int> _chars(String s, int n) => [...s.codeUnits, ...List.filled(n - s.length, 0)];

String? _row(RxDecoded d, String name) {
  for (final (k, v) in d.rows) {
    if (k == name) {
      return v;
    }
  }
  return null;
}

void main() {
  group('signal bands (NMEA 4.11 signal IDs)', () {
    test('names per system, unknown ids by number, never guessed', () {
      expect(signalName("GP", 1), "L1");
      expect(signalName("GP", 7), "L5");
      expect(signalName("GA", 2), "E5b");
      expect(signalName("GA", 7), "E1");
      expect(signalName("GB", 1), "B1I");
      expect(signalName("GB", 5), "B2a");
      expect(signalName("GL", 3), "G2");
      expect(signalName("GQ", 1), "L1");
      expect(signalName("GP", 9), "S9");
      expect(signalName("GP", 0xe), "SE");
      expect(signalName("XX", 1), "S1");
      expect(bandsPresent([("GP", 1), ("GP", 7), ("GA", 7), ("GP", 1)]), ["L1", "L5", "E1"]);
      expect(bandsPresent(const []), isEmpty);
    });

    test('parseSigs: good pairs kept sorted, garbage skipped, capped', () {
      expect(parseSigs([
        [7, 41.0],
        [1, 44]
      ]), [(1, 44.0), (7, 41.0)]);
      expect(parseSigs(null), isEmpty);
      expect(parseSigs("x"), isEmpty);
      expect(
          parseSigs([
            [0, 40],
            [16, 40],
            [1, -1],
            [2, 120],
            [3],
            "x",
            [1.5, 30],
            [4, double.nan]
          ]),
          isEmpty);
      expect(
          parseSigs([
            [1, 40],
            [1, 41]
          ]).length,
          1,
          reason: "one entry per signal id");
      expect(parseSigs([for (var i = 1; i <= 15; i++) [i, 30]]).length, maxSigs);
    });

    test('satellites from the parser carry their bands; a receiver without ids has none', () {
      final s = parseSats([
        {
          "sys": "GP",
          "prn": 5,
          "el": 40,
          "az": 120,
          "cn0": 41,
          "used": true,
          "sigs": [
            [1, 44],
            [7, 41]
          ]
        },
        {"sys": "GL", "prn": 70, "el": 10, "az": 20, "cn0": 33, "used": false},
      ]);
      expect(s!.first.sigs, [(1, 44.0), (7, 41.0)]);
      expect(s.last.sigs, isEmpty);
    });
  });

  group('length units', () {
    test('feet and inches, rounded as a whole (never 12.0")', () {
      expect(feetInchesText(1.6, 2), "5' 3.0\"");
      expect(feetInchesText(0.3048, 2), "1' 0.0\"");
      expect(feetInchesText(0.30479, 2), "1' 0.0\"", reason: "11.9996 in rounds up to the next foot");
      expect(feetInchesText(-0.0127, 2), "-0' 0.5\"");
      expect(feetInchesText(-0.0001, 2), "0' 0.0\"", reason: "no minus on zero");
      expect(feetInchesText(1.0, 1), "3' 3\"");
      expect(feetInchesText(1.0, 3), "3' 3.37\"");
      expect(lenText(1.6, LenUnit.feetInches, 2), ("5' 3.0\"", ""));
      expect(lenText(double.nan, LenUnit.feetInches, 2), ("-", ""));
      expect(lenText(null, LenUnit.usFeet, 2), ("-", "ftUS"));
    });

    test('US survey foot is 1200/3937 m, distinct from the international foot', () {
      expect(lenText(1000, LenUnit.usFeet, 3), ("3280.833", "ftUS"));
      expect(lenText(1000, LenUnit.feet, 3), ("3280.840", "ft"));
      expect(lenSym(LenUnit.metric), "m");
      expect(isFeetUnit(LenUnit.usFeet) && isFeetUnit(LenUnit.feetInches) && !isFeetUnit(LenUnit.metric), isTrue);
    });

    test('the stored choice: known values, anything else metric', () {
      expect(lenUnitOf("ft_in"), LenUnit.feetInches);
      expect(lenUnitOf("us_ft"), LenUnit.usFeet);
      expect(lenUnitOf("feet"), LenUnit.feet);
      expect(lenUnitOf("parsecs"), LenUnit.metric);
      expect(lenUnitOf(null), LenUnit.metric);
      for (final e in lenUnitPref.entries) {
        expect(lenUnitOf(e.value), e.key, reason: "round trip of ${e.value}");
      }
    });

    test('alarm accuracy labels and the args the service gets', () {
      expect(accLabel(15, LenUnit.feetInches), "0' 5.9\"");
      expect(accLabel(100, LenUnit.usFeet), "3.3 ftUS");
      expect(accLabel(5, LenUnit.feet), "0.16 ft");
      expect(accLabel(0, LenUnit.feetInches), "Off");
      for (final (pref, unit, feet) in [("ft_in", "ft_in", true), ("us_ft", "us_ft", true), ("metric", "metric", false), ("junk", "metric", false)]) {
        final a = alarmArgs((k) => k == "len_unit" ? pref : null);
        expect(a["alarm_len_unit"], unit);
        expect(a["alarm_feet"], feet, reason: "older services read alarm_feet");
      }
    });
  });

  group('fix badge', () {
    test('short words and tones per GGA quality', () {
      expect(fixBadgeOf(4, true).word, "RTK FIX");
      expect(fixBadgeOf(4, true).tone, FixTone.best);
      expect(fixBadgeOf(5, true).word, "FLOAT");
      expect(fixBadgeOf(1, true).word, "GNSS");
      expect(fixBadgeOf("2", true).word, "DGNSS");
      expect(fixBadgeOf("FloatRtk", true).tone, FixTone.good);
      expect(fixBadgeOf(0, true).tone, FixTone.bad);
      expect(fixBadgeOf(6, true).tone, FixTone.bad);
    });

    test('unknown and garbage: a dash, never a fix word', () {
      for (final q in [null, -1, 9, 99, "", "garbage", 3.5, const <int>[]]) {
        final m = fixBadgeOf(q, true);
        expect(m.word, "-", reason: "$q");
        expect(m.tone, FixTone.none);
        expect(m.spoken, contains("not known"));
      }
    });

    test('TalkBack says the full words and whether it is current', () {
      expect(fixBadgeOf(4, true).spoken, startsWith("Fix: "));
      expect(fixBadgeOf(4, true).spoken, isNot(contains("last known")));
      expect(fixBadgeOf(4, false).spoken, contains("last known"));
      expect(fixBadgeOf(4, false).live, isFalse);
    });
  });

  group('trip figures', () {
    // metres north of a start point on the equator, as latitude degrees
    double north(double m) => m / 6371008.8 * 180 / math.pi;

    test('a steady walk: distance, times, speeds', () {
      final s = TripState();
      for (var i = 0; i <= 100; i++) {
        tripStep(s, i * 1000, north(i * 1.5), 0, speed: 1.5, accH: 0.5, alt: 10);
      }
      final f = tripFigures(s);
      expect(f.distanceM, closeTo(150, 1.5));
      expect(f.sessionMs, 100000);
      expect(f.movingMs, 100000);
      expect(f.avgMovingSpeed!, closeTo(1.5, 0.02));
      expect(f.maxSpeed, 1.5);
      expect(f.ascentM, 0);
      expect(f.descentM, 0);
    });

    test('standing still with 3 m of noise and a 4 m accuracy adds nothing', () {
      final s = TripState();
      final r = math.Random(7);
      for (var i = 0; i < 600; i++) {
        tripStep(s, i * 1000, north((r.nextDouble() - 0.5) * 3), 0, speed: 0.1, accH: 4, alt: 10 + (r.nextDouble() - 0.5) * 2, accV: 6);
      }
      final f = tripFigures(s);
      expect(f.distanceM, 0);
      expect(f.movingMs, 0);
      expect(f.avgMovingSpeed, isNull);
      expect(f.ascentM + f.descentM, 0);
      expect(f.sessionMs, 599000);
    });

    test('a gap over 5 s and time going back count no distance', () {
      final s = TripState();
      tripStep(s, 0, 0, 0, speed: 2);
      tripStep(s, 1000, north(2), 0, speed: 2);
      tripStep(s, 60000, north(500), 0, speed: 2); // after a minute without fixes: not counted
      tripStep(s, 61000, north(502), 0, speed: 2);
      tripStep(s, 30000, north(9000), 0, speed: 2); // receiver clock back: a new anchor
      tripStep(s, 31000, north(9002), 0, speed: 2);
      final f = tripFigures(s);
      expect(f.distanceM, closeTo(6, 0.2));
      expect(f.sessionMs, 62000, reason: "time going back adds nothing; the gap is session time");
      expect(f.movingMs, 3000);
    });

    test('a one-epoch speed spike is not the maximum', () {
      final s = TripState();
      final sp = <double>[10, 10, 10, 250, 10, 12, 12, 11];
      for (var i = 0; i < sp.length; i++) {
        tripStep(s, i * 1000, north(i * 10.0), 0, speed: sp[i]);
      }
      expect(tripFigures(s).maxSpeed, 12);
    });

    test('ascent and descent counted in steps above the vertical accuracy (3 m at least)', () {
      final s = TripState();
      final alts = <double>[100, 101, 102, 104, 106, 108, 110, 109, 105, 100];
      for (var i = 0; i < alts.length; i++) {
        tripStep(s, i * 1000, north(i * 2.0), 0, alt: alts[i], accV: 1);
      }
      final f = tripFigures(s);
      expect(f.ascentM, closeTo(8, 1e-9), reason: "100 -> 104 -> 108; 110 is within 3 m of 108");
      expect(f.descentM, closeTo(8, 1e-9), reason: "108 -> 105 -> ... 100: 108 -> 100 in steps over 3 m");
    });

    test('bad input is ignored, clear starts again', () {
      final s = TripState();
      tripStep(s, 0, double.nan, 0);
      tripStep(s, 0, 91, 0);
      tripStep(s, 0, 0, 181);
      expect(s.lastMs, -1);
      tripStep(s, 0, 0, 0, speed: double.nan, alt: double.infinity, accH: -3);
      tripStep(s, 1000, north(5), 0, speed: -1, alt: double.nan);
      expect(tripFigures(s).distanceM, closeTo(5, 0.05));
      expect(tripFigures(s).maxSpeed, 0);
      tripClear(s);
      final f = tripFigures(s);
      expect([f.distanceM, f.sessionMs, f.movingMs, f.maxSpeed, f.ascentM, f.descentM], [0, 0, 0, 0, 0, 0]);
      expect(s.lastMs, -1);
    });

    test('texts', () {
      expect(tripDistanceText(950, false), ("950", "m"));
      expect(tripDistanceText(12345, false), ("12.35", "km"));
      expect(tripDistanceText(100, true), ("328", "ft"));
      expect(tripDistanceText(1609.344, true), ("1.00", "mi"));
      expect(tripDistanceText(double.nan, false).$1, "-");
      expect(tripDurationText(3723000), "1:02:03");
      expect(tripDurationText(65000), "01:05");
      expect(tripDurationText(-5), "00:00");
    });
  });

  group('decoded frames', () {
    test('NAV-PVT: the fields as pyubx2 reads them', () {
      final d = rxDecode("ubx", navPvt)!;
      expect(d.title, "UBX NAV-PVT");
      expect(_row(d, "Checksum"), "OK");
      expect(_row(d, "UTC"), "2022-02-08 08:41:59");
      expect(_row(d, "fixType"), "5 time only");
      expect(_row(d, "numSV"), "31");
      expect(_row(d, "lon"), "34.7738190 deg");
      expect(_row(d, "lat"), "32.0658325 deg");
      expect(_row(d, "height"), "72.134 m");
      expect(_row(d, "hMSL"), "54.642 m");
      expect(_row(d, "hAcc"), "0.685 m");
      expect(_row(d, "vAcc"), "0.484 m");
      expect(_row(d, "headMot"), "290.13822 deg");
      expect(_row(d, "pDOP"), "99.99");
      expect(_row(d, "gnssFixOK"), "1");
      expect(_row(d, "diffSoln"), "1");
      expect(d.notes, isEmpty);
    });

    test('NAV-SAT, MON-VER, ACK', () {
      final sat = rxDecode("ubx", _hex([0xb5, 0x62, 0x01, 0x35, 0x14, 0x00, 0, 0, 0, 0, 1, 1, 0, 0, 0, 0, 0x2b, 0x2a, 0xf0, 0x00, 0xfd, 0xff, 0x07, 0x07, 0, 0, 0x9b, 0x74]))!;
      expect(sat.title, "UBX NAV-SAT");
      expect(_row(sat, "Checksum"), "OK");
      expect(_row(sat, "numSvs"), "1");
      expect(_row(sat, "G00"), "cno 43  elev 42  azim 240  prRes -0.3  qualityInd 7  svUsed 0");
      final ver = rxDecode(
          "ubx", _hex(_ubx(0x0a, 0x04, [..._chars("EXT CORE 1.00 (f17067)", 30), ..._chars("00190000", 10), ..._chars("ROM BASE 0x118B2060", 30), ..._chars("FWVER=HPG 1.50", 30)])))!;
      expect(ver.title, "UBX MON-VER");
      expect(_row(ver, "swVersion"), "EXT CORE 1.00 (f17067)");
      expect(_row(ver, "hwVersion"), "00190000");
      expect([
        for (final (k, v) in ver.rows)
          if (k == "extension") v
      ], ["ROM BASE 0x118B2060", "FWVER=HPG 1.50"]);
      final ack = rxDecode("ubx", ack1)!;
      expect(ack.title, "UBX ACK-ACK");
      expect(_row(ack, "clsID / msgID"), "0x06 / 0x01");
      expect(_row(ack, "Checksum"), "OK");
      expect(rxDecode("ubx", _hex(_ubx(0x05, 0x00, [0x06, 0x8a])))!.title, "UBX ACK-NAK");
    });

    test('RTCM 1005 station coordinates as pyrtcm reads them', () {
      final d = rxDecode("rtcm", r1005)!;
      expect(_row(d, "CRC-24Q"), "OK");
      expect(_row(d, "DF002 message number"), "1005");
      expect(_row(d, "DF003 reference station ID"), "0");
      expect(_row(d, "DF025 ECEF X"), "4444030.8028 m");
      expect(_row(d, "DF026 ECEF Y"), "3085671.2349 m");
      expect(_row(d, "DF027 ECEF Z"), "3366658.2560 m");
    });

    test('RTCM MSM: satellites, signals and cells as pyrtcm reads them', () {
      for (final (hex, type, sats, sigs, cells) in [
        (r1077, "1077", 10, 2, 17),
        (r1087, "1087", 7, 2, 13),
        (r1097, "1097", 5, 2, 10),
        (r1127, "1127", 10, 2, 11),
      ]) {
        final d = rxDecode("rtcm", hex)!;
        expect(_row(d, "CRC-24Q"), "OK", reason: type);
        expect(_row(d, "DF002 message number"), type);
        expect(d.title, contains("MSM7"));
        expect([
          for (final (k, v) in d.rows)
            if (k.startsWith("MSM7")) v
        ], ["$sats satellites"], reason: type);
        expect(_row(d, "DF395 signals"), startsWith("$sigs:"), reason: type);
        expect(_row(d, "DF396 cells"), "$cells", reason: type);
      }
      expect(_row(rxDecode("rtcm", r1077)!, "DF394 satellites"), "5 7 9 13 14 15 17 19 20 30");
      expect(_row(rxDecode("rtcm", r1077)!, "epoch time"), "204137001 ms");
      expect(_row(rxDecode("rtcm", r1087)!, "DF034 epoch time"), "42119001 ms");
      expect(_row(rxDecode("rtcm", r1230)!, "DF002 message number"), "1230");
    });

    test('a damaged byte is a wrong checksum, not a silent value', () {
      final b = hexBytes(navPvt)!.$1;
      b[40] ^= 0x01;
      expect(_row(rxDecode("ubx", _hex(b))!, "Checksum"), "wrong");
      final r = hexBytes(r1005)!.$1;
      r[10] ^= 0x10;
      expect(_row(rxDecode("rtcm", _hex(r))!, "CRC-24Q"), "wrong");
    });

    test('every truncation of every sample decodes or says so, never throws', () {
      for (final (kind, hex) in [("ubx", navPvt), ("ubx", ack1), ("rtcm", r1005), ("rtcm", r1077), ("rtcm", r1087), ("rtcm", r1230)]) {
        final b = hexBytes(hex)!.$1;
        for (var n = 0; n <= b.length; n++) {
          final cut = _hex(b.sublist(0, n));
          final d = rxDecode(kind, n == b.length ? cut : "$cut ... (+${b.length - n} bytes)");
          if (n < b.length && d != null) {
            expect(d.notes.join(), contains("Only part"), reason: "$kind cut at $n");
          }
        }
      }
    });

    test('garbage: null or a plain answer, never a throw', () {
      final r = math.Random(15);
      for (var i = 0; i < 3000; i++) {
        final len = r.nextInt(80);
        final b = [for (var k = 0; k < len; k++) r.nextInt(256)];
        if (b.length > 2 && i.isEven) {
          b[0] = 0xb5;
          b[1] = 0x62;
        } else if (b.isNotEmpty && i % 3 == 0) {
          b[0] = 0xd3;
        }
        rxDecode("ubx", _hex(b));
        rxDecode("rtcm", _hex(b));
      }
      for (final t in ["", "zz", "B5 62 0", "B5 62 01 07 FF FF", "D3", "D3 03 FF 3E", "nmea", "B5  62", "D3 00 01 ... (+x bytes)"]) {
        expect(() => rxDecode("ubx", t), returnsNormally);
        expect(() => rxDecode("rtcm", t), returnsNormally);
      }
      expect(rxDecode("nmea", navPvt), isNull);
      expect(rxDecode("ubx", "not hex"), isNull);
      expect(rxDecode("ubx", r1005), isNull, reason: "an RTCM frame is not UBX");
      expect(rxDecode("ubx", _hex(_ubx(0x02, 0x15, [1, 2, 3])))!.notes.join(), contains("not decoded"));
    });

    test('the page cuts long frames for display; the full bytes stay for the decoder', () {
      final b = hexBytes(r1077)!.$1;
      final cut = rxHexCut(r1077);
      expect(cut, endsWith("... (+${b.length - rxHexShown} bytes)"));
      expect(hexBytes(cut)!.$1.length, rxHexShown);
      expect(rxHexCut(ack1), ack1);
      expect(rxHexCut("${_hex(b.sublist(0, 100))} ... (+20 bytes)"), endsWith("(+56 bytes)"));
    });
  });

  group('compass maths', () {
    test('events: good, none, malformed', () {
      final r = compassEventOf({"az_mag": 370.0, "acc": 3})!;
      expect(r.azMag, closeTo(10, 1e-9));
      expect(r.acc, 3);
      expect(compassEventOf({"none": true})!.none, isTrue);
      expect(compassEventOf({"az_mag": 10, "acc": 9})!.acc, compassAccUnreliable);
      for (final e in [
        null,
        "x",
        {"az_mag": double.nan},
        {"az_mag": "10"},
        {"az_mag": 1e9},
        <String, Object>{}
      ]) {
        expect(compassEventOf(e), isNull, reason: "$e");
      }
    });

    test('declination makes true north; unknown stays magnetic', () {
      expect(trueAzimuth(350, 15), (az: 5.0, trueNorth: true));
      expect(trueAzimuth(10, -12.5), (az: 357.5, trueNorth: true));
      expect(trueAzimuth(10, null), (az: 10.0, trueNorth: false));
      expect(trueAzimuth(10, double.nan).trueNorth, isFalse);
    });

    test('smoothing turns the short way through north', () {
      expect(compassSmooth(null, 359), 359);
      final h = compassSmooth(359, 1);
      expect(h > 359 || h < 1, isTrue, reason: "$h");
      var x = 350.0;
      for (var i = 0; i < 40; i++) {
        x = compassSmooth(x, 20);
      }
      expect(x, closeTo(20, 0.01));
      expect(turnDeg(350, 10), closeTo(20, 1e-9));
      expect(turnDeg(10, 350), closeTo(-20, 1e-9));
    });

    test('sky positions turn so the phone direction is up', () {
      (double, double) r((double, double) v) => (double.parse(v.$1.toStringAsFixed(9)) + 0.0, double.parse(v.$2.toStringAsFixed(9)) + 0.0);
      expect(r(skyTurned((1, 0), 90)), (0.0, 1.0), reason: "east is ahead when facing east");
      expect(r(skyTurned((0, 1), 90)), (-1.0, 0.0), reason: "north is to the left");
      expect(r(skyTurned((0, 1), 0)), (0.0, 1.0));
      expect(r(skyTurned((0, 1), 180)).$2, -1.0);
    });

    test('map rotation and its step', () {
      expect(mapRotationFor(90), -90);
      expect(mapRotationFor(270), 90);
      expect(mapRotationFor(0), 0);
      expect(mapTurnDue(-90, -90.5), isFalse);
      expect(mapTurnDue(-90, -92), isTrue);
      expect(mapTurnDue(179.7, -179.7), isFalse, reason: "one degree across the seam is not a turn of 359");
      expect(mapTurnDue(179, -179), isTrue);
      expect(headingWhole(359.6), 0);
    });
  });
}
