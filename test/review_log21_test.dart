// Review round "log 21" of the trace-log work (commit e7cb20a), Dart side. Read for this
// round: the L20 change (osmTiles() with flutter_map's stock tile provider, maskUrls to the
// next blank / quote / angle bracket), flutter_map 8.4.0's NetworkTileImageProvider, TileLayer
// and built-in tile cache (what a failed tile throws and where it is reported), Flutter's
// ImageStreamCompleter.reportError (codec errors are "silent": Flutter's own console handler
// prints nothing for them in a release build), errorLogText's key, and every dlog call that
// writes an exception's text.
// One finding (L21-D1: flutter_map's TileLayer prints every failed tile's error, with the tile's
// address, through debugPrint - logcat in a release build; the L19 silent provider had no such
// errors, the stock provider L20 put back has). The other tests PASS and record what was
// checked. Production code is not changed.
import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:math';
import 'dart:ui';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:flutter/foundation.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:latlong2/latlong.dart';

import 'support/fake_platform.dart';

/// A tile server behind a link that fails in the way [mode] names, as dart:io reports it:
/// "dns" (no network: the lookup fails after a while), "timeout" (a weak link: the connect times out
/// after a while; the local port differs per try), "reset" (the link drops mid-request),
/// "handshake" (a captive portal breaks TLS), "429" (the server refuses with a text body),
/// "html" (a captive portal answers 200 with its login page).
class TileNet extends HttpOverrides {
  String mode = "dns";
  int asked = 0;
  final Random rnd = Random(21);
  @override
  HttpClient createHttpClient(SecurityContext? context) => _TileClient(this);
}

class _TileClient implements HttpClient {
  _TileClient(this.net);
  final TileNet net;
  @override
  Future<HttpClientRequest> openUrl(String method, Uri url) async {
    net.asked++;
    final wait = Duration(milliseconds: 50 + net.rnd.nextInt(500));
    switch (net.mode) {
      case "dns":
        // the resolver gives up after a while, as the other kinds do: a failure thrown in the
        // caller's turn reached the trace only for tiles dropped in that same turn (0 to
        // hundreds by machine load), and "the failure is named" below needs at least one
        await Future<void>.delayed(wait);
        throw const SocketException("Failed host lookup: 'tile.openstreetmap.org'",
            osError: OSError("No address associated with hostname", 7));
      case "timeout":
        await Future<void>.delayed(wait);
        throw SocketException("Connection timed out",
            osError: const OSError("Connection timed out", 110),
            address: InternetAddress("151.101.${net.rnd.nextInt(255)}.${net.rnd.nextInt(255)}"),
            port: 30000 + net.rnd.nextInt(20000));
      case "reset":
        await Future<void>.delayed(wait);
        throw HttpException("Connection reset by peer", uri: url);
      case "handshake":
        await Future<void>.delayed(wait);
        throw const HandshakeException("Handshake error in client (OS Error: CERTIFICATE_VERIFY_FAILED)");
    }
    return _TileRequest(net);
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
  void forEach(void Function(String name, List<String> values) action) => action("content-type", ["text/html"]);
  @override
  dynamic noSuchMethod(Invocation invocation) => null;
}

class _TileRequest implements HttpClientRequest {
  _TileRequest(this.net);
  final TileNet net;
  @override
  final HttpHeaders headers = _Headers();
  @override
  Future<void> addStream(Stream<List<int>> stream) => stream.drain<void>();
  @override
  Future<HttpClientResponse> close() async {
    await Future<void>.delayed(Duration(milliseconds: 50 + net.rnd.nextInt(500)));
    return _TileResponse(net);
  }

