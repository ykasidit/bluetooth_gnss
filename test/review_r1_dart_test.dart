// Review round 1 (Dec 2026), Dart side:
// R1-D1 a corrections link with a percent escape that is not UTF-8 (%FF) threw out of
//       parseNtripUrl: the Import link button did nothing while the clipboard held it, and a
//       scanned / opened link left the import listener refusing every later link.
// R1-D2 with Japanese chosen, toasts and the export result were written to the trace in
//       Japanese (the trace stays English ASCII in every language).
// R1-D3 a session the service started (boot, Tasker, auto-reconnect) was labelled DEMO or not
//       from the app's settings, not from the session.
import 'dart:io';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/ntrip_profiles.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart';
import 'package:bluetooth_gnss/recording_view.dart';
import 'package:bluetooth_gnss/utils_ui.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';
import 'support/rec_menu.dart';

const badLinks = [
  'ntrip://caster.example/MP?name=%FF',
  'ntrip://caster.example/%FF',
  'ntrip://caster.example/MP?a=1&name=%E3%81',
  'tcp://192.168.4.1:5000?name=%C0',
];

List<String> nonAscii(String trace) => [
      for (final l in trace.split("\n"))
        if (l.runes.any((r) => r > 126)) l
    ];

void main() {
  late FakePlatform fp;
  late Directory tmp;

  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    mockStatusReset();
    ntripImport.value = null;
    isBtConnected.value = false;
    isBtConnThreadConnecting.value = false;
    sessionReceiverName.value = "";
    sessionSeen = false;
    demoSession.value = "";
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    tmp = Directory.systemTemp.createTempSync("btgnss_r1");
    addTearDown(() => tmp.deleteSync(recursive: true));
    fp.traceFile = File("${tmp.path}/app_trace.txt")..writeAsStringSync("");
    await initPrefs(prefs);
    for (final k in [...profilePrefs.values, profilesKey, activeKey, 'source', 'demo_mock']) {
      if (!prefs.containsKey(k)) {
        await app.prefService.remove(k);
      }
    }
    addTearDown(() => setAppLang(langEn));
  }

  Widget inApp(Widget child) => PrefService(service: app.prefService, child: MaterialApp(home: Scaffold(body: child)));

  test('R1-D1 a link with an escape that is not UTF-8 is refused, never thrown', () {
    for (final s in badLinks) {
      expect(parseNtripUrl(s), isNull, reason: s);
    }
    // a good escape still reads
    expect(parseNtripUrl('ntrip://caster.example/MP?name=%E5%9F%BA%E5%9C%B0')!.name, '基地');
  });

  testWidgets('R1-D1 a bad link another app opened us with does not block the next link', (tester) async {
    await start({'ntrip_host': 'old.example', 'ntrip_port': '2101', 'ntrip_mountpoint': 'OLD'});
    await ensureProfiles(app.prefService);
    await tester.pumpWidget(inApp(const NtripImportListener(child: SizedBox())));
    ntripImport.value = badLinks.first;
    await tester.pumpAndSettle();
    expect(tester.takeException(), isNull);
    expect(fp.toasts.last, startsWith('Not a corrections link'));
    ntripImport.value = 'ntrip://jane:pw@new.example:2102/NEW?name=Farm';
    await tester.pumpAndSettle();
    expect(find.text('Add this corrections profile?'), findsOneWidget, reason: 'the listener still asks');
    await tester.tap(find.text('Cancel'));
    await tester.pumpAndSettle();
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('R1-D1 Import link opens with a bad link on the clipboard', (tester) async {
    await start();
    await ensureProfiles(app.prefService);
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (call) async {
      return call.method == 'Clipboard.getData' ? <String, Object?>{'text': badLinks.first} : null;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, null));
    Object? thrown;
    await tester.pumpWidget(inApp(Builder(
        builder: (c) => TextButton(
            onPressed: () async {
              try {
                await pasteImport(c);
              } catch (e) {
                thrown = e;
              }
            },
            child: const Text('go')))));
    await tester.tap(find.text('go'));
    await tester.pumpAndSettle();
    expect(thrown, isNull);
    expect(find.text('Import a corrections link'), findsOneWidget);
    expect(tester.widget<TextField>(find.byType(TextField)).controller!.text, '', reason: 'not offered as a link');
    await tester.tap(find.text('Cancel'));
    await tester.pumpAndSettle();
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('R1-D2 with Japanese chosen a toast is Japanese on screen and English in the trace', (tester) async {
    await start();
    await ensureProfiles(app.prefService);
    await setAppLang(langJa);
    await tester.pumpWidget(inApp(const NtripImportListener(child: SizedBox())));
    ntripImport.value = 'http://not-a-corrections-link.example/';
    await tester.pumpAndSettle();
    await toastTr("At most {profilesMax} profiles", {"profilesMax": 50});
    expect(nonAscii(fp.toasts.join("\n")), hasLength(2), reason: 'the person reads Japanese: ${fp.toasts}');
    final trace = fp.traceFile!.readAsStringSync();
    expect(trace, contains('toast: Not a corrections link (ntrip://... or tcp://...)'));
    expect(trace, contains('toast: At most 50 profiles'));
    expect(nonAscii(trace), isEmpty, reason: 'the trace is English ASCII in every language');
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('R1-D2 with Japanese chosen the export result in the trace is English counts', (tester) async {
    await start();
    app.log_dir = tmp.path;
    const header = "time,lat,lon,alt,gnss_time,hdop,vdop,accuracy,vaccuracy,n_sats,speed_m_s,bearing,segment";
    File("${tmp.path}/2026-12-07_10-00-00_location.csv").writeAsStringSync("$header\n"
        "2026-12-07 10:00:00.000,48.1173,11.5166667,545.4,2026-12-07T10:00:00.000Z,0.9,1.2,3.0,5.0,8,2.5,84.4,1\n"
        "2026-12-07 10:00:01.000,48.1174,11.5166667,545.4,2026-12-07T10:00:01.000Z,0.9,1.2,3.0,5.0,8,2.5,84.4,1\n");
    await setAppLang(langJa);
    tester.view.physicalSize = const Size(412, 3000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(PrefService(service: app.prefService, child: const MaterialApp(home: RecordedFilesScreen())));
    for (var i = 0; i < 5; i++) {
      await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 50)));
      await tester.pump(const Duration(milliseconds: 100));
    }
    await recMenuChoose(tester, "2026-12-07_10-00-00_location.csv", tr("Share"));
    await tester.tap(find.text("GPX 1.1"));
    String trace = "";
    for (var i = 0; i < 200 && !trace.contains("recorded files: made a"); i++) {
      await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 50)));
      await tester.pump(const Duration(milliseconds: 100));
      trace = fp.traceFile!.readAsStringSync();
    }
    for (var i = 0; i < 10; i++) {
      await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 50)));
      await tester.pump(const Duration(milliseconds: 300));
    }
    trace = fp.traceFile!.readAsStringSync();
    expect(trace, contains("recorded files: made a GPX 1.1 file from 1 recordings: 2 points, 1 segments, 0 damaged rows skipped"));
    expect(nonAscii(trace), isEmpty, reason: trace);
    for (final v in ["2026-12-07_10", "_location", "48.117"]) {
      expect(trace.contains(v), isFalse, reason: "$v in the trace");
    }
    await tester.pumpWidget(const SizedBox());
    await tester.pump(const Duration(seconds: 11)); // the snackbar's timer
  });

  testWidgets('R1-D3 a session the service started is labelled DEMO from the session, not the settings', (tester) async {
    // the settings say Bluetooth; the service replays the saved DEMO connection into other apps
    await start({'source': 'bt', 'demo_mock': false});
    fp.btConnected = true;
    fp.demoSession = "sent";
    await checkConnectState();
    expect(demoSession.value, "sent", reason: 'replayed positions reach other apps: the banner must say so');
    // the settings say DEMO; the service runs a real receiver
    fp.btConnected = false;
    await checkConnectState();
    expect(sessionReceiverName.value, "");
    await app.prefService.set('source', demoSourceIdForTest);
    await app.prefService.set('demo_mock', true);
    fp.btConnected = true;
    fp.demoSession = "";
    await checkConnectState();
    expect(demoSession.value, "", reason: 'a real receiver is not labelled DEMO');
    // a Java side that does not answer: the settings, as before
    fp.btConnected = false;
    await checkConnectState();
    fp.btConnected = true;
    fp.demoSession = null;
    await checkConnectState();
    expect(demoSession.value, "sent");
    fp.btConnected = false;
    await checkConnectState();
  });
}

const demoSourceIdForTest = "demo";
