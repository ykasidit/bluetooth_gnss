// WP2 accuracy and status readouts, through the real App over the fake Java side:
// fix type and rates on the status block, accuracy with its source, coordinate format, UTM,
// feet, local time, the satellite table, the receiver's model and firmware.
// UX10-5 is copied from review_ux10_test.dart (it failed before WP2).
import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
import 'package:bluetooth_gnss/status_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

void main() {
  late FakePlatform fp;
  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    granted_perm = false;
    mockStatusReset();
    connectSelectedDevice.value = loadingSelectedDevice;
    sessionReceiverName.value = "";
    sessionSeen = false;
    selectedReceiverName.value = "";
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    fp.bdMap = {glo: "Garmin GLO 2"};
    await initPrefs(prefs);
    for (final k in const ["log_bt_rx", "use_ntrip", "disable_ntrip", "ntrip_host", "ntrip_port", "ntrip_mountpoint", "speed_unit", "coord_format", "len_unit", "time_ref"]) {
      if (!prefs.containsKey(k)) {
        await app.prefService.remove(k);
      }
    }
  }

  Widget inLook(Widget child, {bool scaffold = true}) => PrefService(
      service: app.prefService,
      child: MaterialApp(theme: themeFor("navy"), home: scaffold ? Scaffold(body: child) : child));

  void size(WidgetTester tester, double w, double h) {
    tester.view.physicalSize = Size(w, h);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  Future<void> tick(WidgetTester tester) async {
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  Future<void> done(WidgetTester tester) async {
    fp.btConnected = false;
    fp.connecting = false;
    isBtConnected.value = false;
    mapExternalDevPos.value = null;
    mapExternalDevPosOri.value = null;
    posBySys.value = const {};
    await tester.pumpWidget(const SizedBox());
  }

  final java = JavaSide();
  Map<String, Object?> ev([Map<String, Object?> extra = const {}]) {
    final now = DateTime.now().millisecondsSinceEpoch;
    return java.event(100, now, now)..addAll(extra);
  }

  Future<void> send(WidgetTester tester, Map<String, Object?> e) async {
    fp.send(e);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  Future<void> connected(WidgetTester tester, {Map<String, Object?> extra = const {}}) async {
    fp.btConnected = true;
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await send(tester, ev(extra));
    await tick(tester);
  }

  String texts(Finder within) => find
      .descendant(of: within, matching: find.byType(RichText))
      .evaluate()
      .map((e) => (e.widget as RichText).text.toPlainText())
      .join("\n");

  // UX10-5 settings_screen.dart:251-293 and connect_screen_connected.dart:196-204,
  // utils_ui.dart getLatLonCsv. Latitude / longitude are decimal degrees only, on screen and
  // in Copy / Share. Boat and aviation charts use degrees and decimal minutes, survey notes
  // degrees-minutes-seconds: Bad Elf's app offers "DD MM.MMMM" and "DDMMSS", GNSS Commander
  // "decimal or degrees/minutes/seconds". master was decimal only too.
  testWidgets('UX10-5 Settings offers a coordinate format', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 6000);
    await tester.pumpWidget(inLook(const SettingsScreen()));
    await tester.pump(const Duration(milliseconds: 300));
    await expandAll(tester);
    final t = find.byType(Text).evaluate().map((e) => ((e.widget as Text).data ?? "").toLowerCase()).join("\n");
    await done(tester);
    expect(t, contains("speed unit"), reason: "premise: the settings page is up");
    expect(t, anyOf(contains("coordinate"), contains("lat/lon format"), contains("position format")),
        reason: "no setting for the latitude / longitude format");
  });

  testWidgets('WP2-1 fix type, update rate and data rate on the status block', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 3000);
    await connected(tester, extra: {"ANY_fix_quality": "Rtk", "rx_rate_hz": 10.02, "rx_bytes_per_s": 2345.6});
    final s = texts(find.byType(SendStatusBlock));
    await done(tester);
    expect(s, contains("Fix RTK fixed"));
    expect(s, contains("Rate 10.0 Hz"));
    expect(s, contains("Data 2346 B/s"));
  });

  testWidgets('WP2-2 accuracy with its source; a value the receiver stops sending goes to "-"', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 6000);
    await connected(tester, extra: {
      "accuracy_h_m": 0.014, "accuracy_h_src": "GST", "accuracy_v_m": 0.021, "accuracy_v_src": "GST", "accuracy_3d_m": 0.025,
    });
    var s = texts(find.byType(PositionSection));
    expect(s, contains("Accuracy H"));
    expect(s, contains("0.01"));
    expect(s, contains("GST"));
    // next fix: no GST any more, the service sends the DOP rule and no 3D
    final e = ev({"accuracy_h_src": "HDOP x CEP", "accuracy_h_m": 4.0})
      ..remove("accuracy_v_m")
      ..remove("accuracy_v_src")
      ..remove("accuracy_3d_m");
    await send(tester, e);
    s = texts(find.byType(PositionSection));
    await done(tester);
    expect(s, isNot(contains("GST")), reason: "an old source stays on screen");
    expect(s, contains("H: HDOP x CEP"));
    expect(s, isNot(contains("0.03")), reason: "the old 3D value stays");
  });

  testWidgets('WP2-3 coordinate format, UTM, feet and local time on screen and in Copy', (tester) async {
    await start({"target_bdaddr": glo, "coord_format": "dms", "len_unit": "feet", "time_ref": "local"});
    size(tester, 412, 6000);
    String? copied;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (call) async {
      if (call.method == "Clipboard.setData") {
        copied = (call.arguments as Map)["text"] as String?;
      }
      return null;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, null));
    await connected(tester, extra: {"lat": 48.1173, "lon": 11.5166667, "ANY_alt": 100.0});
    final s = texts(find.byType(PositionSection));
    await tester.tap(find.byTooltip("Copy position"));
    await tester.pump(const Duration(milliseconds: 300));
    await done(tester);
    expect(s, contains("48° 07' 02.280\""));
    expect(s, contains("UTM zone"));
    expect(s, contains("32U"));
    expect(s, contains("328.08"), reason: "100 m in feet");
    expect(s, contains("ft"));
    expect(s, contains("Local time"));
    expect(copied, "48° 07' 02.280\" N, 11° 31' 00.000\" E");
  });

  testWidgets('WP2-4 satellite table with elevation, azimuth, C/N0 and used', (tester) async {
    await start({"target_bdaddr": glo});
    size(tester, 412, 6000);
    java.sendSats = true;
    java.reset();
    addTearDown(() => java.sendSats = false);
    await connected(tester);
    await tester.tap(find.text("Satellite table"));
    await tester.pumpAndSettle(const Duration(milliseconds: 100));
    final rows = find.descendant(of: find.byType(Table), matching: find.byType(Text)).evaluate().map((e) => (e.widget as Text).data).toList();
    await done(tester);
    expect(rows, containsAll(["System", "Elev", "Azim", "C/N0", "Used", "GPS", "yes", "no"]));
    expect(rows.where((t) => t == "GLONASS").length, 6);
  });

  testWidgets('WP2-5 receiver model and firmware rows only when known', (tester) async {
    await start({"target_bdaddr": glo});
    // wide: the test font draws every glyph a full em, and the older row "Sent: vertical accuracy (m)" is 378 px of it
    size(tester, 600, 6000);
    await connected(tester);
    await expandAll(tester);
    var s = texts(find.byType(ExpansionTile).first);
    expect(s, isNot(contains("Receiver model")));
    await send(tester, ev({"rx_model": "ZED-F9P", "rx_fw": "HPG 1.32", "rx_pkts": 1200, "rx_bad": 3}));
    s = find.byType(Text).evaluate().map((e) => (e.widget as Text).data ?? "").join("\n") + texts(find.byType(Scaffold));
    await done(tester);
    expect(s, contains("Receiver model"));
    expect(s, contains("ZED-F9P"));
    expect(s, contains("HPG 1.32"));
    expect(s, contains("3 damaged of 1200"));
  });

  test('WP2-6 which absent keys a fix event clears', () {
    expect(keysToClear({"lat": 1.0, "gst_rms": 1.0}), isNot(contains("gst_rms")));
    expect(keysToClear({"lat": 1.0}), contains("gst_lat_sd"));
    expect(keysToClear({"fix_status": 3}), contains("accuracy_h_src"));
    expect(keysToClear({"gga_only": true, "GN_GGA_count": 3}), isEmpty, reason: "a counts-only event says nothing");
    expect(accuracySourceText("GST", "GST"), "GST");
    expect(accuracySourceText("HDOP x CEP", "VDOP x CEP"), "DOP x CEP");
    expect(accuracySourceText("GST", "VDOP x CEP"), "H: GST, V: VDOP x CEP");
    expect(accuracySourceText(null, ""), "-");
    expect(accuracySourceText(3, null), "-");
    expect(rateText(double.nan), "-");
    expect(dataRateText(-1), "-");
    expect(dataRateText("12"), "-");
    expect(packetsText(0, 0), "-");
    expect(packetsText(10, null), "0 damaged of 10");
    expect(receiverInfoRows({"rx_model": " ", "rx_fw": 3, "rx_hw": "0019"}), [("Hardware version", "0019")]);
    expect(fixQualityOf({"ANY_fix_quality": "", "fix_quality": 4}), 4);
    expect(fixQualityOf({"ANY_fix_quality": "FloatRtk", "fix_quality": 1}), "FloatRtk");
  });
}
