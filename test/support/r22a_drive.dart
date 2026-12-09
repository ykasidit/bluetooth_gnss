// Review round R22-A: the owner's road trip with a Bluetooth Classic NMEA receiver, experimental
// features off, driven end to end through the real App over the fake Java side. One drive, two
// users: test/review_r22a_test.dart (the checks below, the regression test) and
// test/screens/r22a_shots.dart (a picture per step).
//
// First run -> permissions -> the mock-location guide -> pick the paired receiver -> Connect ->
// 5 min of 1 Hz NMEA, moving -> a tunnel (void RMC, then 60 s of no data) -> data back -> link
// lost -> auto-reconnect -> corrections switched on in Settings (apply from the next
// connection) -> Disconnect, Connect -> corrections flow -> Record, Pause, Resume, Stop ->
// the app paused and resumed -> Disconnect -> Recorded files -> share as GPX -> Log -> send
// the log.
//
// Clocks: the app reads DateTime.now() (not faked by the test binding), so an event is stamped
// with the real clock and "60 s without data" is made by stamping the last position 60 s back.
import 'dart:convert';
import 'dart:io';

import 'package:bluetooth_gnss/alarm_view.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/connect_screen_connecting.dart';
import 'package:bluetooth_gnss/connect_screen_idle.dart';
import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_layers.dart';
import 'package:bluetooth_gnss/ntrip_profiles.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart' show ensureProfiles;
import 'package:bluetooth_gnss/recording_view.dart';
import 'package:bluetooth_gnss/text_fit.dart';
import 'package:bluetooth_gnss/utils_ui.dart' show tsToDateTimeStr;
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';

import 'fake_platform.dart';
import 'shot_helpers.dart';

const r22aReceiver = "Garmin GLO 2";
const r22aAddr = "00:11:22:33:44:55";
const _addr = r22aAddr;
const _csvHead = "time,lat,lon,alt,gnss_time,hdop,vdop,accuracy,vaccuracy,n_sats,speed_m_s,bearing,segment";

/// What must never be on a screen of this trip, whatever the state.
const _never = ["1970", "1969", "NaN", "Infinity", "null", "Instance of"];

/// Every text on stage, top to bottom as built (one per RichText).
List<String> screenTexts(WidgetTester tester) =>
    [
      for (final r in tester.widgetList<RichText>(find.byType(RichText))) r.text.toPlainText(),
      // a Japanese title in phrases is several texts
      for (final p in tester.widgetList<PhraseText>(find.byType(PhraseText))) p.parts.join(),
    ];

class R22aDrive {
  R22aDrive(this.tester, this.lang, {this.shot, this.dumpDir});
  final WidgetTester tester;
  final String lang;

  /// A picture of the step (the shot script); null in the regression test.
  final Future<void> Function(String step)? shot;

  /// Where each step's texts are written for reading; null = not written.
  final String? dumpDir;

  late FakePlatform fp;
  late Directory tmp;
  final js = JavaSide()..sendSats = true;
  final problems = <String>[];
  var step = "", _n = 0;
  double simT = 1000; // the receiver's seconds; its clock is t0 + simT
  late int t0;
  String? recStamp; // the open recording's files, null = none
  bool recPaused = false;
  int recBytes = 0;
  final shared = <MethodCall>[];

  String t(String en, [Map<String, Object?> a = const {}]) => tr(en, a);

  void note(String what) {
    problems.add("[$lang] $step: $what");
  }

  void check(bool ok, String what) {
    if (!ok) {
      note(what);
    }
  }

  bool onScreen(String text) => screenTexts(tester).any((s) => s.contains(text));

  void has(String text, [String why = ""]) => check(onScreen(text), "missing \"$text\" $why");
  void hasNot(String text, [String why = ""]) => check(!onScreen(text), "\"$text\" is shown $why");

  /// A row's or tile's value by its English title.
  String val(String en) {
    final title = t(en);
    final ro = find.ancestor(of: find.text(title), matching: find.byType(Readout));
    if (ro.evaluate().isNotEmpty) {
      return tester.widget<Readout>(ro.first).value;
    }
    final big = find.ancestor(of: find.text(title), matching: find.byType(BigReadout));
    if (big.evaluate().isNotEmpty) {
      return tester.widget<BigReadout>(big.first).value;
    }
    if (find.text(title).evaluate().isEmpty) {
      return "<no row \"$en\">";
    }
    return rowValue(tester, title);
  }

  /// The value Text of a plain two-column row (Receiver details), by its English title.
  Text? detailText(String en) {
    final title = t(en);
    for (final r in tester.widgetList<Row>(find.widgetWithText(Row, title))) {
      final c = r.children;
      if (c.length == 2 && c[0] is Flexible && (c[0] as Flexible).child is Text && ((c[0] as Flexible).child as Text).data == title) {
        final el = find.byWidget(c[1]).evaluate().single;
        return tester.widget<Text>(find.descendant(of: find.byElementPredicate((e) => e == el), matching: find.byType(Text)).first);
      }
    }
    return null;
  }

