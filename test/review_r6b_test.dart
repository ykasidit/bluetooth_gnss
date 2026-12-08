// Review round R6, reviewer B: Dart correctness of what rounds R3-R5 added, and the pages not yet
// read line by line. The real App / pages over the fake Java side.
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/recording_logic.dart';
import 'package:bluetooth_gnss/recording_view.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";
const openCsv = "2026-12-08_00-52-05_location.csv";
const openRx = "2026-12-08_00-52-05_rx.txt";
const oldCsv = "2026-12-07_10-00-00_location.csv";

List<String> shownTexts(WidgetTester tester) =>
    {for (final e in find.byType(RichText, skipOffstage: false).evaluate()) (e.widget as RichText).text.toPlainText()}.toList();

void main() {
  late FakePlatform fp;
  late Directory dir;
  setUp(() {
    dir = Directory.systemTemp.createTempSync("r6b");
  });
  tearDown(() => dir.deleteSync(recursive: true));

  Future<void> start(WidgetTester tester, Map<String, Object> prefs) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    sessionReceiverName.value = "";
    sessionSeen = false;
    sessionRecording.value = RecState.off;
    linkedRecording.value = RecState.off;
    granted_perm = false;
    mockStatusReset();
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    fp.traceFile = File("${dir.path}/app_trace.txt")..writeAsStringSync("");
    app.log_dir = dir.path;
    await initPrefs({"target_bdaddr": glo, ...prefs});
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
    tester.view.physicalSize = const Size(1000, 3000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  Future<void> tick(WidgetTester tester) async {
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  Future<void> settleIo(WidgetTester tester) async {
    for (var i = 0; i < 20; i++) {
      await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 20)));
      await tester.pump();
    }
  }

  Future<void> end(WidgetTester tester) async {
    fp.hold = null;
    fp.btConnected = false;
    fp.connecting = false;
    fp.autoReconnecting = false;
    fp.sessionInfo = null;
    await setAppLang(langEn);
    await tester.pumpWidget(const SizedBox());
    for (var i = 0; i < 5; i++) {
      await checkConnectState(); // back to idle for the next test
    }
  }

  testWidgets('R6-B1: a 2 s check before the service has its connect thread keeps the session\'s receiver name', (tester) async {
    // Java answers "connect" at once and starts the service on another thread; its connect
    // thread exists only after onStartCommand ran. A check in that gap read "no session" and
    // cleared the name the tap had just set: "Connecting to your receiver..." for the whole try.
    await start(tester, {});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise");

    await connect(); // the person's tap; Java said "connecting"
    fp.connecting = false; // the service has not started its connect thread yet
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting, reason: "this check saw no session yet; the Connecting screen stays (R7-B1)");
    expect(sessionSeen, isTrue, reason: "the session the person just started is not over");
    expect(sessionReceiverName.value, "Garmin GLO 2");

    fp.connecting = true; // onStartCommand ran
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting);
    expect(find.text("Connecting to Garmin GLO 2..."), findsOneWidget, reason: "shown: ${shownTexts(tester).where((t) => t.contains("Connecting")).toList()}");
    await end(tester);
  });

  testWidgets('R6-B1: a start the service never took up is cleared after a few checks', (tester) async {
    await start(tester, {});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await connect();
    fp.connecting = false; // refused in the service (no permission, foreground start refused)
    for (var i = 0; i < 5; i++) {
      await tick(tester);
    }
    expect(connectState.value, ConnectState.ReadyToConnect);
    expect(sessionSeen, isFalse);
    expect(sessionReceiverName.value, "");
    await end(tester);
  });

  testWidgets('R6-B1: the person\'s Disconnect ends the session at the next check', (tester) async {
    await start(tester, {});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await connect();
    await disconnect();
    await tick(tester);
    expect(sessionSeen, isFalse);
    expect(sessionReceiverName.value, "");
    await end(tester);
  });

  test('R6-B2: the open files named by session_info, garbage refused', () {
    expect(sessionRecFilesOf({"recording": true, "rec_files": [openRx, openCsv]}), {openRx, openCsv});
    expect(sessionRecFilesOf({"recording": false, "rec_files": [openRx]}), isEmpty, reason: "not recording: no open file");
    expect(sessionRecFilesOf({"recording": true}), isEmpty);
    expect(sessionRecFilesOf({"recording": true, "rec_files": "x"}), isEmpty);
    expect(sessionRecFilesOf({"recording": true, "rec_files": [1, null, "", openCsv]}), {openCsv});
    expect(sessionRecFilesOf(null), isEmpty);
    expect(sessionRecFilesOf("x"), isEmpty);
  });

  for (final linked in [false, true]) {
    testWidgets('R6-B2: Recorded files keeps the files being written ${linked ? "after link-back, before a position" : "over a lost link"}', (tester) async {
      // The open files were known only from position events. Between two auto-reconnect tries
      // (and after link-back until the first RMC) there is none: Delete was offered on the
      // files the service still writes, and Select all + Delete removed the running recording.
      await start(tester, {"log_bt_rx": true});
      File("${dir.path}/$oldCsv").writeAsStringSync("time\n");
      File("${dir.path}/$openCsv").writeAsStringSync("time\n");
      File("${dir.path}/$openRx").writeAsStringSync("x");
      if (linked) {
        fp.btConnected = true;
      } else {
        fp.autoReconnecting = true;
      }
      fp.sessionInfo = {
        "reconnect_secs": 15,
        "recording": true,
        "rec_paused": false,
        "rec_files": [openRx, openCsv]
      };
      await tester.pumpWidget(PrefService(service: app.prefService, child: const MaterialApp(home: RecordedFilesScreen())));
      await settleIo(tester);
      await tick(tester);
      expect(connectState.value, linked ? ConnectState.Connected : ConnectState.Connecting, reason: "premise");
      expect(find.textContaining("3 files"), findsOneWidget, reason: "premise: the page lists the folder");
      expect(find.textContaining("recording now"), findsNWidgets(2), reason: "shown: ${shownTexts(tester)}");
      for (final n in [openCsv, openRx]) {
        final tile = find.ancestor(of: find.text(n), matching: find.byType(ListTile));
        expect(tester.widget<IconButton>(find.descendant(of: tile, matching: find.widgetWithIcon(IconButton, Icons.delete_outline))).onPressed, isNull,
            reason: n);
      }
      await tester.tap(find.byTooltip("Select all"));
      await tester.pump();
      await tester.tap(find.byTooltip("Delete selected"));
      await tester.pumpAndSettle();
      expect(find.textContaining("The file being recorded is kept."), findsOneWidget);
      await tester.tap(find.text("Delete").last);
      await tester.pump();
      await settleIo(tester);
      expect(File("${dir.path}/$oldCsv").existsSync(), isFalse, reason: "a closed recording is deleted");
      expect(File("${dir.path}/$openCsv").existsSync(), isTrue, reason: "the positions file being written");
      expect(File("${dir.path}/$openRx").existsSync(), isTrue, reason: "the raw file being written");

      // the session ended: the files are closed and no longer marked
      fp.btConnected = false;
      fp.autoReconnecting = false;
      fp.sessionInfo = {"reconnect_secs": 15, "recording": false, "rec_paused": false};
      for (var i = 0; i < 5; i++) {
        await tick(tester);
      }
      expect(find.textContaining("recording now"), findsNothing);
      await end(tester);
    });
  }
}
