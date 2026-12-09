// Review round R23-A: the R22-A road trip's connected part again, once per kind of receiver
// the app's users have, through the real App over the fake Java side. The events have the
// shape the Rust parser and the service give for each receiver (R22-B: GST and the GGA age
// are in every state of a 10 Hz RMC; an old GP-only receiver counts GLONASS by PRN from its
// second $GPGSA; a GGA-only receiver gets the service's counts-only event).
//
// Clock: as r22a_drive.dart - the app reads the real clock, so "4 s after the last position"
// is an event stamped 4 s back, followed by the app's own 2 s tick.
import 'dart:math';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/mock_options_logic.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'fake_platform.dart';
import 'r22a_drive.dart';

const r23aVariants = ["ten_hz_gst", "gga_only", "nmea23_two_gpgsa", "slow_5s", "send_off", "lang_switch"];

/// The headline and tiles of a fix that is arriving (sent, or shown here only).
void _liveFix(R22aDrive d, String why) {
  for (final en in ["Fix", "Accuracy", "Satellites used", "Speed", "Altitude (sea level)", "HDOP", "Latitude", "Longitude"]) {
    d.check(d.val(en) != "-", "\"$en\" shows \"-\" $why");
  }
  d.check(!d.tile("Satellites used").dim && !d.tile("Fix").dim, "tiles drawn as old $why");
  d.hasNot(d.t("Last known"), why);
}

/// Setup done by a person who has used the app before: receiver chosen, mock app set, Connect.
Future<void> _connect(R22aDrive d, {Map<String, Object> prefs = const {}}) async {
  final tester = d.tester;
  await d.init();
  await app.prefService.set("target_bdaddr", r22aAddr);
  for (final e in prefs.entries) {
    await app.prefService.set(e.key, e.value);
  }
  d.fp.permissionsMissing = [];
  d.fp.mockApp = true;
  d.fp.devOptions = true;
  await tester.pumpWidget(RepaintBoundary(key: rootKey, child: const app.App()));
  await d.wait(3);
  await d.mark("ready");
  await d.tap(find.text(d.t("Connect to {name}", {"name": r22aReceiver})), "Connect");
  d.check(d.fp.connectCalls == 1, "Connect started ${d.fp.connectCalls} connects");
  d.fp.connecting = false;
  d.fp.btConnected = true;
  d.fp.ntripStatusExtra = {"session_on": false};
  d.fp.sessionInfo = {"reconnect_secs": 15, "recording": false, "rec_paused": false, "source": "bt"};
  await d.wait(3);
  await d.mark("connected_waiting");
  d.has(d.t("Waiting for data from the receiver"));
  d.check(find.byType(ConnectScreenConnected).evaluate().isNotEmpty, "not on the Connected screen");
}

Future<void> _expand(R22aDrive d, String en) async {
  await d.expand(en);
  await d.tester.pump();
}

// ---- (a) 10 Hz RMC, GGA / GST / GSA at 1 Hz, DGNSS ----

const _gstLat = 1.7, _gstLon = 1.3, _gstAlt = 2.2;

Map<String, Object?> _tenHzEvent(R22aDrive d, int i) {
  final ev = d.epoch();
  final now = ev["lat_ts"];
  // the 1 Hz sentences: their values are in every state (R22-B), their stamps move once a second
  final sec = i ~/ 10;
  ev["GN_GGA_count"] = sec + 1;
  ev["GN_GSA_count"] = 2 * (sec + 1);
  ev["GN_GST_count"] = sec + 1;
  ev["GN_RMC_count"] = i + 1;
  for (final (k, v) in <(String, Object)>[("gst_rms", 1.8), ("gst_lat_sd", _gstLat), ("gst_lon_sd", _gstLon), ("gst_alt_sd", _gstAlt), ("diff_age_s", 1.2), ("diff_station", 120)]) {
    ev[k] = v;
    ev["ANY_$k"] = v;
    ev["${k}_count"] = sec + 1;
    ev["${k}_ts"] = now;
  }
  for (final k in ["GN_fix_quality", "ANY_fix_quality"]) {
    ev[k] = "DGps";
  }
  // status_readouts.pick: the receiver's own estimate first
  final h = sqrt(_gstLat * _gstLat + _gstLon * _gstLon);
  ev["accuracy_h_m"] = h;
  ev["accuracy_h_src"] = "GST";
  ev["accuracy_v_m"] = _gstAlt;
  ev["accuracy_v_src"] = "GST";
  ev["accuracy_3d_m"] = sqrt(h * h + _gstAlt * _gstAlt);
  ev["accuracy"] = f32(h);
  ev["mock_location_set_accuracy"] = f32(h);
  ev["mock_location_set_vaccuracy"] = f32(_gstAlt);
  ev["rx_rate_hz"] = 10.0;
  ev["rx_bytes_per_s"] = 2890.0;
  return ev;
}