  /// true = drawn as an old value (the theme's disabled colour); null = no such row.
  bool? detailDim(String en) {
    final tx = detailText(en);
    if (tx == null) {
      return null;
    }
    return tx.style?.color == Theme.of(tester.element(find.byType(ConnectScreenConnected))).disabledColor;
  }

  BigReadout tile(String en) => tester.widget<BigReadout>(find.ancestor(of: find.text(t(en)), matching: find.byType(BigReadout)).first);

  void same(String en, String want) {
    final got = val(en);
    check(got == want, "\"$en\" shows \"$got\", expected \"$want\"");
  }

  Future<void> mark(String name) async {
    step = name;
    await tester.pump();
    for (Object? e = tester.takeException(); e != null; e = tester.takeException()) {
      note("exception: ${e.toString().split("\n").take(3).join(" | ")}");
    }
    final texts = screenTexts(tester);
    for (final bad in _never) {
      for (final s in texts) {
        if (s.contains(bad)) {
          note("\"$bad\" on screen in \"$s\"");
        }
      }
    }
    _n++;
    if (dumpDir != null) {
      File("$dumpDir/r22a_${lang}_${_n.toString().padLeft(2, '0')}_$name.txt").writeAsStringSync("${texts.join("\n")}\n");
    }
    await shot?.call("${_n.toString().padLeft(2, '0')}_$name");
  }

  Future<void> wait(double secs) async {
    for (var i = 0; i < (secs * 4).round(); i++) {
      await tester.pump(const Duration(milliseconds: 250));
    }
    await settleIo(tester, 2);
  }

  Future<bool> tap(Finder f, String what) async {
    if (f.evaluate().isEmpty) {
      note("cannot tap $what: not on screen");
      return false;
    }
    await tester.ensureVisible(f.first);
    await tester.pump();
    await tester.tap(f.first, warnIfMissed: false);
    await wait(1);
    return true;
  }

  NavigatorState get _nav => tester.state<NavigatorState>(find.byType(Navigator).first);

  Future<void> home() async {
    while (_nav.canPop()) {
      _nav.pop();
      await wait(0.5);
    }
  }

  Future<void> menu(String en) async {
    await home();
    final label = t(en);
    final sc = find.byType(Scaffold).first;
    tester.state<ScaffoldState>(sc).openDrawer();
    await wait(0.5);
    final row = find.byWidgetPredicate((w) => w is PhraseText && w.parts.join() == label);
    final item = find.descendant(of: find.byType(Drawer), matching: row);
    final list = find.descendant(of: find.byType(Drawer), matching: find.byType(Scrollable));
    if (item.evaluate().isEmpty && list.evaluate().isNotEmpty) {
      await scrollTo(tester, item, scrollable: list.first);
    }
    await tap(item, "menu $en");
  }

  Finder get _mainList => find.descendant(of: find.byType(ConnectScreen), matching: find.byType(Scrollable)).first;

  Future<void> top() async {
    tester.state<ScrollableState>(_mainList).position.jumpTo(0);
    await tester.pump();
  }

  /// One epoch from the receiver as the service hands it to the screen. [valid] false = a void
  /// RMC (no fix: nothing is mocked). [sentAgoMs] stamps it as having arrived that long ago.
  Map<String, Object?> epoch({bool valid = true, int sentAgoMs = 0}) {
    final now = DateTime.now().millisecondsSinceEpoch - sentAgoMs;
    final ev = js.event(simT, t0 + (simT * 1000).round(), now);
    final r = truthAt(simT);
    // GSA counts per system, as the parser writes them (R21-B): GPS and GLONASS used
    final gl = valid ? r.nSats ~/ 3 : 0, gp = valid ? r.nSats - gl : 0;
    for (final (k, v) in [("GP_n_sats_used", gp), ("GL_n_sats_used", gl)]) {
      ev[k] = v;
      ev["${k}_ts"] = now;
    }
    if (!valid) {
      ev.removeWhere((k, _) =>
          k.startsWith("mock_") ||
          k.startsWith("accuracy") ||
          const {"intent_pos_broadcast_ts", "location_from_talker", "alt_type", "bearing_degrees", "speed_m_s", "speed_kmh", "speed_mph", "n_sats"}.contains(k));
      for (final k in ["status", "ANY_status"]) {
        ev[k] = "Invalid";
      }
      for (final k in ["GN_fix_quality", "ANY_fix_quality"]) {
        ev[k] = "Invalid";
      }
      for (final k in ["n_sats_used", "ANY_n_sats_used", "GN_n_sats_used"]) {
        ev[k] = 0;
      }
      ev["alt"] = f32(r.altMsl);
    }
    // onPositionUpdate: rates and the log files with every event, a fix or not
    ev["rx_rate_hz"] = 1.0;
    ev["rx_bytes_per_s"] = 482.0;
    ev["logfile_folder"] = tmp.path;
    ev["logfile_trace"] = "app_trace.txt";
    ev["logfile_trace_n_bytes"] = 123456;
    final st = recStamp;
    if (st != null) {
      if (!recPaused && valid) {
        recBytes += 96;
      }
      ev["logfile_rx"] = "${st}_rx.txt";
      ev["logfile_rx_n_bytes"] = recBytes * 5;
      ev["logfile_location"] = "${st}_location.csv";
      ev["logfile_location_n_bytes"] = recBytes;
      ev["logfile_files"] = ["${st}_rx.txt", "${st}_location.csv", "${st}_track.gpx"];
      ev["logfile_files_n_bytes"] = [recBytes * 5, recBytes, recBytes * 2];
      ev["logfile_paused"] = recPaused;
    }
    return ev;
  }

