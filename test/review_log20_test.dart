// Review round "log 20" of the trace-log work (commit c40cf34), Dart side. Read for this
// round: the L19 changes (osmTiles() with NetworkTileProvider(silenceExceptions: true),
// maskUrls in flutterErrorText / uncaughtText, the "setup: ..." checklist line) and every dlog
// call for a URL, an address, a file name or a value from the person's position or settings.
// One finding (L20-D1, a side effect of the L19 tile fix on what the map shows); the other
// tests PASS and record what was checked. Production code is not changed.
import 'dart:async';
import 'dart:convert';
import 'dart:io';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

/// A 2x2 opaque PNG: a tile the test can tell from flutter_map's 1x1 transparent stand-in.
final List<int> tilePng = base64Decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAIAAAD91JpzAAAAEElEQVR4nGNwaDgARAwQCgAoDgYBQzpj2gAAAABJRU5ErkJggg==");

/// A tile server over a link that comes and goes: answers with [tilePng] while [up], and fails
/// every request as dart:io reports a lost network while not.
class TileNet extends HttpOverrides {
  bool up = true;
  final List<Uri> asked = [];
  @override
  HttpClient createHttpClient(SecurityContext? context) => _TileClient(this);
}

class _TileClient implements HttpClient {
  _TileClient(this.net);
  final TileNet net;
  @override
  Future<HttpClientRequest> openUrl(String method, Uri url) async {
    net.asked.add(url);
    if (!net.up) {
      throw const SocketException("Failed host lookup: 'tile.openstreetmap.org'",
          osError: OSError("No address associated with hostname", 7));
    }
    return _TileRequest();
  }

  @override
  void close({bool force = false}) {}
  @override
  dynamic noSuchMethod(Invocation invocation) => null;
}

class _Headers implements HttpHeaders {
  @override
  void set(String name, Object value, {bool preserveHeaderCase = false}) {}
  @override
  void forEach(void Function(String name, List<String> values) action) => action("content-type", ["image/png"]);
  @override
  dynamic noSuchMethod(Invocation invocation) => null;
}

class _TileRequest implements HttpClientRequest {
  @override
  final HttpHeaders headers = _Headers();
  @override
  Future<void> addStream(Stream<List<int>> stream) => stream.drain<void>();
  @override
  Future<HttpClientResponse> close() async => _TileResponse();
  @override
  dynamic noSuchMethod(Invocation invocation) => null;
}

class _TileResponse extends Stream<List<int>> implements HttpClientResponse {
  @override
  int get statusCode => 200;
  @override
  int get contentLength => tilePng.length;
  @override
  String get reasonPhrase => "OK";
  @override
  bool get isRedirect => false;
  @override
  List<RedirectInfo> get redirects => const [];
  @override
  bool get persistentConnection => false;
  @override
  final HttpHeaders headers = _Headers();
  @override
  StreamSubscription<List<int>> listen(void Function(List<int> event)? onData,
          {Function? onError, void Function()? onDone, bool? cancelOnError}) =>
      Stream<List<int>>.value(tilePng).listen(onData, onError: onError, onDone: onDone, cancelOnError: cancelOnError);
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

  /// Map pictures on screen: the server's own tiles (2 px wide) and flutter_map's transparent
  /// stand-ins (1 px wide).
  (int, int) tilesShown(WidgetTester tester) {
    var real = 0, blank = 0;
    for (final w in tester.widgetList<RawImage>(find.byType(RawImage))) {
      if (w.image?.width == 2) {
        real++;
      } else if (w.image?.width == 1) {
        blank++;
      }
    }
    return (real, blank);
  }