  @override
  dynamic noSuchMethod(Invocation invocation) => null;
}

class _TileResponse extends Stream<List<int>> implements HttpClientResponse {
  _TileResponse(this.net);
  final TileNet net;
  @override
  int get statusCode => net.mode == "429" ? 429 : 200;
  @override
  int get contentLength => -1;
  @override
  String get reasonPhrase => net.mode == "429" ? "Too Many Requests" : "OK";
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
      Stream<List<int>>.value(utf8.encode(net.mode == "429" ? "Rate limited" : "<html>Sign in to the network</html>"))
          .listen(onData, onError: onError, onDone: onDone, cancelOnError: cancelOnError);
  @override
  dynamic noSuchMethod(Invocation invocation) => null;
}

/// A tile address as OSM's are: /z/x/y.
final RegExp tilePath = RegExp(r"/\d{1,2}/\d+/\d+");

/// What one run of the offline map left: per kind of failure (tile requests, error lines in
/// the trace, trace lines), the trace, and every line Flutter's debugPrint was given (logcat
/// "I/flutter" in a release build: debugPrint is not compiled out).
typedef MapRun = (Map<String, (int, int, int)>, String, List<String>);
MapRun? _mapRun;

/// The real osmTiles() layer over flutter_map's stock provider, the app's error hooks
/// (installErrorLogging, as main() installs them) and dlog. A car or field tablet whose map is
/// open while the network is gone, weak, behind a captive portal or refused by the tile server;
/// the map is moved and zoomed 150 times per kind of failure (thousands of failed tiles, as
/// hours of a following map make). Run once for both tests below.
Future<MapRun> offlineMap(WidgetTester tester) async {
  if (_mapRun != null) {
    return _mapRun!;
  }
  paramMap.clear();
  connectState.value = ConnectState.Loading;
  final fp = FakePlatform()..install();
  await initPrefs();
  final tf = File("${Directory.systemTemp.createTempSync("btgnss_l21").path}/trace.txt");
  fp.traceFile = tf;
  tester.view.physicalSize = const Size(1280, 800);
  tester.view.devicePixelRatio = 1;
  final net = TileNet();
  final prevHttp = HttpOverrides.current;
  HttpOverrides.global = net;
  final framework = FlutterError.onError;
  final dispatcher = PlatformDispatcher.instance.onError;
  final prevPrint = debugPrint;
  final printed = <String>[];
  // set BEFORE the app's hooks: a fix that wraps debugPrint in installErrorLogging() masks first
  debugPrint = (String? message, {int? wrapWidth}) => printed.add(message ?? "");
  FlutterError.onError = (_) {};
  installPrintMask();
  installErrorLogging();
  Future<void> settle(int k) async {
    for (var i = 0; i < k; i++) {
      await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 30)));
      await tester.pump(const Duration(milliseconds: 100));
    }
  }

  final perMode = <String, (int, int, int)>{};
  var before = 0, linesBefore = 0;
  final rnd = Random(2);
  var here = const LatLng(48.2082, 16.3738);
  for (final mode in ["dns", "timeout", "reset", "handshake", "429", "html"]) {
    net.mode = mode;
    final asked0 = net.asked;
    final c = MapController();
    await tester.pumpWidget(MaterialApp(
        key: ValueKey(mode),
        home: Scaffold(
            body: FlutterMap(
                mapController: c, options: MapOptions(initialCenter: here, initialZoom: 15), children: [osmTiles()]))));
    await settle(4);
    for (var i = 0; i < 150; i++) {
      here = LatLng(here.latitude + 0.003, here.longitude + 0.004);
      c.move(here, 13.0 + rnd.nextInt(5));
      await settle(1 + rnd.nextInt(4));
    }
    await tester.pumpWidget(const MaterialApp(home: SizedBox()));
    await settle(12);
    final now = tf.existsSync() ? tf.readAsStringSync() : "";
    final errs = "FLUTTER ERROR".allMatches(now).length + "DART UNCAUGHT".allMatches(now).length;
    final lines = now.isEmpty ? 0 : now.trimRight().split("\n").length;
    perMode[mode] = (net.asked - asked0, errs - before, lines - linesBefore);
    before = errs;
    linesBefore = lines;
  }
  final s = tf.existsSync() ? tf.readAsStringSync() : "";
  debugPrint = prevPrint;
  FlutterError.onError = framework;
  PlatformDispatcher.instance.onError = dispatcher;
  HttpOverrides.global = prevHttp;
  tester.view.reset();
  fp.uninstall();
  tf.parent.deleteSync(recursive: true);
  return _mapRun = (perMode, s, printed);
}

