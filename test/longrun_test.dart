// A month (or less) of the Dart side at 10 Hz, as test_longrun.java does for the service:
// truth (sine waves of time, longrun_sim.java) -> Java-shaped engine events through the platform
// codec -> channels.dart -> the notifiers -> the real widget tree (App: Connect, Map, Settings,
// Messages). Every event is checked in the state the UI reads; the text on screen is checked on
// every pumped frame. Sizes, timers, subscriptions, rebuilds, CPU per event and RSS must stay flat.
//
// Default: 10 simulated minutes, a frame for every event.
//   flutter test test/longrun_test.dart
// Days: every event through the state path, a frame for every event in the first minute and
// in every tunnel (void RMC), otherwise one frame a simulated minute. 5 days (~10 min) between
// review rounds and before a release; the second half's Dart heap must not grow (HEAP).
//   flutter test test/longrun_test.dart --dart-define=LONGRUN_DAYS=5
// LONGRUN_MINUTES=n for other short runs. The report is printed as "LONGRUN ..." lines.
import 'dart:async';
import 'dart:ffi' show DynamicLibrary, DynamicLibraryExtension, Int32, IntPtr;
import 'dart:io';
import 'dart:math' as math;
import 'dart:typed_data';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/const.dart';
import 'package:bluetooth_gnss/instrument.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/plot_logic.dart';
import 'package:bluetooth_gnss/session_plot.dart';
import 'package:bluetooth_gnss/ui_logic.dart';
import 'package:bluetooth_gnss/utils_ui.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:xterm/xterm.dart';

import 'support/fake_platform.dart';

int elementsWithoutMap(WidgetTester tester) {
  var n = 0;
  void walk(Element e) {
    if (const {"MapScreen", "FlutterMap"}.contains(e.widget.runtimeType.toString())) {
      return;
    }
    n++;
    e.visitChildren(walk);
  }

  tester.binding.rootElement!.visitChildren(walk);
  return n;
}

const _days = String.fromEnvironment("LONGRUN_DAYS");
const heapMaxMb = 8.0; // second half of a days run; the test harness itself keeps ~1 MB a day
const _minutes = String.fromEnvironment("LONGRUN_MINUTES", defaultValue: "10");
// LONGRUN_LEAK_KB=n keeps n KB per event on purpose: proves the RSS gate still fails a leak
const _leakKb = int.fromEnvironment("LONGRUN_LEAK_KB");
const hz = 10;
const viewerMaxLines = 10000;

class Violations {
  final Map<String, int> count = {};
  final Map<String, List<String>> first = {};
  void add(String id, String msg) {
    count[id] = (count[id] ?? 0) + 1;
    final l = first.putIfAbsent(id, () => []);
    if (l.length < 2) {
      l.add(msg);
    }
  }

  @override
  String toString() => [
        for (final id in count.keys) "$id x${count[id]}: ${first[id]!.join(' || ')}",
      ].join("\n");
}

class Stat {
  int first = -1, last = 0, max = 0;
  void add(int v) {
    if (first < 0) {
      first = v;
    }
    last = v;
    if (v > max) {
      max = v;
    }
  }

  @override
  String toString() => "first $first last $last max $max";
}

// RSS as a leak gate (2026-12-08, WP11): the raw figure moved 300 -> 640 MB in a 10 minute run
// while the Dart heap shrank. Measured: the test's own heap snapshot (heapByClass parses a
// ~120 MB heap into Dart objects) adds 170-220 MB, and the log viewer's deliberate fill to its
// 10000-line cap ~95 MB; glibc keeps freed native pages and the Dart VM keeps freed old-space
// pages, so neither shows up as a drop. So: malloc_trim(0) before each sample (freed native
// pages back to the OS), and the growth is summed over stretches that start AFTER each
// snapshot and after the filling tour (a new baseline at the next sample, never below the old
// one: right after a snapshot the trim can drop RSS 30-70 MB under the steady level, and the
// old space growing back to its working size is not a leak); what the app holds on to grows
// inside a stretch and still fails (checked with a deliberate 30 KB-per-event leak).
const rssMaxGrowthMb = 100;

