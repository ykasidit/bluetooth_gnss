// WP17 (experimental): u-blox base station (TMODE3 / VALSET / VALGET / NAV-SVIN), Septentrio
// setup commands and replies, the NTRIP server / local caster / UDP / Bluetooth output
// settings and status, and the experimental gate on each page.
//
// Expected UBX bytes come from an independent stdlib encoder written for this test from the
// field layouts in pyubx2 1.4.2 (ubxtypes_get.py CFG-TMODE3 / NAV-SVIN / CFG-VALGET, key ids
// from ubxtypes_configdb.py), not from the Dart code under test.
import 'dart:typed_data';

import 'package:bluetooth_gnss/experimental.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/output_extra.dart';
import 'package:bluetooth_gnss/output_settings.dart';
import 'package:bluetooth_gnss/rx_data_logic.dart';
import 'package:bluetooth_gnss/septentrio.dart';
import 'package:bluetooth_gnss/septentrio_view.dart';
import 'package:bluetooth_gnss/ublox_base.dart';
import 'package:bluetooth_gnss/ublox_base_view.dart';
import 'package:bluetooth_gnss/ublox_card.dart';
import 'package:bluetooth_gnss/ublox_cfg.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

String h(Uint8List? b) => [for (final c in b!) c.toRadixString(16).padLeft(2, "0")].join();

Uint8List unhex(String s) => Uint8List.fromList([for (var i = 0; i < s.length; i += 2) int.parse(s.substring(i, i + 2), radix: 16)]);

/// The tap line rx_frames.java makes for a whole UBX frame.
RxLine ubxLine(String hexFrame) => RxLine("ubx", "UBX", ubxHex(unhex(hexFrame)));

Uint8List payloadOf(String hexFrame) => unhex(hexFrame).sublist(6, unhex(hexFrame).length - 2);

// the reference frames (scratch encoder, see the header)
const refTmode3Svin = "b5620671280000000100000000000000000000000000000000000000000078000000204e000000000000000000008613";
const refTmode3Fixed = "b5620671280000000201141eae1cf5b022f9f0d4000023bf2200c800000000000000000000000000000000000000ee60";
const refTmode3Off = "b56206712800000000000000000000000000000000000000000000000000000000000000000000000000000000009f93";
const refValsetSvin = "b562068a1900000100000100032001100003407800000011000340204e00005c6e";
const refValsetFixed =
    "b562068a3d00000100000100032002020003200109000340141eae1c0a000340f5b022f90b000340f0d400000c000320230d000320bf0e000320220f000340c80000002f34";
const refValsetOff = "b562068a0900000100000100032000be7f";
const refValsetRtcmUsbOn = "b562068a220000010000c002912001610391200166039120016b0391200170039120010603912001585d";
const refValsetRawUart2Off = "b562068a0e0000010000a6029120003302912000de73";
const refValgetG1 = "b562068b1800000000000100032010000340110003400f0003400100213018ff";
const refCfgMsg1005On = "b56206010300f505010529";
const refCfgMsgPoll1005 = "b56206010200f5050320";
const refNavSvinPoll = "b562013b00003cb5";
const refValgetAns = "b562068b2700010000000100032001100003407800000011000340204e00000f000340c800000001002130e803c252";
const refNavSvinAns = "b562013b280000000000e80300002c01000001000000020000000300000000000000983a00002201000001000000788e";
const refCfgRateAns = "b56206080600c80001000100de6a";
const refCfgMsgAns1005 = "b56206010800f5050001000200000c79";

// lat 48.1173012347, lon -11.5166987654, h 545.1234 m, 0.02 m
const fixedPos = UbxBasePos(48.1173012347, -11.5166987654, 545.1234, 0.02);

/// A receiver behind the tap: [reply] answers each write; [calls] records the order.
UbxIo fakeIo({List<RxLine>? Function(Uint8List)? reply, String status = "sent", List<String>? calls, List<Uint8List>? sent}) {
  final pending = <RxLine>[];
  return UbxIo((d) async {
    calls?.add("send");
    if (status != "sent") return status;
    sent?.add(d);
    pending.addAll(reply?.call(d) ?? const []);
    return "sent";
  }, () async {
    calls?.add("poll");
    final l = List.of(pending);
    pending.clear();
    return [const RxLine("nmea", "GPGGA", r"$GPGGA,1"), ...l];
  }, () async {
    calls?.add("open");
    pending.clear();
  }, () async {
    calls?.add("close");
  });
}