Future<void> _tenHz(R22aDrive d) async {
  await _connect(d);
  await _expand(d, "Receiver details");
  await _expand(d, "Sent to Android (advanced)");
  final h = sqrt(_gstLat * _gstLat + _gstLon * _gstLon);
  // 12 s at 10 Hz: every state of every second is looked at, over six of the app's 2 s ticks
  for (var i = 0; i < 120; i++) {
    d.fp.send(_tenHzEvent(d, i));
    d.simT += 0.1;
    await d.tester.pump(const Duration(milliseconds: 100));
    if (i < 3) {
      continue;
    }
    d.step = "ten_hz_event_$i";
    d.same("Accuracy from", "GST");
    d.same("Accuracy H", h.toStringAsFixed(2));
    d.same("Accuracy V", _gstAlt.toStringAsFixed(2));
    d.same("Accuracy", h.toStringAsFixed(1));
    d.check(d.val("Fix") == d.t("DGNSS"), "Fix tile shows \"${d.val("Fix")}\"");
    d.has("10.0 Hz");
    d.has("2890 B/s");
    d.same("Correction age (s)", "1.20");
    d.same("Reference station", "120");
    d.same("GST RMS (m)", "1.80");
    d.same("Update rate (Hz)", "10.00");
    d.has(d.t("Sending location to your apps"));
    d.has(d.t("Last position sent just now"));
    _liveFix(d, "at 10 Hz");
    if (d.problems.length > 20) {
      break;
    }
  }
  await d.mark("ten_hz");
  d.same("GGA count", "12");
  d.same("RMC count", "120");
}

// ---- (b) GGA only: the service's counts-only event once a second ----

Future<void> _ggaOnly(R22aDrive d) async {
  await _connect(d);
  await _expand(d, "Sent to Android (advanced)");
  for (var n = 4; n < 24; n++) {
    // gga_only_due: after 11 s without RMC from the link start (two RMC intervals and a second once the interval is known), at most one a second
    d.fp.send({"GP_GGA_count": n, "gga_only": true});
    await d.tester.pump(const Duration(milliseconds: 500));
    await d.tester.pump(const Duration(milliseconds: 500));
    d.step = "gga_only_$n";
    d.has(d.t("The receiver sends no RMC sentence - nothing is sent"));
    d.hasNot(d.t("Sending location to your apps"), "without RMC");
    d.hasNot(d.t("Waiting for data from the receiver"), "while GGA arrives");
    for (final en in ["Fix", "Accuracy", "Satellites used", "Speed", "Altitude (sea level)", "HDOP", "Latitude", "Longitude"]) {
      d.check(d.val(en) == "-", "\"$en\" shows \"${d.val(en)}\" from a receiver that sent no position event");
    }
    d.same("GGA count", "$n");
    if (d.problems.length > 20) {
      break;
    }
  }
  await d.mark("gga_only");
  d.hasNot(d.t("Last known"), "with nothing ever known");
  // the receiver goes silent: the verdict is about data that no longer arrives
  final at = DateTime.now().millisecondsSinceEpoch;
  mockStatusTick(at + noRmcStaleMs + 1000);
  await d.tester.pump();
  await d.mark("gga_only_then_silent");
  d.has(d.t("Waiting for data from the receiver"));
  d.hasNot(d.t("The receiver sends no RMC sentence - nothing is sent"), "after the GGA stopped");
}

// ---- (c) NMEA 2.3, GP talker only, GLONASS in a second $GPGSA, no GST ----

