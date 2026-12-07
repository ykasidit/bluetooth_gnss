// Review round "log 19" of the trace-log work (commit 15d6703), Dart side. Read for this
// round: the fresh-install start-up path (checklist rows and their actions), the mock-location
// guide, the map's tile requests when the network fails, and the Log page's Report / share
// lines. One finding (L19-D1); the other tests PASS and record what was checked.
// Production code is not changed.
import 'dart:async';
import 'dart:io';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

/// A network that is there but does not answer (a receiver's own Wi-Fi access point, a hotspot
/// without data, a captive portal): every name lookup hangs until [fail] and then fails as
/// dart:io reports it.
class StalledNet extends HttpOverrides {
  final List<Completer<HttpClientRequest>> pending = [];
  final List<Uri> asked = [];
  @override
  HttpClient createHttpClient(SecurityContext? context) => _StalledClient(this);
  void fail() {
    for (final c in pending) {
      if (!c.isCompleted) {
        c.completeError(const SocketException("Failed host lookup: 'tile.openstreetmap.org'",
            osError: OSError("No address associated with hostname", 7)));
      }
    }
    pending.clear();
  }
}

class _StalledClient implements HttpClient {
  _StalledClient(this.net);
  final StalledNet net;
  @override
  Future<HttpClientRequest> openUrl(String method, Uri url) {
    final c = Completer<HttpClientRequest>();
    net.asked.add(url);
    net.pending.add(c);
    return c.future;
  }

  @override
  void close({bool force = false}) {}
  @override
  dynamic noSuchMethod(Invocation invocation) => null;
}