void main() {
  group("u-blox base: frames, byte-exact", () {
    test("split of degrees and heights keeps the sign in both parts", () {
      expect(degSplit(48.1173012347), (481173012, 35));
      expect(degSplit(-11.5166987654), (-115166987, -65));
      expect(heightSplit(545.1234), (54512, 34));
      expect(heightSplit(-0.0049), (0, -49));
    });

    test("legacy CFG-TMODE3: survey-in, fixed LLA, off", () {
      expect(h(cfgTmode3(mode: tmodeSurveyIn, svinMinDurS: 120, svinAccM: 2.0)), refTmode3Svin);
      expect(h(cfgTmode3(mode: tmodeFixed, pos: fixedPos)), refTmode3Fixed);
      expect(h(cfgTmode3(mode: tmodeOff)), refTmode3Off);
    });

    test("Gen 9 CFG-VALSET (RAM): survey-in, fixed, off, RTCM on USB, raw off on UART2", () {
      expect(h(cfgValset(layerRam, tmodeKeys(mode: tmodeSurveyIn, svinMinDurS: 120, svinAccM: 2.0)!)), refValsetSvin);
      expect(h(cfgValset(layerRam, tmodeKeys(mode: tmodeFixed, pos: fixedPos)!)), refValsetFixed);
      expect(h(cfgValset(layerRam, tmodeKeys(mode: tmodeOff)!)), refValsetOff);
      expect(h(ubxPlanRtcm(UbxGen.valset, true, UbxPort.usb)!.cmds.single.bytes), refValsetRtcmUsbOn);
      expect(h(ubxPlanRaw(UbxGen.valset, false, UbxPort.uart2)!.cmds.single.bytes), refValsetRawUart2Off);
    });

    test("plans: one frame per message on legacy, one VALSET on Gen 9, none for unknown", () {
      final legacy = ubxPlanRtcm(UbxGen.legacy, true, UbxPort.uart1)!;
      expect(legacy.cmds.length, 6);
      expect(h(legacy.cmds.first.bytes), refCfgMsg1005On);
      expect(ubxPlanRaw(UbxGen.legacy, true, UbxPort.uart1)!.cmds.length, 2);
      expect(h(ubxPlanSurveyIn(UbxGen.legacy, 120, 2.0)!.cmds.single.bytes), refTmode3Svin);
      expect(h(ubxPlanFixed(UbxGen.valset, fixedPos)!.cmds.single.bytes), refValsetFixed);
      expect(h(ubxPlanBaseOff(UbxGen.legacy)!.cmds.single.bytes), refTmode3Off);
      for (final p in [
        ubxPlanSurveyIn(UbxGen.unknown, 120, 2),
        ubxPlanFixed(UbxGen.unknown, fixedPos),
        ubxPlanBaseOff(UbxGen.unknown),
        ubxPlanRtcm(UbxGen.unknown, true, UbxPort.uart1),
        ubxPlanRaw(UbxGen.unknown, true, UbxPort.uart1),
      ]) {
        expect(p, isNull);
      }
      // what the confirmation shows names the message and the memory it goes to
      expect(ubxPlanFixed(UbxGen.valset, fixedPos)!.detail, contains("UBX-CFG-VALSET (RAM)"));
      expect(ubxPlanFixed(UbxGen.legacy, fixedPos)!.detail, contains("A wrong position shifts every rover"));
    });

    test("refused: survey-in limits, a missing or bad position, a bad accuracy", () {
      for (final (d, a) in [(9, 2.0), (7 * 24 * 3600 + 1, 2.0), (120, 0.0), (120, 100.5), (120, double.nan), (120, double.infinity)]) {
        expect(cfgTmode3(mode: tmodeSurveyIn, svinMinDurS: d, svinAccM: a), isNull, reason: "$d s $a m");
        expect(tmodeKeys(mode: tmodeSurveyIn, svinMinDurS: d, svinAccM: a), isNull, reason: "$d s $a m");
      }
      expect(cfgTmode3(mode: tmodeFixed), isNull);
      expect(tmodeKeys(mode: tmodeFixed), isNull);
      expect(cfgTmode3(mode: 3), isNull);
      expect(tmodeKeys(mode: -1), isNull);
      expect(cfgTmode3(mode: tmodeFixed, pos: const UbxBasePos(1, 2, 3, 0)), isNull, reason: "accuracy 0");
    });

    test("the typed position form: numbers in range only", () {
      final p = ubxBasePosOf(" 48.1 ", "-11.5", "545", "0.02")!;
      expect((p.lat, p.lon, p.heightM, p.accM), (48.1, -11.5, 545.0, 0.02));
      for (final f in [
        ["", "1", "1", "1"],
        ["91", "1", "1", "1"],
        ["1", "-181", "1", "1"],
        ["1", "1", "10001", "1"],
        ["1", "1", "1", "0"],
        ["1", "1", "1", "101"],
        ["1e1", "1", "1", "1"],
        ["NaN", "1", "1", "1"],
        ["0x10", "1", "1", "1"],
        ["1,5", "1", "1", "1"],
        ["1", "1", "1", "1 "],
      ]) {
        expect(ubxBasePosOf(f[0], f[1], f[2], f[3]), isNull, reason: "$f");
      }
      expect(ubxBasePosOf(" 1", "1 ", "1", "1"), isNotNull, reason: "blanks around a number are the field's, not the number's");
    });

    test("polls: VALGET of at most 6 keys, CFG-MSG, NAV-SVIN", () {
      expect(h(cfgValgetPoll([keyTmodeMode, keyTmodeSvinMinDur, keyTmodeSvinAccLimit, keyTmodeFixedPosAcc, keyRateMeas])), refValgetG1);
      expect(cfgValgetPoll(const []), isNull);
      expect(cfgValgetPoll(List.filled(7, keyTmodeMode)), isNull);
      expect(cfgValgetPoll(const [0x00030001]), isNull, reason: "size bits 0 is no key");
      expect(cfgValgetPoll(const [-1]), isNull);
      expect(h(navSvinQuery.poll), refNavSvinPoll);
      final legacy = ubxReadbackQueries(UbxGen.legacy, UbxPort.uart1);
      expect(legacy.map((q) => q.name).take(3), ["CFG-RATE", "CFG-TMODE3", "CFG-MSG RTCM 1005"]);
      expect(h(legacy[2].poll), refCfgMsgPoll1005);
      expect(legacy.length, 2 + 6 + 2);
      final gen9 = ubxReadbackQueries(UbxGen.valset, UbxPort.usb);
      expect(gen9.length, 3);
      expect(h(gen9.first.poll), refValgetG1);
      expect(ubxReadbackQueries(UbxGen.unknown, UbxPort.uart1), isEmpty);
    });

    test("every answer the read-back asks for fits the tap's 64 shown bytes", () {
      for (final q in [...ubxReadbackQueries(UbxGen.valset, UbxPort.uart1), ...ubxReadbackQueries(UbxGen.valset, UbxPort.usb)]) {
        final keys = <int>[];
        for (var i = 10; i + 4 <= q.poll.length - 2; i += 4) {
          keys.add(q.poll[i] | (q.poll[i + 1] << 8) | (q.poll[i + 2] << 16) | (q.poll[i + 3] << 24));
        }
        final answer = 8 + 4 + keys.fold<int>(0, (n, k) => n + 4 + ubxKeyBytes(k)!);
        expect(answer, lessThanOrEqualTo(64), reason: q.name);
      }
    });
  });

  group("u-blox base: answers", () {
    test("VALGET, TMODE3, NAV-SVIN, CFG-RATE, CFG-MSG decode", () {
      final v = decodeValget(payloadOf(refValgetAns))!;
      expect(v, {keyTmodeMode: 1, keyTmodeSvinMinDur: 120, keyTmodeSvinAccLimit: 20000, keyTmodeFixedPosAcc: 200, keyRateMeas: 1000});
      final t = decodeTmode3(payloadOf(refTmode3Svin))!;
      expect((t.mode, t.lla, t.svinMinDur, t.svinAccLimit), (1, false, 120, 20000));
      final f = decodeTmode3(payloadOf(refTmode3Fixed))!;
      expect((f.mode, f.lla, f.fixedPosAcc), (2, true, 200));
      final s = decodeNavSvin(payloadOf(refNavSvinAns))!;
      expect((s.durS, s.meanAcc, s.obs, s.valid, s.active), (300, 15000, 290, true, false));
      expect(navSvinText(s), "Survey-in done: 300 s, 290 observations, accuracy 1.50 m.");
      expect(navSvinText(const NavSvin(10, 500, 9, false, true)), "Survey-in running: 10 s, 9 observations, accuracy 0.0500 m so far.");
      expect(navSvinText(const NavSvin(0, 0, 0, false, false)), "Survey-in is not running.");
      expect(decodeCfgRate(payloadOf(refCfgRateAns)), (200, 1));
      expect(decodeCfgMsg(payloadOf(refCfgMsgAns1005), UbxPort.uart1), (0xf5, 0x05, 1));
      expect(decodeCfgMsg(payloadOf(refCfgMsgAns1005), UbxPort.usb), (0xf5, 0x05, 2));
    });

    test("refused: truncated, wrong length, wrong version, unknown key size", () {
      final p = payloadOf(refValgetAns);
      expect(decodeValget(p.sublist(0, p.length - 1)), isNull);
      expect(decodeValget(Uint8List.fromList([0, 0, 0, 0])), isNull, reason: "version 0 is the poll");
      expect(decodeValget(Uint8List.fromList([1, 0, 0, 0, 1, 0, 3, 0, 5])), isNull, reason: "size bits 0");
      expect(decodeValget(Uint8List.fromList([1, 0, 0])), isNull);
      expect(decodeTmode3(Uint8List(39)), isNull);
      expect(decodeNavSvin(Uint8List(41)), isNull);
      expect(decodeCfgRate(Uint8List(5)), isNull);
      expect(decodeCfgMsg(Uint8List(3), UbxPort.uart1), isNull);
    });

    test("a tap line is a frame only whole, with its checksum", () {
      expect(ubxFrameOf(ubxLine(refNavSvinAns))!.$3.length, 40);
      final bad = refNavSvinAns.substring(0, refNavSvinAns.length - 2) + "00";
      expect(ubxFrameOf(ubxLine(bad)), isNull);
      final long = ubxFrame(clsCfg, idCfgValget, List.filled(62, 0));
      expect(ubxFrameOf(RxLine("ubx", "UBX", "${ubxHex(Uint8List.sublistView(long, 0, 64))} (+6 bytes)")), isNull,
          reason: "a line the tap cut at 64 bytes");
      expect(ubxFrameOf(const RxLine("nmea", "GPGGA", r"$GPGGA")), isNull);
      expect(ubxFrameOf(const RxLine("ubx", "UBX", "B5 62 01")), isNull);
    });

    test("the answer to a question: its own class and id, or its NAK", () {
      final q = navSvinQuery;
      expect(ubxQueryAnswer([ubxLine(refCfgRateAns)], q), isNull);
      expect(ubxQueryAnswer([ubxLine(refCfgRateAns), ubxLine(refNavSvinAns)], q), isA<Uint8List>());
      expect(ubxQueryAnswer([RxLine("ubx", "UBX", ubxHex(ubxFrame(clsAck, idAckNak, [clsNav, idNavSvin])))], q), "nak");
      expect(ubxQueryAnswer([RxLine("ubx", "UBX", ubxHex(ubxFrame(clsAck, idAckNak, [clsCfg, idCfgRate])))], q), isNull,
          reason: "a NAK of something else");
    });

    test("read-back rows and the trace line (counts only)", () {
      final r = UbxReadback();
      final g = ubxReadbackQueries(UbxGen.valset, UbxPort.uart1);
      ubxReadbackAdd(r, UbxGen.valset, UbxPort.uart1, g[0], payloadOf(refValgetAns));
      ubxReadbackAdd(r, UbxGen.valset, UbxPort.uart1, g[1], "nak");
      ubxReadbackAdd(r, UbxGen.valset, UbxPort.uart1, g[2], null);
      final rows = Map.fromEntries(ubxReadbackRows(r).map((e) => MapEntry(e.$1, e.$2)));
      expect(rows["Base mode"], "base, survey-in");
      expect(rows["Survey-in minimum"], "120 s");
      expect(rows["Survey-in accuracy limit"], "2.00 m");
      expect(rows["Measurement period"], "1000 ms");
      expect(rows["RTCM 1005"], "-");
      expect(rows["Questions refused (NAK)"], "1");
      expect(rows["Questions not answered"], "1");
      expect(ubxReadbackLogText(3, r), "u-blox base: read back 3 questions, 1 answered, 1 refused, 1 not answered");
      expect(ubxModeText(7), "unknown (7)");
    });
  });

  group("u-blox base: runners over a fake tap", () {
    test("legacy read-back asks every question in turn and fills the rates", () async {
      final calls = <String>[];
      final sent = <Uint8List>[];
      final io = fakeIo(calls: calls, sent: sent, reply: (d) {
        if (d[2] == clsCfg && d[3] == idCfgRate) return [ubxLine(refCfgRateAns)];
        if (d[2] == clsCfg && d[3] == idCfgTmode3) return [ubxLine(refTmode3Svin)];
        if (d[2] == clsCfg && d[3] == idCfgMsg) {
          return [RxLine("ubx", "UBX", ubxHex(ubxFrame(clsCfg, idCfgMsg, [d[6], d[7], 0, d[7] == 0x05 ? 1 : 0, 0, 0, 0, 0])))];
        }
        return null;
      });
      final (r, st) = await ubxReadbackRun(UbxGen.legacy, UbxPort.uart1, io, waitMs: 200, pollMs: 1);
      expect(st, "sent");
      expect(sent.length, 10);
      expect(calls.first, "open");
      expect(calls.last, "close");
      expect(r.measRateMs, 200);
      expect(r.mode, tmodeSurveyIn);
      expect(r.rates["RTCM 1005"], 1);
      expect(r.rates["RTCM 1074"], 0);
      expect(r.unanswered, 0);
    });

    test("stops at a refused send, closes the tap", () async {
      final calls = <String>[];
      final (r, st) = await ubxReadbackRun(UbxGen.valset, UbxPort.uart1, fakeIo(status: "exp_off", calls: calls), waitMs: 50, pollMs: 1);
      expect(st, "exp_off");
      expect(r.unanswered, 0);
      expect(calls.last, "close");
      expect(rxSendStatusText("exp_off", 0), contains("experimental feature"));
    });

    test("NAV-SVIN: progress, NAK, no answer, not sent", () async {
      final ok = await ubxSvinRun(fakeIo(reply: (d) => [ubxLine(refNavSvinAns)]), waitMs: 100, pollMs: 1);
      expect(ok.$1!.valid, isTrue);
      final nak = await ubxSvinRun(fakeIo(reply: (d) => [RxLine("ubx", "UBX", ubxHex(ubxFrame(clsAck, idAckNak, [clsNav, idNavSvin])))]),
          waitMs: 100, pollMs: 1);
      expect(nak.$1, isNull);
      expect(nak.$2, contains("does not answer NAV-SVIN"));
      final none = await ubxSvinRun(fakeIo(), waitMs: 20, pollMs: 2);
      expect(none.$2, contains("No answer to NAV-SVIN"));
      final off = await ubxSvinRun(fakeIo(status: "not_connected"), waitMs: 20, pollMs: 2);
      expect(off.$2, "Not sent: the receiver is not connected.");
    });
  });

  group("Septentrio", () {
    test("commands: exact text, ended by a carriage return", () {
      expect(septPlanRover().cmds.single.text, "spm, Rover, all, auto");
      expect(septPlanNmea("COM2", "msec200")!.cmds.single.text, "sno, Stream1, COM2, GGA+RMC+GSA+GSV+GST, msec200");
      expect(septPlanCorrectionsIn("COM1")!.cmds.single.text, "sdio, COM1, RTCMv3, +NMEA");
      expect([for (final c in septPlanRtcmOut("USB1")!.cmds) c.text],
          ["setDataInOut, USB1, auto, RTCMv3", "setRTCMv3Output, USB1, RTCM1006+RTCM1033+RTCM1074+RTCM1084+RTCM1094+RTCM1124+RTCM1230"]);
      expect(septPlanBaseSurvey().cmds.single.text, "setPVTMode, Static, , auto");
      final p = septPosOf("48.1173012347", "-11.5166987654", "545.1234")!;
      expect([for (final c in septPlanBaseFixed(p).cmds) c.text],
          ["setStaticPosGeodetic, Geodetic1, 48.117301235, -11.516698765, 545.1234", "setPVTMode, Static, , Geodetic1"]);
      expect(septPlanSave().cmds.single.text, "eccf, Current, Boot");
      final b = septBytes(const SeptCmd("x", "spm, Rover, all, auto"));
      expect(b.last, 0x0d);
      expect(String.fromCharCodes(b.sublist(0, b.length - 1)), "spm, Rover, all, auto");
    });

    test("refused: a port or rate not offered, a position out of range", () {
      for (final port in ["COM5", "com1", "", "COM1, auto", "USB3"]) {
        expect(septPlanNmea(port, "sec1"), isNull, reason: port);
        expect(septPlanCorrectionsIn(port), isNull, reason: port);
        expect(septPlanRtcmOut(port), isNull, reason: port);
      }
      for (final i in ["sec2", "", "msec10", "sec1, x"]) {
        expect(septPlanNmea("COM1", i), isNull, reason: i);
      }
      for (final f in [
        ["91", "0", "0"],
        ["0", "181", "0"],
        ["0", "0", "10001"],
        ["", "0", "0"],
        ["1e2", "0", "0"],
        ["0, 0", "0", "0"],
        ["0\u00a0", "0", "0"],
        ["0", "\u30000", "0"],
      ]) {
        expect(septPosOf(f[0], f[1], f[2]), isNull, reason: "$f");
      }
    });

    test("replies: \$R: \$R; \$R! accepted, \$R? refused with its reason, others ignored", () {
      expect(septReplyOf(r"$R: spm, Rover, all, auto"), isTrue);
      expect(septReplyOf(r"$R; eccf, Current, Boot"), isTrue);
      expect(septReplyOf(r"$R! sno, Stream1"), isTrue);
      expect(septReplyOf(r"$R? spm: Argument 'Rovr' is invalid!"), isFalse);
      for (final l in [r"$GPGGA,1", r"$R", "R: x", r"$Rx", "", "COM1>"]) {
        expect(septReplyOf(l), isNull, reason: l);
      }
      final lines = [const RxLine("text", "text", "COM1>"), const RxLine("nmea", "?", r"$R? sno: Invalid command!")];
      expect(septAnswer(lines), SeptResult.refused);
      expect(septRefusalText(lines), "sno: Invalid command!");
      expect(septAnswer([const RxLine("ubx", "UBX", r"$R: x")]), isNull, reason: "only text lines");
      final long = "x" * 300;
      expect(septRefusalText([RxLine("nmea", "?", "\$R? $long")])!.length, 123);
    });

    test("runner: one command after the other's reply; stops at a refusal; times out; not sent", () async {
      final sent = <Uint8List>[];
      final calls = <String>[];
      final ok = await septRun(septPlanRtcmOut("COM1")!, fakeIo(sent: sent, calls: calls, reply: (d) => [RxLine("nmea", "?", "\$R: ${String.fromCharCodes(d)}")]),
          waitMs: 100, pollMs: 1);
      expect((ok.result, ok.sent), (SeptResult.accepted, 2));
      expect(sent.length, 2);
      expect(calls.first, "open");
      expect(calls.last, "close");
      final ref = await septRun(septPlanRtcmOut("COM1")!, fakeIo(reply: (d) => [const RxLine("nmea", "?", r"$R? setDataInOut: Invalid argument!")]),
          waitMs: 100, pollMs: 1);
      expect((ref.result, ref.sent, ref.reason), (SeptResult.refused, 1, "setDataInOut: Invalid argument!"));
      final none = await septRun(septPlanSave(), fakeIo(), waitMs: 20, pollMs: 2);
      expect(none.result, SeptResult.noAnswer);
      final off = await septRun(septPlanSave(), fakeIo(status: "exp_off"), waitMs: 20, pollMs: 2);
      expect((off.result, off.sendStatus), (SeptResult.notSent, "exp_off"));
      expect(septOutcomeText("Save the configuration", SeptResult.notSent, sendStatus: "exp_off"), contains("experimental feature"));
    });

    test("the trace line names commands and the result, never the typed position", () {
      final p = septPlanBaseFixed(septPosOf("48.1173012347", "-11.5166987654", "545.1234")!);
      final t = septLogText(p, SeptResult.accepted, 2);
      expect(t, "septentrio: setStaticPosGeodetic+setPVTMode (2 of 2 sent): accepted");
      expect(RegExp(r"48\.|11\.5|545").hasMatch(t), isFalse);
    });
  });

  group("NTRIP server, local caster, UDP and Bluetooth output", () {
    test("args: defaults as the service reads them", () async {
      await initPrefs();
      for (final k in ['ntrip_srv_host', 'ntrip_srv_mount', 'ntrip_srv_user', 'ntrip_srv_pass']) {
        await app.prefService.remove(k);
      }
      final a = outExtraArgs(app.prefService);
      expect(a["ntrip_srv_on"], false);
      expect(a["ntrip_srv_port"], "2101");
      expect(a["ntrip_srv_version"], "2");
      expect(a["caster_mount"], "BTGNSS");
      expect(a["udp_out_host"], "127.0.0.1");
      expect(a["udp_out_port"], "10110");
      expect(a["bt_out_on"], false);
      expect(outputArgs(app.prefService).keys, containsAll(a.keys), reason: "sent with the connect args");
    });

    test("what the NTRIP server still needs, as the service checks it", () {
      Map<String, Object?> a(Map<String, Object?> o) => {
            "ntrip_srv_host": "caster.example",
            "ntrip_srv_port": "2101",
            "ntrip_srv_mount": "BASE1",
            "ntrip_srv_user": "u",
            "ntrip_srv_pass": "p",
            "ntrip_srv_version": "2",
            ...o
          };
      expect(ntripSrvMissing(a({})), isEmpty);
      expect(ntripSrvMissing(a({"ntrip_srv_host": ""})), ["caster host"]);
      expect(ntripSrvMissing(a({"ntrip_srv_host": "http://x"})), ["caster host"]);
      expect(ntripSrvMissing(a({"ntrip_srv_port": "0x835"})), ["caster port"]);
      expect(ntripSrvMissing(a({"ntrip_srv_port": "65536"})), ["caster port"]);
      expect(ntripSrvMissing(a({"ntrip_srv_port": "80"})), isEmpty, reason: "a caster may listen below 1024");
      expect(ntripSrvMissing(a({"ntrip_srv_mount": "my base"})), ["mountpoint"]);
      expect(ntripSrvMissing(a({"ntrip_srv_mount": "M" * 65})), ["mountpoint"]);
      expect(ntripSrvMissing(a({"ntrip_srv_pass": ""})), ["password"]);
      expect(ntripSrvMissing(a({"ntrip_srv_pass": "a b"})), isEmpty, reason: "2.0 takes a blank (Basic auth)");
      expect(ntripSrvMissing(a({"ntrip_srv_pass": "a b", "ntrip_srv_version": "1"})), ["password"], reason: "1.0 SOURCE ends at a blank");
      expect(ntripSrvMissing(a({"ntrip_srv_pass": "pä"})), ["password"]);
      expect(ntripSrvMissing(a({"ntrip_srv_user": "x" * 129})), ["user"]);
      expect(validateNtripSrvMount("BASE_1.a-b"), isNull);
      expect(validateNtripSrvMount("BASE/1"), isNotNull);
      expect(validateNtripSrvPort("2101"), isNull);
      expect(validateNtripSrvPort("+2101"), isNotNull);
    });

    test("status rows: off, refused by the gate, running, retrying with the caster's answer", () {
      Map<String, String> rows(Map<String, Object?> s) => {for (final (l, v) in outExtraStatusRows(s)) l: v};
      final off = rows({});
      expect(off["NTRIP server"], "Off");
      expect(off["Local caster"], "Off");
      expect(off["UDP output"], "Off");
      expect(off["Bluetooth output"], "Off");
      expect(off.containsKey("RTCM frames sent"), isFalse);
      final gate = rows({"server": "exp_off", "caster": "exp_off", "udp": "exp_off", "bt": "exp_off"});
      expect(gate.values.toSet(), {"Experimental feature turned off - not started"});
      final run = rows({
        "server": "sending",
        "server_version": 1,
        "server_frames": 42,
        "server_dropped": 0,
        "caster": "listening",
        "caster_port": 2101,
        "caster_lan": false,
        "caster_clients": 2,
        "caster_refused": 1,
        "rtcm_types": "1005,1074",
        "udp": "sending",
        "udp_port": 10110,
        "udp_where": "broadcast",
        "udp_dropped": 3,
        "bt": "listening",
        "bt_clients": 1,
      });
      expect(run["NTRIP server"], "Sending corrections (NTRIP 1.0)");
      expect(run["RTCM frames sent"], "42");
      expect(run.containsKey("Frames dropped (caster too slow)"), isFalse);
      expect(run["Local caster"], "Listening on port 2101 (this device only)");
      expect(run["NTRIP clients connected"], "2");
      expect(run["Clients refused"], "1");
      expect(run["RTCM from the receiver"], "1005,1074");
      expect(run["UDP output"], "Sending to the local network (broadcast), port 10110");
      expect(run["UDP datagrams dropped"], "3");
      expect(run["Bluetooth output"], "Waiting for devices (1 connected)");
      final retry = rows({"server": "retrying", "server_answer": "bad_password", "server_retry_s": 20, "caster": "port in use", "caster_port": 2101});
      expect(retry["NTRIP server"], "Not connected (the caster refused the password) - trying again in 20 s");
      expect(retry["Local caster"], "Port 2101 is in use by another app - trying again");
      expect(rows({"server": "retrying", "server_answer": "", "server_retry_s": 5})["NTRIP server"], "Not connected - trying again in 5 s");
      expect(rows({"server": 7, "udp": null})["NTRIP server"], "Off", reason: "a value that is not a state is off");
      expect(outExtraStatusRows("junk").length, 4);
    });

    test("the answer codes are Java's reason_text words", () {
      for (final (code, words) in [
        ("ok", "accepted"),
        ("bad_password", "the caster refused the password"),
        ("mount_taken", "the mountpoint is taken or not allowed"),
        ("not_found", "the caster does not know this mountpoint"),
        ("no_answer", "no answer from the caster"),
        ("not_ntrip", "the answer was not NTRIP"),
        ("refused", "the caster refused"),
      ]) {
        expect(ntripSrvAnswerText(code), words);
      }
      expect(ntripSrvAnswerText(null), "");
    });
  });

  group("the experimental gate on each page", () {
    late FakePlatform fp;
    Future<void> start([Map<String, Object> prefs = const {}]) async {
      fp = FakePlatform()..install();
      addTearDown(fp.uninstall);
      await initPrefs(prefs);
      for (final k in [...expPrefKeys, ...outExtraSwitches]) {
        if (!prefs.containsKey(k)) {
          await app.prefService.remove(k);
        }
      }
    }

    Widget inApp(Widget child) => PrefService(service: app.prefService, child: MaterialApp(home: Scaffold(body: child)));
    void tall(WidgetTester tester) {
      tester.view.physicalSize = const Size(1000, 4000);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
    }

    testWidgets("outputs: off = greyed switches and the way to turn them on; on = usable", (tester) async {
      await start();
      tall(tester);
      await tester.pumpWidget(inApp(const SingleChildScrollView(child: OutputSettings())));
      await tester.pump();
      expect(find.byKey(const ValueKey('exp_ntrip_server_off')), findsOneWidget);
      expect(find.byKey(const ValueKey('exp_out_udp_bt_off')), findsOneWidget);
      for (final k in ['ntrip_srv_on', 'caster_on', 'udp_out_on', 'bt_out_on']) {
        expect(tester.widget<PrefSwitch>(find.byKey(ValueKey(k))).disabled, isTrue, reason: k);
      }
      for (final e in expAllOn.entries) {
        await app.prefService.set(e.key, e.value);
      }
      await tester.pump();
      expect(find.byKey(const ValueKey('exp_ntrip_server_off')), findsNothing);
      for (final k in ['ntrip_srv_on', 'caster_on', 'udp_out_on', 'bt_out_on']) {
        expect(tester.widget<PrefSwitch>(find.byKey(ValueKey(k))).disabled, isFalse, reason: k);
      }
      await app.prefService.set('ntrip_srv_on', true);
      await app.prefService.set('caster_on', true);
      await tester.pump();
      expect(find.byKey(const ValueKey('ntrip_srv_pass')), findsOneWidget);
      expect(find.byKey(const ValueKey('ntrip_srv_missing')), findsOneWidget, reason: "nothing typed yet");
      expect(find.byKey(const ValueKey('caster_lan')), findsOneWidget);
      expect(find.textContaining("There is no password."), findsWidgets, reason: "the LAN warning");
      final pass = tester.widget<TextField>(find.descendant(of: find.byKey(const ValueKey('ntrip_srv_pass')), matching: find.byType(TextField)));
      expect(pass.obscureText, isTrue);
    });

    testWidgets("u-blox base section: off shows only the hint; on offers the writes and sends kind ublox_base", (tester) async {
      await start();
      tall(tester);
      final sent = <Uint8List>[];
      final io = fakeIo(sent: sent, reply: (d) => [RxLine("ubx", "UBX", ubxHex(ubxFrame(clsAck, idAckAck, [d[2], d[3]])))]);
      await tester.pumpWidget(inApp(SingleChildScrollView(child: UbloxBaseSection(gen: UbxGen.valset, port: UbxPort.uart1, io: io))));
      await tester.pump();
      expect(find.byKey(const ValueKey('exp_ublox_base_off')), findsOneWidget);
      expect(find.byKey(const ValueKey('svin_start')), findsNothing);
      await setExpSwitch(app.prefService, "exp_on", true);
      await setExpSwitch(app.prefService, "exp_ublox_base", true);
      await tester.pump();
      expect(find.byKey(const ValueKey('exp_ublox_base_off')), findsNothing);
      await tester.tap(find.byKey(const ValueKey('svin_start')));
      await tester.pumpAndSettle();
      expect(find.textContaining("B5 62 06 8A"), findsOneWidget, reason: "the exact bytes are shown first");
      await tester.tap(find.text("Send"));
      for (var i = 0; i < 30; i++) {
        await tester.pump(const Duration(milliseconds: 100));
      }
      await tester.pump();
      expect(sent.length, 1);
      expect(sent.single[2], clsCfg);
      expect(sent.single[3], idCfgValset);
      expect(ubxTapIoFor("ublox_base"), isNotNull);
    });

    testWidgets("Septentrio page: off greys every button; on shows the exact text before Send", (tester) async {
      await start();
      tall(tester);
      final sent = <Uint8List>[];
      final io = fakeIo(sent: sent, reply: (d) => [RxLine("nmea", "?", "\$R: ${String.fromCharCodes(d)}")]);
      await tester.pumpWidget(PrefService(service: app.prefService, child: MaterialApp(home: SeptentrioScreen(io: io))));
      await tester.pump();
      expect(find.byKey(const ValueKey('exp_septentrio_off')), findsOneWidget);
      expect(tester.widget<OutlinedButton>(find.byKey(const ValueKey('sept_rover'))).onPressed, isNull);
      await setExpSwitch(app.prefService, "exp_on", true);
      await setExpSwitch(app.prefService, "exp_septentrio", true);
      await tester.pump();
      expect(tester.widget<OutlinedButton>(find.byKey(const ValueKey('sept_rover'))).onPressed, isNotNull);
      await tester.tap(find.byKey(const ValueKey('sept_rover')));
      await tester.pumpAndSettle();
      expect(find.text("spm, Rover, all, auto"), findsOneWidget);
      await tester.tap(find.text("Send"));
      for (var i = 0; i < 30; i++) {
        await tester.pump(const Duration(milliseconds: 100));
      }
      await tester.pump();
      expect(sent.length, 1);
      expect(find.text("Rover mode: accepted by the receiver."), findsOneWidget);
    });
  });
}