Map<String, Object?> _nmea23Event(R22aDrive d, {bool valid = true}) {
  d.js.voidCarriesPosition = false; // "$GPRMC,hhmmss,V,,,,,,,ddmmyy,,,N": empty fields
  final src = d.epoch(valid: valid);
  final ev = <String, Object?>{};
  for (final e in src.entries) {
    if (e.key.startsWith("GA_") || e.key.startsWith("GB_")) {
      continue;
    }
    ev[e.key.startsWith("GN_") ? "GP_${e.key.substring(3)}" : e.key] = e.value;
  }
  final r = truthAt(d.simT);
  final gl = valid ? r.nSats ~/ 3 : 0, gp = valid ? r.nSats - gl : 0;
  ev["GP_n_sats_used"] = gp;
  // an old receiver's empty second $GPGSA leaves the GLONASS count (R21-B, known)
  ev["GL_n_sats_used"] = valid ? gl : src["GL_n_sats_used"];
  if (valid) {
    // a sats list and the talker's position with every RMC (its GSV cycle is one second)
    ev["sats"] = [
      for (var k = 0; k < gp; k++) {"sys": "GP", "prn": 3 + 2 * k, "el": 40.0, "az": (k * 61) % 360 * 1.0, "cn0": 30.0 + k, "used": true},
      for (var k = 0; k < gl; k++) {"sys": "GL", "prn": 68 + 2 * k, "el": 17.0, "az": (k * 97) % 360 * 1.0, "cn0": 28.0 + k, "used": true},
    ];
    ev["pos_by_sys"] = {
      "GP": [r.lat, r.lon]
    };
  } else {
    ev.remove("sats");
    ev.remove("pos_by_sys");
    for (final k in ["alt", "geoidal_height", "ellipsoidal_height", "hdop", "pdop", "vdop", "speed_over_ground", "true_course", "lat", "lon"]) {
      ev[k] = null;
      ev["ANY_$k"] = null;
    }
  }
  return ev;
}

Future<void> _nmea23(R22aDrive d) async {
  await _connect(d);
  await _expand(d, "Receiver details");
  await _expand(d, "Sent to Android (advanced)");
  for (var i = 0; i < 10; i++) {
    d.fp.send(_nmea23Event(d));
    d.simT += 1;
    await d.tester.pump(const Duration(milliseconds: 500));
    await d.tester.pump(const Duration(milliseconds: 500));
    if (i < 2) {
      continue;
    }
    d.step = "nmea23_$i";
    final r = truthAt(d.simT - 1);
    d.checkSending(d.simT - 1);
    d.same("Accuracy from", "DOP x CEP");
    d.same("GPS", "${r.nSats - r.nSats ~/ 3}");
    d.same("GLONASS", "${r.nSats ~/ 3}");
    d.same("GGA count", "${i + 1}");
    d.same("RMC count", "${i + 1}");
    d.check(posBySys.value.keys.join(",") == "GP", "positions by system: ${posBySys.value.keys.join(",")}");
    d.check(satsInView.value.length == r.nSats, "${satsInView.value.length} satellites in the list of ${r.nSats}");
  }
  await d.mark("nmea23_moving");
  // a tunnel: void RMC with empty fields
  for (var i = 0; i < 6; i++) {
    d.fp.send(_nmea23Event(d, valid: false));
    d.simT += 1;
    await d.tester.pump(const Duration(milliseconds: 500));
    await d.tester.pump(const Duration(milliseconds: 500));
  }
  await d.mark("nmea23_no_fix");
  d.has(d.t("Receiver has no fix - nothing is sent"));
  d.hasNot(d.t("Sending location to your apps"), "over a void RMC");
  d.check(d.val("Fix") == d.t("No fix"), "Fix tile shows \"${d.val("Fix")}\" over a void RMC");
  d.check(d.tile("Satellites used").dim, "the last fix's tiles are not dimmed while there is no fix");
  d.same("GPS", "0");
  d.check(posBySys.value.isEmpty, "a per-system position is kept while the receiver has no fix");
  for (final en in ["Satellites used", "Speed (km/h)"]) {
    d.check(d.detailDim(en) == true, "Receiver details \"$en\" is shown as a current value while there is no fix");
  }
  // out again
  for (var i = 0; i < 4; i++) {
    d.fp.send(_nmea23Event(d));
    d.simT += 1;
    await d.tester.pump(const Duration(milliseconds: 500));
    await d.tester.pump(const Duration(milliseconds: 500));
  }
  await d.mark("nmea23_fix_back");
  d.checkSending(d.simT - 1);
  d.same("Accuracy from", "DOP x CEP");
}

// ---- (d) one fix every 5 s ----

Map<String, Object?> _slowEvent(R22aDrive d, {int sentAgoMs = 0}) {
  final ev = d.epoch(sentAgoMs: sentAgoMs);
  ev["rx_rate_hz"] = 0.2; // status_readouts.rate_hz at a 5 s rhythm (R23-A2)
  ev["rx_bytes_per_s"] = 96.0;
  return ev;
}