void main() {
  late FakePlatform fp;

  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    mapExternalDevPos.value = null;
    mapExternalDevPosOri.value = null;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs(prefs);
  }

  Widget inApp(Widget child) => PrefService(service: app.prefService, child: MaterialApp(home: Scaffold(body: child)));

  /// The full-screen map at the receiver's position on a network that does not answer; [then]
  /// happens while the tile lookups hang, after it they fail. Returns the trace lines.
  Future<String> tilesFail(WidgetTester tester, Future<void> Function() then) async {
    await start();
    tester.view.physicalSize = const Size(800, 600);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final net = StalledNet();
    final prevHttp = HttpOverrides.current;
    HttpOverrides.global = net;
    addTearDown(() => HttpOverrides.global = prevHttp);
    // the app's own error logging (main.dart) over a silent handler: what reaches the trace is
    // what is under test; the test framework's handler is put back before any expect
    final framework = FlutterError.onError;
    FlutterError.onError = (_) {};
    installErrorLogging();
    Future<void> settle() async {
      for (var i = 0; i < 5; i++) {
        await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 50)));
        await tester.pump(const Duration(milliseconds: 100));
      }
    }

    const here = LatLng(35.6586, 139.7454);
    mapExternalDevPos.value = here;
    mapExternalDevPosOri.value = here;
    isBtConnected.value = true;
    await tester.pumpWidget(inApp(const MapScreen()));
    await settle();
    final asked = List<Uri>.of(net.asked);
    await then();
    await tester.pump(const Duration(milliseconds: 100));
    net.fail();
    await settle();
    await tester.pumpWidget(inApp(const SizedBox()));
    net.fail();
    await settle();
    FlutterError.onError = framework;
    isBtConnected.value = false;
    expect(asked, isNotEmpty, reason: "premise: the map asked for tiles");
    expect(asked.first.host, "tile.openstreetmap.org");
    // /18/x/y.png: a square of about 150 m around the person
    expect(asked.first.path, startsWith("/18/"), reason: "premise: zoom 18 at the receiver's position");
    return fp.dlogTail.join("\n");
  }

  final tileAddress = RegExp(r"openstreetmap\.org/\d+/\d+/\d+");

  // L19-D1 (FAILS) map_screen.dart:38 osmTiles() + app_log.dart:66 installErrorLogging().
  // A tablet on a network that is there but does not answer (the receiver's own Wi-Fi access
  // point for a Network receiver, a phone hotspot without data, a captive portal): the map's
  // tile lookups hang for seconds, then fail. While they hang the person closes the map. A tile
  // whose map is gone has no listener left for its error (flutter_map's TileImage removed it;
  // the http client cannot abort a request that is still opening its connection), so Flutter
  // reports it to FlutterError.onError, and installErrorLogging writes the exception text to
  // the trace: "ClientException with SocketException: Failed host lookup ...,
  // uri=https://tile.openstreetmap.org/18/232831/103246.png". Zoom / x / y of the tile under the
  // receiver is the person's position to about 150 m; Log.scrub has no pattern for it. The
  // "(seen N times)" lines repeat the address of another tile.
  testWidgets('L19-D1 a map tile that fails after its map closed does not put its address (a position) in the trace', (tester) async {
    final s = await tilesFail(tester, () => tester.pumpWidget(inApp(const SizedBox())));
    expect(tileAddress.hasMatch(s), isFalse,
        reason: "the trace names the map tile the person was on (zoom/x/y is a position):\n$s");
  });

  // L19-D1, second way in: the map stays open and follows the receiver (a car), the tiles of the
  // place it left are dropped while their lookups still hang.
  testWidgets('L19-D1b a map tile dropped because the map followed the receiver away: no tile address in the trace', (tester) async {
    final s = await tilesFail(tester, () async {
      mapExternalDevPos.value = const LatLng(35.70, 139.80); // 6 km on
      await tester.pump(const Duration(milliseconds: 100));
      await tester.pump(const Duration(milliseconds: 100));
    });
    expect(tileAddress.hasMatch(s), isFalse,
        reason: "the trace names a map tile on the person's way (zoom/x/y is a position):\n$s");
  });

  // Checked (PASSES): the plain offline case. The lookups fail while the map is open: each tile
  // still has its listener, flutter_map takes the error, nothing is reported or written.
  testWidgets('L19 checked: tiles that fail while the map is open write nothing', (tester) async {
    final s = await tilesFail(tester, () async {});
    expect(s, isNot(contains("openstreetmap")), reason: s);
    expect(s, isNot(contains("FLUTTER ERROR")), reason: s);
  });

  /// A fresh install opened with one setup step open; the 2 s check runs three times.
  Future<List<String>> setupTrace(void Function(FakePlatform) step) async {
    await start({"target_bdaddr": ""});
    granted_perm = false;
    checklist.value = const [];
    step(fp);
    for (var i = 0; i < 3; i++) {
      await checkConnectState();
    }
    expect(connectState.value, ConnectState.PendingRequirements, reason: "premise: a setup step is open");
    return List<String>.of(fp.dlogTail);
  }

  // L19-D2 (FAILS) connect.dart:345 _checkConnectStateOnce. A fresh install that cannot get to
  // Connect: the person denied the permission dialog, or Bluetooth is off, or nothing is paired,
  // or Bluetooth GNSS is not the mock location app. The screen shows which step is open (the
  // Setup checklist); the trace says "ui state: Loading -> PendingRequirements" for all four
  // and nothing else (the questions behind the checklist write nothing, L15), and nothing again
  // when the person fixes one step and gets stuck at the next. The start header has the
  // permissions and the mock app as they were when the process started, never Bluetooth or the
  // receiver. A developer reading "I cannot connect" + this trace cannot tell which step it is.
  testWidgets('L19-D2 the trace tells which setup step keeps a fresh install from Connect', (tester) async {
    await tester.runAsync(() async {
      final perm = await setupTrace((f) => f.permissionsMissing = ["android.permission.BLUETOOTH_CONNECT"]);
      final btOff = await setupTrace((f) => f.bluetoothOn = false);
      final nonePaired = await setupTrace((f) => f.bdMap = {});
      final noMock = await setupTrace((f) {
        f.mockApp = false;
        app.prefService.set("target_bdaddr", "00:11:22:33:44:55");
      });
      debugPrint("L19-D2 permissions: $perm\nL19-D2 bluetooth off: $btOff\nL19-D2 nothing paired: $nonePaired\nL19-D2 no mock app: $noMock");
      String norm(List<String> l) => l.where((x) => !x.startsWith("setting: ")).join("\n");
      final kinds = {norm(perm), norm(btOff), norm(nonePaired), norm(noMock)};
      expect(kinds.length, 4,
          reason: "four different open setup steps, ${kinds.length} different trace(s): "
              "permissions ${norm(perm)} | Bluetooth off ${norm(btOff)} | nothing paired ${norm(nonePaired)} | no mock app ${norm(noMock)}");
    });
  });

  // Checked (PASSES): the open setup step polled for a minute (30 checks) writes one line, not
  // one per check, and names no receiver.
  testWidgets('L19 checked: a setup step left open for a minute is one line', (tester) async {
    await tester.runAsync(() async {
      await start({"target_bdaddr": ""});
      granted_perm = false;
      fp.bluetoothOn = false;
      for (var i = 0; i < 30; i++) {
        await checkConnectState();
      }
      expect(fp.dlogCount, lessThanOrEqualTo(2), reason: "${fp.dlogTail}");
      expect(fp.dlogTail.join("\n"), isNot(contains("SIM GNSS")));
    });
  });
}