  /// [count] epochs at 1 Hz, one a second of the screen's time.
  Future<void> run(int count, {bool valid = true}) async {
    for (var i = 0; i < count; i++) {
      fp.send(epoch(valid: valid));
      simT += 1;
      await tester.pump(const Duration(milliseconds: 500));
      await tester.pump(const Duration(milliseconds: 500));
    }
    await settleIo(tester, 1);
  }

  Future<void> expand(String en) async {
    final head = find.ancestor(of: find.text(t(en)), matching: find.byType(ListTile));
    await tap(head, "expand $en");
  }

  // ---- the checks of one state of the connected screen ----

  /// A valid fix just sent: the status block, the tiles and the rows say this epoch's truth.
  void checkSending(double atT) {
    final r = truthAt(atT);
    has(t("Sending location to your apps"));
    has(t("Last position sent just now"));
    has(t("Connected to {name}", {"name": r22aReceiver}));
    hasNot(t("Last known"), "over a live fix");
    same("Satellites used", "${r.nSats}");
    check(!tile("Satellites used").dim, "a live tile is dimmed");
    same("HDOP", f32(r.hdop).toStringAsFixed(2));
    check(val("Fix") == t("Autonomous"), "Fix tile shows \"${val("Fix")}\"");
    final sp = f32(f32(r.speedKn) * 0.514444) * 3.6;
    check(tile("Speed").value == sp.toStringAsFixed(1), "Speed tile shows \"${tile("Speed").value}\", the receiver's is ${sp.toStringAsFixed(1)}");
    same("Altitude (sea level)", f32(r.altMsl).toStringAsFixed(1));
    same("Accuracy", (f32(f32(r.hdop) * simCep)).toStringAsFixed(1));
    same("Latitude", r.lat.abs().toStringAsFixed(7));
    same("Longitude", r.lon.abs().toStringAsFixed(7));
    for (final en in ["Latitude", "Longitude", "Altitude (MSL)", "Ellipsoidal height", "Geoid separation", "Course", "PDOP", "VDOP", "UTM easting"]) {
      check(val(en) != "-", "\"$en\" shows \"-\" over a known value");
    }
  }

  /// [body]: another trip over the same set-up and tear-down (the R23-A receiver variants).
  Future<void> drive([Future<void> Function()? body]) async {
    tmp = Directory.systemTemp.createTempSync("btgnss_r22a");
    fp = FakePlatform()..install();
    final m = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    const share = MethodChannel("dev.fluttercommunity.plus/share");
    m.setMockMethodCallHandler(share, (call) async {
      shared.add(call);
      return "dev.fluttercommunity.plus/share/success";
    });
    try {
      await (body ?? _drive)();
    } finally {
      await tester.pumpWidget(const SizedBox());
      await settleIo(tester, 4);
      m.setMockMethodCallHandler(share, null);
      connectState.value = ConnectState.Loading;
      mockStatusReset();
      mapLayers.value = const [];
      mapLayerFit.value = null;
      sessionReceiverName.value = "";
      sessionSeen = false;
      lastEnd.value = ("", 0);
      fp.uninstall();
      tmp.deleteSync(recursive: true);
      langPref.value = langAuto;
      applyLang(const ["en"]);
    }
  }

