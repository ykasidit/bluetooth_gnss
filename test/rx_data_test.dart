// The Receiver data page (WP4): live lines from the receiver, filter, counts and rates, pause,
// clear, Save (the existing rx log), Share, and the send box. Logic from plain values, the page
// over the fake Java side (rx_tap_* / rx_send in test/support/fake_platform.dart).
// Privacy: the lines and the commands hold positions; none reaches the trace (dlog).
import 'dart:io';
import 'dart:typed_data';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/home.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/rx_data_logic.dart';
import 'package:bluetooth_gnss/rx_data_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const gga = r"$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47";
const rmc = r"$GNRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W*7B";

Uint8List bytes(String s) => Uint8List.fromList(s.codeUnits);
String hexOf(List<int> b) => [for (final c in b) c.toRadixString(16).toUpperCase().padLeft(2, "0")].join(" ");

void main() {
  group("logic", () {
    test("the tap's answer is read with type checks; garbage is skipped, never thrown", () {
      expect(rxPollFrom(null), isNull);
      expect(rxPollFrom([1, 2]), isNull);
      expect(rxPollFrom("x"), isNull);
      final p = rxPollFrom({
        "lines": [
          {"k": "nmea", "id": "GPGGA", "t": gga, "i": "", "ts": 5, "cs": 1, "n": 70},
          {"k": "nmea", "t": rmc}, // no id: "?"
          {"k": 5, "t": "x"},
          {"t": "no kind"},
          "not a map",
          null,
        ],
        "dropped_bytes": 1024,
        "dropped_lines": "x",
        "connected": true,
        "writable": "yes",
      })!;
      expect(p.lines.map((l) => l.id), ["GPGGA", "?"]);
      expect(p.lines.first.cs, 1);
      expect(p.lines.first.ts, 5);
      expect(p.droppedBytes, 1024);
      expect(p.droppedLines, 0);
      expect(p.connected, isTrue);
      expect(p.writable, isFalse);
      expect(rxPollFrom({"lines": "x"})!.lines, isEmpty);
    });

    test("the ring keeps the newest rxLinesMax lines and counts all", () {
      final r = RxRing(5);
      r.addAll([for (var i = 0; i < 3; i++) RxLine("text", "text", "$i")]);
      r.addAll([for (var i = 3; i < 12; i++) RxLine("text", "text", "$i")]);
      expect(r.lines.map((l) => l.text), ["7", "8", "9", "10", "11"]);
      expect(r.total, 12);
      r.clear();
      expect(r.lines, isEmpty);
      expect(r.total, 0);
      expect(RxRing().cap, rxLinesMax);
    });

    test("counts and rates per sentence id, on a monotonic clock", () {
      final s = RxStats();
      // 10 Hz GGA, 1 Hz RMC, for 20 s
      for (var ms = 0; ms < 20000; ms += 100) {
        s.add("GPGGA", ms);
        if (ms % 1000 == 0) s.add("GNRMC", ms);
      }
      var snap = s.snapshot(20000);
      expect(snap.map((c) => c.id), ["GNRMC", "GPGGA"]);
      expect(snap[1].count, 200);
      expect(snap[1].rate, closeTo(10, 1.01));
      expect(snap[0].rate, closeTo(1, 0.11));
      // a new id 2 s old: its rate is over the 2 s it has been seen, not over 10
      s.add("GPGSV", 18000);
      s.add("GPGSV", 19000);
      expect(s.snapshot(19500).firstWhere((c) => c.id == "GPGSV").rate, closeTo(1, 0.01));
      // silence: the rate falls to 0 after the window, the count stays
      snap = s.snapshot(60000);
      expect(snap.every((c) => c.rate == 0), isTrue);
      expect(snap.firstWhere((c) => c.id == "GPGGA").count, 200);
      // at most rxIdsMax ids; the rest are "other"
      final t = RxStats();
      for (var i = 0; i < rxIdsMax + 10; i++) {
        t.add("ID$i", 0);
      }
      final ts = t.snapshot(0);
      expect(ts.length, rxIdsMax + 1);
      expect(ts.firstWhere((c) => c.id == RxStats.other).count, 10);
      t.clear();
      expect(t.snapshot(0), isEmpty);
    });

    test("filter by sentence id; empty filter shows all", () {
      final l = [const RxLine("nmea", "GPGGA", gga), const RxLine("nmea", "GNRMC", rmc), const RxLine("ubx", "UBX NAV-PVT", "B5 62")];
      expect(rxFiltered(l, {}), l);
      expect(rxFiltered(l, {"GNRMC", "UBX NAV-PVT"}).map((x) => x.id), ["GNRMC", "UBX NAV-PVT"]);
      expect(rxFiltered(l, {"none"}), isEmpty);
    });

    test("lines as shown and shared", () {
      expect(rxLineText(const RxLine("nmea", "GPGGA", gga, cs: 1)), gga);
      expect(rxLineText(const RxLine("nmea", "GPGGA", gga, cs: -1)), "$gga  (wrong checksum)");
      expect(rxLineText(const RxLine("ubx", "UBX ACK-ACK", "B5 62 05 01", info: "accepted: CFG-MSG")),
          "UBX ACK-ACK  B5 62 05 01\n    UBX ACK-ACK: accepted: CFG-MSG");
      expect(rxLineText(const RxLine("decoded", "NAV-PVT", "3D, 11 sats")), "NAV-PVT: 3D, 11 sats");
      final ts = DateTime(2026, 12, 8, 9, 5, 7, 42).millisecondsSinceEpoch;
      expect(rxShareText([RxLine("text", "text", "OK", ts: ts)]), "09:05:07.042  OK\n");
      expect(rxShareName(DateTime(2026, 12, 8, 9, 5)), "receiver_data_20261208-0905.txt");
    });

    test("text commands: NMEA checksum and CR LF on request", () {
      expect(nmeaChecksum(gga.substring(0, gga.indexOf("*"))), "47");
      expect(nmeaChecksum(r"$PUBX,00"), "33");
      expect(String.fromCharCodes(rxTextBytes(r"$PUBX,00", checksum: true, crlf: true).bytes!), "\$PUBX,00*33\r\n");
      expect(String.fromCharCodes(rxTextBytes(r"$PUBX,00*33  ", checksum: true, crlf: false).bytes!), r"$PUBX,00*33");
      expect(String.fromCharCodes(rxTextBytes("AT", checksum: false, crlf: true).bytes!), "AT\r\n");
      expect(String.fromCharCodes(rxTextBytes("AT", checksum: false, crlf: false).bytes!), "AT");
      expect(rxTextBytes("  ", checksum: false, crlf: true).error, isNotNull);
      expect(rxTextBytes("AT", checksum: true, crlf: true).error, contains(r"starts with $"));
      expect(rxTextBytes(r"$PUBX,00*", checksum: true, crlf: true).error, contains("*"));
      expect(rxTextBytes(r"$PUBX,é", checksum: false, crlf: true).error, contains("ASCII"));
      expect(rxTextBytes("A" * (rxTextMax + 1), checksum: false, crlf: true).error, isNotNull);
    });

    test("hex commands, with the u-blox checksum on request", () {
      expect(rxHexBytes("B5 62 0A 04 00 00").bytes, [0xb5, 0x62, 0x0a, 0x04, 0, 0]);
      expect(rxHexBytes("0xB5,0x62:0a\n04").bytes, [0xb5, 0x62, 0x0a, 0x04]);
      // the MON-VER poll the service sends at connect (SVC: B5 62 0A 04 00 00 0E 34)
      expect(hexOf(rxHexBytes("b5620a040000", ubx: true).bytes!), "B5 62 0A 04 00 00 0E 34");
      expect(hexOf(ubxFrame(0x0a, 0x28, const [])), "B5 62 0A 28 00 00 32 A0");
      expect(hexOf(ubxFrame(0x06, 0x08, const [0xe8, 0x03, 0x01, 0x00, 0x01, 0x00])), "B5 62 06 08 06 00 E8 03 01 00 01 00 01 39");
      expect(rxHexBytes("B5 6").error, contains("two digits"));
      expect(rxHexBytes("GG").error, contains("hex digits"));
      expect(rxHexBytes("").error, isNotNull);
      expect(rxHexBytes("00" * (rxHexMax + 1)).error, isNotNull);
      expect(rxHexBytes("B5 62 0A 04 02 00", ubx: true).error, contains("say 2"));
      expect(rxHexBytes("01 02", ubx: true).error, contains("B5 62"));
      expect(rxPreview(bytes("\$PUBX,00*33\r\n")), r"$PUBX,00*33<CR><LF>");
      expect(rxPreview(Uint8List.fromList([0xb5, 0x62])), "B5 62");
    });

    test("Send a file: a u-center configuration text becomes its CFG messages; other files go as they are", () {
      const ucenter = "MON-VER - 0A 04 28 00 52 4F 4D 20 43 4F 52 45 20 33 2E 30 31 20 28 31 30 37 38 38 38 29 00 00 00 00 00 00 00 00 30 30 30 38 30 30 30 30 00 00\n"
          "CFG-RATE - 06 08 06 00 E8 03 01 00 01 00\r\n"
          "\n"
          "CFG-MSG - 06 01 08 00 F0 03 00 01 00 01 00 00\n";
      final p = rxPlanFile(bytes(ucenter));
      expect(p.error, isNull);
      expect(p.plan!.parts.map(hexOf).toList(), [
        "B5 62 06 08 06 00 E8 03 01 00 01 00 01 39",
        hexOf(ubxFrame(0x06, 0x01, const [0xf0, 0x03, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00])),
      ]);
      expect(p.plan!.what, contains("2 u-blox CFG messages"));
      expect(p.plan!.what, contains("1 other lines are not sent"));

      expect(rxPlanFile(bytes("[set]\n  RAM CFG-RATE-MEAS 0x3e8\n")).error, contains("Generation 9"));
      expect(rxPlanFile(bytes("CFG-RATE - 06 08 06 00 E8 03 01 00 01 00\nhello\n")).error, contains("Line 2"));
      expect(rxPlanFile(bytes("CFG-RATE - 06 08 07 00 E8 03 01 00 01 00\n")).error, contains("length bytes say 7"));
      expect(rxPlanFile(bytes("MON-VER - 0A 04 00 00\n")).error, contains("no CFG"));
      expect(rxPlanFile(Uint8List(0)).error, contains("empty"));
      expect(rxPlanFile(Uint8List(rxSendFileMax + 1)).error, contains("64 KB"));

      final raw = Uint8List.fromList(List.generate(2500, (i) => i & 0xff));
      final r = rxPlanFile(raw).plan!;
      expect(r.parts.map((x) => x.length), [1024, 1024, 452]);
      expect(r.bytes, 2500);
      final nmeaCmds = rxPlanFile(bytes("\$PMTK220,1000*1F\r\n\$PMTK314,0,1,0,1,1,5,0,0,0,0,0,0,0,0,0,0,0,0,0*2C\r\n")).plan!;
      expect(nmeaCmds.parts.length, 1, reason: "a text file of NMEA commands goes as it is");
    });

    test("send status words", () {
      expect(rxSendStatusText("sent", 13), "Sent 13 bytes.");
      expect(rxSendStatusText("no_writes", 0), contains("Bluetooth LE"));
      expect(rxSendStatusText("not_connected", 0), contains("not connected"));
      expect(rxSendStatusText("??", 0), "Not sent.");
    });
  });

  group("page", () {
    late FakePlatform fp;
    late Directory tmp;

    Future<void> start() async {
      paramMap.clear();
      connectState.value = ConnectState.Loading;
      mockStatusReset();
      fp = FakePlatform()..install();
      addTearDown(fp.uninstall);
      tmp = Directory.systemTemp.createTempSync("rx_data");
      addTearDown(() => tmp.deleteSync(recursive: true));
      fp.traceFile = File("${tmp.path}/dlog.txt")..writeAsStringSync("");
      app.log_dir = tmp.path;
      await initPrefs();
      await app.prefService.set("log_bt_rx", false);
    }

    String trace() => fp.traceFile!.readAsStringSync();

    Widget inApp(Widget home) =>
        PrefService(service: app.prefService, child: MaterialApp(theme: themeFor("navy"), home: home, navigatorObservers: [PageLogger()]));

    void phone(WidgetTester tester, Size size, {double textScale = 1.0}) {
      tester.view.physicalSize = size;
      tester.view.devicePixelRatio = 1;
      tester.platformDispatcher.textScaleFactorTestValue = textScale;
      addTearDown(tester.view.reset);
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
    }

    Future<void> polls(WidgetTester tester, int n) async {
      for (var i = 0; i < n; i++) {
        await tester.pump(const Duration(milliseconds: rxPollMs));
      }
    }

    Future<void> end(WidgetTester tester) async {
      await tester.pumpWidget(const SizedBox());
      await tester.pump(const Duration(seconds: 1));
    }

    // the controls scroll in at most half the page: bring a control into view, then tap it
    Future<void> tapV(WidgetTester tester, Finder f) async {
      await tester.ensureVisible(f);
      await tester.pump();
      await tester.tap(f);
    }

    Future<void> openSend(WidgetTester tester) async {
      await tester.ensureVisible(find.text("Send to the receiver"));
      await tester.tap(find.text("Send to the receiver"));
      await tester.pump(const Duration(milliseconds: 400));
    }

    testWidgets("the drawer opens Receiver data; lines arrive by a single-flight poll; the tap closes with the page",
        (tester) async {
      await start();
      phone(tester, const Size(400, 900));
      await tester.pumpWidget(inApp(const HomeScreen()));
      await tester.pump(const Duration(milliseconds: 300));
      await openMenuItem(tester, "Receiver data");
      expect(find.text("No data from the receiver yet."), findsOneWidget);
      expect(fp.rxTapOpens, 1);
      fp.btConnected = true;
      fp.rxLine("nmea", "GPGGA", gga, cs: 1);
      fp.rxLine("ubx", "UBX ACK-ACK", "B5 62 05 01 02 00 06 01 0F 38", info: "accepted: CFG-MSG");
      final before = fp.rxPolls;
      await polls(tester, 4);
      expect(fp.rxPolls - before, inInclusiveRange(3, 5), reason: "one poll per $rxPollMs ms, never stacked");
      expect(find.textContaining("4807.038"), findsOneWidget);
      expect(find.textContaining("accepted: CFG-MSG"), findsOneWidget);
      expect(find.textContaining("GPGGA  1"), findsOneWidget, reason: "per-sentence count chip");
      expect(find.textContaining("Connected. "), findsOneWidget, reason: "with the tap hint after it (WP15)");
      expect(trace(), contains("page: open ReceiverDataPage"));
      await tester.pageBack();
      await tester.pump(const Duration(milliseconds: 500));
      await tester.pump(const Duration(milliseconds: 500));
      expect(find.byType(ReceiverDataScreen), findsNothing, reason: "premise: the page closed");
      expect(fp.rxTapCloses, 1);
      final after = fp.rxPolls;
      await polls(tester, 8);
      expect(fp.rxPolls, after, reason: "no poll after the page closed");
      await end(tester);
    });

    testWidgets("filter, pause, scroll-up hold, clear", (tester) async {
      await start();
      phone(tester, const Size(400, 900));
      fp.btConnected = true;
      await tester.pumpWidget(inApp(const ReceiverDataScreen()));
      fp.rxLine("nmea", "GPGGA", gga, cs: 1);
      fp.rxLine("nmea", "GNRMC", rmc, cs: 1);
      await polls(tester, 2);
      expect(find.textContaining(r"$GPGGA"), findsOneWidget);
      expect(find.textContaining(r"$GNRMC"), findsOneWidget);

      // filter: only RMC
      await tester.tap(find.textContaining("GNRMC  1"));
      await polls(tester, 1);
      expect(find.textContaining(r"$GPGGA"), findsNothing);
      expect(find.textContaining(r"$GNRMC"), findsOneWidget);
      await tester.tap(find.textContaining("GNRMC  1"));
      await polls(tester, 1);
      expect(find.textContaining(r"$GPGGA"), findsOneWidget);

      // pause: new lines are counted, not shown
      await tester.tap(find.byTooltip("Pause"));
      await polls(tester, 1);
      fp.rxLine("text", "text", "NEW LINE WHILE PAUSED");
      await polls(tester, 2);
      expect(find.text("NEW LINE WHILE PAUSED"), findsNothing);
      expect(find.textContaining("NEW LINE WHILE PAUSED"), findsNothing);
      expect(find.text("Show new lines (1)"), findsOneWidget);
      await tester.tap(find.text("Show new lines (1)"));
      await polls(tester, 1);
      expect(find.textContaining("NEW LINE WHILE PAUSED"), findsOneWidget);

      // scrolling up holds the view; back at the bottom it follows again
      for (var i = 0; i < 200; i++) {
        fp.rxLine("nmea", "GPGGA", gga, cs: 1);
      }
      await polls(tester, 1);
      await tester.drag(find.byType(ListView), const Offset(0, 300));
      await polls(tester, 1);
      fp.rxLine("text", "text", "AFTER SCROLL");
      await polls(tester, 1);
      expect(find.text("Show new lines (1)"), findsOneWidget);
      await tester.tap(find.text("Show new lines (1)"));
      await polls(tester, 1);
      expect(find.textContaining("AFTER SCROLL"), findsOneWidget);

      await tester.tap(find.byTooltip("Clear"));
      await polls(tester, 1);
      expect(find.text("No data from the receiver yet."), findsOneWidget);
      expect(find.textContaining("GPGGA  "), findsNothing, reason: "counts cleared");
      await end(tester);
    });

    testWidgets("the list keeps at most rxLinesMax lines however long the page stays open", (tester) async {
      await start();
      phone(tester, const Size(400, 900));
      fp.btConnected = true;
      await tester.pumpWidget(inApp(const ReceiverDataScreen()));
      for (var round = 0; round < 6; round++) {
        for (var i = 0; i < 1000; i++) {
          fp.rxLine("nmea", "GPGGA", gga, cs: 1);
        }
        await polls(tester, 1);
      }
      final lv = tester.widget<ListView>(find.byType(ListView));
      expect((lv.childrenDelegate as SliverChildBuilderDelegate).childCount, rxLinesMax);
      expect(find.textContaining("GPGGA  6000"), findsOneWidget, reason: "the count keeps every line");
      await end(tester);
    });

    testWidgets("a text command goes out with checksum and CR LF; only kind and length could reach a log", (tester) async {
      await start();
      phone(tester, const Size(400, 1400));
      fp.btConnected = true;
      await tester.pumpWidget(inApp(const ReceiverDataScreen()));
      await polls(tester, 1);
      await openSend(tester);
      await tester.ensureVisible(find.byType(TextField));
      await tester.enterText(find.byType(TextField), r"$PQTMCFGSVIN,W,2,0,0,-1234567.8901,5432109.8765,1234567.1234");
      await tester.pump();
      expect(find.textContaining("Sends: \$PQTMCFGSVIN"), findsOneWidget, reason: "the exact bytes are shown before sending");
      expect(tester.widget<FilledButton>(find.widgetWithText(FilledButton, "Send")).onPressed, isNotNull, reason: "premise: connected");
      await tester.ensureVisible(find.text("Send"));
      await tester.pump();
      await tapV(tester, find.text("Send"));
      await polls(tester, 1);
      expect(fp.rxSent.length, 1, reason: "${fp.calls}");
      final s = String.fromCharCodes(fp.rxSent.single.$1);
      expect(s, startsWith(r"$PQTMCFGSVIN,W,2"));
      expect(s, endsWith("*${nmeaChecksum(s.trim())}\r\n"));
      expect(fp.rxSent.single.$2, "text");
      expect(find.textContaining("Sent ${s.length} bytes."), findsOneWidget);

      // hex with the u-blox checksum
      await tapV(tester, find.text("Hex"));
      await tester.pump();
      await tapV(tester, find.text("Add u-blox checksum"));
      await tester.ensureVisible(find.byType(TextField));
      await tester.enterText(find.byType(TextField), "B5 62 0A 04 00 00");
      await tester.pump();
      await tapV(tester, find.text("Send"));
      await polls(tester, 1);
      expect(hexOf(fp.rxSent.last.$1), "B5 62 0A 04 00 00 0E 34");
      expect(fp.rxSent.last.$2, "hex");
      expect(trace(), isNot(contains("1234567")));
      expect(trace(), isNot(contains("PQTM")));
      await end(tester);
    });

    testWidgets("no send without a link that takes writes, and the page says why", (tester) async {
      await start();
      phone(tester, const Size(400, 1400));
      await tester.pumpWidget(inApp(const ReceiverDataScreen()));
      await polls(tester, 1);
      await openSend(tester);
      expect(find.text("Connect the receiver to send to it."), findsOneWidget);
      expect(tester.widget<FilledButton>(find.widgetWithText(FilledButton, "Send")).onPressed, isNull);
      fp.btConnected = true;
      fp.rxWritable = false; // Bluetooth LE
      await polls(tester, 1);
      expect(find.textContaining("does not write to a Bluetooth LE receiver"), findsOneWidget);
      expect(tester.widget<FilledButton>(find.widgetWithText(FilledButton, "Send")).onPressed, isNull);
      fp.rxWritable = true;
      await polls(tester, 1);
      expect(tester.widget<FilledButton>(find.widgetWithText(FilledButton, "Send")).onPressed, isNotNull);
      expect(fp.rxSent, isEmpty);
      await end(tester);
    });

    testWidgets("Send a file: confirmed first, sent in parts, one trace line without the name", (tester) async {
      await start();
      phone(tester, const Size(400, 1400));
      fp.btConnected = true;
      fp.rxPickReply = {
        "name": "my_base_4807N.txt",
        "data": bytes("CFG-RATE - 06 08 06 00 E8 03 01 00 01 00\nCFG-RATE - 06 08 06 00 C8 00 01 00 01 00\n"),
      };
      await tester.pumpWidget(inApp(const ReceiverDataScreen()));
      await polls(tester, 1);
      await openSend(tester);
      await tapV(tester, find.text("Send a file"));
      await polls(tester, 1);
      expect(find.text("Send my_base_4807N.txt?"), findsOneWidget);
      expect(find.textContaining("2 u-blox CFG messages"), findsOneWidget);
      await tester.tap(find.widgetWithText(FilledButton, "Send").last);
      for (var i = 0; i < 6; i++) {
        await tester.pump(const Duration(milliseconds: rxSendGapMs));
      }
      expect(fp.rxSent.map((x) => x.$2), ["file", "file"]);
      expect(hexOf(fp.rxSent.first.$1), "B5 62 06 08 06 00 E8 03 01 00 01 00 01 39");
      expect(find.textContaining("Sent the file: 2 parts"), findsOneWidget);
      expect(trace(), contains("receiver data: sent a file to the receiver (2 parts, 28 bytes)"));
      expect(trace(), isNot(contains("4807N")), reason: "a picked file's name is not logged");

      // cancelled pick / too big
      fp.rxPickReply = null;
      await tapV(tester, find.text("Send a file"));
      await polls(tester, 1);
      expect(find.byType(AlertDialog), findsNothing);
      fp.rxPickReply = {"error": "too_big"};
      await tapV(tester, find.text("Send a file"));
      await polls(tester, 1);
      expect(find.textContaining("larger than 64 KB"), findsOneWidget);
      expect(fp.rxSent.length, 2);
      await end(tester);
    });

    testWidgets("Save switches the existing rx log for this session and the next ones", (tester) async {
      await start();
      phone(tester, const Size(400, 1400));
      fp.btConnected = true;
      await tester.pumpWidget(inApp(const ReceiverDataScreen()));
      await polls(tester, 1);
      expect(find.text("Off: nothing is saved."), findsOneWidget);
      await tapV(tester, find.text("Save to a file"));
      await polls(tester, 1);
      expect(app.prefService.get<bool>("log_bt_rx"), isTrue);
      expect(fp.rxLogOn, isTrue);
      paramMap["logfile_rx"]!.value = "2026-12-08_10-00-00_rx.txt";
      paramMap["logfile_rx_n_bytes"]!.value = 52000;
      await tester.pump();
      expect(find.textContaining("Saving to 2026-12-08_10-00-00_rx.txt (52 kB)"), findsOneWidget);
      await tapV(tester, find.text("Save to a file"));
      await polls(tester, 1);
      expect(app.prefService.get<bool>("log_bt_rx"), isFalse);
      expect(fp.rxLogOn, isFalse);
      await end(tester);
    });

    testWidgets("PRIVACY: lines with positions pass through the page and never reach the trace", (tester) async {
      await start();
      phone(tester, const Size(400, 900));
      fp.btConnected = true;
      await tester.pumpWidget(inApp(const HomeScreen()));
      await tester.pump(const Duration(milliseconds: 300));
      await openMenuItem(tester, "Receiver data");
      for (var i = 0; i < 300; i++) {
        fp.rxLine("nmea", "GPGGA", gga, cs: i.isEven ? 1 : -1);
        fp.rxLine("decoded", "NAV-PVT", "3D, 11 sats, 13.7563000 N 100.5018000 E, MSL 12.3 m");
        fp.rxLine("nmea", "?", r"$GPGGA,garbage 4807.038");
      }
      fp.rxDroppedBytes = 4096;
      await polls(tester, 8);
      expect(find.textContaining("13.7563000"), findsWidgets, reason: "premise: the page shows them");
      // copy and a failing share run their real paths too
      await tester.tap(find.byTooltip("Copy the shown lines"));
      await polls(tester, 2);
      await tester.pageBack();
      await tester.pump(const Duration(seconds: 1));
      final t = trace();
      for (final pos in ["4807", "01131", "13.756", "100.501", "GPGGA,"]) {
        expect(t, isNot(contains(pos)), reason: "$pos in the trace:\n$t");
      }
      for (final l in fp.dlogTail) {
        expect(l, isNot(contains("4807")));
      }
      await end(tester);
    });

    for (final (w, h, scale) in [(360.0, 640.0, 1.0), (640.0, 360.0, 1.0), (1280.0, 720.0, 1.0), (360.0, 640.0, 1.5), (640.0, 360.0, 1.5)]) {
      testWidgets("no overflow at ${w.toInt()}x${h.toInt()} text ${scale}x with the send box open", (tester) async {
        await start();
        phone(tester, Size(w, h), textScale: scale);
        fp.btConnected = true;
        await tester.pumpWidget(inApp(const ReceiverDataScreen()));
        for (var i = 0; i < 40; i++) {
          fp.rxLine("nmea", "GPGSV$i", r"$GPGSV,3,1,11,03,03,111,00,04,15,270,00,06,01,010,00,13,06,292,00*74");
        }
        await polls(tester, 2);
        await openSend(tester);
        await polls(tester, 1);
        expect(tester.takeException(), isNull);
        await end(tester);
      });
    }
  });
}