Future<void> _slow(R22aDrive d) async {
  await _connect(d);
  // the first three fixes, 5 s apart, each as it arrives
  for (var i = 0; i < 3; i++) {
    d.fp.send(_slowEvent(d, sentAgoMs: (2 - i) * 5000));
    d.simT += 5;
    await d.tester.pump(const Duration(milliseconds: 100));
  }
  await d.mark("slow_fix_arrived");
  d.checkSending(d.simT - 5);
  d.has("0.2 Hz");
  // the same receiver between two fixes: the last one came 2 s, then 4 s ago; the next is due at 5 s
  for (final ago in [2000, 4000, 4900]) {
    // its last three fixes as they came (the phone's clock is real: stamped back)
    for (final back in [10000, 5000, 0]) {
      d.fp.send(_slowEvent(d, sentAgoMs: ago + back));
      d.simT += 5;
    }
    await d.wait(2); // the app's own tick
    await d.mark("slow_${ago}ms_after_a_fix");
    final why = "${ago / 1000} s after a fix of a receiver that sends one every 5 s";
    d.has(d.t("Sending location to your apps"), why);
    d.hasNot(d.t("No new position from the receiver"), why);
    _liveFix(d, why);
    d.has("0.2 Hz", why);
    d.check(positionIsLiveForTest(), "the map's marker is drawn as a last known position $why");
  }
  // the receiver really stops: two missed fixes and a second
  for (final back in [22000, 17000, 12000]) {
    d.fp.send(_slowEvent(d, sentAgoMs: back));
  }
  await d.wait(2);
  await d.mark("slow_stopped");
  d.has(d.t("No new position from the receiver"), "12 s after the last fix of a 5 s receiver");
  d.hasNot(d.t("Sending location to your apps"), "12 s after the last fix of a 5 s receiver");
  d.check(d.tile("Fix").dim, "tiles not dimmed 12 s after the last fix of a 5 s receiver");
  // a 1 Hz receiver keeps the 3 s rule
  for (var i = 0; i < 3; i++) {
    d.fp.send(d.epoch(sentAgoMs: (2 - i) * 1000 + 4000));
    d.simT += 1;
  }
  await d.wait(2);
  await d.mark("one_hz_stopped_4s");
  d.has(d.t("No new position from the receiver"), "4 s after the last fix of a 1 Hz receiver");
}

bool positionIsLiveForTest() => !const {SendState.stale, SendState.noFix, SendState.notSent, SendState.noRmc}.contains(sendStateNotifier.value.$1);

// ---- (e) "Send positions to Android" off for the whole trip ----

Map<String, Object?> _offEvent(R22aDrive d, {bool valid = true}) {
  final ev = d.epoch(valid: valid);
  if (valid) {
    // setMock with mo.send false: stamped, nothing set
    ev["mock_location_set_ts"] = 0;
    ev["mock_send_off"] = true;
    ev.remove("intent_pos_broadcast_ts");
  }
  return ev;
}

Future<void> _sendOff(R22aDrive d) async {
  const sentWords = ["Sending location to your apps", "Last position sent just now", "No new position from the receiver"];
  await _connect(d, prefs: {prefMockSend: false});
  d.check(d.fp.lastConnectArgs?[prefMockSend] == false, "Connect did not carry the send switch: ${d.fp.lastConnectArgs?[prefMockSend]}");
  d.fp.sessionInfo = {...?d.fp.sessionInfo, "mock": {prefMockSend: false}};
  Future<void> run(int n, {bool valid = true}) async {
    for (var i = 0; i < n; i++) {
      d.fp.send(_offEvent(d, valid: valid));
      d.simT += 1;
      await d.tester.pump(const Duration(milliseconds: 500));
      await d.tester.pump(const Duration(milliseconds: 500));
      d.step = "send_off_${valid ? "fix" : "void"}_$i";
      for (final en in sentWords) {
        d.hasNot(d.t(en), "with \"Send positions to Android\" off");
      }
    }
  }

  await run(12);
  await d.mark("send_off_fix");
  d.has(d.t("Not sending to Android - turned off in Settings"));
  _liveFix(d, "with sending off");
  final r = truthAt(d.simT - 1);
  d.same("Latitude", r.lat.abs().toStringAsFixed(7));
  d.same("Satellites used", "${r.nSats}");
  d.hasNot(d.t("Check that your map app follows"), "with sending off");
  await _expand(d, "Sent to Android (advanced)");
  await run(1);
  for (final en in ["Sent: time", "Sent: lat (deg)", "Sent: lon (deg)", "Sent: accuracy (m)", "System Time at Mock"]) {
    d.same(en, d.t("Not sent"));
  }
  await d.mark("send_off_sent_rows");
  await _expand(d, "Sent to Android (advanced)");
  await d.top();
  await run(6, valid: false);
  await d.mark("send_off_no_fix");
  d.has(d.t("Receiver has no fix - nothing is sent"));
  d.check(d.tile("Satellites used").dim, "the last fix's tiles are not dimmed while there is no fix");
  await run(4);
  await d.mark("send_off_fix_back");
  d.has(d.t("Not sending to Android - turned off in Settings"));
  _liveFix(d, "with sending off, after the tunnel");
  // Disconnect: the idle screen does not promise positions to other apps
  d.fp.sessionInfo = null;
  await d.tap(find.byTooltip(d.t("Disconnect")), "Disconnect");
  await d.wait(3);
  await d.mark("send_off_disconnected");
  d.check(find.byType(ConnectScreenConnected).evaluate().isEmpty, "the Connected screen after Disconnect");
  d.hasNot(d.t("Other apps get a position only while this app is connected"), "with sending off");
}