  void _files(String stamp, int n, int startT) {
    final csv = StringBuffer("$_csvHead\n");
    final gpx = StringBuffer('<?xml version="1.0" encoding="UTF-8"?>\n<gpx version="1.1" xmlns="http://www.topografix.com/GPX/1/1">\n<trk>\n<trkseg>\n');
    for (var i = 0; i < n; i++) {
      final r = truthAt(startT + i.toDouble());
      final ts = DateTime.fromMillisecondsSinceEpoch(t0 + (startT + i) * 1000, isUtc: true);
      final iso = "${ts.toIso8601String().substring(0, 23)}Z";
      csv.write("${iso.replaceFirst("T", " ").substring(0, 23)},${r.lat},${r.lon},${r.altMsl},$iso,${r.hdop},${r.vdop},3.0,5.0,${r.nSats},12.5,24.0,1\n");
      gpx.write('<trkpt lat="${r.lat.toStringAsFixed(9)}" lon="${r.lon.toStringAsFixed(9)}"><time>$iso</time></trkpt>\n');
    }
    gpx.write("</trkseg>\n</trk>\n</gpx>\n");
    File("${tmp.path}/${stamp}_location.csv").writeAsStringSync(csv.toString());
    File("${tmp.path}/${stamp}_track.gpx").writeAsStringSync(gpx.toString());
    File("${tmp.path}/${stamp}_rx.txt").writeAsBytesSync(List.filled(n * 480, 36));
  }

  /// A new install on a Samsung phone with the receiver paired, nothing chosen or allowed yet.
  Future<void> init() async {
    final start = DateTime.now();
    t0 = start.millisecondsSinceEpoch - 1000 * 1000; // the receiver's clock = the phone's at simT 1000
    String two(int v) => v.toString().padLeft(2, "0");
    final hdr = "${start.year}-${two(start.month)}-${two(start.day)}";
    fp.traceFile = File("${tmp.path}/app_trace.txt")
      ..writeAsStringSync([
        "$hdr 08:12:01.000 ===== Bluetooth GNSS 2026.12.091 started =====",
        "$hdr 08:12:01.002 device: samsung SM-S921B, Android 16 (36)",
        "",
      ].join("\n"));
    app.log_dir = tmp.path;
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    granted_perm = false;
    mockStatusReset();
    sessionReceiverName.value = "";
    sessionSeen = false;
    mapLayers.value = const [];
    // a new install: nothing chosen, corrections and recording off, experimental features off
    await initPrefs({prefAppLang: lang, "source": "bt", "reconnect": true, "reconnect_interval_secs": 15, "log_bt_rx": false, "len_unit": "metric", "app_theme": "navy", "speed_unit": "kmh", "auto_offer_done": false});
    for (final k in [
      "target_bdaddr", profilesKey, activeKey, "mock_send", "demo_mock", "mock_lat_offset_meters", "mock_lon_offset_meters", "mock_alt_offset_meters",
      "use_ntrip", "disable_ntrip", "ntrip_host", "ntrip_port", "ntrip_mountpoint", "ntrip_user", "ntrip_pass", "rec_gpx", "rec_csv", "rec_raw", "time_ref", "coord_format",
      ...expAllOn.keys,
    ]) {
      await app.prefService.remove(k);
    }
    await app.prefService.setDefaultValues(app.appDefaults);
    await app.migrateNtripSwitch(app.prefService);
    await ensureProfiles(app.prefService);
    app.themeId.value = "navy";
    fp.bdMap = {_addr: r22aReceiver, "66:77:88:99:AA:BB": "Earbuds"};
    fp.bdClass = {"66:77:88:99:AA:BB": 0x0400};
    fp.permissionsMissing = ["android.permission.BLUETOOTH_CONNECT", "android.permission.ACCESS_FINE_LOCATION"];
    fp.mockApp = false;
    fp.devOptions = false;
    fp.deviceInfo = {"manufacturer": "samsung", "brand": "samsung", "model": "SM-S921B", "release": "16", "sdk": 36, "props": <String, String>{}};
    await setAppLang(lang);
  }

