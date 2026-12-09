// Review round R21, reviewer A (the road trip with a Bluetooth Classic receiver, truthful text).
// Real App over the fake Java side; one test per finding, each failing on 0a9c802.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen_idle.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/ntrip_profiles.dart' show ggaSources, ggaSourceLabels;
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

void main() {
  late FakePlatform fp;

  Future<void> start(WidgetTester tester, String lang) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    granted_perm = false;
    mockStatusReset();
    sessionReceiverName.value = "";
    sessionSeen = false;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"source": "bt", prefAppLang: lang});
    await setAppLang(lang);
    addTearDown(() => setAppLang(langEn));
    tester.view.physicalSize = const Size(360, 6000);
    tester.view.devicePixelRatio = 1.0;
    addTearDown(tester.view.reset);
  }

  /// The first run's permission step as the App shows it.
  Future<String> explainer(WidgetTester tester) async {
    fp.permissionsMissing = ["android.permission.BLUETOOTH_CONNECT", "android.permission.ACCESS_FINE_LOCATION"];
    await tester.pumpWidget(const app.App());
    await tester.pump();
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
    final w = find.descendant(of: find.byType(PermissionExplainer), matching: find.byType(Text));
    expect(w, findsOneWidget, reason: "premise: the permission step is open and explained");
    return tester.widget<Text>(w).data!;
  }

  // R21-A1: the app offers "The phone's position" as the position sent to the corrections
  // caster (ggaSources 'phone': the service then listens to the phone's GPS / network
  // location), so the Location permission's explanation cannot say the app never reads it.
  testWidgets('R21-A1 the Location explanation does not deny a use the app offers', (tester) async {
    expect(ggaSources, contains('phone'), reason: "premise: the phone's position is a choice");
    await start(tester, langEn);
    final en = await explainer(tester);
    expect(en, isNot(contains("does not read your phone's own position")));
    // what it says instead names the one use, in the words of the setting
    expect(en, contains("only if you choose"));
    expect(en, contains(ggaSourceLabels['phone']!));
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('R21-A1 the same in Japanese', (tester) async {
    await start(tester, langJa);
    final ja = await explainer(tester);
    expect(ja, isNot(contains("端末自身の位置を読み取りません")));
    expect(ja, contains(ggaSourceLabels['phone']!)); // as the setting is named
    expect(ja, contains("付近のデバイス"), reason: "translated, not the English key");
    await tester.pumpWidget(const SizedBox());
  });
}
