// WP18: the recording gate, renaming a recording (one menu per file), RINEX 3.04 export from
// UBX RXM-RAWX, the geoid model and datum settings. Pure parts directly; the Recorded files page
// and the settings through their widgets; the privacy rule (the trace gets counts, never a name).
import 'dart:io';
import 'dart:typed_data';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/coord_format.dart' show LenUnit;
import 'package:bluetooth_gnss/datum_logic.dart';
import 'package:bluetooth_gnss/datum_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/mock_options_logic.dart';
import 'package:bluetooth_gnss/recording_logic.dart';
import 'package:bluetooth_gnss/recording_view.dart';
import 'package:bluetooth_gnss/rinex.dart';
import 'package:bluetooth_gnss/rinex_export.dart';
import 'package:bluetooth_gnss/track_export.dart' show TrackExportCancelled;
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';
import 'support/rec_menu.dart';

const stamp = "2026-12-08_00-52-05";

// ---- synthetic UBX RXM-RAWX (u-blox UBX-18010854 layout) ----

class M {
  final double pr, cp;
  final double dopp;
  final int gnss, sv, sig, freq, lock, cno, trk;
  const M(this.gnss, this.sv, this.sig, {this.pr = 21000000.123, this.cp = 110000000.456, this.dopp = -1234.5, this.freq = 0, this.lock = 64500, this.cno = 42, this.trk = 7});
}

Uint8List rawxPayload(int week, double tow, List<M> ms, {int leap = 18}) {
  final b = ByteData(16 + 32 * ms.length);
  b.setFloat64(0, tow, Endian.little);
  b.setUint16(8, week, Endian.little);
  b.setInt8(10, leap);
  b.setUint8(11, ms.length);
  b.setUint8(12, 1);
  for (var k = 0; k < ms.length; k++) {
    final o = 16 + 32 * k, m = ms[k];
    b.setFloat64(o, m.pr, Endian.little);
    b.setFloat64(o + 8, m.cp, Endian.little);
    b.setFloat32(o + 16, m.dopp, Endian.little);
    b.setUint8(o + 20, m.gnss);
    b.setUint8(o + 21, m.sv);
    b.setUint8(o + 22, m.sig);
    b.setUint8(o + 23, m.freq);
    b.setUint16(o + 24, m.lock, Endian.little);
    b.setUint8(o + 26, m.cno);
    b.setUint8(o + 30, m.trk);
  }
  return b.buffer.asUint8List();
}

Uint8List ubx(int cls, int id, Uint8List p) {
  final f = Uint8List(8 + p.length);
  f[0] = 0xB5;
  f[1] = 0x62;
  f[2] = cls;
  f[3] = id;
  f[4] = p.length & 0xff;
  f[5] = p.length >> 8;
  f.setRange(6, 6 + p.length, p);
  var a = 0, c = 0;
  for (var k = 2; k < 6 + p.length; k++) {
    a = (a + f[k]) & 0xff;
    c = (c + a) & 0xff;
  }
  f[6 + p.length] = a;
  f[7 + p.length] = c;
  return f;
}

Uint8List rawx(int week, double tow, List<M> ms) => ubx(rawxClass, rawxId, rawxPayload(week, tow, ms));

const week = 2448; // + tow 208800 = 2026-12-08 10:00:00 GPS time
const tow0 = 208800.0;

List<String> headerLines(String text) => text.substring(0, text.indexOf("END OF HEADER") + 13).split("\n");

