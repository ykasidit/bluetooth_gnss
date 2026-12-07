// Review round "log 22" of the trace-log work (commit 893a098), Dart side. Read for this
// round: the L21 change (installPrintMask() in app_log.dart, installed from main() before
// installErrorLogging()) and every other way a Dart line reaches logcat without passing it or
// Java's Log.scrub: print() / debugPrint() in lib/ (utils_ui.dart: a failed toast or snackbar,
// the exception only; channels.dart: "dlog failed"), flutter_map 8.4.0 (raw print() only under
// kDebugMode; debugPrint for a failed tile, a failed evict and three gesture words), its tile
// cache's worker isolates (they get a file path named by a UUID of the URL, never the URL),
// Flutter's own console handler (FlutterError.dumpErrorToConsole: debugPrint in a debug build,
// debugPrintStack -> debugPrint in a release build; a "silent" error prints nothing in
// release), PlatformDispatcher.onError (the app's hook answers true, so the engine prints no
// "Unhandled Exception"), the Dart and Android sources of url_launcher, share_plus, pref,
// shared_preferences, wakelock_plus, xterm, package_info_plus and flutter_rust_bridge (only
// url_launcher_android's canLaunch logs an address, and lib/ never calls it; the Rust log
// stream of flutter_rust_bridge is not started).
// No finding met the round's bar on the Dart side. The tests below PASS and record what was
// checked. Production code is not changed.
import 'dart:convert';
import 'dart:io';
import 'dart:ui';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

const tile = "https://tile.openstreetmap.org/15/17876/11362.png";
const share = "https://www.google.com/maps/search/?api=1&query=48.2082,16.3738";

class _Says implements Exception {
  _Says(this.text);
  final String text;
  @override
  String toString() => text;
}

/// Calls of [name] in [src] that are not a longer name's (debugPrint, _print, x.print).
Iterable<RegExpMatch> callsOf(String name, String src) => RegExp("(?<![A-Za-z0-9_.])$name\\(").allMatches(src);