  /// A map that showed its tiles at zoom 15, then the network is lost, the map zooms in one
  /// step (the person pinches or taps +) and the receiver moves 20 m (the map follows). Returns
  /// (server tiles on screen before, server tiles on screen after, stand-ins after, trace).
  Future<(int, int, int, String)> zoomInOffline(WidgetTester tester, TileLayer Function() layer, LatLng here) async {
    await start();
    tester.view.physicalSize = const Size(800, 600);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final net = TileNet();
    final prevHttp = HttpOverrides.current;
    HttpOverrides.global = net;
    addTearDown(() => HttpOverrides.global = prevHttp);
    final framework = FlutterError.onError;
    FlutterError.onError = (_) {};
    installErrorLogging();
    Future<void> settle() async {
      for (var i = 0; i < 8; i++) {
        await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 50)));
        await tester.pump(const Duration(milliseconds: 200));
      }
    }

    final c = MapController();
    await tester.pumpWidget(MaterialApp(
        home: Scaffold(
            body: FlutterMap(
                mapController: c, options: MapOptions(initialCenter: here, initialZoom: 15), children: [layer()]))));
    await settle();
    final before = tilesShown(tester).$1;
    net.up = false;
    c.move(here, 16);
    await settle();
    await settle();
    c.move(LatLng(here.latitude + 0.0002, here.longitude + 0.0002), 16); // the receiver moved 20 m
    await settle();
    await tester.pump(const Duration(seconds: 5));
    await settle();
    final (after, blank) = tilesShown(tester);
    await tester.pumpWidget(const MaterialApp(home: SizedBox()));
    await settle();
    FlutterError.onError = framework;
    return (before, after, blank, fp.dlogTail.join("\n"));
  }

  // L20-D1 (FAILS) map_screen.dart:42 osmTiles() NetworkTileProvider(silenceExceptions: true).
  // A car tablet or a field tablet whose map has loaded its tiles, then loses the network (out
  // of coverage, the receiver's own Wi-Fi, a tunnel); the person zooms in one step (pinch or
  // the + button) and the receiver moves on 20 m, so the map follows. flutter_map keeps
  // the tiles it already has on screen under a tile that FAILED ("Not displayable, so that
  // loaded tiles of other zoom levels stay visible in its place", tile_image.dart
  // _onImageLoadError). With silenceExceptions a failed tile is not an error any more: it
  // "loads" as a 1x1 transparent picture, counts as ready, and the loaded tiles under it are
  // dropped at the next map move. The map the person was reading goes blank (the puck on an
  // empty background) exactly when the network is gone and nothing can replace it; measured
  // here: 6 loaded tiles on screen -> 0, 12 transparent stand-ins. The first block is the
  // premise: the same steps with flutter_map's stock provider (the code before L19) keep the
  // loaded tiles.
  testWidgets('L20-D1 a map that lost the network keeps the tiles it already shows when it zooms in', (tester) async {
    final (b0, a0, _, _) =
        await zoomInOffline(tester, () => TileLayer(urlTemplate: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png'), const LatLng(48.2082, 16.3738));
    expect(b0, greaterThan(0), reason: "premise: the map showed the server's tiles at zoom 15");
    expect(a0, greaterThan(0), reason: "premise: flutter_map's stock provider keeps the loaded tiles under the failed ones");
    final (b1, a1, blank, s) = await zoomInOffline(tester, osmTiles, const LatLng(52.5200, 13.4050));
    expect(b1, greaterThan(0), reason: "premise: the app's map showed the server's tiles at zoom 15");
    expect(s, isNot(contains("openstreetmap")), reason: "L19 holds: no tile address in the trace:\n$s");
    expect(a1, greaterThan(0),
        reason: "the app's map showed $b1 loaded tiles; after the network was lost, one zoom step and a 20 m move it shows "
            "$a1 of them and $blank transparent stand-ins: the map went blank");
  });

  // Checked (PASSES): with the network up the app's tile layer shows the server's tiles, in the
  // full map and in the connected screen's preview, and writes nothing.
  testWidgets('L20 checked: the full map and the preview show tiles with the silent provider', (tester) async {
    await start();
    tester.view.physicalSize = const Size(800, 600);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    final net = TileNet();
    final prevHttp = HttpOverrides.current;
    HttpOverrides.global = net;
    addTearDown(() => HttpOverrides.global = prevHttp);
    const here = LatLng(35.6586, 139.7454);
    mapExternalDevPos.value = here;
    mapExternalDevPosOri.value = here;
    isBtConnected.value = true;
    Widget inApp(Widget child) => PrefService(service: app.prefService, child: MaterialApp(home: Scaffold(body: child)));
    Future<void> settle() async {
      for (var i = 0; i < 8; i++) {
        await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 50)));
        await tester.pump(const Duration(milliseconds: 200));
      }
    }

    await tester.pumpWidget(inApp(const MapScreen()));
    await settle();
    final full = tilesShown(tester).$1;
    await tester.pumpWidget(inApp(ListView(children: const [MapPreviewSection()])));
    await settle();
    final preview = tilesShown(tester).$1;
    await tester.pumpWidget(inApp(const SizedBox()));
    await settle();
    isBtConnected.value = false;
    final s = fp.dlogTail.join("\n");
    expect(net.asked.every((u) => u.host == "tile.openstreetmap.org"), isTrue);
    expect(full, greaterThan(0), reason: "the full map shows tiles");
    expect(preview, greaterThan(0), reason: "the preview shows tiles");
    expect(s, isNot(contains("openstreetmap")), reason: s);
    expect(s, isNot(contains("ERROR")), reason: s);
  });

  // Checked (PASSES): errors of the two other ways out of the app that carry a web address. The
  // Report sheet's GitHub link holds the end of the log, the "Share position" text holds the
  // position: when Android has no app for a link, url_launcher's error names the link. The
  // trace keeps what failed (the error code, the stack) and no address.
  test('L20 checked: a link no app took is named by its error, not by its address', () {
    final issue = uncaughtText(
        PlatformException(
            code: "ACTIVITY_NOT_FOUND",
            message: "No Activity found to handle intent { https://github.com/ykasidit/bluetooth_gnss/issues/new?title=x&body=connected%20to%20RTK%20base }"),
        StackTrace.fromString("#0 _LogPageState._report (package:bluetooth_gnss/log_viewer.dart:432:18)"));
    expect(issue, contains("ACTIVITY_NOT_FOUND"));
    expect(issue, contains("log_viewer.dart:432"), reason: "the stack stays: $issue");
    expect(issue, isNot(contains("github.com")), reason: issue);
    expect(issue, isNot(contains("RTK")), reason: issue);
    final tile = flutterErrorText(FlutterErrorDetails(
        exception: Exception("HTTP request failed, statusCode: 403, https://tile.openstreetmap.org/18/232831/103246.png"),
        library: "image resource service"));
    expect(tile, contains("statusCode: 403"), reason: "what failed stays: $tile");
    expect(tile, isNot(contains("232831")), reason: tile);
  });
}