void main() {
  // L21-D1 (FAILS) map_screen.dart:38 osmTiles() over flutter_map 8.4.0 tile_layer.dart:742
  // `_onTileLoadError`: `debugPrint(error.toString())` for every tile that fails while its
  // layer is alive - no switch turns it off, and debugPrint prints in a release build (Android
  // logcat, tag "flutter"). With the stock provider L20 put back, a failed tile is an error
  // again, and its text ends in the tile's address: "ClientException with SocketException:
  // Failed host lookup: 'tile.openstreetmap.org' (...), uri=https://tile.openstreetmap.org/
  // 15/17873/11361.png" - z/x/y is where the map was (a zoom 17 tile is about 300 m wide). The
  // app's rule counts logcat lines as part of the one log that never holds a position; the
  // trace file is clean (the checked test below), logcat gets one such line per failed tile.
  // Scenario: the map open (full map or the connected screen's preview, which follows the
  // receiver) while the tablet has no network - a car tablet without SIM, a field tablet out of
  // coverage, a receiver's own Wi-Fi; then a logcat capture or an Android bug report is shared.
  // The L19 provider (silenceExceptions) had no failed tiles, so this is new with L20.
  // Passes once what the app installs at start (installErrorLogging, or main() beside it)
  // gives debugPrint the same maskUrls as the trace, or failed tiles stop being printed.
  testWidgets('L21-D1 a failed tile does not print its address to logcat', (tester) async {
    final (perMode, _, printed) = await offlineMap(tester);
    final asked = perMode.values.fold<int>(0, (a, v) => a + v.$1);
    final withAddress = printed.where((l) => l.contains("openstreetmap.org/") || tilePath.hasMatch(l)).toList();
    expect(asked, greaterThan(6000), reason: "premise: the map asked for thousands of tiles");
    expect(withAddress.length, 0,
        reason: "$asked tile requests failed; debugPrint (logcat in a release build) got ${printed.length} lines, "
            "${withAddress.length} of them with a tile's address, e.g.:\n${withAddress.take(3).join("\n")}");
  });

  // Checked (PASSES), same run: per kind of failure the TRACE gets the failure in full once,
  // then a count at the 10th, 100th, 1000th time; no trace line carries a tile address or a
  // piece of one, and what makes two failures "the same" does not differ per tile, per local
  // port or per server address. A refusal with a status code (429) and a captive portal's
  // login page write nothing (the tile's own listener takes the error): the known "blank map
  // writes nothing".
  testWidgets('L21 checked: hours of a busy map without tiles are a few trace lines, none with a tile address',
      (tester) async {
    final (perMode, s, _) = await offlineMap(tester);
    debugPrint("L21 offline map, per kind of failure (tile requests, error lines, trace lines): $perMode");
    for (final e in perMode.entries) {
      expect(e.value.$1, greaterThan(1000), reason: "premise: ${e.key}: the map asked for thousands of tiles");
      expect(e.value.$2, lessThanOrEqualTo(5),
          reason: "${e.key}: ${e.value.$1} failed tiles wrote ${e.value.$2} error lines: full once, then 10th / 100th / 1000th");
      expect(e.value.$3, lessThanOrEqualTo(16), reason: "${e.key}: ${e.value.$3} trace lines (one stack of 8 frames at most)");
    }
    expect(perMode.values.fold<int>(0, (a, v) => a + v.$2), greaterThan(0),
        reason: "premise: failed tiles do reach the trace (a developer sees why the map is empty):\n$s");
    expect(s, contains("Failed host lookup"), reason: "the failure is named:\n$s");
    expect(s, contains("seen 10 times"), reason: "then counted:\n$s");
    expect(s, isNot(contains("openstreetmap.org/")), reason: "a tile address:\n$s");
    expect(s, isNot(contains("https:")), reason: "a web address:\n$s");
    expect(tilePath.hasMatch(s.replaceAll(RegExp(r"\(package:[^)]*\)|\(file:[^)]*\)"), "")), isFalse,
        reason: "a z/x/y fragment outside a stack frame:\n$s");
  });

  // Checked (PASSES): the message forms a failed tile has in flutter_map 8.4.0 with the stock
  // provider (read in image_provider.dart, package:http io_client.dart and dart:io), each for
  // 500 different tiles from different local ports: the text is masked, and all 500 are one
  // failure for errorLogText (full once, then the 10th and the 100th), whatever the tile.
  test('L21 checked: every message form of a failed tile is one failure, whatever the tile', () {
    String url(int i) => "https://tile.openstreetmap.org/${12 + i % 7}/${70000 + i * 37}/${44000 + i * 13}.png";
    final forms = <String, String Function(int)>{
      "status": (i) => "HTTP request failed, statusCode: ${i.isEven ? 429 : 403}, ${url(i)}",
      "lookup": (i) =>
          "ClientException with SocketException: Failed host lookup: 'tile.openstreetmap.org' (OS Error: Name or service not known, errno = -2), uri=${url(i)}",
      "timeout": (i) =>
          "ClientException with SocketException: Connection timed out (OS Error: Connection timed out, errno = 110), address = tile.openstreetmap.org, port = ${40000 + i}, uri=${url(i)}",
      "closed": (i) => "ClientException: Connection closed before full header was received, uri=${url(i)}",
      "redirect": (i) => "ClientException: Redirect limit exceeded, uri=http://192.168.${i % 4}.1/login?dst=${url(i)}",
      "codec": (i) => "Exception: Invalid image data",
    };
    for (final f in forms.entries) {
      final written = <String>[];
      for (var i = 0; i < 500; i++) {
        final d = FlutterErrorDetails(
            exception: _Says(f.value(i)),
            stack: StackTrace.fromString("#0      NetworkTileImageProvider._loadImage (package:flutter_map/src/x.dart:234:33)"),
            library: "image resource service",
            // (errorLogText's counts live as long as the process: the forms differ from the map run's)
            context: ErrorDescription("resolving an image codec"),
            informationCollector: () => [DiagnosticsProperty<String>("URL", url(i))]);
        final t = errorLogText(flutterErrorText(d));
        if (t != null) {
          written.add(t);
        }
      }
      final all = written.join("\n");
      expect(written.length, 3, reason: "${f.key}: full once, the 10th, the 100th:\n$all");
      expect(written[0], contains("NetworkTileImageProvider._loadImage"), reason: "the stack, the first time");
      expect(written[1], endsWith("(seen 10 times)"));
      expect(written[2], endsWith("(seen 100 times)"));
      expect(all, isNot(contains("openstreetmap.org/")), reason: "${f.key}: $all");
      expect(all, isNot(contains("192.168")), reason: "${f.key}: a captive portal's address: $all");
      expect(tilePath.hasMatch(all.replaceAll(RegExp(r"\(package:[^)]*\)"), "")), isFalse, reason: "${f.key}: $all");
      if (f.key == "status") {
        expect(all, contains("statusCode: 4"), reason: "what failed stays: $all");
      }
    }
  });

  // Checked (PASSES): maskUrls runs to a blank, a quote or an angle bracket and keeps what
  // stands after it; it does not take a stack frame, a time or a version for an address.
  test('L21 checked: maskUrls ends at the blank and leaves the rest of the line', () {
    expect(maskUrls("failed, https://tile.openstreetmap.org/15/17876/11362.png (image resource service)"),
        "failed, (url) (image resource service)");
    expect(maskUrls("uri=HTTPS://tile.openstreetmap.org/15/17876/11362.png?q=48.2082,16.3738"), "uri=(url)");
    expect(maskUrls('<a href="https://www.openstreetmap.org/#map=15/48.2082/16.3738">x</a>'), '<a href="(url)">x</a>');
    const frame = "#0      IOClient.send (package:http/src/io_client.dart:227:7)";
    expect(maskUrls(frame), frame);
    const plain = "hb: up 12:34:56, version 2026.12.031, statusCode: 403";
    expect(maskUrls(plain), plain);
  });
}

class _Says implements Exception {
  _Says(this.text);
  final String text;
  @override
  String toString() => text;
}