  Future<void> _drive() async {
    String two(int v) => v.toString().padLeft(2, "0");
    await init();

    // ---- first run ----
    await tester.pumpWidget(RepaintBoundary(key: rootKey, child: const app.App()));
    await wait(3);
    await mark("first_run");
    check(find.byType(PermissionExplainer).evaluate().isNotEmpty, "the permission step is not explained");
    check(find.byType(ConnectScreenConnected).evaluate().isEmpty, "the connected screen before anything is set up");
    hasNot(t("Sending location to your apps"));
    await tap(find.widgetWithText(FilledButton, t("Allow")), "Allow");
    check(fp.permissionsAsked, "Allow did not ask Android for the permissions");
    fp.permissionsMissing = [];
    await wait(3);
    await mark("permissions_granted");
    check(find.byType(PermissionExplainer).evaluate().isEmpty, "the permission step stays after it was granted");

    // ---- the receiver ----
    await tap(find.widgetWithText(FilledButton, t("Choose")), "Choose");
    await mark("picker");
    has(r22aReceiver);
    await tap(find.text(r22aReceiver), "the paired receiver");
    await wait(3);
    await mark("receiver_chosen");
    check(app.prefService.get("target_bdaddr") == _addr, "the picked receiver was not stored");
    hasNot(_addr, "(a full Bluetooth address)");

    // ---- the mock location guide ----
    await tap(find.text(t("Show me how")), "the guide");
    await mark("guide");
    fp.devOptions = true;
    fp.mockApp = true;
    await wait(3);
    await mark("guide_done");
    await home();
    await wait(3);
    await mark("ready");
    final connectLabel = t("Connect to {name}", {"name": r22aReceiver});
    has(connectLabel);
    hasNot(t("Show me how"), "after the mock location app was set");

    // ---- connect ----
    await tap(find.text(connectLabel), "Connect");
    await mark("connecting");
    check(fp.connectCalls == 1, "Connect started ${fp.connectCalls} connects");
    check(fp.lastConnectArgs?["bdaddr"] == _addr, "Connect did not name the chosen receiver");
    has(t("Connecting to {name}...", {"name": r22aReceiver}));
    fp.connecting = false;
    fp.btConnected = true;
    fp.ntripStatusExtra = {"session_on": false};
    fp.sessionInfo = {"reconnect_secs": 15, "recording": false, "rec_paused": false, "source": "bt"};
    await wait(3);
    await mark("connected_waiting");
    has(t("Waiting for data from the receiver"));
    has(t("Connected to {name}", {"name": r22aReceiver}));
    for (final en in ["Fix", "Accuracy", "Satellites used", "Speed", "Altitude (sea level)", "HDOP", "Latitude", "Longitude"]) {
      check(val(en) == "-", "\"$en\" shows \"${val(en)}\" before any data");
    }
    hasNot(t("Corrections: not set up - choose a caster and stream in Settings"), "with corrections off");
    has(t("Not recording"));

    // ---- 5 minutes at 1 Hz, moving ----
    await run(3);
    await mark("first_fix");
    checkSending(simT - 1);
    final tripStart = simT - 3;
    await run(297);
    await mark("moving_5min");
    checkSending(simT - 1);
    // the trip: 5 min of session, all of it moving, a distance near speed x time
    same("Session time", "04:59");
    var dist = 0.0;
    for (var s = tripStart + 1; s < simT; s++) {
      final a = truthAt(s - 1), b = truthAt(s);
      dist += const Distance().as(LengthUnit.Meter, LatLng(a.lat, a.lon), LatLng(b.lat, b.lon));
    }
    final shownKm = double.tryParse(val("Distance")) ?? -1;
    final unit = tester.widget<Readout>(find.ancestor(of: find.text(t("Distance")), matching: find.byType(Readout)).first).unit;
    final shownM = unit == "km" ? shownKm * 1000 : shownKm;
    check((shownM - dist).abs() < dist * 0.5 && shownM > 500, "Trip distance $shownM m ($unit) after $dist m between the positions");
    check(val("Maximum speed") != "-", "no maximum speed after 5 min moving");
    // details: the receiver's own rows
    await expand("Receiver details");
    await run(1);
    await mark("receiver_details");
    check(detailDim("Satellites used") == false && detailDim("Speed (km/h)") == false, "a live Receiver details row is dimmed");
    final r = truthAt(simT - 1);
    same("GPS", "${r.nSats - r.nSats ~/ 3}");
    same("GLONASS", "${r.nSats ~/ 3}");
    check(val("Time from GNSS") == tsToDateTimeStr(t0 + ((simT - 1) * 1000).round()), "Time from GNSS shows \"${val("Time from GNSS")}\"");
    check(val("Update rate (Hz)") == "1.00", "Update rate shows \"${val("Update rate (Hz)")}\"");
    await expand("Receiver details");
    await expand("Sent to Android (advanced)");
    await run(1);
    await mark("sent_to_android");
    for (final en in ["Sent: time", "Sent: lat (deg)", "Sent: lon (deg)", "Sent: accuracy (m)", "System Time at Mock"]) {
      check(val(en) != t("Not sent") && val(en) != t("No data"), "\"$en\" shows \"${val(en)}\" while sending");
    }
    same("Sent: lat (deg)", truthAt(simT - 1).lat.toStringAsFixed(7));

    // ---- a tunnel: the receiver loses its fix (void RMC, no satellites) ----
    await top();
    await run(8, valid: false);
    await mark("tunnel_no_fix");
    has(t("Receiver has no fix - nothing is sent"));
    hasNot(t("Sending location to your apps"), "over a void RMC");
    hasNot(t("Last position sent just now"), "over a void RMC");
    check(val("Fix") == t("No fix"), "Fix tile shows \"${val("Fix")}\" over a void RMC");
    check(tile("Satellites used").dim, "the last fix's tiles are not dimmed while there is no fix");
    has(t("Last known"), "over the last position");
    for (final en in ["Sent: time", "Sent: lat (deg)"]) {
      // still the last one sent, with its own time: not a fresh send
      check(val(en) != t("No data"), "\"$en\" lost");
    }
    await mark("tunnel_no_fix_rows");
    await expand("Sent to Android (advanced)");
    await expand("Receiver details");
    await run(1, valid: false);
    same("GPS", "0");
    same("GLONASS", "0");
    await mark("tunnel_no_fix_details");
    // R22-A2: the count, speed and bearing rows come only with a usable fix: the last fix's
    // values beside "Fix status Invalid" and GPS 0 are shown as old, like the tiles
    for (final en in ["Satellites used", "Speed (km/h)", "GNSS bearing (deg)"]) {
      check(detailDim(en) == true, "Receiver details \"$en\" shows the last fix's ${detailText(en)?.data} as a current value while there is no fix");
    }
    check(detailDim("HDOP") == false, "a row the receiver still sends is dimmed");
    await expand("Receiver details");

    // ---- 60 s of no data at all ----
    final before = epoch();
    simT += 1;
    fp.send(before);
    await wait(1);
    // the same, one minute later: that last position is now 60 s old and nothing came since
    fp.send(epoch(sentAgoMs: 60000)..["sats"] = null);
    simT += 60;
    satsAtMs -= 60000;
    await tester.pump();
    rateAtMs -= 60000;
    await wait(3);
    await top();
    await mark("tunnel_no_data_60s");
    has(t("No new position from the receiver"));
    check([for (var a = 58; a <= 68; a++) t("Last position sent {ageSecs} s ago", {"ageSecs": a})].any((x) => find.text(x).evaluate().isNotEmpty),
        "no \"Last position sent about 60 s ago\" line");
    // R22-A1: a rate is over the last 5 s; nothing came for a minute
    hasNot("1.0 Hz", "as the rate, 60 s after the last data");
    hasNot("482 B/s", "as the data rate, 60 s after the last data");
    hasNot(t("Sending location to your apps"), "60 s after the last data");
    hasNot(t("Last position sent just now"), "60 s after the last data");
    check(tile("Speed").dim && tile("Fix").dim, "tiles not dimmed 60 s after the last data");
    has(t("Last known"));
    has(t("Last known: no satellite data for over {satsStaleSecs} s", {"satsStaleSecs": satsStaleSecs}));

    // ---- data back ----
    await run(12);
    await mark("data_back");
    checkSending(simT - 1);
    hasNot(t("No new position from the receiver"));
    check(!tile("Speed").dim, "tiles dimmed after data came back");

    // ---- the link is lost, auto-reconnect ----
    final lostAt = DateTime.now().millisecondsSinceEpoch;
    fp.btConnected = false;
    fp.autoReconnecting = true;
    fp.alarmStatusMap = {"active": <Object?>[], "silenced": false};
    await wait(5);
    await mark("link_lost");
    check(find.byType(ConnectScreenConnecting).evaluate().isNotEmpty, "not on the Connecting screen after the link was lost");
    has(t("Connecting to {name}...", {"name": r22aReceiver}));
    has(trFrom("Link lost. Trying again every 15 seconds."));
    hasNot(t("Sending location to your apps"), "with the link lost");
    check(find.byTooltip(t("Disconnect")).evaluate().isNotEmpty || find.text(t("Cancel")).evaluate().isNotEmpty, "no way to stop while reconnecting");
    simT += 20;
    fp.autoReconnecting = false;
    fp.btConnected = true;
    await wait(3);
    await mark("reconnected_before_fix");
    check(find.byType(ConnectScreenConnected).evaluate().isNotEmpty, "not on the Connected screen after the link came back");
    hasNot(t("Sending location to your apps"), "before the first position of the new link");
    hasNot(t("Last position sent just now"), "before the first position of the new link");
    await run(3);
    await mark("reconnected");
    checkSending(simT - 1);
    check(DateTime.now().millisecondsSinceEpoch >= lostAt, "clock");

    // ---- corrections switched on in Settings while connected ----
    for (final e in {"use_ntrip": true, "disable_ntrip": false, "ntrip_host": "caster.example.org", "ntrip_port": "2101", "ntrip_mountpoint": "TOKYO1", "ntrip_user": "me", "ntrip_pass": "secret"}.entries) {
      await app.prefService.set(e.key, e.value);
    }
    await app.prefService.remove(profilesKey);
    await app.prefService.remove(activeKey);
    await ensureProfiles(app.prefService);
    await menu("Settings"); // the settings page is read, then left
    await mark("settings");
    await home();
    await run(2);
    await tester.ensureVisible(find.byKey(sectionKeys["corrections"]!));
    await run(1);
    await mark("corrections_set_while_connected");
    check(find.byKey(const ValueKey("corrections_settings_differ")).evaluate().isNotEmpty,
        "corrections were set up after Connect: nothing says they apply from the next connection");
    hasNot(t("Connected, waiting for data"));
    await top();

    // ---- Disconnect, Connect: corrections start ----
    fp.sessionInfo = null;
    await tap(find.widgetWithText(OutlinedButton, t("Disconnect")), "Disconnect");
    await wait(3);
    await mark("disconnected_1");
    check(find.byType(ConnectScreenConnected).evaluate().isEmpty, "the Connected screen after Disconnect");
    hasNot(t("Sending location to your apps"), "after Disconnect");
    check(lastEnd.value.$1.isEmpty, "the person's own Disconnect is shown as an end reason: ${lastEnd.value.$1}");
    simT += 30;
    await tap(find.text(connectLabel), "Connect again");
    js.reset();
    fp.connecting = false;
    fp.btConnected = true;
    fp.ntripConnected = false;
    fp.ntripStatusExtra = {"session_on": true, "type": "ntrip", "host": "caster.example.org", "port": 2101, "mount": "TOKYO1", "tls": false};
    fp.sessionInfo = {"reconnect_secs": 15, "recording": false, "rec_paused": false, "source": "bt"};
    await wait(3);
    await mark("connected_2_waiting");
    // a new session: nothing of the first one
    has(t("Waiting for data from the receiver"));
    for (final en in ["Fix", "Accuracy", "Satellites used", "Speed", "Altitude (sea level)", "HDOP", "Latitude", "Longitude"]) {
      check(val(en) == "-", "\"$en\" shows \"${val(en)}\" of the session before");
    }
    check(val("Distance") == "0" || val("Distance") == "0.0" || val("Distance") == "-", "Trip distance \"${val("Distance")}\" of the session before");
    has(t("Corrections: not connected yet"));
    await run(3);
    fp.ntripConnected = true;
    fp.ntripCount = 12;
    fp.ntripStatusExtra = {...fp.ntripStatusExtra, "bytes": 5100, "rate_bps": 612, "up_s": 8, "last_data_s": 0, "types": {"1005": 1, "1077": 8, "1087": 8}};
    await wait(3);
    await run(1);
    await mark("corrections_flowing");
    checkSending(simT - 1);
    hasNot(t("Corrections: not connected yet"), "with the stream up");
    await tester.ensureVisible(find.byKey(sectionKeys["corrections"]!));
    await tester.pump();
    await mark("corrections_section");
    same("State", t("Connected, {packets} packets received", {"packets": 12}));
    same("Caster", "caster.example.org:2101");
    same("Stream", "TOKYO1");
    check(find.byKey(const ValueKey("corrections_settings_differ")).evaluate().isEmpty, "the settings are this session's, yet said to differ");
    hasNot("secret", "(the caster password)");
    await top();

    // ---- Record, Pause, Resume, Stop ----
    await tester.ensureVisible(find.byType(RecordingCard));
    await tester.pump();
    has(t("Not recording"));
    await tap(find.widgetWithText(FilledButton, t("Record")), "Record");
    check(fp.rxLogOn == true, "Record did not reach the service");
    check(app.prefService.get("log_bt_rx") == true, "Record did not store the switch");
    final recStartT = simT.round();
    final ts = DateTime.fromMillisecondsSinceEpoch(t0 + recStartT * 1000);
    recStamp = "${ts.year}-${two(ts.month)}-${two(ts.day)}_${two(ts.hour)}-${two(ts.minute)}-${two(ts.second)}";
    recBytes = 96;
    _files(recStamp!, 1, recStartT);
    fp.sessionInfo = {...?fp.sessionInfo, "recording": true, "rec_files": ["${recStamp}_rx.txt", "${recStamp}_location.csv", "${recStamp}_track.gpx"]};
    await run(20);
    await mark("recording");
    has(t("Recording"));
    hasNot(t("Not recording"), "while recording");
    checkSending(simT - 1);
    await tap(find.widgetWithText(OutlinedButton, t("Pause")), "Pause");
    check(fp.recPaused == true, "Pause did not reach the service");
    recPaused = true;
    fp.sessionInfo = {...?fp.sessionInfo, "rec_paused": true};
    final pausedBytes = recBytes;
    await run(5);
    await mark("recording_paused");
    has(t("Recording paused"));
    check(recBytes == pausedBytes, "the fake wrote while paused");
    checkSending(simT - 1); // a paused recording does not pause the sending
    await tap(find.widgetWithText(OutlinedButton, t("Resume")), "Resume");
    check(fp.recPaused == false, "Resume did not reach the service");
    recPaused = false;
    fp.sessionInfo = {...?fp.sessionInfo, "rec_paused": false};
    await run(10);
    await mark("recording_resumed");
    hasNot(t("Recording paused"), "after Resume");
    has(t("Recording"));
    final recEndT = simT.round();
    await tap(find.widgetWithText(OutlinedButton, t("Stop")), "Stop");
    check(fp.rxLogOn == false, "Stop did not reach the service");
    final stamp = recStamp!;
    _files(stamp, recEndT - recStartT, recStartT);
    recStamp = null;
    fp.sessionInfo = {"reconnect_secs": 15, "recording": false, "rec_paused": false, "source": "bt"};
    await run(3);
    await mark("recording_stopped");
    has(t("Not recording"));
    checkSending(simT - 1);

    // ---- the app in the background for a while, then back ----
    await top();
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
    fp.bound = false; // a stopped activity gets no events
    await run(6);
    simT += 54; // a minute away; the receiver went on
    tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    fp.bound = true;
    await run(3);
    await mark("app_resumed");
    checkSending(simT - 1);
    check(connectState.value == ConnectState.Connected, "not Connected after the app came back");

    // ---- Disconnect ----
    fp.sessionInfo = null;
    fp.ntripConnected = false;
    fp.ntripStatusExtra = {};
    await tap(find.byTooltip(t("Disconnect")), "Disconnect (app bar)");
    await wait(3);
    await mark("disconnected");
    check(fp.disconnectCalls == 2, "Disconnect reached the service ${fp.disconnectCalls} times");
    check(find.byType(ConnectScreenConnected).evaluate().isEmpty, "the Connected screen after Disconnect");
    hasNot(t("Sending location to your apps"), "after Disconnect");
    has(connectLabel);
    check(find.byType(AlarmRow).evaluate().isEmpty || find.byKey(const ValueKey('alarm_row')).evaluate().isEmpty, "an alarm after the person's own Disconnect");

    // ---- Recorded files, share as GPX ----
    await menu("Recorded files");
    await pumpUntilFound(tester, find.byType(PopupMenuButton<String>));
    await mark("recorded_files");
    has("${stamp}_location.csv".split("_").first, "(the recording's date in its name)");
    hasNot(t("recording now"), "after Disconnect");
    final csvMenu = find.byKey(ValueKey("rec_menu_${stamp}_location.csv"));
    await scrollTo(tester, csvMenu, scrollable: find.byType(Scrollable).last);
    await tap(csvMenu, "the recording's menu");
    await mark("recorded_files_menu");
    await tap(find.text(t("Share")).last, "Share");
    await mark("share_formats");
    shared.clear();
    if (await tap(find.text("GPX 1.1"), "GPX 1.1")) {
      await settleIo(tester, 30);
      await wait(1);
      await mark("shared_gpx");
      check(shared.isNotEmpty, "sharing as GPX reached no share sheet");
      final made = Directory(tmp.path).listSync(recursive: true).whereType<File>().where((f) => f.path.endsWith(".gpx") && !f.path.endsWith("_track.gpx")).toList();
      final args = shared.isEmpty ? "" : jsonEncode(shared.last.arguments.toString());
      check(args.contains(".gpx"), "the shared file is not a .gpx: $args");
      if (made.isNotEmpty) {
        final text = made.first.readAsStringSync();
        final pts = "<trkpt".allMatches(text).length;
        check(pts == recEndT - recStartT, "the shared GPX has $pts points of ${recEndT - recStartT} recorded");
        check(!text.contains("1970-"), "a 1970 time in the shared GPX");
      }
      await wait(5);
    }

    // ---- the Log page, send the log ----
    await menu("Log");
    await wait(2);
    await mark("log");
    shared.clear();
    await tap(find.text(t("Report")), "Report");
    await mark("log_report_sheet");
    if (await tap(find.text(t("Send the log file")), "Send the log file")) {
      await settleIo(tester, 30);
      await wait(1);
      await mark("log_sent");
      final args = shared.isEmpty ? "" : shared.last.arguments.toString();
      check(args.contains(".txt.gz"), "the log was not shared as a .txt.gz: $args");
    }
    // nothing personal in the trace of the whole trip
    final trace = fp.traceFile!.readAsStringSync();
    for (final secret in [_addr, "caster.example.org", "TOKYO1", "secret", truthAt(1100).lat.toStringAsFixed(4)]) {
      check(!trace.contains(secret), "the trace holds \"$secret\"");
    }
    await home();
    await mark("end");
  }
}

final rootKey = GlobalKey();
