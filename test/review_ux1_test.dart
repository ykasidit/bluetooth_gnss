// UX review round 1 (Dec 2026 screens): one failing test per finding (UX1-n).
// Production code is not changed here.
import 'dart:async';
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/const.dart';
import 'package:bluetooth_gnss/home.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/oem_guides.dart';
import 'package:bluetooth_gnss/receiver_picker.dart';
import 'package:bluetooth_gnss/walkthrough.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55", other = "66:77:88:99:AA:BB";

void resetGlobals() {
  paramMap.clear();
  connectState.value = ConnectState.Loading;
  connectStatus.value = "Loading status...";
  connectSelectedDevice.value = loadingSelectedDevice;
  selectedReceiverName.value = "";
  sessionReceiverName.value = "";
  isBtConnected.value = false;
  isQstarz.value = false;
  isBtConnThreadConnecting.value = false;
  isNtripConnected.value = false;
  ntripPacketsCount.value = 0;
  mockLocationSetStatus.value = waitingDev;
  mapExternalDevPos.value = null;
  mapExternalDevPosOri.value = null;
  lastEnd.value = ("", 0);
  checklist.value = const [];
  permissionsMissing.value = (const [], false);
  granted_perm = false;
  mockStatusReset();
}

Widget inApp(Widget child) => PrefService(service: app.prefService, child: MaterialApp(home: Scaffold(body: child)));

