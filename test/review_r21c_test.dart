// Review round R21, reviewer C: the Dart side of the core path with a plain
// NMEA receiver. Events go through the real channel handler.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

void main() {
  late FakePlatform fp;

  Future<void> start(WidgetTester tester) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    granted_perm = false;
    mockStatusReset();
    sessionReceiverName.value = "";
    sessionSeen = false;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    fp.bdMap = {glo: "Garmin GLO 2"};
    await initPrefs(
        {"target_bdaddr": glo, "source": "bt", prefAppLang: langEn});
    await setAppLang(langEn);
    tester.view.physicalSize = const Size(412, 6000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  Future<void> tick(WidgetTester tester) async {
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  Future<void> send(WidgetTester tester, Map<String, Object?> e) async {
    fp.send(e);
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  Future<void> done(WidgetTester tester) async {
    fp.btConnected = false;
    sessionSeen = false;
    await tester.pumpWidget(const SizedBox());
  }

  List<String> texts(WidgetTester tester) => [
        for (final e in find.byType(Text).evaluate())
          (e.widget as Text).data ??
              (e.widget as Text).textSpan?.toPlainText() ??
              ""
      ];

  // The parser's state for "$GNRMC,,V,,,,,,,,,,N" + a no-fix GGA + GSA (a
  // receiver before its first fix): the RMC has no date, so its time is -1.
  Map<String, Object?> cold(int n, int now, {int rmcTs = -1}) => {
        "GN_RMC_count": n,
        "GN_GGA_count": n,
        "status": "Invalid",
        "ANY_status": "Invalid",
        "lat": null,
        "lon": null,
        "alt": null,
        "ANY_alt": null,
        "ANY_rmc_ts": rmcTs,
        "GN_rmc_ts": rmcTs,
        "hdop": 99.98999786376952,
        "vdop": 99.98999786376952,
        "ANY_pdop": 99.98999786376952,
        "ANY_fix_quality": "Invalid",
        "speed_over_ground": null,
        "true_course": null,
        "ANY_ellipsoidal_height": null,
        "ellipsoidal_height": null,
        "lat_ts": now,
        "rx_rate_hz": 1.0,
        "rx_bytes_per_s": 300.0,
        "status_keys_v": 1,
      };

  testWidgets(
      'R21-C1: a receiver time the receiver did not give is not shown as a 1970 date',
      (tester) async {
    await start(tester);
    final now = DateTime.now().millisecondsSinceEpoch;
    fp.btConnected = true;
    await tester.pumpWidget(const app.App());
    await tick(tester);
    await send(tester, cold(1, now));
    await expandAll(tester);
    await send(tester, cold(2, now));
    // Premise: the cold state reached the screen.
    expect(find.text("Receiver has no fix - nothing is sent"), findsOneWidget);
    expect(rowValue(tester, "Time from GNSS"), "No data");
    for (final t in texts(tester)) {
      expect(t.contains("1970-01-0") || t.contains("1969-12-3"), false,
          reason: t);
    }
    // 0 is no time either.
    await send(tester, cold(3, now, rmcTs: 0));
    expect(rowValue(tester, "Time from GNSS"), "No data");
    // A real time is shown as its date.
    await send(tester, cold(4, now, rmcTs: now));
    final shown = rowValue(tester, "Time from GNSS");
    expect(shown.startsWith("${DateTime.fromMillisecondsSinceEpoch(now).year}-"),
        true,
        reason: shown);
    await done(tester);
  });
}
