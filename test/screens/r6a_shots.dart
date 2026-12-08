// Review round R6-A screenshots: the screens changed in review rounds R3-R5, through the real
// App in English and Japanese at three sizes with text 1.5 (and a small phone at 1.0):
// connected with "Send positions to Android" off (banners, alarm row in feet, recording card
// after link-back), the Corrections section with the session notice, the Connecting screen
// after a lost link (alarm row, recording line), and a DEMO shown here only with the banners.
// Overflow anywhere fails the test.
import 'dart:io';
import 'dart:ui' as ui;

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/ntrip_profiles.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart';
import 'package:bluetooth_gnss/recording_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import '../support/fake_platform.dart';
import 'wp10_shots.dart' show loadCjkFont;

const _glo = "00:11:22:33:44:55";

Future<void> r6aShots(WidgetTester tester, String outDir) async {
  await loadCjkFont(tester);
  addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
  final rootKey = GlobalKey();
  for (final lang in const [langEn, langJa]) {
    for (final (w, h, scale) in const [(360.0, 640.0, 1.5), (640.0, 360.0, 1.5), (1280.0, 720.0, 1.5), (360.0, 640.0, 1.0)]) {
      if (lang == langJa && scale == 1.0) {
        continue;
      }
      tester.platformDispatcher.textScaleFactorTestValue = scale;
      final fp = FakePlatform()..install();
      paramMap.clear();
      connectState.value = ConnectState.Loading;
      sessionSeen = false;
      sessionReceiverName.value = "";
      demoSession.value = "";
      sessionRecording.value = RecState.off;
      await initPrefs({
        "source": "bt", "target_bdaddr": _glo, prefAppLang: lang, "len_unit": "feet", "alarm_acc_cm": 100,
        "mock_send": false, "mock_lat_offset_meters": "250.0", "mock_lon_offset_meters": "0.0", "mock_alt_offset_meters": "0.0",
        "mock_antenna_height_m": "1.80", "mock_hold_kmh": 3,
        "autoreconnect": true, "reconnect": true, "log_bt_rx": true, "demo_mock": false,
        "use_ntrip": true, "disable_ntrip": false, "ntrip_host": "caster.example.org", "ntrip_port": "2101", "ntrip_mountpoint": "BKK1",
      });
      await app.prefService.setDefaultValues(app.appDefaults);
      for (final k in [profilesKey, activeKey]) {
        await app.prefService.remove(k);
      }
      await ensureProfiles(app.prefService);
      fp.bdMap = {_glo: "Garmin GLO 2"};
      await setAppLang(lang);
      tester.view.physicalSize = Size(w * 2, h * 2);
      tester.view.devicePixelRatio = 2;
      final tag = "${lang}_${w.round()}x${h.round()}${scale == 1.0 ? "" : "_text1.5"}";

      Future<void> shot(String name) async {
        await tester.pump();
        final el = find.byKey(rootKey).evaluate().single;
        await tester.runAsync(() async {
          final img = await captureImage(el);
          final bd = await img.toByteData(format: ui.ImageByteFormat.png);
          File("$outDir/r6a_${name}_$tag.png").writeAsBytesSync(bd!.buffer.asUint8List());
          img.dispose();
        });
      }

      Future<void> wait(double secs) async {
        for (var i = 0; i < (secs * 4).round(); i++) {
          await tester.pump(const Duration(milliseconds: 250));
        }
        await settleIo(tester, 2);
      }

      final js = JavaSide()..sendSats = true;
      var simT = 100.0;
      Future<void> fixes(int n, Map<String, Object?> extra) async {
        for (var i = 0; i < n; i++) {
          final now = DateTime.now().millisecondsSinceEpoch;
          fp.send({...js.event(simT, now, now), ...extra});
          simT += 1;
          await tester.pump(const Duration(milliseconds: 250));
        }
      }

      final now = DateTime.now().millisecondsSinceEpoch;
      await tester.pumpWidget(RepaintBoundary(key: rootKey, child: const app.App()));
      await wait(3);
      // connected, sending off, the stream of the session, an accuracy alarm in feet (the service's words)
      fp.btConnected = true;
      fp.sessionInfo = {"reconnect_secs": 15, "recording": true, "rec_paused": false};
      fp.ntripConnected = true;
      fp.ntripCount = 412;
      fp.ntripStatusExtra = {"bytes": 179100, "rate_bps": 612, "up_s": 754, "last_data_s": 1, "type": "ntrip",
        "session_on": true, "host": "caster.example.org", "port": 2101, "mount": "BKK1", "tls": false};
      fp.alarmStatusMap = {"active": [
        {"id": "accuracy", "text": "Accuracy worse than 3.3 ft", "since_ms": now - 42000, "flaps": 0, "flapping": false},
      ], "silenced": false};
      await wait(3);
      await shot("linkback_recording"); // link up, no position yet: the card from session_info
      await fixes(4, {"mock_location_set_ts": 0, "mock_send_off": true, "mock_held": true, "mock_hold_kmh": 3,
        "logfile_location": "t_location.csv", "logfile_location_n_bytes": 46000, "logfile_rx": "t_rx.txt", "logfile_rx_n_bytes": 123000, "logfile_paused": false});
      await wait(2);
      await shot("connected_send_off");
      await tester.drag(find.byType(Scrollable).first, const Offset(0, -420));
      await wait(0.5);
      await shot("connected_send_off_2");

      // the next base chosen in Settings while connected: the section names the stream in use
      await app.prefService.set("ntrip_mountpoint", "CNX2");
      await app.prefService.set("ntrip_host", "north.example.org");
      await wait(3);
      await fixes(1, {"mock_location_set_ts": 0, "mock_send_off": true});
      final ctx = sectionKeys["corrections"]?.currentContext;
      if (ctx != null) {
        await Scrollable.ensureVisible(ctx);
        await wait(0.5);
        final tile = find.descendant(of: find.byKey(sectionKeys["corrections"]!), matching: find.byType(ExpansionTile));
        if (tile.evaluate().isNotEmpty && find.byKey(const ValueKey("corrections_settings_differ")).evaluate().isEmpty) {
          await tester.tap(find.descendant(of: tile.first, matching: find.byType(ListTile)).first, warnIfMissed: false);
          await wait(1);
        }
        await fixes(1, {"mock_location_set_ts": 0, "mock_send_off": true});
        final notice = find.byKey(const ValueKey("corrections_settings_differ"));
        if (notice.evaluate().isNotEmpty) {
          await tester.ensureVisible(notice);
          await wait(0.5);
        }
      }
      await shot("corrections_notice");

      // the link is lost: Connecting screen with the alarm row and the recording line
      fp.btConnected = false;
      fp.autoReconnecting = true;
      fp.ntripConnected = false;
      fp.alarmStatusMap = {"active": [
        {"id": "link", "text": "Receiver link lost", "since_ms": now - 8000, "flaps": 0, "flapping": false},
      ], "silenced": false};
      await wait(3);
      await shot("connecting_link_lost");

      // session over; a DEMO shown here only, sending on: idle and connected banners
      fp.autoReconnecting = false;
      fp.alarmStatusMap = {"active": <Object?>[], "silenced": false};
      await app.prefService.set("source", "demo");
      await app.prefService.set("mock_send", true);
      await app.prefService.set("log_bt_rx", false);
      await wait(3);
      await shot("demo_local_idle");
      await connect();
      fp.connecting = false;
      fp.btConnected = true;
      fp.demoSession = "local";
      fp.sessionInfo = {"reconnect_secs": 15, "recording": false, "rec_paused": false};
      await wait(3);
      await fixes(4, {"mock_location_set_ts": 0, "mock_demo_not_sent": true});
      await wait(2);
      await shot("demo_local_connected");

      fp.btConnected = false;
      await wait(3);
      await tester.pumpWidget(const SizedBox());
      await settleIo(tester, 4);
      connectState.value = ConnectState.Loading;
      mockStatusReset();
      sessionSeen = false;
      demoSession.value = "";
      fp.uninstall();
    }
  }
  langPref.value = langAuto; // no channel left to tell: the fake platform is gone
  applyLang(const ["en"]);
  tester.platformDispatcher.clearTextScaleFactorTestValue();
  tester.view.reset();
}
