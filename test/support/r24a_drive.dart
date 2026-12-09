// Review round R24-A: receivers slower than the screen's fixed age limits (one fix every 10 s),
// a receiver that stops while "Send positions to Android" is off, and a 60 s tunnel, through
// the real App over the fake Java side (as r23a_drive.dart).
//
// Clock: channels.dart reads the phone's clock through `clockMs`; the drive moves it ahead
// ([R24aClock]) and stamps each event with it, so "10.5 s later" costs no real time and the
// app's own 2 s tick (pumped) judges by the moved clock.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart' show mapExternalDevPos, positionIsLive;
import 'package:bluetooth_gnss/mock_options_logic.dart';
import 'package:bluetooth_gnss/plot_logic.dart';
import 'package:bluetooth_gnss/session_plot.dart';
import 'package:bluetooth_gnss/trip_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'fake_platform.dart';
import 'r22a_drive.dart';

const r24aVariants = ["slow_10s", "send_off_stall", "gga_only_10s", "tunnel_60s"];

/// The phone's clock, moved ahead by the drive.
class R24aClock {
  int skewMs = 0;
  int now() => DateTime.now().millisecondsSinceEpoch + skewMs;
}

const _tiles = ["Fix", "Accuracy", "Satellites used", "Speed", "Altitude (sea level)", "HDOP", "Latitude", "Longitude"];

void _live(R22aDrive d, String why) {
  for (final en in _tiles) {
    d.check(d.val(en) != "-", "\"$en\" shows \"-\" $why");
  }
  d.check(!d.tile("Satellites used").dim && !d.tile("Fix").dim, "tiles drawn as old $why");
  d.hasNot(d.t("Last known"), why);
  d.check(positionIsLive(), "the map's marker is drawn as a last known position $why");
}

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
  await d.tap(find.text(d.t("Connect to {name}", {"name": r22aReceiver})), "Connect");
  d.fp.connecting = false;
  d.fp.btConnected = true;
  d.fp.ntripStatusExtra = {"session_on": false};
  d.fp.sessionInfo = {"reconnect_secs": 15, "recording": false, "rec_paused": false, "source": "bt"};
  await d.wait(3);
  await d.mark("connected_waiting");
  d.check(find.byType(ConnectScreenConnected).evaluate().isNotEmpty, "not on the Connected screen");
}

List<Map<String, Object>> _sats(int n) => [
      for (var k = 0; k < n; k++) {"sys": "GP", "prn": 3 + 2 * k, "el": 40.0, "az": (k * 61) % 360 * 1.0, "cn0": 30.0 + k, "used": true},
    ];

/// One epoch stamped with the drive's clock; [off]: as setMock with "Send positions" off.
Map<String, Object?> _ev(R22aDrive d, R24aClock c, {bool valid = true, bool off = false, double hz = 1.0, bool sats = false}) {
  final ev = d.epoch(valid: valid, sentAgoMs: -c.skewMs);
  ev["rx_rate_hz"] = hz;
  ev.remove("sats");
  ev.remove("pos_by_sys");
  if (sats) {
    ev["sats"] = _sats(truthAt(d.simT).nSats);
  }
  if (off && valid) {
    ev["mock_location_set_ts"] = 0;
    ev["mock_send_off"] = true;
    ev.remove("intent_pos_broadcast_ts");
  }
  return ev;
}

/// The app's own 2 s tick, at the drive's clock.
Future<void> _tick(R22aDrive d) => d.wait(2);

// ---- (a) one fix and one satellite list every 10 s, each arriving half a second late ----

Future<void> _slow10(R22aDrive d, R24aClock c) async {
  await _connect(d);
  const n = 9;
  for (var i = 0; i < n; i++) {
    d.fp.send(_ev(d, c, hz: 0.1, sats: true));
    await d.tester.pump(const Duration(milliseconds: 100));
    // the next fix is due in 10 s and comes at 10.5 s: the screen just before it
    d.simT += 10;
    c.skewMs += 10400;
    await _tick(d);
    if (i < 2) {
      c.skewMs += 100;
      continue; // the interval is known from the third fix (two gaps)
    }
    d.step = "slow10_fix_$i";
    final why = "10.4 s after a fix of a receiver that sends one every 10 s";
    d.has(d.t("Sending location to your apps"), why);
    _live(d, why);
    d.check(!satsStale.value, "the satellite list is called old $why");
    c.skewMs += 100;
  }
  await d.mark("slow10_running");
  // the map's line and the Trip figures: the receiver moved about 116 m between fixes
  final segs = trackSegments(sessionTrack.pts);
  d.check(segs.isNotEmpty && segs.last.length >= n - 2, "the track of $n fixes 10 s apart is ${segs.length} lines of ${[for (final s in segs) s.length]} points");
  final f = tripFigures(sessionTrip);
  d.check(f.distanceM > 500, "Trip distance is ${f.distanceM.toStringAsFixed(0)} m after ${(n - 1) * 10} s at about 11 m/s");
  d.check(f.movingMs >= (n - 3) * 10000, "Trip moving time is ${f.movingMs} ms");
  d.check(d.val("Distance") != "0", "the Trip section shows distance \"${d.val("Distance")}\"");
  // negative: the receiver really stops (two missed fixes and a second)
  c.skewMs += 12500;
  await _tick(d);
  await d.mark("slow10_stopped");
  d.has(d.t("No new position from the receiver"), "23 s after the last fix of a 10 s receiver");
  d.check(satsStale.value, "the satellite list is not called old 23 s after the last one of a 10 s receiver");
  d.has(d.t("Last known"), "23 s after the last list");
  // and a tunnel is still a gap for it: 60 s without a fix, then on
  d.simT += 60;
  final before = tripFigures(sessionTrip).distanceM;
  d.fp.send(_ev(d, c, hz: 0.1, sats: true));
  await d.tester.pump(const Duration(milliseconds: 100));
  d.check(tripFigures(sessionTrip).distanceM == before, "the distance over a 70 s gap was counted");
  d.check(sessionTrack.pts.last.newSeg, "the map draws a line over a 70 s gap");
}