void main() {
  group("recording names and the gate (pure)", () {
    test("a given name sits between the stamp and the kind; anything else is not a recording", () {
      expect(recordedKind("${stamp}_Field 3_location.csv"), RecKind.positions);
      expect(recordedKind("${stamp}_2_北の畑_rx.txt"), RecKind.raw);
      expect(recStem("${stamp}_2_北の畑_rx.txt"), "${stamp}_2");
      expect(recLabel("${stamp}_2_北の畑_rx.txt"), "北の畑");
      expect(recLabel("${stamp}_rx.txt"), "");
      for (final n in ["${stamp}_a/b_rx.txt", "${stamp}_${"a" * 65}_rx.txt", "${stamp}_a*b_location.csv", "x_${stamp}_rx.txt"]) {
        expect(recordedKind(n), isNull, reason: n);
      }
    });

    test("label problems", () {
      expect(recLabelProblem("Field 3"), isNull);
      expect(recLabelProblem("  Ost-ufer.v2_b  "), isNull);
      expect(recLabelProblem("北の畑"), isNull);
      expect(recLabelProblem(""), "Type a name.");
      expect(recLabelProblem("   "), "Type a name.");
      expect(recLabelProblem("a" * 65), "At most 64 characters.");
      expect(recLabelProblem("a" * 64), isNull);
      for (final bad in ["a/b", r"a\b", "a:b", "a*b", "a?b", "a\nb", "a|b", "<a>", 'a"b']) {
        expect(recLabelProblem(bad), "Letters, digits, space, dot, dash and underscore only.", reason: bad);
      }
      expect(recLabelProblem("12"), contains("digits only"));
      expect(recLabelProblem(".."), contains("dot"));
      expect(recLabelProblem(".hidden"), contains("dot"));
    });

    test("a rename moves every file of the recording, or nothing", () {
      final names = ["${stamp}_location.csv", "${stamp}_rx.txt", "${stamp}_track.gpx", "2026-12-08_01-00-00_location.csv", "app_trace.txt"];
      final p = recRenamePlan("${stamp}_rx.txt", " Field 3 ", names, {});
      expect(p.problem, isNull);
      expect(p.moves, [
        ("${stamp}_location.csv", "${stamp}_Field 3_location.csv"),
        ("${stamp}_rx.txt", "${stamp}_Field 3_rx.txt"),
        ("${stamp}_track.gpx", "${stamp}_Field 3_track.gpx"),
      ]);
      // renamed again: the old name is replaced, the stamp stays first
      final again = recRenamePlan("${stamp}_Field 3_rx.txt", "B", ["${stamp}_Field 3_rx.txt", "${stamp}_Field 3_location.csv"], {});
      expect(again.moves.map((m) => m.$2), ["${stamp}_B_location.csv", "${stamp}_B_rx.txt"]);
      // a roll's files are their own recording
      expect(recRenamePlan("${stamp}_2_rx.txt", "x", ["${stamp}_2_rx.txt", "${stamp}_rx.txt"], {}).moves, [("${stamp}_2_rx.txt", "${stamp}_2_x_rx.txt")]);
      // refusals
      expect(recRenamePlan("${stamp}_rx.txt", "x", names, {"${stamp}_location.csv"}).problem, contains("being written"));
      expect(recRenamePlan("${stamp}_rx.txt", "a/b", names, {}).problem, isNotNull);
      expect(recRenamePlan("app_trace.txt", "x", names, {}).problem, "This is not a recording.");
      expect(recRenamePlan("${stamp}_B_rx.txt", "B", ["${stamp}_B_rx.txt"], {}).problem, "The recording already has this name.");
      final taken = recRenamePlan("${stamp}_rx.txt", "B", ["${stamp}_rx.txt", "${stamp}_location.csv", "${stamp}_B_location.csv"], {});
      expect(taken.problem, "A file with this name is already there.");
      expect(taken.moves, isEmpty);
    });

    test("gate args: offered values only, sent with the recording args", () async {
      await initPrefs({"rec_gate_acc_cm": 50, "rec_gate_fix": "fixed", "rec_gate_age_s": 10});
      final a = recArgs(app.prefService);
      expect(a["rec_gate_acc_cm"], 50);
      expect(a["rec_gate_fix"], "fixed");
      expect(a["rec_gate_age_s"], 10);
      expect(recGateOn(a), isTrue);
      await initPrefs({"rec_gate_acc_cm": 51, "rec_gate_fix": "rtk", "rec_gate_age_s": "x"});
      final b = recGateArgs(app.prefService);
      expect(b, {"rec_gate_acc_cm": 0, "rec_gate_fix": "any", "rec_gate_age_s": 0});
      expect(recGateOn(b), isFalse);
      await initPrefs();
      expect(recGateOn(recGateArgs(app.prefService)), isFalse, reason: "off by default");
    });

    test("gate texts", () {
      expect(gateAccLabel(0), "Off");
      expect(gateAccLabel(2), "2 cm or better");
      expect(gateAccLabel(200), "2 m or better");
      expect(gateAccLabel(50, unit: LenUnit.feet), "1.6 ft or better");
      expect(gateAccLabel(2, unit: LenUnit.feet), "0.07 ft or better");
      expect(gateAccLabel(50, unit: LenUnit.usFeet), "1.6 ftUS or better");
      expect(gateAccLabel(50, unit: LenUnit.feetInches), "1' 8\" or better");
      expect(gateAccLabel(10, unit: LenUnit.feetInches), "0' 3.9\" or better");
      expect(gateAccLabel(0, unit: LenUnit.feetInches), "Off");
      expect(gateFixLabel("fixed"), "RTK fixed only");
      expect(gateFixLabel("nonsense"), "Any fix");
      expect(gateAgeLabel(5), "5 s or newer");
      expect(recGateText(null, null), isNull);
      expect(recGateText(3, null), "Recording only good positions: 3 held back so far.");
      expect(recGateText(3, "fix"), "Recording only good positions: 3 held back so far, now: fix type not good enough.");
      expect(recGateText(0, "age"), contains("corrections too old or missing"));
    });
  });

  group("RINEX 3.04 (pure)", () {
    test("the UBX framer: split anywhere, text between, bad checksum and junk skipped", () {
      final f = rawx(week, tow0, const [M(0, 5, 0)]);
      final stream = <int>[...("\$GPGGA,1*00\r\n# Bluetooth GNSS: start\n").codeUnits, ...f, 0xB5, 0x00, ...f];
      for (final cut in [1, 2, 5, 7, 13, 50, stream.length - 3]) {
        final s = UbxScan();
        final got = [...ubxFeed(s, stream.sublist(0, cut)), ...ubxFeed(s, stream.sublist(cut))];
        expect(got.length, 2, reason: "cut at $cut");
        expect(got.first.cls, rawxClass);
      }
      final bad = Uint8List.fromList(f)..[f.length - 1] ^= 1;
      final s = UbxScan();
      expect(ubxFeed(s, [...bad, ...f]).length, 1);
      expect(s.badChecksum, 1);
      // a header claiming more than the largest RAWX is not a frame start
      final s2 = UbxScan();
      expect(ubxFeed(s2, [0xB5, 0x62, 2, 0x15, 0xff, 0xff, ...f]).length, 1);
      // a truncated frame waits, bounded by one frame
      final s3 = UbxScan();
      expect(ubxFeed(s3, f.sublist(0, f.length - 1)), isEmpty);
      expect(ubxFeed(s3, f.sublist(f.length - 1)).length, 1);
    });

    test("RAWX decode: length must match numMeas, a time that is not one is refused", () {
      expect(rawxDecode(rawxPayload(week, tow0, const [M(0, 5, 0), M(2, 11, 0)]))!.meas.length, 2);
      final p = rawxPayload(week, tow0, const [M(0, 5, 0)]);
      expect(rawxDecode(Uint8List.sublistView(p, 0, p.length - 1)), isNull);
      expect(rawxDecode(Uint8List(10)), isNull);
      expect(rawxDecode(rawxPayload(0, tow0, const [M(0, 5, 0)])), isNull, reason: "week 0");
      expect(rawxDecode(rawxPayload(week, 604800, const [M(0, 5, 0)])), isNull);
      expect(rawxDecode(rawxPayload(week, double.nan, const [M(0, 5, 0)])), isNull);
      expect(rawxDecode(rawxPayload(week, -1, const [M(0, 5, 0)])), isNull);
    });

    test("satellite names and signal codes (u-blox gnssId / sigId -> RINEX 3.04 tables)", () {
      expect(rinexSat(0, 5), "G05");
      expect(rinexSat(1, 123), "S23");
      expect(rinexSat(1, 99), isNull);
      expect(rinexSat(6, 24), "R24");
      expect(rinexSat(4, 1), isNull, reason: "IMES");
      expect(rinexSat(0, 0), isNull);
      expect(rinexCode(0, 0), "1C");
      expect(rinexCode(0, 3), "2L");
      expect(rinexCode(2, 1), "1B");
      expect(rinexCode(3, 0), "2I");
      expect(rinexCode(6, 2), "2C");
      expect(rinexCode(0, 99), isNull);
      expect(rinexSsi(0), 0);
      expect(rinexSsi(5), 1);
      expect(rinexSsi(42), 7);
      expect(rinexSsi(60), 9);
      expect(rinexTime(week, tow0 + 1.5), (2026, 12, 8, 10, 0, 1, 5000000));
      expect(rinexTime(week, tow0 + 0.99999999), (2026, 12, 8, 10, 0, 1, 0), reason: "rounding carries into the second");
    });

    RinexScan scanOf(List<RawxEpoch> es) {
      final s = RinexScan();
      for (final e in es) {
        rinexScanEpoch(s, e);
      }
      return s;
    }

    test("header: 60 columns + label, observation types, times, GLONASS slots", () {
      final e1 = rawxDecode(rawxPayload(week, tow0, const [M(0, 5, 0), M(0, 5, 3), M(6, 24, 0, freq: 9), M(2, 11, 1), M(4, 1, 0)]))!;
      final e2 = rawxDecode(rawxPayload(week, tow0 + 1, const [M(0, 5, 0)]))!;
      final s = scanOf([e1, e2]);
      expect(s.unknownSignals, 1, reason: "IMES");
      final h = rinexHeader(s, DateTime.utc(2026, 12, 9, 1, 2, 3));
      final lines = headerLines(h);
      for (final l in lines) {
        expect(l.length, lessThanOrEqualTo(80), reason: l);
        expect(l.length, greaterThan(60), reason: l);
      }
      expect(lines.first, "     3.04           OBSERVATION DATA    M                   RINEX VERSION / TYPE");
      expect(lines[1].substring(40, 60), "20261209 010203 UTC ");
      expect(lines.where((l) => l.endsWith("SYS / # / OBS TYPES")).toList(), [
        "G    8 C1C L1C D1C S1C C2L L2L D2L S2L                      SYS / # / OBS TYPES",
        "R    4 C1C L1C D1C S1C                                      SYS / # / OBS TYPES",
        "E    4 C1B L1B D1B S1B                                      SYS / # / OBS TYPES",
      ]);
      expect(lines.firstWhere((l) => l.endsWith("TIME OF FIRST OBS")), "  2026    12     8    10     0    0.0000000     GPS         TIME OF FIRST OBS");
      expect(lines.firstWhere((l) => l.endsWith("TIME OF LAST OBS")).substring(0, 43), "  2026    12     8    10     0    1.0000000");
      expect(lines.firstWhere((l) => l.endsWith("GLONASS SLOT / FRQ #")).substring(0, 11), "  1 R24  2 ");
      expect(lines.last, "${" " * 60}END OF HEADER");
      // one system only: its letter instead of M; no GLONASS: a count of 0
      final g = headerLines(rinexHeader(scanOf([e2]), DateTime.utc(2026)));
      expect(g.first[40], "G");
      expect(g.firstWhere((l) => l.endsWith("GLONASS SLOT / FRQ #")).trimRight(), "  0${" " * 57}GLONASS SLOT / FRQ #");
    });

    test("more than 13 types continue on the next line", () {
      final ms = [for (final sig in [0, 3, 4, 6, 7]) M(0, 5, sig)];
      final h = headerLines(rinexHeader(scanOf([rawxDecode(rawxPayload(week, tow0, ms))!]), DateTime.utc(2026)));
      final t = h.where((l) => l.endsWith("SYS / # / OBS TYPES")).toList();
      expect(t.length, 2);
      expect(t[0].substring(0, 6), "G   20");
      expect(t[1].substring(0, 6), "      ");
      expect(t[1].substring(6, 60).trim().split(" ").length, 7);
    });

    test("epoch records: F14.3 + LLI + SSI per field, blanks for what was not measured", () {
      final e1 = rawxDecode(rawxPayload(week, tow0, const [M(0, 5, 0), M(0, 5, 3, cno: 30), M(2, 11, 1, trk: 3)]))!;
      final e2 = rawxDecode(rawxPayload(week, tow0 + 1, const [M(0, 5, 0, lock: 100), M(0, 7, 0, trk: 1)]))!;
      final s = scanOf([e1, e2]);
      final w = RinexWrite();
      final r1 = rinexEpoch(w, s, e1).split("\n");
      expect(r1[0], ">  2026 12 08 10 00  0.0000000  0  2".replaceFirst(">  ", "> "));
      expect(r1[1].substring(0, 3), "G05");
      // C1C L1C D1C S1C C2L ...: each 16 wide
      final g = r1[1];
      expect(g.substring(3, 19), "  21000000.123 7");
      expect(g.substring(19, 35), " 110000000.456 7");
      expect(g.substring(35, 51), "     -1234.500 7");
      expect(g.substring(51, 67), "        42.000  ");
      expect(g.substring(67, 83), "  21000000.123 5", reason: "cno 30 -> SSI 5");
      // Galileo E1B: half cycle not resolved -> LLI bit 1
      expect(r1[2].substring(0, 3), "E11");
      expect(r1[2].substring(19, 35), " 110000000.45627");
      final r2 = rinexEpoch(w, s, e2).split("\n");
      expect(r2[1].substring(19, 35), " 110000000.45617", reason: "lock time went back: LLI bit 0");
      expect(r2[2].substring(0, 3), "G07");
      expect(r2[2].substring(19, 35), " " * 16, reason: "carrier phase not valid: blank");
      expect(r2[1].length, lessThanOrEqualTo(3 + 16 * 8));
      expect(r2[1], r2[1].trimRight());
      // not after the last one: skipped
      expect(rinexEpoch(w, s, e1), "");
      expect(w.skipped, 1);
      expect(w.epochs, 2);
    });

    test("a phase too large for F14.3 is clipped by 1e9 with LLI bit 0", () {
      final e = rawxDecode(rawxPayload(week, tow0, const [M(0, 5, 0, cp: 1234567890.5)]))!;
      final w = RinexWrite();
      final r = rinexEpoch(w, scanOf([e]), e).split("\n")[1];
      expect(r.substring(19, 35), " 234567890.50017");
      expect(w.phaseClipped, 1);
    });
  });

  group("RINEX export (files)", () {
    late Directory dir;
    setUp(() => dir = Directory.systemTemp.createTempSync("wp18rinex"));
    tearDown(() => dir.deleteSync(recursive: true));

    File rawFile(List<int> bytes) => File("${dir.path}/${stamp}_rx.txt")..writeAsBytesSync(bytes);

    List<int> session(int n, {bool junk = true}) {
      final b = <int>[];
      for (var k = 0; k < n; k++) {
        if (junk) {
          b.addAll("\$GNRMC,100000.00,A,4807.03800,N,01131.00000,E,0.0,,081226,,,A*00\r\n".codeUnits);
        }
        b.addAll(rawx(week, tow0 + k, [M(0, 5, 0, lock: 1000 + k), M(2, 11, 1, lock: 1000 + k)]));
        b.addAll(ubx(0x01, 0x07, Uint8List(92))); // NAV-PVT: not RAWX, ignored
      }
      return b;
    }

    test("end to end: header + one record per epoch, damage counted, nothing personal kept", () async {
      final bytes = session(30);
      bytes.addAll(rawx(week, tow0 + 5, const [M(0, 5, 0)])); // out of order
      final bad = rawx(week, tow0 + 40, const [M(0, 5, 0)])..[20] ^= 0xff;
      bytes.addAll(bad);
      bytes.addAll(ubx(rawxClass, rawxId, Uint8List(17))); // a RAWX of the wrong length
      bytes.addAll(rawx(week, tow0 + 31, const [M(0, 5, 0)]).sublist(0, 30)); // truncated at the end
      final src = rawFile(bytes);
      final dst = "${dir.path}/${rinexName("${stamp}_rx.txt")}";
      expect(dst.endsWith("${stamp}.obs"), isTrue);
      final reads = <int>[];
      final st = await exportRinex(src.path, dst, DateTime.utc(2026, 12, 9), onProgress: reads.add);
      expect(st.epochs, 30);
      expect(st.skipped, 1);
      expect(st.badChecksum, 1);
      expect(st.badEpochs, 1);
      expect(reads.last, 2 * bytes.length, reason: "two passes");
      final text = File(dst).readAsStringSync();
      expect(">".allMatches(text).length, 30);
      expect(text.contains("4807"), isFalse, reason: "no NMEA text is copied");
      expect(rinexResultCounts(st), "30 epochs, 1 out of order, 1 bad checksums, 1 damaged RAWX, 0 unknown signals");
    });

    test("no RAWX: RinexNoRaw and no file left", () async {
      final src = rawFile("\$GPGGA,1*00\r\n".codeUnits);
      final dst = "${dir.path}/x.obs";
      await expectLater(exportRinex(src.path, dst, DateTime.utc(2026)), throwsA(isA<RinexNoRaw>()));
      expect(File(dst).existsSync(), isFalse);
      final garbage = rawFile(List<int>.generate(200000, (i) => (i * 7919) & 0xff));
      await expectLater(exportRinex(garbage.path, dst, DateTime.utc(2026)), throwsA(isA<RinexNoRaw>()));
    });

    test("cancel deletes the half-made file; bounded memory over a big file", () async {
      final src = rawFile(session(20000, junk: false)); // about 3 MB
      final dst = "${dir.path}/x.obs";
      var n = 0;
      await expectLater(exportRinex(src.path, dst, DateTime.utc(2026), cancelled: () => ++n > 20), throwsA(isA<TrackExportCancelled>()));
      expect(File(dst).existsSync(), isFalse);
      final st = await exportRinex(src.path, dst, DateTime.utc(2026));
      expect(st.epochs, 20000);
    });

    test("in an isolate, with cancel", () async {
      final src = rawFile(session(50));
      final dst = "${dir.path}/i.obs";
      final job = rinexInIsolate(src.path, dst, DateTime.utc(2026));
      expect((await job.done).epochs, 50);
      expect(File(dst).existsSync(), isTrue);
      final none = rawFile("nothing".codeUnits);
      await expectLater(rinexInIsolate(none.path, "${dir.path}/n.obs", DateTime.utc(2026)).done, throwsA(isA<RinexNoRaw>()));
      final big = rawFile(session(20000, junk: false));
      final c = rinexInIsolate(big.path, "${dir.path}/c.obs", DateTime.utc(2026));
      c.cancel();
      await expectLater(c.done, throwsA(anything));
      expect(File("${dir.path}/c.obs").existsSync(), isFalse);
    });
  });

  group("datum and geoid (pure)", () {
    test("custom parameters: what Java's datum.custom refuses, Dart refuses", () {
      final ok = datumCustomOf("-446.448,125.157,-542.060,-0.1502,-0.2470,-0.8421,20.4894,pv,airy")!;
      expect(ok.t, [-446.448, 125.157, -542.060]);
      expect(ok.coordinateFrame, isFalse);
      expect(datumCustomOf(datumCustomText(ok))!.s, 20.4894);
      expect(datumCustomOf(" 1 , +2 , .5 , 1. ,0,0,1e2, cf , grs80 ")!.coordinateFrame, isTrue);
      for (final bad in [
        null, 7, "", "1,2,3,4,5,6,7,pv", "1,2,3,4,5,6,7,pv,airy,x", "a,2,3,4,5,6,7,pv,airy", "NaN,0,0,0,0,0,0,pv,wgs84", "Infinity,0,0,0,0,0,0,pv,wgs84",
        "0x10,0,0,0,0,0,0,pv,wgs84", "1,2,3,4,5,6,7,xx,airy", "1,2,3,4,5,6,7,pv,mars", "10001,0,0,0,0,0,0,pv,wgs84", "0,0,0,101,0,0,0,pv,wgs84",
        "0,0,0,0,0,0,1001,pv,wgs84", "1 ,0,0,0,0,0,0,pv,wgs84", "１,0,0,0,0,0,0,pv,wgs84",
      ]) {
        expect(datumCustomOf(bad), isNull, reason: "$bad");
      }
      expect(datumNumber("1e400"), isNull);
    });

    test("args: an invalid custom is sent as off; notices", () {
      Object? Function(String) get(Map<String, Object?> m) => (k) => m[k];
      expect(datumArgs(get({})), {prefDatum: "off", prefDatumCustom: ""});
      expect(datumArgs(get({prefDatum: "etrf2014"}))[prefDatum], "etrf2014");
      expect(datumArgs(get({prefDatum: "nad83"}))[prefDatum], "off");
      expect(datumArgs(get({prefDatum: "custom", prefDatumCustom: "1,2"}))[prefDatum], "off");
      expect(datumArgs(get({prefDatum: "custom", prefDatumCustom: "1,2,3,0,0,0,0,pv,wgs84"}))[prefDatum], "custom");
      expect(datumNotice(get({}), send: true), isNull);
      expect(datumNotice(get({prefDatum: "etrf2020"}), send: true), contains("transformed to ETRF2020: it is not WGS84"));
      expect(datumNotice(get({prefDatum: "etrf2020"}), send: false), contains("Nothing is sent"));
      expect(datumNotice(get({prefDatum: "osgb36"}), send: true, demo: "local"), contains("not transformed"));
      expect(mockShiftNotices(get({prefDatum: "etrf2020", "mock_send": true})).any((n) => n.contains("ETRF2020")), isTrue);
    });

    test("geoid texts and the altitude choice", () {
      expect(geoidInfoText(null), "No geoid model imported.");
      expect(geoidInfoText({"rows": 721, "cols": 1440, "dlat": 0.25, "dlon": 0.25, "global": true}), "721 x 1440 points, 15.0' x 15.0' spacing, whole Earth");
      expect(geoidInfoText({"rows": "721"}), "No geoid model imported.");
      expect(geoidErrorText("larger than 1 GB"), "The file is larger than 1 GB.");
      expect(geoidErrorText("not a GTX header"), contains("not a GTX"));
      expect(geoidErrorText("anything"), "The file could not be read.");
      expect(altRefOf("geoid_model"), altGeoidModel);
      expect(altSentText("orthometric", "geoid_model", "geoid_model"), "From the imported geoid model");
      expect(altSentText("orthometric", "geoid_model", "msl"), startsWith("Mean sea level (no geoid model"));
      expect(altSentText("ellipsoidal", "geoid_model", null), "Ellipsoidal (WGS84)");
    });
  });

  group("screens", () {
    late FakePlatform fp;
    late Directory dir;
    setUp(() => dir = Directory.systemTemp.createTempSync("wp18"));
    tearDown(() => dir.deleteSync(recursive: true));

    Future<void> start(WidgetTester tester, {double w = 360, double h = 2000, Map<String, Object> prefs = const {}}) async {
      paramMap.clear();
      connectState.value = ConnectState.Loading;
      mockStatusReset();
      fp = FakePlatform()..install();
      addTearDown(fp.uninstall);
      fp.traceFile = File("${dir.path}/app_trace.txt")..writeAsStringSync("");
      app.log_dir = dir.path;
      await initPrefs(prefs);
      tester.view.physicalSize = Size(w, h);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
    }

    Widget host(Widget child) => PrefService(service: app.prefService, child: MaterialApp(home: child));

    testWidgets("Recorded files at 360 px: one menu per file; rename moves the whole recording; the trace has counts only", (tester) async {
      await start(tester);
      File("${dir.path}/${stamp}_location.csv").writeAsStringSync("x\n");
      File("${dir.path}/${stamp}_rx.txt").writeAsStringSync("x");
      File("${dir.path}/2026-12-08_02-00-00_rx.txt").writeAsStringSync("x");
      await tester.pumpWidget(host(const RecordedFilesScreen()));
      await settleIo(tester);
      expect(find.byTooltip("More"), findsNWidgets(3));
      expect(find.widgetWithIcon(IconButton, Icons.delete_outline), findsNothing, reason: "the old three icons are gone");
      expect(tester.takeException(), isNull);
      await openRecMenu(tester, "${stamp}_rx.txt");
      for (final l in ["Share", "Make a RINEX file", "Rename", "Delete"]) {
        expect(recMenuItem(l), findsOneWidget, reason: l);
      }
      expect(recMenuItem("Show on map"), findsNothing);
      await tester.tap(recMenuItem("Rename"));
      await tester.pumpAndSettle();
      for (var i = 0; i < 50 && find.text("Rename the recording").evaluate().isEmpty; i++) {
        await settleIo(tester, 2); // the folder is listed before the dialog
      }
      await tester.pumpAndSettle();
      expect(find.text("Rename the recording"), findsOneWidget);
      await tester.enterText(find.byKey(const ValueKey("rec_rename_field")), "a/b");
      await tester.tap(find.byKey(const ValueKey("rec_rename_ok")));
      await tester.pump();
      expect(find.text("Letters, digits, space, dot, dash and underscore only."), findsOneWidget);
      await tester.enterText(find.byKey(const ValueKey("rec_rename_field")), "North field");
      await tester.tap(find.byKey(const ValueKey("rec_rename_ok")));
      await tester.pumpAndSettle();
      for (var i = 0; i < 50 && find.text("${stamp}_North field_rx.txt").evaluate().isEmpty; i++) {
        await settleIo(tester, 2); // the rename and the list read are real IO
      }
      expect(File("${dir.path}/${stamp}_North field_rx.txt").existsSync(), isTrue);
      expect(File("${dir.path}/${stamp}_North field_location.csv").existsSync(), isTrue);
      expect(File("${dir.path}/2026-12-08_02-00-00_rx.txt").existsSync(), isTrue, reason: "another recording is not touched");
      expect(find.text("${stamp}_North field_rx.txt"), findsOneWidget);
      final trace = fp.traceFile!.readAsStringSync();
      expect(trace, contains("recorded files: renamed 2 of 2 files of a recording"));
      for (final v in ["North", "2026-12-08_00", "_rx"]) {
        expect(trace.contains(v), isFalse, reason: "$v in the trace: $trace");
      }
      // RINEX: the honest text first, Cancel makes nothing
      await recMenuChoose(tester, "2026-12-08_02-00-00_rx.txt", "Make a RINEX file");
      expect(find.textContaining("the developer has not checked it"), findsOneWidget);
      await tester.tap(find.text("Cancel"));
      await tester.pumpAndSettle();
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets("rename and delete are off for the recording being written", (tester) async {
      await start(tester);
      File("${dir.path}/${stamp}_location.csv").writeAsStringSync("x\n");
      paramMapSubscribe("logfile_location");
      paramMap["logfile_location"]!.value = "${stamp}_location.csv";
      await tester.pumpWidget(host(const RecordedFilesScreen()));
      await settleIo(tester);
      expect(await recMenuEnabled(tester, "${stamp}_location.csv", "Rename"), isFalse);
      expect(await recMenuEnabled(tester, "${stamp}_location.csv", "Delete"), isFalse);
      expect(await recMenuEnabled(tester, "${stamp}_location.csv", "Share"), isTrue);
      paramMap["logfile_location"]!.value = null;
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets("Settings: the gate's three choices, in feet when feet is chosen", (tester) async {
      await start(tester, w: 412, prefs: {"len_unit": "feet", "rec_gate_acc_cm": 0, "rec_gate_fix": "any", "rec_gate_age_s": 0});
      await tester.pumpWidget(host(const Scaffold(body: SingleChildScrollView(child: RecordingSettings()))));
      await tester.pumpAndSettle();
      expect(find.text("Record only good positions"), findsOneWidget);
      for (final t in ["Accuracy better than", "Fix type at least", "Correction age"]) {
        expect(find.text(t), findsOneWidget, reason: t);
      }
      await tester.tap(find.text("Off").first);
      await tester.pumpAndSettle();
      expect(find.text("1.6 ft or better").last, findsOneWidget);
      await tester.tap(find.text("1.6 ft or better").last);
      await tester.pumpAndSettle();
      expect(app.prefService.get<int>("rec_gate_acc_cm"), 50);
      expect(recGateOn(recArgs(app.prefService)), isTrue);
      expect(tester.takeException(), isNull);
      await tester.pumpWidget(const SizedBox());
    });

    testWidgets("Settings: a datum only after a confirmation; custom parameters checked as Java does", (tester) async {
      await start(tester, w: 412, prefs: {"mock_datum": "off", "mock_datum_custom": ""});
      addTearDown(logSettingChanges(app.prefService, app.appDefaults.keys));
      await tester.pumpWidget(host(const Scaffold(body: SingleChildScrollView(child: Column(children: [DatumSettings(), GeoidSettings()])))));
      await tester.pumpAndSettle();
      expect(find.textContaining("Off: WGS84 as received"), findsOneWidget);
      expect(find.textContaining("No geoid model imported."), findsOneWidget);
      await tester.tap(find.byKey(const ValueKey("mock_datum_menu")));
      await tester.pumpAndSettle();
      await tester.tap(find.text("ETRF2020").last);
      await tester.pumpAndSettle();
      expect(find.text("Transform positions to ETRF2020?"), findsOneWidget);
      await tester.tap(find.text("Cancel"));
      await tester.pumpAndSettle();
      expect(app.prefService.get<Object>(prefDatum), "off");
      await tester.tap(find.byKey(const ValueKey("mock_datum_menu")));
      await tester.pumpAndSettle();
      await tester.tap(find.text("ETRF2020").last);
      await tester.pumpAndSettle();
      await tester.tap(find.text("Transform"));
      await tester.pumpAndSettle();
      expect(app.prefService.get<Object>(prefDatum), "etrf2020");
      final trace = fp.traceFile!.readAsStringSync();
      expect(trace, contains("setting: mock_datum = etrf2020"));
      await tester.pumpWidget(const SizedBox());
    });
  });
}
