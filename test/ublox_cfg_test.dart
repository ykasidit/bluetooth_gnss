// WP9 u-blox receiver configuration: frame builders (checksum, length, key ids, refusals),
// protocol generation, ACK reading, the send-and-wait runner, and the card through the real
// App over the fake Java side (rx_send / rx_tap_poll in test/support/fake_platform.dart).
import 'dart:typed_data';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/rx_data_logic.dart';
import 'package:bluetooth_gnss/ublox_card.dart';
import 'package:bluetooth_gnss/ublox_cfg.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

String hx(Uint8List? b) => ubxHex(b!);

/// The tap line rx_frames.java makes for a UBX frame (kind ubx, text = hex).
RxLine ubxLine(List<int> frame) => RxLine("ubx", "UBX", ubxHex(Uint8List.fromList(frame)));

/// A receiver's ACK-ACK / ACK-NAK to class / id.
Uint8List ack(int cls, int id, {bool ok = true}) => ubxFrame(clsAck, ok ? idAckAck : idAckNak, [cls, id]);

void main() {
  group("frames", () {
    test("CFG-RATE matches the widely published u-center frames", () {
      expect(hx(cfgRateLegacy(1)), "B5 62 06 08 06 00 E8 03 01 00 01 00 01 39");
      expect(hx(cfgRateLegacy(5)), "B5 62 06 08 06 00 C8 00 01 00 01 00 DE 6A");
      expect(hx(cfgRateLegacy(10)), "B5 62 06 08 06 00 64 00 01 00 01 00 7A 12");
      for (final bad in [0, -1, 2, 20, 100]) {
        expect(cfgRateLegacy(bad), isNull, reason: "$bad Hz");
      }
    });

    test("CFG-MSG equals the frame the service sends at connect for PUBX,00", () {
      // bluetooth_gnss_service.java: "B5 62 06 01 03 00 F1 00 01 FC 13"
      expect(hx(cfgMsgLegacy(0xf1, 0x00, 1)), "B5 62 06 01 03 00 F1 00 01 FC 13");
      final gst = cfgMsgLegacy(0xf0, 0x07, 1)!;
      expect(gst.length, 11);
      expect(gst.sublist(6, 9), [0xf0, 0x07, 1]);
      expect(cfgMsgLegacy(0xf0, 0x07, 0)!.sublist(6, 9), [0xf0, 0x07, 0]);
      expect(cfgMsgLegacy(0x100, 0, 1), isNull);
      expect(cfgMsgLegacy(0xf0, -1, 1), isNull);
      expect(cfgMsgLegacy(0xf0, 0, 256), isNull);
    });

    test("CFG-CFG save: 13-byte payload, save mask 0x1F1F, device mask last", () {
      final b = cfgCfgSave(ubxSaveDevLegacy);
      expect(b.length, 8 + 13);
      expect(b.sublist(2, 6), [0x06, 0x09, 13, 0]);
      expect(b.sublist(6, 19), [0, 0, 0, 0, 0x1f, 0x1f, 0, 0, 0, 0, 0, 0, 0x17]);
      expect(cfgCfgSave(ubxSaveDevGen9)[18], 0x03);
      final ck = ubxChecksum(b.sublist(2, b.length - 2));
      expect(b.sublist(b.length - 2), ck);
    });

    test("CFG-VALSET: header, little-endian keys, value sizes from the key", () {
      final b = cfgValset(layerRam, [const UbxKv(keyRateMeas, 200), const UbxKv(keyRateNav, 1)])!;
      expect(hx(b).substring(0, 17), "B5 62 06 8A 10 00");
      expect(b.sublist(6, 10), [0, 1, 0, 0], reason: "version 0, layers RAM, reserved");
      expect(b.sublist(10, 16), [0x01, 0x00, 0x21, 0x30, 200, 0], reason: "CFG-RATE-MEAS 0x30210001, U2 200");
      expect(b.sublist(16, 22), [0x02, 0x00, 0x21, 0x30, 1, 0]);
      expect(b.sublist(b.length - 2), ubxChecksum(b.sublist(2, b.length - 2)));
      // a U1 key (CFG-MSGOUT-NMEA_ID_GST_UART1 0x209100d4)
      final g = cfgValset(layerRam | layerBbr | layerFlash, [const UbxKv(0x209100d4, 1)])!;
      expect(g.sublist(4, 6), [9, 0]);
      expect(g.sublist(6, 15), [0, 7, 0, 0, 0xd4, 0x00, 0x91, 0x20, 1]);
      // an L (one bit) key takes 0 / 1 in a byte; an X8 key eight bytes
      expect(cfgValset(layerRam, [const UbxKv(0x10110013, 1)])!.length, 8 + 4 + 5);
      expect(cfgValset(layerRam, [const UbxKv(0x50000001, 5)])!.length, 8 + 4 + 12);
    });

    test("CFG-VALSET refuses what would be a wrong frame", () {
      expect(cfgValset(layerRam, const []), isNull, reason: "no keys");
      expect(cfgValset(0, [const UbxKv(keyRateMeas, 1)]), isNull, reason: "no layer");
      expect(cfgValset(0x08, [const UbxKv(keyRateMeas, 1)]), isNull, reason: "unknown layer bit");
      expect(cfgValset(layerRam, [const UbxKv(0x00210001, 1)]), isNull, reason: "size id 0");
      expect(cfgValset(layerRam, [const UbxKv(0x70210001, 1)]), isNull, reason: "size id 7");
      expect(cfgValset(layerRam, [const UbxKv(keyRateMeas, 0x10000)]), isNull, reason: "U2 overflow");
      expect(cfgValset(layerRam, [const UbxKv(0x209100d4, 256)]), isNull, reason: "U1 overflow");
      expect(cfgValset(layerRam, [const UbxKv(0x10110013, 2)]), isNull, reason: "a bit key above 1");
      expect(cfgValset(layerRam, [const UbxKv(keyRateMeas, -1)]), isNull, reason: "negative");
      expect(cfgValset(layerRam, [for (var i = 0; i < 65; i++) const UbxKv(keyRateNav, 1)]), isNull, reason: "65 keys");
      expect(cfgValset(layerRam, [for (var i = 0; i < 64; i++) const UbxKv(keyRateNav, 1)]), isNotNull);
    });

    test("every Gen 9 output key is a U1 in the CFG-MSGOUT group, one per port, none shared", () {
      final all = <int>{};
      for (final m in ubxMsgs) {
        expect(m.keys.keys.toSet(), UbxPort.values.toSet(), reason: m.id);
        for (final k in m.keys.values) {
          expect(k >> 16, 0x2091, reason: "${m.id} ${k.toRadixString(16)}");
          expect(ubxKeyBytes(k), 1);
          expect(all.add(k), isTrue, reason: "key used twice");
        }
      }
      // values from the ZED-F9P interface description
      expect(ubxMsgById("gst")!.keys[UbxPort.uart1], 0x209100d4);
      expect(ubxMsgById("gsv")!.keys[UbxPort.usb], 0x209100c7);
      expect(ubxMsgById("gsa")!.keys[UbxPort.uart2], 0x209100c1);
      expect(ubxMsgById("pubx")!.keys[UbxPort.uart1], 0x209100ed);
      expect(ubxMsgById("gga"), isNull);
    });
  });

  group("generation", () {
    test("protocol version decides; none = legacy, junk = unknown", () {
      expect(ubxGenOf("27.31"), UbxGen.valset);
      expect(ubxGenOf("32.01"), UbxGen.valset);
      expect(ubxGenOf("34.10"), UbxGen.valset);
      expect(ubxGenOf("27"), UbxGen.valset);
      expect(ubxGenOf("23.01"), UbxGen.legacy, reason: "the last M8 protocol has no configuration database");
      expect(ubxGenOf("18.00"), UbxGen.legacy);
      expect(ubxGenOf(null), UbxGen.legacy);
      expect(ubxGenOf(""), UbxGen.legacy);
      expect(ubxGenOf("  "), UbxGen.legacy);
      expect(ubxGenOf("x27"), UbxGen.unknown);
      expect(ubxGenOf("27.31.4"), UbxGen.unknown);
      expect(ubxGenOf(27), UbxGen.unknown);
      expect(ubxProtver("27.31"), (27, 31));
      expect(ubxProtver("1234"), isNull);
    });

    test("the card shows only for a receiver that answered MON-VER", () {
      expect(ubxCardVisible({}), isFalse);
      expect(ubxCardVisible({"rx_fw": ""}), isFalse);
      expect(ubxCardVisible({"rx_fw": 5}), isFalse);
      expect(ubxCardVisible({"rx_fw": "ROM CORE 3.01"}), isTrue);
      expect(ubxCardVisible({"rx_hw": "00080000"}), isTrue);
    });

    test("plans: unknown offers nothing; legacy and Gen 9 pick their messages", () {
      expect(ubxPlanRate(UbxGen.unknown, 5), isNull);
      expect(ubxPlanMsg(UbxGen.unknown, "gst", true, UbxPort.uart1), isNull);
      expect(ubxPlanSave(UbxGen.unknown), isNull);
      expect(ubxPlanRate(UbxGen.legacy, 7), isNull);
      expect(ubxPlanMsg(UbxGen.legacy, "nope", true, UbxPort.uart1), isNull);
      expect(ubxPlanRate(UbxGen.legacy, 5)!.cmds.single.name, "CFG-RATE");
      expect(ubxPlanRate(UbxGen.valset, 5)!.cmds.single.name, "CFG-VALSET");
      final usb = ubxPlanMsg(UbxGen.valset, "gst", true, UbxPort.usb)!.cmds.single.bytes;
      expect(usb.sublist(10, 15), [0xd6, 0x00, 0x91, 0x20, 1]);
      expect(ubxPlanMsg(UbxGen.legacy, "gsv", false, UbxPort.usb)!.cmds.single.bytes.sublist(6, 9), [0xf0, 0x03, 0]);
      expect(ubxPlanSave(UbxGen.valset)!.cmds.single.bytes[18], ubxSaveDevGen9);
      expect(ubxDefaultPort("usb"), UbxPort.usb);
      expect(ubxDefaultPort("bt"), UbxPort.uart1);
      expect(ubxDefaultPort("tcp"), UbxPort.uart1);
    });
  });

  group("answers", () {
    test("ACK-ACK / ACK-NAK read from the tap's hex; anything else is not an answer", () {
      final a = ubxAckOf(ubxLine(ack(0x06, 0x8a)))!;
      expect((a.ack, a.cls, a.id), (true, 0x06, 0x8a));
      final n = ubxAckOf(ubxLine(ack(0x06, 0x01, ok: false)))!;
      expect((n.ack, n.cls, n.id), (false, 0x06, 0x01));
      // exactly as rx_frames.hex() writes it (pinned in test_ublox_cfg.java)
      expect(ubxAckOf(const RxLine("ubx", "UBX ACK-ACK", "B5 62 05 01 02 00 06 8A 98 C1"))!.id, 0x8a);
      final good = ack(0x06, 0x08);
      expect(ubxAckOf(RxLine("nmea", "GPGGA", ubxHex(good))), isNull, reason: "not a ubx line");
      final badCk = Uint8List.fromList(good)..[9] ^= 1;
      expect(ubxAckOf(ubxLine(badCk)), isNull, reason: "checksum");
      expect(ubxAckOf(ubxLine(good.sublist(0, 9))), isNull, reason: "short");
      expect(ubxAckOf(ubxLine(ubxFrame(0x05, 0x02, [6, 8]))), isNull, reason: "not ACK/NAK");
      expect(ubxAckOf(ubxLine(ubxFrame(0x01, 0x07, [6, 8]))), isNull, reason: "another class");
      expect(ubxAckOf(const RxLine("ubx", "x", "B5 62 05 01 02 00 06 08 GG 37")), isNull, reason: "not hex");
      expect(ubxAckOf(const RxLine("ubx", "x", "B5 62 05 01 02 00 06 08 0E ... (+3 bytes)")), isNull);
      expect(ubxAckOf(const RxLine("ubx", "x", "")), isNull);
    });

    test("an answer must name the command's class and id", () {
      final cmd = ubxPlanRate(UbxGen.legacy, 5)!.cmds.single;
      expect(ubxAnswer([ubxLine(ack(0x06, 0x01))], cmd), isNull, reason: "an ACK for CFG-MSG");
      expect(ubxAnswer([const RxLine("nmea", "GPGGA", r"$GPGGA")], cmd), isNull);
      expect(ubxAnswer([ubxLine(ack(0x06, 0x01)), ubxLine(ack(0x06, 0x08, ok: false))], cmd), UbxResult.refused);
      expect(ubxAnswer([ubxLine(ack(0x06, 0x08))], cmd), UbxResult.accepted);
    });

    test("outcome texts and the trace line carry no bytes", () {
      final p = ubxPlanRate(UbxGen.legacy, 5)!;
      expect(ubxOutcomeText(p.title, const UbxOutcome(UbxResult.accepted, 1)), contains("accepted"));
      expect(ubxOutcomeText(p.title, const UbxOutcome(UbxResult.refused, 1)), contains("refused"));
      expect(ubxOutcomeText(p.title, const UbxOutcome(UbxResult.noAnswer, 1)), contains("no answer"));
      expect(ubxOutcomeText(p.title, const UbxOutcome(UbxResult.notSent, 0, sendStatus: "no_writes")), contains("Bluetooth LE"));
      final l = ubxLogText(p, const UbxOutcome(UbxResult.accepted, 1));
      expect(l, "u-blox config: CFG-RATE (14 bytes): accepted");
      expect(l, isNot(contains("C8")));
    });
  });

  group("runner", () {
    // a receiver behind the tap: answers each write with [reply] after [delayPolls] polls
    UbxIo io(List<Uint8List> sent, {List<int>? Function(Uint8List)? reply, String status = "sent", List<String>? calls}) {
      final pending = <RxLine>[];
      return UbxIo((d) async {
        calls?.add("send");
        if (status != "sent") return status;
        sent.add(d);
        final r = reply?.call(d);
        if (r != null) pending.add(ubxLine(r));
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

    test("accepted: opens the tap first, waits for the ACK, closes", () async {
      final sent = <Uint8List>[];
      final calls = <String>[];
      final o = await ubxRun(ubxPlanRate(UbxGen.legacy, 5)!, io(sent, reply: (d) => ack(d[2], d[3]), calls: calls), pollMs: 1);
      expect(o.result, UbxResult.accepted);
      expect(sent.length, 1);
      expect(calls.first, "open");
      expect(calls.last, "close");
      expect(calls.indexOf("open") < calls.indexOf("send"), isTrue);
    });

    test("refused, no answer, an ACK for something else, not sent", () async {
      final p = ubxPlanMsg(UbxGen.legacy, "gst", true, UbxPort.uart1)!;
      expect((await ubxRun(p, io([], reply: (d) => ack(d[2], d[3], ok: false)), pollMs: 1)).result, UbxResult.refused);
      final calls = <String>[];
      final t = await ubxRun(p, io([], calls: calls), waitMs: 50, pollMs: 5);
      expect(t.result, UbxResult.noAnswer);
      expect(calls.last, "close", reason: "the tap is closed after a timeout");
      expect((await ubxRun(p, io([], reply: (d) => ack(0x06, 0x08)), waitMs: 50, pollMs: 5)).result, UbxResult.noAnswer,
          reason: "a CFG-RATE ACK does not answer a CFG-MSG");
      final ns = await ubxRun(p, io([], status: "no_writes"), pollMs: 1);
      expect((ns.result, ns.sent, ns.sendStatus), (UbxResult.notSent, 0, "no_writes"));
    });

    test("two frames go one after the other and stop at the first refusal", () async {
      final p = UbxPlan("two", "", [
        UbxCmd("CFG-MSG", cfgMsgLegacy(0xf0, 7, 1)!, clsCfg, idCfgMsg),
        UbxCmd("CFG-RATE", cfgRateLegacy(5)!, clsCfg, idCfgRate),
      ]);
      final sent = <Uint8List>[];
      var o = await ubxRun(p, io(sent, reply: (d) => ack(d[2], d[3])), pollMs: 1);
      expect((o.result, o.sent, sent.length), (UbxResult.accepted, 2, 2));
      sent.clear();
      o = await ubxRun(p, io(sent, reply: (d) => ack(d[2], d[3], ok: false)), pollMs: 1);
      expect((o.result, o.sent, sent.length), (UbxResult.refused, 1, 1));
    });
  });

  group("card", () {
    late FakePlatform fp;
    final java = JavaSide();

    Future<void> start(WidgetTester tester, Map<String, Object?> extra, {double w = 412}) async {
      paramMap.clear();
      connectState.value = ConnectState.Loading;
      mockStatusReset();
      fp = FakePlatform()..install();
      addTearDown(fp.uninstall);
      fp.bdMap = {"00:11:22:33:44:55": "u-blox GNSS"};
      await initPrefs({...expAllOn, "target_bdaddr": "00:11:22:33:44:55"}); // the card's writes are experimental (WP13)
      tester.view.physicalSize = Size(w, 9000);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
      fp.btConnected = true;
      await tester.pumpWidget(const app.App());
      await checkConnectState();
      await tester.pump(const Duration(milliseconds: 300));
      final now = DateTime.now().millisecondsSinceEpoch;
      fp.send(java.event(100, now, now)..addAll(extra));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
    }

    Future<void> done(WidgetTester tester) async {
      fp.btConnected = false;
      isBtConnected.value = false;
      await tester.pumpWidget(const SizedBox());
    }

    Future<void> tapAndSend(WidgetTester tester, Finder button) async {
      await tester.ensureVisible(button);
      await tester.tap(button);
      await tester.pumpAndSettle();
    }

    Future<void> confirm(WidgetTester tester) async {
      await tester.tap(find.widgetWithText(FilledButton, "Send"));
      await tester.pump();
      for (var i = 0; i < 30; i++) {
        await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 20)));
        await tester.pump(const Duration(milliseconds: 150));
      }
    }

    Finder inCard(String text) => find.descendant(of: find.byType(UbloxCard), matching: find.text(text));

    testWidgets("hidden without MON-VER, shown with it", (tester) async {
      await start(tester, {});
      expect(find.text("U-BLOX RECEIVER"), findsNothing);
      await done(tester);
      await start(tester, {"rx_model": "ZED-F9P", "rx_fw": "HPG 1.32", "rx_protver": "27.31"});
      expect(find.text("U-BLOX RECEIVER"), findsOneWidget);
      expect(inCard("CFG-VALSET"), findsOneWidget);
      expect(inCard("UART1"), findsOneWidget);
      await done(tester);
    });

    testWidgets("legacy 5 Hz: exact bytes shown, sent as a preset, ACK shown, trace has no bytes", (tester) async {
      await start(tester, {"rx_fw": "ROM CORE 3.01 (107888)", "rx_hw": "00080000", "rx_protver": "18.00"});
      fp.rxOnSend = (d) => fp.rxLine("ubx", "UBX ACK-ACK", ubxHex(ack(d[2], d[3])));
      await tapAndSend(tester, inCard("5 Hz"));
      expect(find.text("CFG-RATE: B5 62 06 08 06 00 C8 00 01 00 01 00 DE 6A"), findsOneWidget);
      await confirm(tester);
      expect(fp.rxSent.single.$2, "preset");
      expect(hx(fp.rxSent.single.$1), "B5 62 06 08 06 00 C8 00 01 00 01 00 DE 6A");
      expect(find.textContaining("Output rate 5 Hz: accepted by the receiver"), findsOneWidget);
      expect(fp.rxTapOpen, isFalse, reason: "closed after the answer");
      expect(fp.dlogTail.where((l) => l.startsWith("u-blox config:")).single, "u-blox config: CFG-RATE (14 bytes): accepted");
      expect(fp.dlogTail.any((l) => l.contains("C8 00")), isFalse);
      await done(tester);
    });

    testWidgets("Cancel sends nothing; a NAK is shown as refused", (tester) async {
      await start(tester, {"rx_fw": "7.03 (45969)", "rx_hw": "00040007"});
      await tapAndSend(tester, find.descendant(of: find.byType(UbloxCard), matching: find.text("On")).first);
      await tester.tap(find.text("Cancel"));
      await tester.pumpAndSettle();
      expect(fp.rxSent, isEmpty);
      fp.rxOnSend = (d) => fp.rxLine("ubx", "UBX ACK-NAK", ubxHex(ack(d[2], d[3], ok: false)));
      await tapAndSend(tester, find.descendant(of: find.byType(UbloxCard), matching: find.text("On")).first);
      expect(find.text("CFG-MSG: B5 62 06 01 03 00 F0 07 01 02 1E"), findsOneWidget, reason: "GST on, current port");
      await confirm(tester);
      expect(find.textContaining("GST on: refused by the receiver"), findsOneWidget);
      await done(tester);
    });

    testWidgets("a Bluetooth LE link takes no writes: nothing goes out, the card says why", (tester) async {
      await start(tester, {"rx_fw": "HPG 1.32", "rx_protver": "27.31"});
      fp.rxWritable = false;
      await tapAndSend(tester, inCard("Save to flash"));
      await confirm(tester);
      expect(fp.rxSent, isEmpty);
      expect(find.textContaining("only reads from a Bluetooth LE receiver"), findsOneWidget);
      expect(fp.dlogTail.last, "u-blox config: CFG-CFG (21 bytes): not sent (no_writes)");
      await done(tester);
    });

    testWidgets("Gen 9 port choice changes the key; no answer is reported", (tester) async {
      await start(tester, {"rx_model": "NEO-M9N", "rx_protver": "32.01"});
      await tapAndSend(tester, inCard("USB"));
      // the GSV row's On: second "On" in the card (GST, GSV, GSA, PUBX)
      await tapAndSend(tester, find.descendant(of: find.byType(UbloxCard), matching: find.text("On")).at(1));
      await confirm(tester);
      expect(fp.rxSent.single.$1.sublist(10, 15), [0xc7, 0x00, 0x91, 0x20, 1]);
      expect(find.textContaining("GSV on: sent, no answer"), findsOneWidget);
      await done(tester);
    });

    testWidgets("an unknown protocol version offers nothing", (tester) async {
      await start(tester, {"rx_fw": "X", "rx_protver": "abc"});
      expect(find.textContaining("offers no settings"), findsOneWidget);
      expect(inCard("5 Hz"), findsNothing);
      await done(tester);
    });
  });
}