// ---- (b) "Send positions to Android" off, and the receiver goes silent ----

Future<void> _offStall(R22aDrive d, R24aClock c) async {
  const off = "Not sending to Android - turned off in Settings";
  await _connect(d, prefs: {prefMockSend: false});
  d.fp.sessionInfo = {...?d.fp.sessionInfo, "mock": {prefMockSend: false}};
  Future<void> run(int count, int everyMs) async {
    for (var i = 0; i < count; i++) {
      d.fp.send(_ev(d, c, off: true, hz: 1000 / everyMs, sats: true));
      d.simT += everyMs / 1000;
      c.skewMs += everyMs;
      await d.tester.pump(const Duration(milliseconds: 100));
    }
  }

  await run(8, 1000);
  await _tick(d); // 1 s (+ the pumped tick) after the last fix
  await d.mark("off_running");
  d.has(d.t(off));
  _live(d, "with sending off");
  // the receiver stops sending (flat battery, out of range with the link still up)
  c.skewMs += 20000;
  await _tick(d);
  await d.mark("off_receiver_silent");
  const why = "21 s after the last position of a 1 Hz receiver, with sending off";
  d.has(d.t("No new position from the receiver"), why);
  d.hasNot(d.t(off), "as the headline $why");
  d.check(d.tile("Fix").dim && d.tile("Speed").dim, "the last position's tiles are drawn as this moment's $why");
  d.check(!positionIsLive(), "the map's marker is drawn as a live position $why");
  d.check(d.onScreen(d.t("Last position received {ageSecs} s ago", {"ageSecs": "21"})) || d.onScreen(d.t("Last position received {ageSecs} s ago", {"ageSecs": "22"})),
      "the age of the last position is not said $why");
  // nothing was sent: no word of a sent position, no map-app advice
  for (final en in ["Sending location to your apps", "Last position sent just now", "Check that your map app follows"]) {
    d.hasNot(d.t(en), why);
  }
  
  d.check(!screenTexts(d.tester).any((s) => RegExp(d.lang == "ja" ? "最後の位置を送信" : "Last position sent").hasMatch(s)), "a sent position is named $why");
  // back
  await run(2, 1000);
  await _tick(d);
  await d.mark("off_receiver_back");
  d.has(d.t(off));
  _live(d, "with sending off, data back");
  // negative: a 5 s receiver with sending off is not "stopped" between its fixes
  await run(3, 5000);
  c.skewMs -= 100; // 4.9 s after its last fix
  await _tick(d);
  await d.mark("off_5s_receiver");
  d.has(d.t(off), "4.9 s after a fix of a 5 s receiver");
  _live(d, "4.9 s after a fix of a 5 s receiver, sending off");
}

// ---- (c) GGA only, one every 10 s ----

Future<void> _ggaOnly10(R22aDrive d, R24aClock c) async {
  const head = "The receiver sends no RMC sentence - nothing is sent";
  await _connect(d);
  for (var n = 1; n <= 6; n++) {
    d.fp.send({"GP_GGA_count": n, "gga_only": true});
    await d.tester.pump(const Duration(milliseconds: 100));
    c.skewMs += 10400;
    await _tick(d);
    d.step = "gga_only_10s_$n";
    if (n >= 3) {
      d.has(d.t(head), "10.4 s after a GGA of a receiver that sends one every 10 s");
      d.hasNot(d.t("Waiting for data from the receiver"), "while its GGA arrives every 10 s");
    }
    c.skewMs += 100;
  }
  await d.mark("gga_only_10s");
  c.skewMs += 12500;
  await _tick(d);
  await d.mark("gga_only_10s_silent");
  d.has(d.t("Waiting for data from the receiver"), "23 s after the last GGA");
  d.hasNot(d.t(head), "after the GGA stopped");
}

