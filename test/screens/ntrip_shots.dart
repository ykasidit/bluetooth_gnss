// WP1 corrections screens for review: Settings (profiles, type, TLS, version, GGA), the stream
// chooser with search, Share (QR), the import question, the status block and the Corrections
// section, at 360x640, 640x360 and 1280x720 with text 1.5. Called from screens_test.dart.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/ntrip_profiles.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import '../support/fake_platform.dart';

const _table = [
  "STR;BKK1;Bangkok;RTCM 3.2;1005(10),1077(1);2;GPS+GLO+GAL;SNIP;THA;13.75;100.50;1;0;sNTRIP;none;B;N;5000;",
  "STR;CHIBA;Chiba;RTCM 3.3;1005(10),1074(1);2;GPS+QZS;SNIP;JPN;35.60;140.10;1;0;sNTRIP;none;B;N;5000;",
  "STR;MUNICH_VRS;Munich;RTCM 3.2;1004(1),1012(1);2;GPS+GLO;SAPOS;DEU;48.14;11.58;1;1;sNTRIP;none;B;N;5000;",
  "STR;NOPOS;Somewhere;RTCM 3.2;1005(10);2;GPS;SNIP;DEU;;;1;0;sNTRIP;none;B;N;5000;",
];

Future<void> ntripShots(WidgetTester tester, String outDir) async {
  final fp = FakePlatform()..install();
  addTearDown(fp.uninstall);
  const given = <String, Object>{
    "use_ntrip": true,
    "disable_ntrip": false,
    "ntrip_host": "caster.example.org",
    "ntrip_port": "2101",
    "ntrip_mountpoint": "BKK1",
    "ntrip_user": "jane",
    "ntrip_pass": "secret",
    "ref_lat_lon": "13.7,100.5",
  };
  await initPrefs(given);
  // initPrefs keeps what earlier shots in this file saved: a profile list without its active id
  // made ensureProfiles do nothing, the choices blank and every Share add a profile
  for (final k in [...profilePrefs.values, profilesKey, activeKey]) {
    if (!given.containsKey(k)) {
      await app.prefService.remove(k);
    }
  }
  await app.prefService.setDefaultValues(app.appDefaults);
  await ensureProfiles(app.prefService);
  final sub = initEventChannels();
  addTearDown(sub.cancel);
  for (final (w, h) in const [(360.0, 640.0), (640.0, 360.0), (1280.0, 720.0)]) {
    tester.view.physicalSize = Size(w * 2, h * 2);
    tester.view.devicePixelRatio = 2;
    final key = GlobalKey();
    Future<void> shot(String name) async {
      await tester.pump();
      await tester.runAsync(() async {
        final img = await captureImage(find.byKey(key).evaluate().single);
        final bd = await img.toByteData(format: ui.ImageByteFormat.png);
        File("$outDir/${name}_${w.round()}x${h.round()}.png").writeAsBytesSync(bd!.buffer.asUint8List());
        img.dispose();
      });
    }

    Future<void> io([int n = 6]) => settleIo(tester, n);
    Widget wrap(Widget home) => PrefService(
        service: app.prefService,
        child: RepaintBoundary(
            key: key,
            child: MaterialApp(
                theme: themeFor("navy"),
                builder: (c, child) =>
                    MediaQuery(data: MediaQuery.of(c).copyWith(textScaler: const TextScaler.linear(1.5)), child: child!),
                home: home)));

    await tester.pumpWidget(wrap(Scaffold(appBar: AppBar(title: const Text("Settings")), body: const SettingsScreen())));
    await io();
    final list = find.byType(Scrollable).first;
    await tester.scrollUntilVisible(find.text("Profile"), 200, scrollable: list);
    await io(2);
    await shot("ntrip_settings_profile");
    await tester.scrollUntilVisible(find.text("Send a position to the caster (GGA)"), 200, scrollable: list);
    await io(2);
    // each choice shows its value, and this is the only profile
    expect(find.text("The receiver's position"), findsWidgets);
    expect(find.text("29 s"), findsWidgets);
    expect(parseProfiles(app.prefService.get(profilesKey) as String?).length, 1);
    await shot("ntrip_settings_gga");

    await tester.scrollUntilVisible(find.text("Choose stream..."), -200, scrollable: list);
    await tester.ensureVisible(find.text("Choose stream..."));
    await tester.pump(const Duration(milliseconds: 300));
    await tester.tap(find.text("Choose stream..."));
    await io(2);
    fp.sendSettings({"callback_src": "get_mountpoint_list", "callback_payload": _table});
    await io();
    await tester.pump(const Duration(milliseconds: 400));
    await shot("ntrip_stream_chooser");
    await tester.enterText(find.byKey(const ValueKey('stream_search')), "deu");
    await io(2);
    await tester.pump(const Duration(milliseconds: 300)); // the label moves out of the typed text
    await shot("ntrip_stream_search");
    await tester.tap(find.byTooltip("Cancel"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    await io();

    await tester.scrollUntilVisible(find.text("Profile"), -200, scrollable: list);
    await tester.ensureVisible(find.widgetWithText(OutlinedButton, "Share"));
    await tester.pump(const Duration(milliseconds: 300));
    await tester.tap(find.widgetWithText(OutlinedButton, "Share"));
    await io();
    await tester.pump(const Duration(milliseconds: 400));
    await shot("ntrip_share_qr");
    await tester.tap(find.byTooltip("Close"));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 400));
    await io();

    await tester.pumpWidget(wrap(const Scaffold(body: NtripImportListener(child: SizedBox()))));
    ntripImport.value = "ntrip://surveyor:pw@rtk.example.net:2102/NEAR01?tls=1&version=2&name=Site%20B";
    await io();
    await tester.pump(const Duration(milliseconds: 400));
    await shot("ntrip_import_ask");
    await tester.tap(find.text("Cancel"));
    await tester.pump(); // starts the fade-out; the timed pump then ends it (fake clock)
    await tester.pump(const Duration(milliseconds: 400));
    await io();
    expect(find.text("Add this corrections profile?"), findsNothing);

    fp.btConnected = true;
    fp.ntripConnected = false;
    fp.ntripReason = "The caster refused the user name or password";
    fp.ntripStatusExtra = {};
    await checkConnectState();
    sendStateNotifier.value = (SendState.sending, 0.4);
    await tester.pumpWidget(wrap(const Scaffold(body: SingleChildScrollView(child: SendStatusBlock()))));
    await io();
    expect(find.text("Add this corrections profile?"), findsNothing);
    await shot("ntrip_status_reason");

    fp.ntripConnected = true;
    fp.ntripCount = 412;
    fp.ntripStatusExtra = {
      "bytes": 183400, "rate_bps": 612, "up_s": 1325, "last_data_s": 0,
      "types": {"1005": 132, "1033": 13, "1074": 1320, "1084": 1320, "1094": 1320, "1124": 1320, "1230": 132},
    };
    await checkConnectState();
    await tester.pumpWidget(wrap(const Scaffold(body: SingleChildScrollView(child: CorrectionsSection()))));
    await io();
    await shot("ntrip_section_connected");
    fp.btConnected = false;
    fp.ntripConnected = false;
    await checkConnectState();
    expect(parseProfiles(app.prefService.get(profilesKey) as String?).length, 1, reason: 'a shot added a profile');
    await tester.pumpWidget(const SizedBox());
    await io(4);
  }
  tester.view.reset();
}