void main() {
  late FakePlatform fp;

  Future<void> start([Map<String, Object> prefs = const {}]) async {
    resetGlobals();
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"reconnect": false, "auto_offer_done": false, ...prefs});
    if (!prefs.containsKey("target_bdaddr")) {
      await app.prefService.remove("target_bdaddr");
    }
    fp.bdMap = {glo: "Garmin GLO 2", other: "Bad Elf GPS"};
  }

  void tall(WidgetTester tester) {
    tester.view.physicalSize = const Size(1000, 3000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  Future<void> tick(WidgetTester tester) async {
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  // UX1-1 connect_screen_idle.dart:186 (ChecklistCard._actions reads permissionsMissing.value
  // in build; the card listens to `checklist` only). MainActivity.permissions_state() reports
  // blocked=false at first and blocked=true once Android stops showing its dialog (second
  // refusal). The row itself ("Permissions", "Needed: Nearby devices") is equal before and
  // after, so connect.dart:259 does not replace the list, the card is not rebuilt, and the
  // "Allow" button stays: it now does nothing when tapped.
  testWidgets('UX1-1 the Allow button goes away once Android no longer shows the permission dialog', (tester) async {
    await start({"target_bdaddr": glo});
    tall(tester);
    fp.permissionsMissing = ["android.permission.BLUETOOTH_CONNECT"];
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    expect(find.widgetWithText(FilledButton, "Allow"), findsOneWidget);
    // the person refuses twice: Android will not show the dialog again
    fp.permissionsAsked = true;
    fp.permissionsBlocked = true;
    await tick(tester);
    await tick(tester);
    expect(connectStatus.value, contains("no longer shows"), reason: "the status line did get the news");
    final allow = find.widgetWithText(FilledButton, "Allow").evaluate().length;
    await tester.pumpWidget(const SizedBox());
    expect(allow, 0, reason: "a button that can no longer open Android's dialog is still offered");
  });

  // (UX1-2 was a suspicion that did not hold: Done on the auto-connect card does remove it.)

  // UX1-3 connect.dart:113-121 with :290-299. "Choose receiver and connect": after the pick
  // the tap calls checkConnectState() and connects if the state became ReadyToConnect. When
  // the 2 s timer's check is in flight, checkConnectState() returns at once (single flight)
  // without having run, the state is still PendingRequirements, and the tap ends without
  // connecting: the person chose a receiver on a button that says "and connect" and nothing
  // happens.
  testWidgets('UX1-3 "Choose receiver and connect" connects also when the 2 s check is in flight', (tester) async {
    await start();
    await checkConnectState();
    expect(connectState.value, ConnectState.PendingRequirements);
    expect(checklist.value.any((r) => r.id == CheckId.receiver && r.mark == CheckMark.todo), isTrue);
    final timerCheck = checkConnectState(); // the periodic check, waiting on Java
    await onConnectTap(() async {
      await app.prefService.set("target_bdaddr", glo); // what pickReceiver() does
      return glo;
    });
    await timerCheck;
    await tester.pump();
    expect(fp.connectCalls, 1, reason: "state ${connectState.value}: the receiver was chosen, connect was never called");
  });

  // UX1-4 connect.dart:268-281 / bluetooth_gnss_service.java:913. The end reason is set when
  // a link is lost and cleared only by Dart's connect(). With "Reconnect if the link drops"
  // the service reconnects by itself (no Dart connect()), so the reason of the earlier drop
  // stays in g_last_end_reason. When the person later taps Disconnect on a healthy session
  // (end_reason() == null: nothing new is stored), the idle screen shows the red banner
  // "Lost the connection to ... at HH:MM" for an end that was the person's own tap.
  testWidgets('UX1-4 after an auto-reconnect, the person\'s own Disconnect shows no "Lost the connection" banner',
      (tester) async {
    await start({"target_bdaddr": glo, "reconnect": true});
    tall(tester);
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    // the link drops: the service stores the reason
    fp.lastEndReason = "Lost the connection to Garmin GLO 2. Is it still switched on and in range?";
    fp.lastEndTs = DateTime.now().millisecondsSinceEpoch - 3600 * 1000;
    await tick(tester);
    expect(find.textContaining("Lost the connection"), findsOneWidget);
    // the service's auto-reconnect thread gets the link back
    fp.btConnected = true;
    await tick(tester);
    expect(connectState.value, ConnectState.Connected);
    // an hour later the person taps Disconnect
    await tester.tap(find.widgetWithText(OutlinedButton, "Disconnect"));
    await tester.pump();
    await tick(tester);
    await tick(tester);
    expect(connectState.value, ConnectState.ReadyToConnect);
    final banner = find.textContaining("Lost the connection").evaluate().length;
    await tester.pumpWidget(const SizedBox());
    expect(banner, 0, reason: "the banner of a drop that was recovered an hour ago is shown for a manual disconnect");
  });

  // UX1-5 bluetooth_gnss_service.java:575-611 + :898-916 seen from Dart. Cancel on the
  // Connecting screen -> MainActivity 'disconnect' -> close(): g_rfcomm_mgr.close() closes
  // the socket FIRST, so the connect thread blocked in BluetoothSocket.connect()
  // (rfcomm_conn_mgr.java:262) throws an IOException; m_connect_thread.interrupt() comes
  // later (line 610). end_reason() treats only InterruptedException as "the user stopped
  // it", so the service stores "Could not reach X. Is it switched on and near this device?"
  // and the idle screen shows it in the error banner right after the person's own Cancel.
  // The fake below does what the service does. (If this is fixed in Java alone, drop the
  // two fp.lastEnd* lines: the contract is "the person's own stop is not a failure".)
  testWidgets('UX1-5 Cancel while connecting does not leave a "Could not reach" failure banner', (tester) async {
    await start({"target_bdaddr": glo});
    tall(tester);
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    await tester.tap(find.text("Connect to Garmin GLO 2"));
    await tester.pump();
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting);
    await tester.tap(find.widgetWithText(OutlinedButton, "Cancel"));
    await tester.pump();
    // fixed in Java (end_reason(by_user...), test_ux_texts.cancel_while_connecting_is_not_a_failure):
    // the service stores no reason for the person's own stop, so the fake stores none either
    await tick(tester);
    await tick(tester);
    final banner = find.textContaining("Could not reach").evaluate().length;
    await tester.pumpWidget(const SizedBox());
    expect(banner, 0, reason: "the person cancelled; the screen says the receiver could not be reached");
  });

  // UX1-6 home.dart:98-110 with bluetooth_gnss_service.java:370-417. With "Reconnect if the
  // link drops" on, the service's auto-reconnect thread tries every 15 s for as long as the
  // session lives. Between two attempts neither is_bt_connected nor is_conn_thread_alive is
  // true, so the app shows the idle screen ("Ready to connect", "Connect to ...") and the app
  // bar hides Disconnect (shown only for Connecting / Connected; before this change the
  // "Disconnect/stop" button was always there). In that window the person has no control
  // that stops the retries, and the screen flips to "Connecting..." by itself a few seconds
  // later. The Dart side cannot see "auto-reconnect is running" at all.
  testWidgets('UX1-6 a session that is retrying (auto-reconnect) can be stopped between two attempts', (tester) async {
    await start({"target_bdaddr": glo, "reconnect": true});
    tester.view.physicalSize = const Size(1200, 2400);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final dir = Directory.systemTemp.createTempSync("btgnss_ux1");
    addTearDown(() => dir.deleteSync(recursive: true));
    File("${dir.path}/app_trace.txt").writeAsStringSync("");
    app.log_dir = dir.path;
    fp.btConnected = true;
    await tester.pumpWidget(inApp(const HomeScreen()));
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    expect(find.byTooltip("Disconnect"), findsOneWidget);
    // the receiver is switched off: link lost, the service sleeps 15 s before the next try
    fp.btConnected = false;
    fp.connecting = false;
    fp.autoReconnecting = true; // the service's loop is alive between tries (is_auto_reconnecting)
    fp.lastEndReason = "Lost the connection to Garmin GLO 2. Is it still switched on and in range?";
    fp.lastEndTs = DateTime.now().millisecondsSinceEpoch;
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    expect(connectState.value, ConnectState.Connecting, reason: "a retrying session is still a session");
    final stops = find.byTooltip("Disconnect").evaluate().length +
        find.textContaining(RegExp(r"Stop|Disconnect|Cancel")).evaluate().length;
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 1));
    expect(stops, greaterThan(0), reason: "the service keeps reconnecting every 15 s and no control on screen stops it");
  });

  // UX1-7 connect.dart:239 + connect_screen_connected.dart:80 + receiver_picker.dart:22.
  // "Connected to <name>" is the receiver chosen in the settings, not the one the link is to.
  // Settings > Receiver > Change is offered while connected: choosing another receiver there
  // makes the Connect tab say "Connected to Bad Elf GPS" while the service is still linked to
  // (and sending from) the Garmin.
  testWidgets('UX1-7 choosing another receiver in Settings while connected does not rename the live link', (tester) async {
    await start({"target_bdaddr": glo});
    tall(tester);
    fp.btConnected = true;
    await tester.pumpWidget(inApp(Builder(
        builder: (context) => Column(children: [
              const SendStatusBlock(),
              TextButton(onPressed: () => pickReceiver(context), child: const Text("Change")), // as settings_screen.dart:253
            ]))));
    await tick(tester);
    expect(find.text("Connected to Garmin GLO 2"), findsOneWidget);
    await tester.tap(find.text("Change"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    await tester.tap(find.text("Bad Elf GPS"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 500));
    await tick(tester);
    final wrong = find.text("Connected to Bad Elf GPS").evaluate().length;
    await tester.pumpWidget(const SizedBox());
    expect(fp.disconnectCalls, 0, reason: "the link to the Garmin was not touched");
    expect(wrong, 0, reason: "the screen names a receiver the service is not connected to");
  });

  // UX1-8 walkthrough.dart:98-141. The "Show me" dialog is a Column of fixed heights (about
  // 520 px: title, 6 rows of 46, caption, buttons) inside a Dialog, without a scroll view. On
  // a phone held sideways (or a small car head unit) it overflows: in release the bottom is
  // cut off, and that is where Pause / Replay / Close are.
  testWidgets('UX1-8 the "Show me" drawing fits a phone held sideways (640x360)', (tester) async {
    await start();
    tester.view.physicalSize = const Size(640, 360);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(inApp(Builder(
        builder: (context) =>
            TextButton(onPressed: () => showWalkthrough(context, genericGuide, unlock: true), child: const Text("Show me")))));
    await tester.tap(find.text("Show me"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    final err = tester.takeException();
    final close = find.text("Close");
    final closeBottom = close.evaluate().isEmpty ? double.infinity : tester.getBottomLeft(close).dy;
    await tester.pumpWidget(const SizedBox());
    expect(err, isNull, reason: "layout error on a 360 px high screen");
    expect(closeBottom, lessThanOrEqualTo(360), reason: "Close is below the screen");
  });

  // UX1-9 ui_logic.dart:117-124, :160 with help_screen.dart:36. A receiver that sends GGA
  // (position) but no RMC is never mocked (known and decided), and its events carry no
  // status / mock_* keys. The big status block then stays on "Waiting for data from the
  // receiver" with "If this stays, the receiver may not send NMEA data over Bluetooth" while
  // NMEA is arriving and counted (GGA count goes up in the same screen's details).
  testWidgets('UX1-9 a receiver that sends GGA but no RMC is not told it "may not send NMEA data"', (tester) async {
    await start({"target_bdaddr": glo});
    tall(tester);
    final sub = initEventChannels();
    fp.btConnected = true;
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    for (var n = 1; n <= 30; n++) {
      fp.send({"GP_GGA_count": n, "lat": 13.7, "lon": 100.5, "ANY_fix_quality": "GPS", "GP_fix_quality": "GPS", "hdop": 0.9});
      await tester.pump(const Duration(milliseconds: 100));
    }
    await tick(tester);
    final wrong = find.textContaining("may not send NMEA").evaluate().length;
    unawaited(sub.cancel()); // awaiting it hangs under the fake clock
    await tester.pumpWidget(const SizedBox());
    expect(wrong, 0, reason: "30 GGA sentences arrived; the screen says the receiver may not send NMEA");
  });

  // UX1-10 oem_guides.dart (truthfulness: the footer of the guide says "These steps are from
  // the maker's own help pages" when fromMaker is true). /home/user/ux_review/oem_steps.json:
  group('UX1-10 the guide claims the maker\'s pages only where the research found them', () {
    // sony: confidence "official for the Build number location; unlock/devopts from AOSP +
    // carrier page"; note: Sony's guide "do[es] not describe the 7 taps; the unlock step is
    // AOSP behaviour". Kyocera and FCNT have the same finding and are fromMaker: false.
    test('Sony: the 7 taps and the Developer options place are not from Sony', () {
      expect(guideById("sony").fromMaker, isFalse);
    });

    // amazon: mock.confidence "unverified", "No Amazon page names this setting"; oem_steps.md
    // "Not verified (do not ship as fact): ... mock label on Fire OS". Step 2 prints
    // "Developer Options > Select mock location app > Bluetooth GNSS" and, on a Fire tablet
    // (Android 9 / 11), mockWhere() adds the AOSP section; the footer then says the steps are
    // from the maker's pages. Fire tablets are the largest user group.
    test('Amazon Fire: the mock row name is said to be unconfirmed', () {
      final g = guideById("amazon");
      final said = [...g.alsoTry, ...g.notes].any((s) => s.toLowerCase().contains("mock"));
      expect(!g.fromMaker || said, isTrue,
          reason: "footer: from the maker's own help pages; no line says the row name on Fire OS was not found on any Amazon page");
    });
  });
}