// ---- (d) 1 Hz, a tunnel: 60 s of void RMC, then out ----

Future<void> _tunnel(R22aDrive d, R24aClock c) async {
  await _connect(d);
  Future<void> run(int count, {bool valid = true, void Function(int i)? each}) async {
    for (var i = 0; i < count; i++) {
      d.fp.send(_ev(d, c, valid: valid, sats: true));
      d.simT += 1;
      await d.tester.pump(const Duration(milliseconds: 500));
      await d.tester.pump(const Duration(milliseconds: 500));
      c.skewMs += 1000;
      each?.call(i);
      if (d.problems.length > 20) {
        return;
      }
    }
  }

  await run(30);
  d.fp.send(_ev(d, c, sats: true)); // this moment's fix
  await d.tester.pump();
  await d.mark("before_tunnel");
  d.checkSending(d.simT);
  d.simT += 1;
  c.skewMs += 1000;
  final in0 = tripFigures(sessionTrip);
  d.check(in0.distanceM > 200, "Trip distance is ${in0.distanceM.toStringAsFixed(0)} m after 30 s at about 11 m/s");
  final lastBefore = mapExternalDevPos.value;
  await run(60, valid: false, each: (i) {
    d.step = "tunnel_$i";
    d.has(d.t("Receiver has no fix - nothing is sent"));
    d.hasNot(d.t("Sending location to your apps"), "in the tunnel");
    d.hasNot(d.t("No new position from the receiver"), "while void RMC arrives");
    d.check(d.val("Fix") == d.t("No fix"), "Fix tile shows \"${d.val("Fix")}\" in the tunnel");
    d.check(d.tile("Speed").dim && d.tile("Satellites used").dim && d.tile("Accuracy").dim, "the last fix's tiles are not dimmed in the tunnel");
    d.check(!positionIsLive(), "the map's marker is drawn as a live position in the tunnel");
    d.check(!satsStale.value, "the satellite list is called old while lists arrive");
  });
  await d.mark("in_tunnel");
  final in1 = tripFigures(sessionTrip);
  d.check(in1.distanceM == in0.distanceM, "Trip distance grew in the tunnel: ${in0.distanceM} -> ${in1.distanceM}");
  d.check(in1.movingMs == in0.movingMs, "Trip moving time grew in the tunnel");
  d.check(sessionTrack.pts.last.ms <= d.t0 + ((d.simT - 60) * 1000).round(), "the track took a point in the tunnel");
  d.check(lastBefore != null, "no marker before the tunnel");
  await run(10);
  d.fp.send(_ev(d, c, sats: true));
  await d.tester.pump();
  await d.mark("after_tunnel");
  d.checkSending(d.simT);
  d.check(positionIsLive(), "the map's marker stays a last known position after the tunnel");
  final out = tripFigures(sessionTrip);
  // the tunnel's own length (about 700 m) is not counted; the 10 s after it are
  d.check(out.distanceM > in1.distanceM + 50 && out.distanceM < in1.distanceM + 250, "Trip distance after the tunnel: ${in1.distanceM.toStringAsFixed(0)} -> ${out.distanceM.toStringAsFixed(0)} m");
  d.check(out.sessionMs >= 100000, "Trip session time ${out.sessionMs} ms does not span the tunnel");
  final segs = trackSegments(sessionTrack.pts);
  d.check(segs.length == 2, "the track is ${segs.length} lines over one tunnel");
  // the Trip section's own rows
  d.check(d.val("Distance") != "-" && d.val("Session time") != "-", "the Trip rows show \"-\"");
}

/// One variant's trip; problems are collected in [d].
Future<void> r24aDrive(R22aDrive d, String variant) async {
  final c = R24aClock();
  clockMs = c.now;
  try {
    await d.drive(() => switch (variant) {
          "slow_10s" => _slow10(d, c),
          "send_off_stall" => _offStall(d, c),
          "gga_only_10s" => _ggaOnly10(d, c),
          "tunnel_60s" => _tunnel(d, c),
          _ => throw ArgumentError(variant),
        });
  } finally {
    clockMs = () => DateTime.now().millisecondsSinceEpoch;
  }
}

/// The same set-up and epochs for a later round's drive (r25a_drive.dart).
Future<void> r24aConnect(R22aDrive d, {Map<String, Object> prefs = const {}}) => _connect(d, prefs: prefs);
Map<String, Object?> r24aEv(R22aDrive d, R24aClock c, {bool valid = true, bool off = false, double hz = 1.0, bool sats = false}) =>
    _ev(d, c, valid: valid, off: off, hz: hz, sats: sats);
void r24aLive(R22aDrive d, String why) => _live(d, why);