void main() {
  // Checked (PASSES): Flutter's own console output for an error. The framework's handler
  // (FlutterError.presentError -> dumpErrorToConsole) still runs after the app's, and prints:
  // the full report for the first error, "Another exception was thrown: ..." for later ones,
  // and in a release build debugPrintStack(label: the exception's text). All three go through
  // debugPrint, so with main()'s hooks installed what reaches the console (logcat) has the
  // tile's address and the position link masked - in the exception, in its context and in the
  // report's extra lines - while the failure itself stays readable.
  testWidgets("L22 checked: Flutter's own console report of an error is masked like the trace", (tester) async {
    final fp = FakePlatform()..install();
    final framework = FlutterError.onError;
    final dispatcher = PlatformDispatcher.instance.onError;
    final prevPrint = debugPrint;
    final printed = <String>[];
    debugPrint = (String? message, {int? wrapWidth}) => printed.add(message ?? "");
    FlutterError.onError = FlutterError.dumpErrorToConsole; // what presentError is outside a test
    FlutterError.resetErrorCount();
    installPrintMask();
    installErrorLogging();
    FlutterErrorDetails details(String what) => FlutterErrorDetails(
        exception: _Says("L22 $what: HTTP request failed, statusCode: 404, $tile"),
        stack: StackTrace.current,
        library: "image resource service",
        context: ErrorDescription("resolving an image codec for $tile"),
        informationCollector: () => [DiagnosticsProperty<String>("URL", tile), ErrorHint("shared as $share")]);
    FlutterError.reportError(details("first"));
    FlutterError.reportError(details("second"));
    // the release build's route for the first error
    debugPrintStack(label: "L22 release: HTTP request failed, statusCode: 404, $tile", stackTrace: StackTrace.current, maxFrames: 3);
    await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 30)));
    await tester.pump();
    final trace = fp.dlogTail.join("\n");
    debugPrint = prevPrint;
    FlutterError.onError = framework;
    FlutterError.resetErrorCount();
    PlatformDispatcher.instance.onError = dispatcher;
    fp.uninstall();

    final out = printed.join("\n");
    expect(out, contains("L22 first: HTTP request failed, statusCode: 404, (url)"), reason: "premise: the full report was printed:\n$out");
    expect(out, contains("Another exception was thrown: L22 second: HTTP request failed, statusCode: 404, (url)"),
        reason: "premise: the short form of a later error was printed:\n$out");
    expect(out, contains("L22 release: HTTP request failed, statusCode: 404, (url)"), reason: "the release build's form:\n$out");
    for (final bad in ["openstreetmap.org/", "17876", "11362", "google.com", "48.2082", "16.3738", "https:"]) {
      expect(out, isNot(contains(bad)), reason: "the console (logcat) got '$bad':\n$out");
      expect(trace, isNot(contains(bad)), reason: "the trace got '$bad':\n$trace");
    }
    expect(trace, contains("FLUTTER ERROR: L22 first: HTTP request failed, statusCode: 404, (url)"),
        reason: "the trace has the same failure:\n$trace");
  });

  // Checked (PASSES): an async error nobody caught - here the "Share position" button's link
  // refused by the platform, the exception quoting the shared text. The app's hook writes it
  // to the trace masked and answers true: the engine then prints no "Unhandled Exception" line
  // to logcat (it prints one, unmasked, only when the hook is missing or answers false).
  testWidgets("L22 checked: an uncaught async error is handled by the app's hook, so the engine prints nothing",
      (tester) async {
    final fp = FakePlatform()..install();
    final framework = FlutterError.onError;
    final dispatcher = PlatformDispatcher.instance.onError;
    final prevPrint = debugPrint;
    final printed = <String>[];
    debugPrint = (String? message, {int? wrapWidth}) => printed.add(message ?? "");
    FlutterError.onError = (_) {};
    installPrintMask();
    installErrorLogging();
    final handled = PlatformDispatcher.instance.onError!(
        PlatformException(code: "L22 error", message: "No Activity found to handle Intent { act=android.intent.action.SEND }", details: share),
        StackTrace.current);
    await tester.runAsync(() => Future<void>.delayed(const Duration(milliseconds: 30)));
    await tester.pump();
    final trace = fp.dlogTail.join("\n");
    debugPrint = prevPrint;
    FlutterError.onError = framework;
    PlatformDispatcher.instance.onError = dispatcher;
    fp.uninstall();

    expect(handled, isTrue, reason: "the hook must answer true: on false the engine prints the error itself, unmasked");
    expect(trace, contains("DART UNCAUGHT: PlatformException(L22 error, No Activity found"), reason: "the failure is in the trace:\n$trace");
    expect(trace, contains("(url)"), reason: trace);
    for (final bad in ["48.2082", "16.3738", "google.com"]) {
      expect(trace, isNot(contains(bad)), reason: "the trace got '$bad':\n$trace");
      expect(printed.join("\n"), isNot(contains(bad)), reason: "the console got '$bad'");
    }
  });

  // Checked (PASSES): the Dart lines that reach logcat without Java's scrubber are a known,
  // short list. lib/ (the generated Rust bindings aside): print() only for a toast or snackbar
  // that failed, with the exception and not the message; debugPrint() only "dlog failed" and
  // the mask itself. flutter_map (the version this build resolves): every raw print() - one of
  // them names the tile's path, "Failed to cache /z/x/y.png" - stands under kDebugMode, so a
  // release build has none; its debugPrint() calls are the failed tile, the failed evict and
  // three fixed gesture words, all of which pass installPrintMask(). And main() installs the
  // mask before the error hooks and before the first frame.
  test("L22 checked: print and debugPrint in lib/ and in flutter_map are the known ones", () {
    final ours = <String>[];
    for (final f in Directory("lib").listSync(recursive: true).whereType<File>().where((f) => f.path.endsWith(".dart"))) {
      final path = f.path.replaceAll("\\", "/");
      if (path.startsWith("lib/src/rust/") || path.endsWith("frb_generated.dart")) {
        continue;
      }
      final lines = f.readAsLinesSync();
      for (var i = 0; i < lines.length; i++) {
        final l = lines[i].trim();
        if (l.startsWith("//")) {
          continue;
        }
        if (callsOf("print", l).isNotEmpty || callsOf("debugPrint", l).isNotEmpty) {
          ours.add("$path: $l");
        }
      }
    }
    expect(ours, [
      'lib/channels.dart: debugPrint("dlog failed: \$e");',
      'lib/channels.dart: debugPrint("dlog failed: \$e");',
      'lib/utils_ui.dart: print("WARNING: toast failed exception: \$e");',
      'lib/utils_ui.dart: print("WARNING: snackbar failed exception: \$e");',
    ], reason: "a new print in lib/ goes to logcat past both scrubbers: use dlog, or add it here after checking what it can carry");

    final cfg = jsonDecode(File(".dart_tool/package_config.json").readAsStringSync()) as Map<String, dynamic>;
    final pkg = (cfg["packages"] as List<dynamic>).cast<Map<String, dynamic>>().firstWhere((p) => p["name"] == "flutter_map");
    final root = Directory("${Uri.parse(pkg["rootUri"] as String).toFilePath()}/lib");
    expect(root.existsSync(), isTrue, reason: "premise: flutter_map's sources are at ${root.path}");
    var prints = 0;
    final debugPrints = <String>[];
    for (final f in root.listSync(recursive: true).whereType<File>().where((f) => f.path.endsWith(".dart"))) {
      final src = f.readAsStringSync();
      for (final m in callsOf("print", src)) {
        prints++;
        final before = src.substring(m.start > 3000 ? m.start - 3000 : 0, m.start);
        expect(before, contains("kDebugMode"), reason: "${f.path}: a print() that a release build keeps, at offset ${m.start}");
      }
      for (final m in callsOf("debugPrint", src)) {
        final end = src.indexOf(";", m.start);
        debugPrints.add(src.substring(m.start, end).replaceAll(RegExp(r"\s+"), " "));
      }
    }
    expect(prints, greaterThan(0), reason: "premise: the scan finds flutter_map's print calls");
    debugPrints.sort();
    expect(debugPrints, [
      "debugPrint('Multi Finger Gesture winner: Pinch Move')",
      "debugPrint('Multi Finger Gesture winner: Pinch Zoom')",
      "debugPrint('Multi Finger Gesture winner: Rotate')",
      "debugPrint(e.toString())",
      "debugPrint(e.toString())",
      "debugPrint(error.toString())",
    ], reason: "flutter_map ${pkg["rootUri"]} prints something new through debugPrint: read what it can carry");

    final mainSrc = File("lib/main.dart").readAsStringSync();
    final mask = mainSrc.indexOf("installPrintMask();"), hooks = mainSrc.indexOf("installErrorLogging();"), run = mainSrc.indexOf("runApp(");
    expect(mask, greaterThan(0), reason: "main() installs the mask");
    expect(mask < hooks && hooks < run, isTrue, reason: "the mask first, then the error hooks, then the app");
  });
}
