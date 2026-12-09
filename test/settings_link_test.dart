// WP20 settings from a link: which links are loaded, what the confirmation names, and the dialog
// flow over a fake fetch (the real fetch over a loopback https server is settings_link_net_test).
import 'dart:async';
import 'dart:convert';

import 'package:bluetooth_gnss/l10n_ja.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/settings_file.dart';
import 'package:bluetooth_gnss/settings_link.dart';
import 'package:bluetooth_gnss/settings_transfer.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

String fileOf(Map<String, Object?> settings) =>
    jsonEncode({"app": settingsFileApp, "kind": settingsFileKind, "version": 1, "settings": settings});

const secretUrl = "https://cfg.example/fleet.json?key=TOPSECRETKEY";

void main() {
  group('which links are loaded', () {
    test('https links only, checked whole', () {
      expect(settingsUrlError("https://example.com/s.json"), isNull);
      expect(settingsUrlError("  https://example.com:8443/a?b=c \n"), isNull, reason: "ASCII blanks around are trimmed");
      expect(settingsUrlOf(" https://example.com/x ").toString(), "https://example.com/x");
      expect(settingsUrlError("HTTPS://EXAMPLE.com/x"), isNull);
      for (final bad in [
        "",
        "   ",
        "http://example.com/s.json",
        "ftp://example.com/s.json",
        "file:///sdcard/s.json",
        "content://x/y",
        "example.com/s.json",
        "https:///nohost",
        "https://user:pass@example.com/s.json",
        "https://example.com/a b",
        "https://example.com/a b",
        " https://example.com/",
        "https://example.com/\nx",
        "https://example.com:99999/",
        "https://example.com:0/",
        "https://${"a" * settingsUrlMax}.com/",
      ]) {
        expect(settingsUrlError(bad), isNotNull, reason: bad);
        expect(settingsUrlOf(bad), isNull, reason: bad);
      }
      expect(settingsUrlRefusal(Uri.parse("http://x/")), "Only https links are loaded.");
      expect(settingsUrlRefusal(Uri.parse("https://a@x/")), isNotNull);
    });

    test('every refusal text has Japanese', () {
      for (final s in [
        "Enter a link.",
        "The link is too long.",
        "Not a link: it has a space or a control character in it.",
        "Not a link.",
        "Only https links are loaded.",
        "A link with a name or password in it is not loaded.",
      ]) {
        expect(jaText.containsKey(s), isTrue, reason: s);
      }
    });
  });

  group('what the confirmation names', () {
    test('only values that differ, private ones without their value', () {
      final stored = <String, Object?>{'speed_unit': 'auto', 'ntrip_pass': 'old', 'reconnect': true, 'mock_lat_offset_meters': '1.5'};
      final r = settingsImport(fileOf({'speed_unit': 'mph', 'ntrip_pass': 'new', 'reconnect': true, 'mock_lat_offset_meters': 1.5}));
      expect(r.ok, isTrue, reason: "${r.refused}");
      final c = settingsChanges(r, (k) => stored[k]);
      expect(c.map((x) => x.key), ['ntrip_pass', 'speed_unit'], reason: "same bool and the same number typed as text are no change");
      expect(c[0].private, isTrue);
      expect(c[0].now, "");
      expect(c[0].then, "", reason: "a private value is never shown");
      expect(c[1].now, "auto");
      expect(c[1].then, "mph");
      final unset = settingsChanges(settingsImport(fileOf({'speed_unit': 'auto'})), (_) => null);
      expect(unset.single.now, "-");
      expect(settingShown("x" * 100), "${"x" * settingShownMax}...");
    });
  });

  testWidgets('Load from a link: refused link, fetch failure, refused file, confirmation, store', (tester) async {
    final fp = FakePlatform()..install();
    await initPrefs({'speed_unit': 'auto', 'ntrip_pass': 'old-pass'});
    var answer = const SettingsFetch.ok("");
    final asked = <Uri>[];
    Future<SettingsFetch> fake(Uri u, Future<void> cancel) async {
      asked.add(u);
      return answer;
    }

    await tester.pumpWidget(PrefService(
      service: app.prefService,
      child: MaterialApp(
        home: Scaffold(
          body: Builder(
            builder: (context) => TextButton(
              key: const ValueKey("go"),
              onPressed: () => loadSettingsFromLink(context, fetch: fake),
              child: const Text("go"),
            ),
          ),
        ),
      ),
    ));

    Future<void> open(String link) async {
      await tester.tap(find.byKey(const ValueKey("go")));
      await tester.pumpAndSettle();
      await tester.enterText(find.byKey(const ValueKey("settings_link_field")), link);
      await tester.tap(find.byKey(const ValueKey("settings_link_go")));
      await tester.pumpAndSettle();
    }

    // an http link is refused in the dialog, nothing fetched
    await open("http://cfg.example/s.json");
    expect(find.text("Only https links are loaded."), findsOneWidget);
    expect(asked, isEmpty);
    await tester.tap(find.text("Cancel"));
    await tester.pumpAndSettle();

    // a fetch failure is said, nothing changes
    answer = const SettingsFetch.fail("Not loaded: the server answered {code}.", "http 404", {"code": 404});
    await open(secretUrl);
    expect(asked.single.toString(), secretUrl);
    expect(find.text("Not loaded: the server answered 404."), findsOneWidget);
    expect(fp.dlogTail.join("\n"), contains("settings: link not loaded (http 404)"));

    // a file with a bad value: refused whole
    answer = SettingsFetch.ok(fileOf({'speed_unit': 'mph', 'reconnect_interval_secs': 7}));
    await open(secretUrl);
    expect(find.text("Settings not imported"), findsOneWidget);
    await tester.tap(find.text("Close"));
    await tester.pumpAndSettle();
    expect(app.prefService.get('speed_unit'), 'auto');

    // a good file: the changes are named, the private one without its value; Cancel keeps all
    answer = SettingsFetch.ok(fileOf({'speed_unit': 'mph', 'ntrip_pass': 'NEW-PASS'}));
    await open(secretUrl);
    expect(find.textContaining("These would change (2)"), findsOneWidget);
    expect(find.text("Speed unit: Automatic -> mph"), findsOneWidget);
    expect(find.text("Corrections (RTK / NTRIP) > Password: (private value, not shown)"), findsOneWidget);
    expect(find.textContaining("NEW-PASS"), findsNothing);
    expect(find.textContaining("1 private setting ("), findsOneWidget);
    await tester.tap(find.text("Cancel"));
    await tester.pumpAndSettle();
    expect(app.prefService.get('ntrip_pass'), 'old-pass');

    await open(secretUrl);
    await tester.tap(find.byKey(const ValueKey("import_go")));
    await tester.pumpAndSettle();
    expect(app.prefService.get('speed_unit'), 'mph');
    expect(app.prefService.get('ntrip_pass'), 'NEW-PASS');
    final trace = fp.dlogTail.join("\n");
    expect(trace, contains("settings: link loaded ("));
    expect(trace, contains("from a link"));
    for (final leak in ["TOPSECRETKEY", "cfg.example", "NEW-PASS", "old-pass"]) {
      expect(trace, isNot(contains(leak)));
    }
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('Cancel while loading closes the connection and changes nothing', (tester) async {
    final fp = FakePlatform()..install();
    await initPrefs({'speed_unit': 'auto'});
    var cancelled = false;
    final never = Completer<SettingsFetch>();
    Future<SettingsFetch> fake(Uri u, Future<void> cancel) {
      unawaited(cancel.then((_) {
        cancelled = true;
        // a late answer after Cancel is ignored
        never.complete(SettingsFetch.ok(fileOf({'speed_unit': 'mph'})));
      }));
      return never.future;
    }

    await tester.pumpWidget(PrefService(
      service: app.prefService,
      child: MaterialApp(
        home: Scaffold(
          body: Builder(
            builder: (context) => TextButton(
              key: const ValueKey("go"),
              onPressed: () => loadSettingsFromLink(context, fetch: fake),
              child: const Text("go"),
            ),
          ),
        ),
      ),
    ));
    await tester.tap(find.byKey(const ValueKey("go")));
    await tester.pumpAndSettle();
    await tester.enterText(find.byKey(const ValueKey("settings_link_field")), secretUrl);
    await tester.tap(find.byKey(const ValueKey("settings_link_go")));
    await tester.pump();
    await tester.pump();
    expect(find.text("Loading settings"), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey("settings_link_cancel")));
    await tester.pumpAndSettle();
    expect(cancelled, isTrue);
    expect(find.text("Loading settings"), findsNothing);
    expect(find.textContaining("These would change"), findsNothing);
    expect(app.prefService.get('speed_unit'), 'auto');
    expect(fp.dlogTail.join("\n"), contains("settings: link not loaded (cancelled)"));
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('the Settings file section offers Load from a link', (tester) async {
    FakePlatform().install();
    await initPrefs();
    await tester.pumpWidget(PrefService(
        service: app.prefService, child: const MaterialApp(home: Scaffold(body: SettingsTransferSection()))));
    expect(find.byKey(const ValueKey("settings_link")), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey("settings_link")));
    await tester.pumpAndSettle();
    expect(find.text("Load settings from a link"), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
  });
}
