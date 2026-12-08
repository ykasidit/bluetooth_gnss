// Review round R3, reviewer A: the owner's road trip (car tablet, receiver over Bluetooth,
// corrections, recording) driven through the real App over the fake Java side, and what a
// person reads in each language.
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/track_export.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/dart_literals.dart';
import 'support/fake_platform.dart';
import 'support/l10n_scan.dart';

const glo = "00:11:22:33:44:55";

/// Every text on screen (offstage rows included), each once.
List<String> shownTexts(WidgetTester tester) =>
    {for (final e in find.byType(RichText, skipOffstage: false).evaluate()) (e.widget as RichText).text.toPlainText()}.toList();

void main() {
  late FakePlatform fp;
  final js = JavaSide();
  var simT = 100.0;

  Future<void> start(WidgetTester tester, Map<String, Object> prefs, {Size size = const Size(1000, 3000)}) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    sessionReceiverName.value = "";
    sessionSeen = false;
    granted_perm = false;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": glo, ...prefs});
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
    tester.view.physicalSize = size;
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    js.reset();
    js.sendSats = true;
  }

  Future<void> tick(WidgetTester tester) async {
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  /// [n] fixes from the receiver, 100 ms apart, as the service sends them.
  Future<void> fixes(WidgetTester tester, int n, {Map<String, Object?> extra = const {}}) async {
    for (var i = 0; i < n; i++) {
      final now = DateTime.now().millisecondsSinceEpoch;
      fp.send({...js.event(simT, now, now), ...extra});
      simT += 0.1;
      await tester.pump(const Duration(milliseconds: 100));
    }
  }

  Future<void> end(WidgetTester tester) async {
    fp.btConnected = false;
    fp.autoReconnecting = false;
    await setAppLang(langEn);
    await tester.pumpWidget(const SizedBox());
  }

  group('R3-A1: texts outside tr()', () {
    List<String> scan(String src, [Set<String> takes = const {}]) => [for (final v in visibleLiteralsIn("x.dart", src, takes)) v.text];

    test('the scan sees an interpolated literal, a literal after ? :, and one on a continuation line', () {
      // the forms the one-line pattern of l10n_test missed (alarm_view, ntrip_settings, recording_view)
      expect(scan(r'''w() => Text(n == 0 ? tr("No alarm is on.") : "$n ${n == 1 ? "alarm is" : "alarms are"} on.");'''),
          containsAll(["alarm is", "alarms are"]));
      expect(scan('w() => Text(sel\n    ? tr("{n} selected", {"n": 2})\n    : "Recorded files");'), ["Recorded files"]);
      expect(scan('w() => ListTile(\n  title:\n      Text(\n    "Recorded files",\n  ));'), ["Recorded files"]);
      expect(scan('w() => IconButton(tooltip: busy ? "Please wait" : tr("Share"), onPressed: null);'), ["Please wait"]);
    });

    test('the scan sees a literal in a tr() argument, beside a tr() text and passed where a tr() text goes', () {
      expect(scan('''s() => tr("Stream: {mount}", {"mount": m.isEmpty ? '(choose later)' : m});'''), ["(choose later)"]);
      expect(scan(r'''rows() => [(tr("Rate"), '$rate B/s'), (tr("Last data"), '${durationText(last)} ago')];'''), ["ago"]);
      expect(scan('a() => len(tr("Mean")); b() => len("CEP95 (95 % within)");', {"len"}), ["CEP95 (95 % within)"]);
      expect(calleesTakingTr(['a() => len(tr("Mean"), 1); b() => dlog("x"); c() => Text(tr("y"));']), {"len", "Text"});
      expect(scan('p() { final pv = x == null ? tr("no protocol version reported") : "protocol \$x"; }'), ["protocol"]);
    });

    test('the scan leaves keys, logs, units, names and matched values alone', () {
      expect(scan('w() => Text(tr("Speed"));'), isEmpty);
      expect(scan('w() => Text(tr("Steps for {name}", {"name": name}));'), isEmpty, reason: "a map key of the arguments");
      expect(scan(r'''w() { dlog("connect: service answered $ret"); return Text("$v $h"); }'''), isEmpty);
      expect(scan('''w() => Readout(tr("Rate"), g('ANY_rx_rate_hz'), unit: "Hz");''', {"Readout"}), isEmpty);
      expect(scan('''rows() => [(tr("GPS"), "GP"), (tr("x"), "Galileo"), (tr("y"), "UTC"), (tr("z"), "B/s")];'''), isEmpty);
      expect(scan('''s(x) => switch (x) { "port in use" => tr("Port in use"), _ => tr("Starting") };'''), isEmpty);
      expect(scan('w() => PrefSwitch(title: Text(tr("Sound")), pref: "alarm_sound");'), isEmpty);
      expect(scan('// Text("a comment is not code")\nw() => Text(tr("x"));'), isEmpty);
    });

    test('the reader of Dart source: nesting, raw strings, escapes, comments', () {
      final l = dartLiterals(r'''f() => g("a ${h('b $c ${i("d")}')} e", r"raw $x", 'q\'s'); /* "no" */ // "no"''');
      expect([for (final x in l) x.text], ["d", "b \u0000 \u0000", "a \u0000 e", r"raw $x", "q's"]);
      expect(l.firstWhere((x) => x.text == "d").frame!.name, "i");
      expect(ownerFrame(l.firstWhere((x) => x.text.startsWith("b")).frame)!.name, "h");
      expect(dartLiterals('x = "unterminated'), hasLength(1), reason: "garbage ends, it does not hang or throw");
      expect(dartLiterals(''), isEmpty);
    });

    test('texts kept in English in the state have Japanese when shown (trFrom)', () {
      // connect() stores these in connectStatus; the idle screen shows trFrom(connectStatus)
      for (final s in [
        "Could not start the connection",
        "Could not start the connection: The USB receiver is not plugged in.",
        "Could not start the connection: Android did not allow access to the USB receiver.",
        "Could not start the connection: Already connecting, please wait...",
        "Could not start the connection: No receiver chosen",
        "Loading status...",
      ]) {
        final ja = trFromIn(langJa, s);
        expect(ja, isNot(s), reason: s);
        expect(RegExp(r'[a-z]{3,}').hasMatch(ja.replaceAll("Android", "").replaceAll("USB", "")), isFalse, reason: ja);
      }
      // a text handed to tr() through a function: every value the function can give is in the table
      for (final f in TrackFormat.values) {
        final en = trackFormatLabel(f);
        expect(en == "KML" || en.startsWith("GPX") || jaText.containsKey(en), isTrue, reason: en);
      }
    });

    test('the Alarms channel is named as Android shows it in that language', () {
      // Java: new NotificationChannel(CHANNEL_ID, ui_text.t("Alarms"), ...) -> "アラーム" in Japanese
      const en = "When an alarm starts and clears, on the \"Alarms\" channel you can change in Android's settings";
      expect(jaText[en], contains("「${jaText["Alarms"] ?? "アラーム"}」"));
      expect(jaText[en], isNot(contains("Alarms")));
    });
  });

  testWidgets('R3-A1: the road-trip screens in Japanese show no English sentence parts', (tester) async {
    await start(tester, {"use_ntrip": true, "disable_ntrip": false, "ntrip_host": "caster.example.org", "ntrip_port": "2101", "ntrip_mountpoint": "BKK1"});
    await setAppLang(langJa);
    await tester.pumpWidget(const app.App());
    await tick(tester);
    // names, units and the receiver's own raw values (Receiver details, Sent to Android) stay as they are
    const same = {
      "Bluetooth", "Garmin", "Galileo", "BeiDou", "OpenStreetMap", "contributors", "Android", "caster", "example", "org", "mph", "deg", "min",
      "Station", "position", "Autonomous", "Gps", "true", "false", "ellipsoidal", "blox", "com", "clearevo", "bluetooth", "gnss", "files", "data",
      "app", "trace", "txt", "location", "csv",
    };
    final word = RegExp(r'[A-Za-z]*[a-z]{2,}[A-Za-z]*');
    List<String> english() => [
          for (final t in shownTexts(tester))
            if (word.allMatches(t).any((m) => m.group(0)!.length >= 3 && !same.contains(m.group(0)))) t
        ];
    expect(english(), isEmpty, reason: "setup screen");

    fp.btConnected = true;
    fp.ntripConnected = true;
    fp.ntripCount = 412;
    fp.ntripStatusExtra = {"bytes": 179100, "rate_bps": 612, "up_s": 754, "last_data_s": 1, "types": {"1005": 12}, "version": "2.0"};
    final t0 = DateTime.now().millisecondsSinceEpoch;
    fp.alarmStatusMap = {
      "active": [
        {"id": "acc", "text": "Accuracy worse than 0.05 m", "since_ms": t0 - 95000, "flaps": 0, "flapping": false}
      ],
      "silenced": false
    };
    await tick(tester);
    const rec = {"logfile_location": "/x/t_location.csv", "logfile_location_n_bytes": 46000, "logfile_rx": "/x/t_rx.txt", "logfile_rx_n_bytes": 123000};
    await fixes(tester, 12, extra: rec);
    await tick(tester);
    await expandAll(tester);
    await fixes(tester, 2, extra: rec);
    expect(find.textContaining("に接続済み"), findsWidgets, reason: "the connected screen, in Japanese");
    expect(english(), isEmpty, reason: "connected, corrections up, recording, an alarm: every section open");

    fp.btConnected = false;
    fp.autoReconnecting = true;
    await tick(tester);
    expect(english(), isEmpty, reason: "link lost, trying again");
    await end(tester);
  });

  test('R3-A2: "Send positions to Android" off does not claim the position stays in the app', () {
    // NMEA TCP output has its own switch and still sends every position with this one off
    // (Java nmea_out never reads mock_opts.send), and a recording still gets it (R2-C1).
    final src = libSources()["lib/mock_options.dart"]!;
    final off = RegExp(r'tr\("(Off: [^"]*)"\)').allMatches(src).map((m) => m.group(1)!).where((s) => s.contains("Android's location")).toList();
    expect(off, hasLength(1));
    expect(off.single, isNot(contains("shown here only")));
    expect(off.single, contains("NMEA output"));
    expect(off.single, contains("own switch"));
    expect(jaText[off.single], contains("NMEA 出力"));
    expect(jaText[off.single], isNot(contains("だけ")), reason: "no 'only shown here' in Japanese either");
    // the Java side: the output's feed is not behind the send switch
    const dir = "android/app/src/main/java/com/clearevo/libbluetooth_gnss_service";
    final out = RegExp(r'mock_opts|\.send\b').hasMatch(File("$dir/nmea_out.java").readAsStringSync() + File("$dir/nmea_out_rules.java").readAsStringSync());
    expect(out, isFalse, reason: "if the output ever follows the send switch, the text can say so again");
  });

  testWidgets('R3-A3: link lost with auto-reconnect: the alarm and its Silence button stay on screen', (tester) async {
    // The lost-link alarm sounds every 15 s while the service retries. The app then shows the
    // Connecting screen, which had no alarm row: nothing to read, nothing to silence it with
    // (Silence is in the app only, never in the notification).
    await start(tester, {"autoreconnect": true, "alarm_link": true});
    await tester.pumpWidget(const app.App());
    await tick(tester);
    fp.btConnected = true;
    await tick(tester);
    await fixes(tester, 5);
    expect(find.text("Connected to Garmin GLO 2"), findsOneWidget);
    expect(find.byKey(const ValueKey('alarm_row')), findsNothing);

    // the receiver is out of reach: the service keeps the session and tries again
    final lost = DateTime.now().millisecondsSinceEpoch;
    fp.btConnected = false;
    fp.autoReconnecting = true;
    fp.alarmStatusMap = {
      "active": [
        {"id": "link", "text": "Receiver link lost", "since_ms": lost, "flaps": 0, "flapping": false}
      ],
      "silenced": false
    };
    await tick(tester);
    expect(connectState.value, ConnectState.Connecting);
    expect(find.textContaining("Link lost. Trying again every"), findsOneWidget);
    expect(find.text("ALARM - Receiver link lost"), findsOneWidget, reason: "the alarm that is sounding is named on screen");
    await tester.tap(find.widgetWithText(OutlinedButton, "Silence"));
    await tick(tester);
    expect(fp.calls["alarm_silence"], 1);
    expect(find.text("Silenced until a new alarm starts"), findsOneWidget);
    expect(find.widgetWithText(OutlinedButton, "Cancel"), findsOneWidget, reason: "the person can still end the session");

    // no alarm set: the Connecting screen is as before
    fp.alarmStatusMap = {"active": <Object?>[], "silenced": false};
    await tick(tester);
    expect(find.byKey(const ValueKey('alarm_row')), findsNothing);
    await end(tester);
  });

  for (final (w, h, look) in const [(640.0, 360.0, "navy"), (1280.0, 720.0, "light"), (360.0, 640.0, "navy")]) {
    testWidgets('road trip at ${w.round()}x${h.round()} ($look): start, connect, drive, tunnel, link lost and back, disconnect', (tester) async {
      await start(tester, {"autoreconnect": true, "use_ntrip": true, "disable_ntrip": false, "ntrip_host": "caster.example.org", "ntrip_port": "2101", "ntrip_mountpoint": "BKK1"},
          size: Size(w, h));
      app.themeId.value = look;
      addTearDown(() => app.themeId.value = "navy");
      await tester.pumpWidget(const app.App());
      await tick(tester);
      // first start: ready, one main button with the receiver's name
      expect(connectState.value, ConnectState.ReadyToConnect, reason: connectStatus.value);
      final go = find.widgetWithText(FilledButton, "Connect to Garmin GLO 2");
      expect(go, findsOneWidget);
      await tester.tap(go);
      await tester.pump();
      expect(fp.connectCalls, 1);
      await tick(tester);
      expect(connectState.value, ConnectState.Connecting);
      expect(find.text("Connecting to Garmin GLO 2..."), findsOneWidget);
      expect(find.textContaining("Link lost"), findsNothing, reason: "a first try is not a lost link");

      // the link is up, no data yet
      fp.connecting = false;
      fp.btConnected = true;
      await tick(tester);
      expect(find.text("Waiting for data from the receiver"), findsOneWidget);
      expect(find.text("Connected to Garmin GLO 2"), findsOneWidget);
      expect(find.textContaining("Corrections: not connected yet"), findsOneWidget);

      // driving: fixes arrive, corrections come up
      fp.ntripConnected = true;
      fp.ntripCount = 10;
      fp.ntripStatusExtra = {"bytes": 4000, "rate_bps": 600, "up_s": 5, "last_data_s": 0};
      await fixes(tester, 12);
      await tick(tester);
      expect(find.text("Sending location to your apps"), findsOneWidget);
      expect(find.text("Last position sent just now"), findsOneWidget);
      expect(find.textContaining("Corrections:"), findsNothing, reason: "corrections flow: nothing to say in the status block");

      // corrections drop while driving (mobile data gap): said in the status block, sending goes on
      fp.ntripConnected = false;
      fp.ntripReason = "No data from the caster for 20 s";
      await fixes(tester, 3);
      await tick(tester);
      expect(find.textContaining("Corrections: not connected - No data from the caster for 20 s"), findsOneWidget);
      expect(find.text("Sending location to your apps"), findsOneWidget);
      fp.ntripConnected = true;
      fp.ntripReason = null;
      await tick(tester);
      expect(find.textContaining("Corrections:"), findsNothing);

      // a tunnel: the receiver reports no fix
      final now = DateTime.now().millisecondsSinceEpoch;
      final v = js.event(simT, now, now)
        ..["status"] = "Invalid"
        ..["ANY_status"] = "Invalid"
        ..removeWhere((k, _) => k.startsWith("mock_"));
      fp.send(v);
      await tester.pump(const Duration(milliseconds: 100));
      expect(find.text("Receiver has no fix - nothing is sent"), findsOneWidget);
      expect(find.text("Sending location to your apps"), findsNothing);
      await fixes(tester, 3);
      expect(find.text("Sending location to your apps"), findsOneWidget);

      // the receiver's battery dies: link lost, the service tries again
      fp.btConnected = false;
      fp.autoReconnecting = true;
      await tick(tester);
      expect(connectState.value, ConnectState.Connecting);
      expect(find.textContaining("Link lost. Trying again every 15 seconds."), findsOneWidget);
      expect(find.text("Sending location to your apps"), findsNothing, reason: "nothing of the old link stays on screen");
      expect(find.byTooltip("Disconnect"), findsOneWidget, reason: "the AppBar still ends the session");

      // ... and it is back: fresh values only, the same receiver name, no end banner
      fp.autoReconnecting = false;
      fp.btConnected = true;
      js.reset();
      await tick(tester);
      expect(find.text("Connected to Garmin GLO 2"), findsOneWidget);
      expect(find.text("Waiting for data from the receiver"), findsOneWidget, reason: "not the last link's 'sent'");
      expect(lastEnd.value.$1, isEmpty);
      await fixes(tester, 5);
      await tick(tester);
      expect(find.text("Sending location to your apps"), findsOneWidget);

      // the person ends the trip
      await tester.tap(find.byTooltip("Disconnect"));
      await tester.pump();
      expect(fp.disconnectCalls, 1);
      await tick(tester);
      expect(connectState.value, ConnectState.ReadyToConnect);
      expect(find.widgetWithText(FilledButton, "Connect to Garmin GLO 2"), findsOneWidget);
      expect(find.textContaining("Lost the connection"), findsNothing, reason: "the person's own Disconnect is no loss");
      expect(tester.takeException(), isNull, reason: "no overflow on this screen size");
      await end(tester);
    });
  }

  testWidgets('road trip: the app is closed and opened again while the service keeps the session', (tester) async {
    await start(tester, {"autoreconnect": true});
    fp.btConnected = true; // the service is connected, recording, with an alarm on
    final t0 = DateTime.now().millisecondsSinceEpoch;
    fp.alarmStatusMap = {
      "active": [
        {"id": "nofix", "text": "No position sent for 30 s", "since_ms": t0 - 40000, "flaps": 0, "flapping": false}
      ],
      "silenced": false
    };
    await tester.pumpWidget(const app.App());
    await tick(tester);
    expect(connectState.value, ConnectState.Connected);
    expect(find.text("Connected to Garmin GLO 2"), findsOneWidget, reason: "the session's receiver, read once at open");
    expect(find.text("Waiting for data from the receiver"), findsOneWidget, reason: "no claim before the first event");
    expect(find.text("ALARM - No position sent for 30 s"), findsOneWidget);
    await fixes(tester, 3, extra: const {"logfile_location": "/x/t_location.csv", "logfile_location_n_bytes": 46000, "logfile_rx": "/x/t_rx.txt", "logfile_rx_n_bytes": 123000});
    await tick(tester);
    expect(find.text("Sending location to your apps"), findsOneWidget);
    expect(find.text("Recording"), findsOneWidget, reason: "the running recording shows after a reopen");
    expect(fp.connectCalls, 0, reason: "opening the app starts nothing");
    await end(tester);
  });
}
