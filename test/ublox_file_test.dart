// WP20: u-center configuration files on the u-blox card. The reader (real-shaped M8 and Gen 9
// files, comments, blank lines, bad hex, wrong lengths, unknown names, caps), the runner's
// stop at the first NAK with the file line, and the card through the real App over the fake
// Java side (pick_settings_file, rx_send, rx_tap_poll in test/support/fake_platform.dart).
import 'dart:math';
import 'dart:typed_data';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/rx_data_logic.dart';
import 'package:bluetooth_gnss/ublox_card.dart';
import 'package:bluetooth_gnss/ublox_cfg.dart';
import 'package:bluetooth_gnss/ublox_file.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

String hx(List<int> b) => ubxHex(Uint8List.fromList(b));

/// A u-center record as the tool writes it (UBX-13005250 9.4.2): class, id, length, payload.
String rec(String name, int cls, int id, List<int> payload) =>
    "$name - ${hx([cls, id, payload.length & 0xff, payload.length >> 8, ...payload])}";

List<int> ascii(String s, int n) => [...s.codeUnits, ...List.filled(n - s.length, 0)];

/// MON-VER payload: swVersion (30), hwVersion (10), one extension (30).
final List<int> monVer = [...ascii("ROM CORE 3.01 (107888)", 30), ...ascii("00080000", 10), ...ascii("PROTVER=18.00", 30)];

/// A file shaped like a u-blox M8 save: the version line first, CR LF line ends.
final String m8File = [
  rec("MON-VER", 0x0a, 0x04, monVer),
  "CFG-ANT - 06 13 04 00 1B 00 8B A9",
  "CFG-MSG - 06 01 08 00 F0 00 01 01 00 01 01 00",
  "CFG-PRT - 06 00 14 00 01 00 00 00 C0 08 00 00 80 25 00 00 07 00 03 00 00 00 00 00",
  "CFG-RATE - 06 08 06 00 E8 03 01 00 01 00",
  "",
].join("\r\n");

/// A Gen 9 save: CFG-VALGET answers (version 1, layer, position 0, key + value).
String valget(int layer, List<int> kv) => rec("CFG-VALGET", 0x06, 0x8b, [1, layer, 0, 0, ...kv]);
const List<int> kvRateMeas200 = [0x01, 0x00, 0x21, 0x30, 0xc8, 0x00]; // CFG-RATE-MEAS = 200 ms

RxLine ubxLine(List<int> frame) => RxLine("ubx", "UBX", ubxHex(Uint8List.fromList(frame)));
Uint8List ack(int cls, int id, {bool ok = true}) => ubxFrame(clsAck, ok ? idAckAck : idAckNak, [cls, id]);