// ---- (f) the language changed while connected ----

/// English texts on screen that have a Japanese entry of their own.
List<String> _leftInEnglish(WidgetTester tester) => [
      for (final s in screenTexts(tester))
        if (jaText[s] != null && jaText[s] != s && !_rawWords.contains(s)) s
    ];

/// Receiver details show the parser's own words (UX3).
const _rawWords = {"Autonomous", "Invalid"};

Future<void> _langSwitch(R22aDrive d) async {
  const head = "Sending location to your apps";
  final other = d.lang == langJa ? langEn : langJa;
  await _connect(d);
  // the first language's texts, for "nothing of it is left"
  final first = {for (final en in [head, "Receiver has no fix - nothing is sent", "At a glance", "Satellites used", "Disconnect", "Receiver details", "No fix"]) en: d.t(en)};
  List<String> left() => [
        for (final e in first.entries)
          if (d.t(e.key) != e.value && d.onScreen(e.value)) e.value
      ];
  await d.run(5);
  await _expand(d, "Receiver details");
  await d.run(1);
  await d.mark("lang_first");
  d.checkSending(d.simT - 1);
  // Settings > Look > Language, while the session runs
  await setAppLang(other);
  await d.tester.pump();
  await d.mark("lang_other_at_once");
  d.check(d.t(head) != first[head], "premise: the headline differs between the languages");
  d.check(left().isEmpty, "left in the old language right after the change: ${left().join(" | ")}");
  if (other == langJa) {
    d.check(_leftInEnglish(d.tester).isEmpty, "left in English right after the change: ${_leftInEnglish(d.tester).take(8).join(" | ")}");
  }
  d.checkSending(d.simT - 1);
  await d.run(4);
  await d.mark("lang_other_running");
  d.checkSending(d.simT - 1);
  d.check(left().isEmpty, "left in the old language: ${left().join(" | ")}");
  d.check(d.fp.connectCalls == 1 && d.fp.disconnectCalls == 0, "the language change touched the session");
  // a tunnel in the other language, and back to the first in it
  await d.run(4, valid: false);
  await d.mark("lang_other_no_fix");
  d.has(d.t("Receiver has no fix - nothing is sent"));
  d.check(left().isEmpty, "left in the old language without a fix: ${left().join(" | ")}");
  await setAppLang(d.lang);
  await d.tester.pump();
  await d.mark("lang_first_again");
  d.has(first["Receiver has no fix - nothing is sent"]!);
  d.check(d.val("Fix") == first["No fix"], "Fix tile shows \"${d.val("Fix")}\" back in the first language");
  await d.run(3);
  d.checkSending(d.simT - 1);
  d.has(first[head]!);
}

/// One variant's trip; problems are collected in [d].
Future<void> r23aDrive(R22aDrive d, String variant) => d.drive(() => switch (variant) {
      "ten_hz_gst" => _tenHz(d),
      "gga_only" => _ggaOnly(d),
      "nmea23_two_gpgsa" => _nmea23(d),
      "slow_5s" => _slow(d),
      "send_off" => _sendOff(d),
      "lang_switch" => _langSwitch(d),
      _ => throw ArgumentError(variant),
    });