int Function(int)? _mallocTrim = () {
  try {
    return DynamicLibrary.process().lookupFunction<Int32 Function(IntPtr), int Function(int)>('malloc_trim');
  } catch (_) {
    return null;
  }
}();

int rssMb() {
  _mallocTrim?.call(0); // glibc only (the test host); elsewhere the raw figure

  return ProcessInfo.currentRss ~/ (1024 * 1024);
}

void main() {
  testWidgets('long run at 10 Hz: the screen shows the truth and nothing grows', (tester) async {
    final double seconds = _days.isNotEmpty ? double.parse(_days) * simDay : double.parse(_minutes) * 60;
    final bool fast = _days.isNotEmpty; // one frame a simulated minute outside the first minute and the tunnels
    final int ticks = (seconds * hz).round();
    final bad = Violations();
    final timers = <Timer>[];
    int liveTimers() {
      timers.removeWhere((t) => !t.isActive);
      return timers.length;
    }

    // every Timer made by the app under test
    final spec = ZoneSpecification(createTimer: (self, parent, zone, d, f) {
      final t = parent.createTimer(zone, d, f);
      if (d > Duration.zero) {
        timers.add(t);
      }
      return t;
    }, createPeriodicTimer: (self, parent, zone, d, f) {
      final t = parent.createPeriodicTimer(zone, d, f);
      timers.add(t);
      return t;
    });

    await runZoned(() async {
      tester.view.physicalSize = const Size(1600, 1200); // the test font is 1 em a glyph
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
      final dir = Directory.systemTemp.createTempSync("btgnss_longrun");
      addTearDown(() => dir.deleteSync(recursive: true));
      final fp = FakePlatform()..install();
      addTearDown(fp.uninstall);
      fp.traceFile = File("${dir.path}/app_trace.txt")..writeAsStringSync("");
      fp.deferTrace = true;
      app.log_dir = dir.path;
      await initPrefs({"target_bdaddr": "00:11:22:33:44:55", "reconnect": true});

      // ---- rebuild ledger ----
      final rebuildsByType = <String, int>{};
      var rebuildTotal = 0;
      var steady = false;
      debugOnRebuildDirtyWidget = (Element e, bool builtOnce) {
        rebuildTotal++;
        if (steady) {
          final k = e.widget.runtimeType.toString();
          rebuildsByType[k] = (rebuildsByType[k] ?? 0) + 1;
        }
      };

      await tester.pumpWidget(const app.App());
      await settleIo(tester);

      final js = JavaSide();
      final startMs = DateTime.now().millisecondsSinceEpoch;
      var fakeMs = 0; // the fake clock, as far as this loop moved it
      var unread = false; // the trace file has lines the viewer's next poll will read

      // Real file IO of the log viewer between two polls. Trace lines reach the file only here,
      // so each change is read by one poll (a clock step of a minute fires 120 polls at once).
      Future<void> io() async {
        steady = false;
        await settleIo(tester, unread ? 5 : 2); // a poll that found new bytes makes three file calls
        unread = fp.flushTrace();
      }

      Future<void> frame(int ms) async {
        await tester.pump(Duration(milliseconds: ms));
        final before = fakeMs ~/ 500;
        fakeMs += ms;
        if (fakeMs ~/ 500 != before) {
          await io();
        }
      }

      Future<void> wait(int secs) async {
        for (var i = 0; i < secs * 2; i++) {
          await frame(500);
        }
        await tester.pump();
      }

      // ---- app start, first connect by the Connect button ----
      await wait(2);
      expect(connectState.value, ConnectState.ReadyToConnect, reason: connectStatus.value);
      await tester.tap(find.textContaining('Connect to '));
      await wait(2);
      expect(fp.connectCalls, 1);
      expect(connectState.value, ConnectState.Connecting);
      fp.connecting = false;
      fp.btConnected = true;
      await wait(2);
      expect(connectState.value, ConnectState.Connected);
      await expandAll(tester); // the detail rows are folded at each connect

      // ---- what is on screen ----
      final rowEl = <String, Element>{};
      String row(String title) {
        var e = rowEl[title];
        if (e == null || !e.mounted) {
          final ro = find.ancestor(of: find.text(title), matching: find.byType(Readout)).evaluate();
          final big = find.ancestor(of: find.text(title), matching: find.byType(BigReadout)).evaluate();
          if (ro.isNotEmpty) {
            e = ro.first;
          } else if (big.isNotEmpty) {
            e = big.first;
          } else {
            final r = find.ancestor(of: find.text(title), matching: find.byType(Row)).first;
            e = find.descendant(of: r, matching: find.byType(Text)).evaluate().last;
          }
          rowEl[title] = e;
        }
        final w = e.widget;
        if (w is Readout) {
          // the hemisphere is the unit: signed again for the comparison
          return w.unit == "S" || w.unit == "W" ? "-${w.value}" : w.value;
        }
        if (w is BigReadout) {
          return w.value;
        }
        return (w as Text).data ?? "";
      }

      // the big title of the status block: one of the sendStateTitle() sentences
      String statusLine() {
        final block = find.byType(SendStatusBlock);
        for (final e in find.descendant(of: block, matching: find.byType(Text)).evaluate()) {
          final d = (e.widget as Text).data ?? "";
          if (SendState.values.any((v) => sendStateTitle(v) == d)) return d;
        }
        return "";
      }
      final sendingTitle = sendStateTitle(SendState.sending), noFixTitle = sendStateTitle(SendState.noFix);

      void near(String what, String shown, double want, double tol, double t) {
        final v = double.tryParse(shown);
        if (v == null || (v - want).abs() > tol) {
          bad.add("SCREEN", "t=$t $what shows '$shown', truth $want");
        }
      }

      void same(String what, String shown, String want, double t) {
        if (shown != want) {
          bad.add("SCREEN", "t=$t $what shows '$shown', truth '$want'");
        }
      }

      void checkScreen(double t, Truth r, int gnssMs) {
        near("Latitude", row("Latitude"), r.lat, 5.1e-8, t);
        near("Longitude", row("Longitude"), r.lon, 5.1e-8, t);
        same("Time from GNSS", row("Time from GNSS"), tsToDateTimeStr(gnssMs), t);
        same("RMC count", row("RMC count"), "${js.n}", t);
        near("HDOP", row("HDOP"), r.hdop, 0.006, t);
        near("MSL height", row("Orthometric (MSL) Height"), r.altMsl, 0.006, t);
        near("Geoidal height", row("Geoidal Height"), r.geoid, 0.006, t);
        final st = statusLine();
        if (r.valid) {
          same("Fix status", row("Fix status"), "Autonomous", t);
          near("Final Mock Lat", row("Sent: lat (deg)"), r.lat, 5.1e-8, t);
          near("Final Mock Lon", row("Sent: lon (deg)"), r.lon, 5.1e-8, t);
          near("Final Mock Alt", row("Sent: alt (m)"), r.altMsl + r.geoid, 0.006, t);
          near("Final Mock Accuracy", row("Sent: accuracy (m)"), r.hdop * simCep, 0.006, t);
          near("Speed (km/h)", row("Speed (km/h)"), r.speedKn * 1.852, 0.006, t);
          near("Speed (m/s)", row("Speed (m/s)"), r.speedKn * 0.514444, 0.006, t);
          near("GNSS bearing", row("GNSS bearing (deg)"), r.course, 0.006, t);
          same("Satellites used", row("Satellites used"), "${r.nSats}", t);
          if (st != sendingTitle) {
            bad.add("SCREEN", "t=$t status line with a fresh fix: '$st'");
          }
        } else {
          same("Fix status", row("Fix status"), "Invalid", t);
          if (st != noFixTitle) {
            bad.add("SCREEN", "t=$t status line in a void RMC: '$st'");
          }
        }
      }

      // ---- the state the screen reads (every event) ----
      void checkState(double t, Truth r, int gnssMs, Map<String, Object?> ev) {
        if (paramMap['lat'] == null) {
          bad.add("STATE", "t=$t no connected screen state");
          return;
        }
        bool eq(String k, Object? want) => paramMap[k]?.value == want;
        if (!eq('lat', r.lat) || !eq('lon', r.lon) || !eq('ANY_rmc_ts', gnssMs) || !eq('ALL_RMC_count', js.n) || !eq('hdop', ev['hdop'])) {
          bad.add("STATE", "t=$t lat ${paramMap['lat']?.value} truth ${r.lat}, rmc_ts ${paramMap['ANY_rmc_ts']?.value} truth $gnssMs");
        }
        if (r.valid && (!eq('mock_location_set_lat', r.lat) || !eq('n_sats', r.nSats) || !eq('speed_kmh', ev['speed_kmh']))) {
          bad.add("STATE", "t=$t mock lat ${paramMap['mock_location_set_lat']?.value} truth ${r.lat}");
        }
        final st = mockLocationSetStatus.value;
        if (r.valid != st.startsWith(okMark)) {
          bad.add("STATE", "t=$t valid ${r.valid} but status '$st'");
        }
        final ss = sendStateNotifier.value.$1;
        if (r.valid != (ss == SendState.sending)) {
          bad.add("STATE", "t=$t valid ${r.valid} but send state $ss");
        }
      }

      // ---- scenarios ----
      Future<void> tapNav(String label) async {
        await openMenuItem(tester, label == "Map" ? "Full-screen map" : label);
        fakeMs += 1200; // up to three 400 ms animations
      }

      Future<void> manualReconnect(double t) async {
        await tester.tap(find.byTooltip("Disconnect"));
        await wait(2);
        if (connectState.value != ConnectState.ReadyToConnect || find.text('Setup').evaluate().isEmpty) {
          bad.add("FLOW", "t=$t after disconnect: ${connectState.value}");
        }
        await tester.tap(find.textContaining('Connect to '));
        await wait(2);
        if (connectState.value != ConnectState.Connecting) {
          bad.add("FLOW", "t=$t after the connect tap: ${connectState.value} ${connectStatus.value}");
        }
        fp.connecting = false;
        fp.btConnected = true;
        js.reset(); // the service resets the parser on connect
        await wait(2);
        if (connectState.value != ConnectState.Connected) {
          bad.add("FLOW", "t=$t after reconnect: ${connectState.value}");
        }
        await expandAll(tester);
        final st = statusLine();
        if (st == sendingTitle) {
          bad.add("STALE", "t=$t new session, no fix yet, the screen says '$st'");
        }
        if (sessionTrack.pts.isNotEmpty || sessionSamples.length != 0) {
          bad.add("STALE", "t=$t new session: the last session's track (${sessionTrack.pts.length}) or samples (${sessionSamples.length}) kept");
        }
      }

      // the receiver was off for 5 s; the service reconnects by itself (no Dart connect())
      Future<void> autoReconnect(double t) async {
        fp.btConnected = false;
        fp.connecting = true;
        await wait(5);
        if (connectState.value != ConnectState.Connecting) {
          bad.add("FLOW", "t=$t link lost: ${connectState.value}");
        }
        fp.connecting = false;
        fp.btConnected = true;
        js.reset();
        await wait(2);
        if (connectState.value != ConnectState.Connected) {
          bad.add("FLOW", "t=$t after auto reconnect: ${connectState.value}");
        }
        await expandAll(tester);
        final st = statusLine();
        if (st == sendingTitle) {
          bad.add("STALE", "t=$t 7 s without a fix (link lost, reconnected), the screen says '$st'");
        }
      }

      var pausedCalls = 0, pausedSecs = 0, pausedViewerRebuilds = 0;
      Future<void> pause(double t, int secs) async {
        tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
        tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
        tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
        fp.bound = false;
        final calls = fp.methodCalls - (fp.calls["dlog"] ?? 0);
        final vb = rebuildsByType["LogViewerXtermPage"] ?? 0;
        if (fast) {
          // timers only: no trace line is written while paused, so the polls cannot overlap
          for (var i = 0; i < secs ~/ 60; i++) {
            steady = true;
            await tester.pump(const Duration(seconds: 60));
            fakeMs += 60000;
            await io();
          }
        } else {
          for (var i = 0; i < secs * 2; i++) {
            steady = true;
            await frame(500);
          }
        }
        steady = false;
        pausedCalls += fp.methodCalls - (fp.calls["dlog"] ?? 0) - calls;
        pausedViewerRebuilds += (rebuildsByType["LogViewerXtermPage"] ?? 0) - vb;
        rebuildsByType["LogViewerXtermPage"] = vb; // not part of the per-event figures
        pausedSecs += secs;
        fp.bound = true;
        tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.hidden);
        tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.inactive);
        tester.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
        await tester.pump();
        if (connectState.value != ConnectState.Connected) {
          bad.add("FLOW", "t=$t after resume: ${connectState.value}");
        }
      }

      var traceLines = 0;
      final viewerLines = Stat();
      Future<void> tabTour(double t, int burst) async {
        await tapNav('Map');
        await tapNav('Settings');
        await tapNav('Log');
        // the service logs while the tab is open
        final b = StringBuffer();
        for (var i = 0; i < burst; i++) {
          b.writeln("2026-12-04 10:00:00.000:D:btgnss: service line ${traceLines++}");
        }
        final mark = "LONGRUN MARK ${t.toStringAsFixed(1)}";
        b.writeln(mark);
        traceLines++;
        fp.trace(b.toString());
        await io(); // to the file
        await frame(500); // one poll reads it
        await settleIo(tester, 6);
        final term = tester.widget<TerminalView>(find.byType(TerminalView)).terminal;
        if (!term.buffer.getText().contains(mark)) {
          bad.add("LOGVIEW", "t=$t the Log tab does not show the newest trace line");
        }
        viewerLines.add(term.buffer.lines.length);
        if (term.buffer.lines.length > viewerMaxLines + 500) {
          bad.add("GROWTH", "t=$t terminal holds ${term.buffer.lines.length} lines");
        }
        await tapNav('Connect');
        if (find.byType(SendStatusBlock).evaluate().isEmpty) {
          bad.add("FLOW", "t=$t back on the Connect tab: no live status");
        }
      }

      // ---- the run ----
      const hTicks = 3600 * hz;
      final paramMapLen = Stat(), elements = Stat(), timerCount = Stat(), rss = Stat(), msgCache = Stat();
      final trackLen = Stat(), sampleLen = Stat();
      // RSS growth inside stretches between heap snapshots / the filling tour (rssMaxGrowthMb)
      var rssBase = -1, rssStretch = 0, rssGrown = 0;
      var rssRebase = false;
      final leak = <Uint8List>[];
      final rssLog = <String>[]; // minute:MB, * = a new stretch starts (after a snapshot or the fill)
      var events = 0, eventDlogs = 0, sendStateLines = 0, framesSteady = 0, rebuildSteady = 0, rebuildMaxPerFrame = 0;
      var ntripChecked = false;
      final sw = Stopwatch();
      var cpuFirstUs = 0.0, cpuLastUs = 0.0;
      var cpuN = 0;
      final cpuWindow = ((ticks - 60 * hz) ~/ 10).clamp(1, 2000000);
      final wall = Stopwatch()..start();
      String lastEventDlog = "";
      var heapStart = <String, (int, int)>{};
      var heapMid = <String, (int, int)>{};
      var heapMidTick = 0;

      for (var tick = 0; tick < ticks; tick++) {
        final t = tick / hz;
        // scripted: also once each in the short run
        if (tick % (24 * hTicks) == 1 * hTicks || (!fast && tick == 120 * hz)) {
          await manualReconnect(t);
          tick += 6 * hz;
          continue;
        }
        if (receiverOff(t) && receiverOff(t - 0.1) == false || (!fast && tick == 240 * hz)) {
          await autoReconnect(t);
          tick += 7 * hz;
          continue;
        }
        if (tick % (12 * hTicks) == 2 * hTicks || (!fast && tick == 300 * hz)) {
          final secs = fast ? 600 : 60;
          await pause(t, secs);
          tick += secs * hz;
          continue;
        }
        if (tick % (24 * hTicks) == 3 * hTicks || (!fast && (tick == 50 * hz || tick == 400 * hz))) {
          // the first tour fills the viewer to its cap, so later heap and RSS growth is not the fill
          final filling = fast ? tick == 3 * hTicks : tick == 50 * hz;
          await tabTour(t, filling ? 12000 : 2000);
          if (filling) {
            rssRebase = true;
          }
          tick += 3 * hz;
          continue;
        }
        if (tick == 30 * hz) {
          fp.ntripConnected = true;
        }
        if (fp.ntripConnected) {
          fp.ntripCount = tick ~/ hz;
        }

        final r = truthAt(t);
        final gnssMs = startMs + tick * 100;
        final ev = js.event(t, gnssMs, DateTime.now().millisecondsSinceEpoch);
        final dl = fp.dlogCount;
        sw.start();
        fp.send(ev);
        await null;
        await null;
        await null;
        await null;
        sw.stop();
        events++;
        if (_leakKb > 0) {
          leak.add(Uint8List(_leakKb * 1024)..fillRange(0, _leakKb * 1024, 1));
        }
        if (fp.dlogCount != dl) {
          // "send state: A -> B" is one line per change (allowed, counted); anything else per event is not
          final added = fp.dlogTail.sublist(fp.dlogTail.length - (fp.dlogCount - dl).clamp(0, fp.dlogTail.length));
          for (final l in added) {
            if (l.startsWith("send state: ")) {
              sendStateLines++;
            } else {
              eventDlogs++;
              lastEventDlog = l.split("\n").first;
            }
          }
        }
        checkState(t, r, gnssMs, ev);
        if (tick < 60 * hz) {
          sw.reset(); // warm-up
        } else if (++cpuN == cpuWindow) {
          final us = sw.elapsedMicroseconds / cpuN;
          if (cpuFirstUs == 0) {
            cpuFirstUs = us;
          }
          cpuLastUs = us;
          cpuN = 0;
          sw.reset();
        }

        final minute = tick % (60 * hz) == 0;
        if (!fast || tick < 60 * hz || !r.valid || unread || fp.tracePending) {
          final before = rebuildTotal;
          steady = true;
          await frame(100);
          steady = false;
          framesSteady++;
          rebuildSteady += rebuildTotal - before;
          if (rebuildTotal - before > rebuildMaxPerFrame && tick > 10) {
            rebuildMaxPerFrame = rebuildTotal - before;
          }
          checkScreen(t, r, gnssMs);
        } else if (minute) {
          await tester.pump(const Duration(seconds: 60));
          fakeMs += 60000;
          await io();
          checkScreen(t, r, gnssMs);
        }
        if (tick == 90 * hz) {
          heapStart = heapByClass();
          rssRebase = true;
        }
        if (fast && heapMidTick == 0 && tick >= ticks ~/ 2 && minute) {
          heapMid = heapByClass();
          heapMidTick = tick;
          rssRebase = true;
        }
        if (minute && tick >= 60 * hz) {
          paramMapLen.add(paramMap.length);
          msgCache.add(MESSAGE_LIST_CACHE.length + MESSAGE_NAMES_CACHE.length);
          elements.add(elementsWithoutMap(tester)); // its tile grid follows the position
          timerCount.add(liveTimers());
          final m = rssMb();
          rss.add(m);
          rssLog.add("${(t / 60).round()}m:$m${rssRebase ? '*' : ''}");
          if (rssRebase || rssBase < 0) {
            rssGrown += rssStretch;
            rssStretch = 0;
            rssBase = math.max(rssBase, m); // a trimmed dip after a snapshot is not a new floor
            rssRebase = false;
          } else {
            rssStretch = math.max(0, m - rssBase);
          }
          if (sessionTrack.pts.length > trackMax || sessionSamples.length > samplesMax) {
            bad.add("GROWTH", "t=$t track ${sessionTrack.pts.length} points, samples ${sessionSamples.length}");
          }
          if (r.valid && sessionSamples.length > 0) {
            final i = (sessionSamples.start + sessionSamples.length - 1) % samplesMax;
            if (sessionSamples.lat[i] != r.lat || sessionSamples.ms[i] != gnssMs.toDouble()) {
              bad.add("PLOT", "t=$t newest plot sample ${sessionSamples.ms[i]} is not this fix $gnssMs");
            }
          }
          if (r.valid && (sessionTrack.pts.isEmpty || gnssMs - sessionTrack.pts.last.ms > trackStillMs)) {
            bad.add("PLOT", "t=$t track has no point in the last ${trackStillMs ~/ 1000} s of fixes");
          }
          trackLen.add(sessionTrack.pts.length);
          sampleLen.add(sessionSamples.length);
          if (fp.engineListens - fp.engineCancels != 1 || fp.settingsListens - fp.settingsCancels != 0) {
            bad.add("GROWTH", "t=$t subscriptions (Settings closed: no settings one) engine ${fp.engineListens}-${fp.engineCancels} settings ${fp.settingsListens}-${fp.settingsCancels}");
          }
        }
        if (!ntripChecked && tick >= 40 * hz) {
          ntripChecked = true;
          if (!row("State").startsWith("Connected")) {
            bad.add("NTRIP", "t=$t NTRIP is connected for 10 s, the card says '${row("State")}'");
          }
          final shown = int.tryParse(row("Correction packets received")) ?? -1;
          if ((shown - fp.ntripCount).abs() > 3) {
            bad.add("NTRIP", "t=$t packets shown $shown, service ${fp.ntripCount}");
          }
        }
        if (fast && tick % (24 * hTicks) == 0 && tick > 0) {
          debugPrint("LONGRUN day ${tick ~/ (24 * hTicks)}: ${wall.elapsed.inSeconds} s wall, rss ${rssMb()} MB, violations ${bad.count}");
        }
      }
      debugOnRebuildDirtyWidget = null;
      final heapEnd = heapByClass();

      // ---- the end: buffers, then everything must stop with the tree ----
      final lens = listFieldLengths("_LogViewerXtermPageState");
      for (final e in lens.entries) {
        if (e.value > viewerMaxLines) {
          bad.add("GROWTH", "log viewer ${e.key} holds ${e.value} lines ($traceLines service lines written)");
        }
      }
      final timersRunning = liveTimers();
      await tester.pumpWidget(const SizedBox());
      await tester.pump();
      final timersLeft = liveTimers();
      if (timersLeft != 0) {
        bad.add("GROWTH", "$timersLeft timers still active after the tree is gone");
      }
      if (fp.engineListens != fp.engineCancels || fp.settingsListens != fp.settingsCancels) {
        bad.add("GROWTH", "subscriptions left: engine ${fp.engineListens}-${fp.engineCancels} settings ${fp.settingsListens}-${fp.settingsCancels}");
      }
      // the truth's sending / waiting changes come from the script's link drops: a few per hour
      if (sendStateLines > 20 + events ~/ 36000 * 10) {
        bad.add("LOG", "$sendStateLines send-state lines for $events events: logged per event, not per change");
      }
      if (eventDlogs > 0) {
        bad.add("LOG", "$eventDlogs trace lines written by event handling ($events events); the last: $lastEventDlog");
      }
      for (final s in [paramMapLen, timerCount, msgCache]) {
        if (s.max > s.first) {
          bad.add("GROWTH", "a size grew: paramMap $paramMapLen | timers $timerCount | message caches $msgCache");
          break;
        }
      }
      // the map's tile grid moves with the position: a few elements more or less
      if (elements.last > elements.first + 20 || elements.max > elements.first * 1.1) {
        bad.add("GROWTH", "widget tree grew: elements $elements");
      }
      rssGrown += rssStretch;
      if (rssGrown > rssMaxGrowthMb) {
        bad.add("GROWTH", "RSS grew $rssGrown MB outside the heap snapshots and the viewer fill: $rss MB");
      }
      if (cpuLastUs > 2.5 * cpuFirstUs + 20) {
        bad.add("CPU", "state path ${cpuFirstUs.toStringAsFixed(1)} us/event at the start, ${cpuLastUs.toStringAsFixed(1)} at the end");
      }
      final perFrame = framesSteady == 0 ? 0.0 : rebuildSteady / framesSteady;
      // one event = one frame: only the rows whose value changed may rebuild, never a screen
      for (final w in const ["App", "MaterialApp", "HomeScreen", "Scaffold", "ConnectScreen", "ConnectScreenConnected", "MapScreen", "SettingsScreen", "LogViewerXtermPage"]) {
        final n = rebuildsByType[w] ?? 0;
        if (n > framesSteady / 100 + 5) {
          bad.add("REBUILD", "$w rebuilt $n times in $framesSteady event frames");
        }
      }
      if (pausedSecs > 0 && pausedViewerRebuilds > 5) {
        bad.add("REBUILD", "paused for $pausedSecs s: the hidden log viewer was rebuilt $pausedViewerRebuilds times");
      }
      final top = rebuildsByType.entries.toList()..sort((a, b) => b.value.compareTo(a.value));
      debugPrint("LONGRUN simulated ${(seconds / 3600).toStringAsFixed(2)} h at $hz Hz: $events events, $framesSteady event frames, wall ${wall.elapsed.inSeconds} s");
      debugPrint("LONGRUN state path ${cpuFirstUs.toStringAsFixed(1)} us/event first window, ${cpuLastUs.toStringAsFixed(1)} last (send + codec + handler)");
      debugPrint("LONGRUN component rebuilds per event frame: avg ${perFrame.toStringAsFixed(1)}, max $rebuildMaxPerFrame; top: ${top.take(12).map((e) => '${e.key} ${(e.value / (framesSteady == 0 ? 1 : framesSteady)).toStringAsFixed(2)}').join(', ')}");
      debugPrint("LONGRUN sizes: paramMap $paramMapLen | elements $elements | timers $timerCount (running at the end $timersRunning, after dispose $timersLeft) | message caches $msgCache | rss MB $rss, grown $rssGrown MB outside snapshots and the fill | track points $trackLen | plot samples $sampleLen");
      debugPrint("LONGRUN rss by minute: ${rssLog.length <= 40 ? rssLog.join(' ') : '${rssLog.take(20).join(' ')} ... ${rssLog.skip(rssLog.length - 20).join(' ')}'}");
      debugPrint("LONGRUN log viewer: $traceLines service lines + ${fp.dlogCount} dlog lines written, terminal lines $viewerLines, buffers $lens");
      debugPrint("LONGRUN paused $pausedSecs s: ${pausedSecs == 0 ? 0 : (pausedCalls * 60 / pausedSecs).toStringAsFixed(0)} platform calls/min, ${pausedSecs == 0 ? 0 : (pausedViewerRebuilds * 60 / pausedSecs).toStringAsFixed(0)} log viewer rebuilds/min");
      debugPrint("LONGRUN Dart heap since t=90 s: ${heapGrowth(heapStart, heapEnd)}");
      if (fast) {
        debugPrint("LONGRUN Dart heap, second half (since t=${heapMidTick ~/ hz} s): ${heapGrowth(heapMid, heapEnd)}");
        int total(Map<String, (int, int)> m) => m.values.fold(0, (s, v) => s + v.$1);
        final grewMb = (total(heapEnd) - total(heapMid)) / 1048576;
        // a leak of one small object per event is 40+ MB over 2.5 days at 10 Hz
        if (grewMb > heapMaxMb) {
          bad.add("HEAP", "Dart heap grew ${grewMb.toStringAsFixed(1)} MB in the second half: ${heapGrowth(heapMid, heapEnd)}");
        }
      }
      debugPrint("LONGRUN platform calls: ${fp.calls}");
      debugPrint("LONGRUN dlog lines by start: ${fp.dlogKinds}");
      debugPrint("LONGRUN violations: ${bad.count.isEmpty ? 'none' : '\n$bad'}");
      expect(bad.count, isEmpty, reason: bad.toString());
    }, zoneSpecification: spec);
  }, timeout: Timeout.none);
}