void main() {
  group("reader", () {
    test("an M8 file: version line shown not sent, every CFG record a frame with its checksum", () {
      final r = ubxFileRead(m8File);
      expect(r.problems, isEmpty);
      expect(r.ok, isTrue);
      expect(r.madeFor, "ROM CORE 3.01 (107888) / 00080000");
      expect([for (final m in r.msgs) (m.line, m.name)], [(2, "CFG-ANT"), (3, "CFG-MSG"), (4, "CFG-PRT"), (5, "CFG-RATE")]);
      expect(hx(r.msgs.last.cmd.bytes), hx(cfgRateLegacy(1)!), reason: "same frame as the card's own 1 Hz");
      expect(hx(r.msgs.last.cmd.bytes), "B5 62 06 08 06 00 E8 03 01 00 01 00 01 39");
      for (final m in r.msgs) {
        final b = m.cmd.bytes;
        expect(b.sublist(b.length - 2), ubxChecksum(b.sublist(2, b.length - 2)));
        expect((m.cmd.cls, m.cmd.id), (b[2], b[3]));
      }
      expect(r.msgs[2].note, contains("stops answering"), reason: "CFG-PRT can change the link's speed");
      expect(r.msgs[0].note, isEmpty);
      expect(ubxFileRead(m8File.replaceAll("\r\n", "\n")).msgs.length, 4, reason: "LF line ends too");
    });

    test("comments, blank lines and spacing", () {
      final r = ubxFileRead("# saved for the boat\n\n   \nCFG-RATE  -  06 08 06 00 c8 00 01 00 01 00   \n# end\n");
      expect(r.problems, isEmpty);
      expect((r.msgs.single.line, hx(r.msgs.single.cmd.bytes)), (4, hx(cfgRateLegacy(5)!)));
      expect(r.madeFor, isNull);
    });

    test("Gen 9 CFG-VALGET answers are sent as CFG-VALSET into their layer", () {
      final r = ubxFileRead([rec("MON-VER", 0x0a, 0x04, monVer), valget(0, kvRateMeas200), valget(2, kvRateMeas200)].join("\n"));
      expect(r.problems, isEmpty);
      expect(hx(r.msgs[0].cmd.bytes), hx(cfgValset(layerRam, [const UbxKv(keyRateMeas, 200)])!));
      expect(hx(r.msgs[1].cmd.bytes), hx(cfgValset(layerFlash, [const UbxKv(keyRateMeas, 200)])!));
      expect((r.msgs[0].cmd.name, r.msgs[0].cmd.id), ("CFG-VALSET", idCfgValset), reason: "its ACK names VALSET");
      expect(r.msgs[0].note, contains("RAM"));
      expect(r.msgs[1].note, contains("flash"));
      final baud = ubxFileRead(valget(1, [0x01, 0x00, 0x52, 0x40, 0x00, 0xc2, 0x01, 0x00])); // CFG-UART1-BAUDRATE 115200
      expect(baud.msgs.single.note, contains("stops answering"));
      expect(hx(baud.msgs.single.cmd.bytes.sublist(6, 10)), "00 02 00 00", reason: "BBR layer bit");
      final set = ubxFileRead(rec("CFG-VALSET", 0x06, 0x8a, [0, 1, 0, 0, ...kvRateMeas200]));
      expect(hx(set.msgs.single.cmd.bytes), hx(cfgValset(layerRam, [const UbxKv(keyRateMeas, 200)])!));
    });

    test("Gen 9 records that cannot be written are refused", () {
      expect(ubxFileRead(valget(7, kvRateMeas200)).problems.single, contains("defaults"));
      expect(ubxFileRead(rec("CFG-VALGET", 0x06, 0x8b, [0, 0, 0, 0, 0x01, 0x00, 0x21, 0x30])).problems.single, contains("question"));
      expect(ubxFileRead(valget(0, [0x01, 0x00, 0x21, 0x30, 0xc8])).problems.single, contains("do not add up"), reason: "a U2 value cut short");
      expect(ubxFileRead(valget(0, [0x01, 0x00, 0x21, 0x00, 0xc8, 0x00])).problems.single, contains("do not add up"), reason: "key size id 0");
      expect(ubxFileRead(valget(0, [])).problems.single, contains("0 keys"));
      final many = [for (var i = 0; i < 65; i++) ...[i, 0x00, 0x21, 0x20, 1]];
      expect(ubxFileRead(valget(0, many)).problems.single, contains("65 keys"));
      expect(ubxFileRead(rec("CFG-VALSET", 0x06, 0x8a, [0, 0, 0, 0, ...kvRateMeas200])).problems.single, contains("layers"));
      expect(ubxFileRead("[set]\n  RAM CFG-RATE-MEAS 0x64\n").problems, hasLength(2));
      expect(ubxFileRead("RAM CFG-RATE-MEAS 0x64").problems.single, contains("key name"));
    });

    test("bad hex, wrong lengths, short records, not a record", () {
      String p(String text) => ubxFileRead(text).problems.single;
      expect(p("CFG-RATE - 06 08 06 00 E8 03 01 00 01 0G"), allOf(contains("Line 1"), contains("\"0G\"")));
      expect(p("CFG-RATE - 06 08 06 00 E803 01 00 01 00"), contains("\"E803\""));
      expect(p("CFG-RATE - 06 08 06 00 E8 03 01 00 01"), contains("the length bytes say 6, the line has 5"));
      expect(p("CFG-RATE - 06 08 06 00 E8 03 01 00 01 00 00"), contains("the length bytes say 6, the line has 7"));
      expect(p("CFG-RATE - 06 08 06"), contains("too short"));
      expect(p("hello world"), contains("not a u-center record"));
      expect(p("CFG-RATE 06 08 06 00 E8 03 01 00 01 00"), contains("not a u-center record"));
      expect(p("CFG-RATE - "), contains("not a u-center record"));
    });

    test("names checked against the bytes; unknown CFG names taken on their class with a note", () {
      String p(String text) => ubxFileRead(text).problems.single;
      expect(p("CFG-RATE - 06 01 03 00 F0 07 01"), contains("CFG-RATE is id 0x08, the bytes say 0x01"));
      expect(p("CFG-FOO - 06 08 06 00 E8 03 01 00 01 00"), contains("the bytes are CFG-RATE, the line names CFG-FOO"));
      expect(p("CFG-RATE - 0A 08 06 00 E8 03 01 00 01 00"), contains("class 0x0A"));
      expect(p("NAV-PVT - 01 07 00 00"), contains("only CFG messages"));
      expect(p("MON-HW - 0A 09 00 00"), contains("only CFG messages"));
      expect(p("MON-VER - 06 04 00 00"), contains("class 0x06"));
      expect(p("CFG-RST - 06 04 04 00 FF FF 00 00"), contains("restarts the receiver"));
      expect(p("CFG-RATE - 06 08 00 00"), contains("question"), reason: "an empty CFG payload is a poll");
      final unk = ubxFileRead("CFG-NEWTHING - 06 77 02 00 01 02");
      expect(unk.problems, isEmpty);
      expect(unk.msgs.single.note, contains("only its class"));
      expect(unk.msgs.single.cmd.bytes.sublist(2, 4), [0x06, 0x77]);
    });

    test("all or nothing: one bad line sends nothing", () {
      final r = ubxFileRead("$m8File\nCFG-RATE - 06 08 06 00 E8 03 01 00 01");
      expect(r.ok, isFalse);
      expect(r.msgs, isEmpty);
      expect(r.problems.single, startsWith("Line 7:"));
    });

    test("caps: file size, message count, line length, problems listed", () {
      final big = ubxFileRead("#${"x" * ubxFileMaxBytes}");
      expect(big.problems.single, contains("256 KB"));
      final line = "CFG-NEWTHING - 06 77 01 00 01";
      final full = ubxFileRead(List.filled(ubxFileMaxMsgs, line).join("\n"));
      expect((full.ok, full.msgs.length), (true, ubxFileMaxMsgs));
      final over = ubxFileRead(List.filled(ubxFileMaxMsgs + 1, line).join("\n"));
      expect(over.ok, isFalse);
      expect(over.problems.single, contains("More than 1000 messages"));
      expect(ubxFileRead("CFG-RATE - ${"00 " * 3000}").problems.single, contains("longer than 8192"));
      final junk = ubxFileRead(List.filled(100, "junk").join("\n"));
      expect((junk.problems.length, junk.moreProblems), (ubxFileProblemsMax, 100 - ubxFileProblemsMax));
    });

    test("empty, comments only, version only", () {
      expect(ubxFileRead("").problems.single, contains("No u-center records"));
      expect(ubxFileRead("# nothing\n\n").problems.single, contains("No u-center records"));
      expect(ubxFileRead(rec("MON-VER", 0x0a, 0x04, monVer)).problems.single, contains("no CFG messages"));
      expect(ubxMonVerText(monVer.sublist(0, 39)), isNull);
    });

    test("random text and mutated files never throw", () {
      final rnd = Random(20);
      const alphabet = "CFGMONV- 0123456789ABCDEFabcdefxz#[]\r\n\t";
      for (var i = 0; i < 2000; i++) {
        final s = String.fromCharCodes([for (var k = 0; k < rnd.nextInt(200); k++) alphabet.codeUnitAt(rnd.nextInt(alphabet.length))]);
        final r = ubxFileRead(s);
        expect(r.ok || r.problems.isNotEmpty, isTrue);
      }
      for (var i = 0; i < 500; i++) {
        final c = m8File.codeUnits.toList();
        c[rnd.nextInt(c.length)] = alphabet.codeUnitAt(rnd.nextInt(alphabet.length));
        ubxFileRead(String.fromCharCodes(c));
      }
    });
  });

  group("runner", () {
    UbxIo io(List<Uint8List> sent, {required bool Function(int n) okAt}) {
      final pending = <RxLine>[];
      return UbxIo((d) async {
        sent.add(d);
        pending.add(ubxLine(ack(d[2], d[3], ok: okAt(sent.length))));
        return "sent";
      }, () async {
        final l = List.of(pending);
        pending.clear();
        return l;
      }, () async => pending.clear(), () async {});
    }

    test("stops at the first NAK and names its file line; the trace has counts only", () async {
      final r = ubxFileRead(m8File);
      final sent = <Uint8List>[];
      final o = await ubxRun(ubxFilePlan(r), io(sent, okAt: (n) => n != 3), pollMs: 1);
      expect((o.result, o.sent, sent.length), (UbxResult.refused, 3, 3));
      expect(ubxFileOutcomeText(r, o), allOf(contains("line 4 (CFG-PRT)"), contains("refused"), contains("2 of 4")));
      final log = ubxFileLogText(r, o);
      expect(log, "u-blox config file: 4 messages (${r.msgs.fold<int>(0, (a, m) => a + m.cmd.bytes.length)} bytes): refused at line 4 after 2 accepted");
      expect(log.contains("06 00") || log.contains("CFG-"), isFalse);
      final all = await ubxRun(ubxFilePlan(r), io([], okAt: (_) => true), pollMs: 1);
      expect(ubxFileOutcomeText(r, all), contains("all 4 messages accepted"));
      expect(ubxFileLogText(r, all), endsWith("all accepted"));
      final none = UbxIo((d) async => "no_writes", () async => const [], () async {}, () async {});
      final ns = await ubxRun(ubxFilePlan(r), none, pollMs: 1);
      expect(ubxFileOutcomeText(r, ns), allOf(contains("line 2"), contains("Bluetooth LE")));
      expect(ubxFileLogText(r, ns), endsWith("not sent at line 2 (no_writes)"));
      final silent = UbxIo((d) async => "sent", () async => const [], () async {}, () async {});
      final na = await ubxRun(ubxFilePlan(r), silent, waitMs: 20, pollMs: 5);
      expect(ubxFileOutcomeText(r, na), allOf(contains("line 2 (CFG-ANT)"), contains("no answer"), contains("0 of 4")));
    });
  });

  group("card", () {
    late FakePlatform fp;
    final java = JavaSide();

    Future<void> start(WidgetTester tester, {bool exp = true}) async {
      paramMap.clear();
      connectState.value = ConnectState.Loading;
      mockStatusReset();
      fp = FakePlatform()..install();
      addTearDown(fp.uninstall);
      fp.bdMap = {"00:11:22:33:44:55": "u-blox GNSS"};
      await initPrefs({...exp ? expAllOn : {for (final k in expAllOn.keys) k: false}, "target_bdaddr": "00:11:22:33:44:55"});
      tester.view.physicalSize = const Size(412, 9000);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
      fp.btConnected = true;
      await tester.pumpWidget(const app.App());
      await checkConnectState();
      await tester.pump(const Duration(milliseconds: 300));
      final now = DateTime.now().millisecondsSinceEpoch;
      fp.send(java.event(100, now, now)..addAll({"rx_fw": "ROM CORE 3.01 (107888)", "rx_hw": "00080000", "rx_protver": "18.00"}));
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
    }

    Future<void> done(WidgetTester tester) async {
      fp.btConnected = false;
      isBtConnected.value = false;
      await tester.pumpWidget(const SizedBox());
    }

    Future<void> run(WidgetTester tester) async {
      await tester.pump();
      for (var i = 0; i < 40; i++) {
        await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 20)));
        await tester.pump(const Duration(milliseconds: 150));
      }
    }

    Future<void> pick(WidgetTester tester, String text) async {
      fp.settingsPick = {"text": text};
      final b = find.byKey(const ValueKey('ubx_file_send'));
      await tester.ensureVisible(b);
      await tester.tap(b);
      await tester.pumpAndSettle();
    }

    testWidgets("every message shown with its bytes, sent one at a time as ublox_file, all accepted", (tester) async {
      await start(tester);
      var n = 0;
      fp.rxOnSend = (d) => fp.rxLine("ubx", "UBX ACK", ubxHex(ack(d[2], d[3], ok: ++n < 99)));
      await pick(tester, m8File);
      expect(find.text("Send 4 messages from the file?"), findsOneWidget);
      expect(find.textContaining("ROM CORE 3.01 (107888) / 00080000"), findsOneWidget);
      expect(find.text("CFG-RATE: B5 62 06 08 06 00 E8 03 01 00 01 00 01 39"), findsOneWidget);
      expect(find.text("Line 5: CFG-RATE"), findsOneWidget);
      await tester.tap(find.widgetWithText(FilledButton, "Send"));
      await run(tester);
      expect(fp.rxSent.length, 4);
      expect(fp.rxSent.map((e) => e.$2).toSet(), {"ublox_file"});
      expect(hx(fp.rxSent.last.$1), "B5 62 06 08 06 00 E8 03 01 00 01 00 01 39");
      expect(find.textContaining("all 4 messages accepted"), findsOneWidget);
      expect(fp.dlogTail.where((l) => l.startsWith("u-blox config file:")).single, endsWith("all accepted"));
      expect(fp.dlogTail.any((l) => l.contains("E8 03")), isFalse);
      await done(tester);
    });

    testWidgets("a NAK stops the file at its line; Cancel sends nothing", (tester) async {
      await start(tester);
      await pick(tester, m8File);
      await tester.tap(find.widgetWithText(TextButton, "Cancel"));
      await tester.pumpAndSettle();
      expect(fp.rxSent, isEmpty);
      var n = 0;
      fp.rxOnSend = (d) => fp.rxLine("ubx", "UBX ACK", ubxHex(ack(d[2], d[3], ok: ++n != 2)));
      await pick(tester, m8File);
      await tester.tap(find.widgetWithText(FilledButton, "Send"));
      await run(tester);
      expect(fp.rxSent.length, 2, reason: "nothing after the refusal");
      expect(find.textContaining("line 3 (CFG-MSG) refused by the receiver (NAK)"), findsOneWidget);
      await done(tester);
    });

    testWidgets("a file with problems lists them and sends nothing", (tester) async {
      await start(tester);
      await pick(tester, "CFG-RATE - 06 08 06 00 E8 03 01 00 01\nNAV-PVT - 01 07 00 00");
      expect(find.text("Configuration file not sent"), findsOneWidget);
      expect(find.byKey(const ValueKey('ubx_file_problem')), findsNWidgets(2));
      await tester.tap(find.text("OK"));
      await tester.pumpAndSettle();
      expect(fp.rxSent, isEmpty);
      expect(fp.dlogTail.any((l) => l.contains("refused, 2 problems")), isTrue);
      fp.settingsPick = {"error": "too_big"};
      await tester.tap(find.byKey(const ValueKey('ubx_file_send')));
      await tester.pumpAndSettle();
      expect(find.textContaining("larger than 1 MB"), findsOneWidget);
      await done(tester);
    });

    testWidgets("no file button while u-blox settings are off", (tester) async {
      await start(tester, exp: false);
      expect(find.byKey(const ValueKey('ubx_file_send')), findsNothing);
      expect(find.byKey(const ValueKey('exp_ublox_off')), findsOneWidget);
      await done(tester);
    });
  });
}
