// The Dec 2026 screens driven through the real channel handlers (fake Java side).
import 'package:bluetooth_gnss/app_theme.dart';
import 'package:bluetooth_gnss/banners.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/mock_guide.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55", earbuds = "66:77:88:99:AA:BB";

void main() {
  late FakePlatform fp;

  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    granted_perm = false;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs(prefs);
    for (final k in ["target_bdaddr", "mock_lat_offset_meters", "mock_lon_offset_meters", "mock_alt_offset_meters"]) {
      if (!prefs.containsKey(k)) {
        await app.prefService.remove(k);
      }
    }
    fp.bdMap = {glo: "Garmin GLO 2", earbuds: "Earbuds"};
    fp.bdClass = {earbuds: 0x0400};
  }

  Widget inApp(Widget child) => PrefService(service: app.prefService, child: MaterialApp(home: Scaffold(body: child)));

  void tall(WidgetTester tester) {
    tester.view.physicalSize = const Size(1000, 3000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  Future<void> tick(WidgetTester tester) async {
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  testWidgets('setup: Allow asks for the permissions, then the row is done', (tester) async {
    await start({"target_bdaddr": glo});
    tall(tester);
    fp.permissionsMissing = ["android.permission.BLUETOOTH_CONNECT", "android.permission.ACCESS_FINE_LOCATION"];
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    expect(connectState.value, ConnectState.PendingRequirements);
    expect(find.text("Setup"), findsOneWidget);
    expect(find.textContaining("Nearby devices and Location"), findsWidgets);
    await tester.tap(find.widgetWithText(FilledButton, "Allow"));
    await tester.pump();
    expect(fp.permissionsAsked, isTrue);
    fp.permissionsMissing = [];
    await tick(tester);
    expect(find.widgetWithText(FilledButton, "Allow"), findsNothing);
    expect(connectState.value, ConnectState.ReadyToConnect, reason: connectStatus.value);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('setup: refused for good offers only the app settings', (tester) async {
    await start({"target_bdaddr": glo});
    tall(tester);
    fp.permissionsMissing = ["android.permission.BLUETOOTH_CONNECT"];
    fp.permissionsAsked = true;
    fp.permissionsBlocked = true;
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    expect(find.widgetWithText(FilledButton, "Allow"), findsNothing);
    await tester.tap(find.text("Open app settings"));
    await tester.pump();
    expect(fp.opened, contains("open_app_settings"));
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('setup: Bluetooth off -> Turn on asks Android to switch it on', (tester) async {
    await start({"target_bdaddr": glo});
    tall(tester);
    fp.bluetoothOn = false;
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    expect(connectState.value, ConnectState.PendingRequirements);
    await tester.tap(find.widgetWithText(FilledButton, "Turn on"));
    await tester.pump();
    expect(fp.opened, ["request_enable_bluetooth"]);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('receiver: Choose lists the GLO first, picking it saves it and the button names it', (tester) async {
    await start();
    tall(tester);
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    expect(find.widgetWithText(FilledButton, "Choose"), findsOneWidget);
    await tester.tap(find.widgetWithText(FilledButton, "Choose"));
    await tester.pumpAndSettle();
    expect(find.text("Likely GPS receivers"), findsOneWidget);
    expect(find.text("Other paired devices"), findsOneWidget);
    final y1 = tester.getTopLeft(find.text("Garmin GLO 2")).dy, y2 = tester.getTopLeft(find.text("Earbuds")).dy;
    expect(y1, lessThan(y2), reason: "the receiver is listed above the earbuds");
    expect(find.textContaining(glo), findsNothing, reason: "no full address on screen");
    await tester.tap(find.text("Garmin GLO 2"));
    await tester.pumpAndSettle();
    expect(app.prefService.get<String>("target_bdaddr"), glo);
    await tick(tester);
    expect(find.text("Connect to Garmin GLO 2"), findsOneWidget);
    expect(find.text("Garmin GLO tips"), findsOneWidget);
    await tester.tap(find.text("Connect to Garmin GLO 2"));
    await tester.pump();
    expect(fp.lastConnectArgs!["bdaddr"], glo);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('receiver: the main button picks and connects in one go', (tester) async {
    await start();
    tall(tester);
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    await tester.tap(find.text("Choose receiver and connect"));
    await tester.pumpAndSettle();
    await tester.tap(find.text("Garmin GLO 2"));
    // not pumpAndSettle: the Connecting screen (its spinner) is up at once (R6-A2)
    for (var i = 0; i < 10; i++) {
      await tester.pump(const Duration(milliseconds: 100));
    }
    expect(fp.connectCalls, 1);
    expect(connectState.value, ConnectState.Connecting);
    expect(fp.lastConnectArgs!["bdaddr"], glo);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('receiver: nothing paired -> Pair a receiver opens Bluetooth settings', (tester) async {
    await start();
    tall(tester);
    fp.bdMap = {};
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    await tester.tap(find.widgetWithText(FilledButton, "Pair a receiver"));
    await tester.pump();
    expect(fp.opened, ["open_phone_blueooth_settings"]);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('mock: Show me how opens this maker\'s steps; Done once the app is chosen', (tester) async {
    await start({"target_bdaddr": glo});
    tall(tester);
    fp.mockApp = false;
    fp.devOptions = false;
    fp.deviceInfo = {"manufacturer": "samsung", "brand": "samsung", "model": "SM-A556E", "release": "15", "sdk": 35, "props": <String, String>{}};
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    expect(connectState.value, ConnectState.PendingRequirements);
    await tester.tap(find.text("Show me how"));
    await tester.pumpAndSettle(const Duration(milliseconds: 100), EnginePhase.sendSemanticsUpdate, const Duration(seconds: 1));
    expect(find.byType(MockGuideScreen), findsOneWidget);
    expect(find.text("Steps for Samsung Galaxy"), findsOneWidget);
    expect(find.textContaining("Software information > tap Build number 7 times"), findsOneWidget);
    expect(find.textContaining("Location section"), findsOneWidget, reason: "Android 15: the Location heading");
    final open = tester.widget<FilledButton>(find.widgetWithText(FilledButton, "Open Developer options"));
    expect(open.onPressed, isNull, reason: "Android 15 closes Developer options at once while they are hidden");
    await tester.tap(find.text("Open About phone"));
    await tester.pump();
    expect(fp.opened, contains("open_device_info_settings"));
    // the person unlocks Developer options and picks the app; the 2 s poll sees it
    fp.devOptions = true;
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    expect(tester.widget<FilledButton>(find.widgetWithText(FilledButton, "Open Developer options")).onPressed, isNotNull);
    fp.mockApp = true;
    await tester.pump(const Duration(seconds: 2));
    await tester.pump();
    expect(find.text("Done. Go back and connect."), findsOneWidget);
    await tester.tap(find.widgetWithText(FilledButton, "Back"));
    await tester.pumpAndSettle(const Duration(milliseconds: 100), EnginePhase.sendSemanticsUpdate, const Duration(seconds: 1));
    expect(find.byType(MockGuideScreen), findsNothing);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('mock guide: an unknown maker gets the Android steps and the web search', (tester) async {
    await start();
    tall(tester);
    fp.devOptions = false;
    fp.mockApp = false;
    fp.deviceInfo = {"manufacturer": "Fairphone", "brand": "Fairphone", "model": "FP5", "release": "14", "sdk": 34, "props": <String, String>{}};
    await tester.pumpWidget(inApp(const MockGuideScreen()));
    await tester.pump();
    await tester.pump();
    expect(find.text("Steps for most Android phones"), findsOneWidget);
    expect(find.textContaining("Search the web for Fairphone FP5"), findsOneWidget);
    // Other phone: the person picks the family by hand
    await tester.tap(find.text("Other phone"));
    await tester.pumpAndSettle(const Duration(milliseconds: 100), EnginePhase.sendSemanticsUpdate, const Duration(seconds: 1));
    await tester.tap(find.text("Amazon Fire tablet"));
    await tester.pumpAndSettle(const Duration(milliseconds: 100), EnginePhase.sendSemanticsUpdate, const Duration(seconds: 1));
    expect(find.textContaining("tap Serial Number 7 times"), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('last session end: the reason is shown, a new connect clears it', (tester) async {
    await start({"target_bdaddr": glo});
    tall(tester);
    fp.lastEndReason = "Lost the connection to Garmin GLO 2. Is it still switched on and in range?";
    fp.lastEndTs = DateTime.now().millisecondsSinceEpoch;
    await tester.pumpWidget(inApp(const ConnectScreen()));
    await tick(tester);
    await tick(tester);
    expect(find.textContaining("Lost the connection to Garmin GLO 2"), findsOneWidget);
    await tester.tap(find.text("Connect to Garmin GLO 2"));
    await tester.pump();
    await tester.pump();
    expect(fp.calls["clear_last_end"], greaterThanOrEqualTo(1));
    expect(find.textContaining("Lost the connection"), findsNothing);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('test offset: a banner says so, Remove offset sets all three to 0 and tells the service', (tester) async {
    await start({"target_bdaddr": glo, "mock_lat_offset_meters": "25.0"});
    tall(tester);
    await tester.pumpWidget(inApp(const OffsetBanner()));
    await tester.pump();
    expect(find.text("Remove offset"), findsOneWidget);
    await tester.tap(find.text("Remove offset"));
    await tester.pump();
    await tester.pump();
    for (final k in ["mock_lat_offset_meters", "mock_lon_offset_meters", "mock_alt_offset_meters"]) {
      expect(app.prefService.get<String>(k), "0.0", reason: k);
    }
    expect(fp.calls["setLiveArgs"], 1);
    expect(find.text("Remove offset"), findsNothing);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('NTRIP Test: OK with the stream count, or the reason', (tester) async {
    await start({"use_ntrip": true, "ntrip_host": "caster.example", "ntrip_port": "2101", "ntrip_mountpoint": "A"});
    tall(tester);
    await tester.pumpWidget(inApp(const SettingsScreen()));
    await tester.pump();
    await tester.ensureVisible(find.widgetWithText(OutlinedButton, "Test"));
    await tester.pump(); // the Look section grew (WP10): lay out the scrolled list before the tap
    await tester.tap(find.widgetWithText(OutlinedButton, "Test"));
    await tester.pump();
    expect(fp.calls["get_mountpoint_list"], 1);
    fp.sendSettings({
      "callback_src": "get_mountpoint_list",
      "callback_payload": [
        "STR;A;x;RTCM 3.2;1005(10);2;GPS;SNIP;THA;13.75;100.50;1;0;sNTRIP;none;B;N;0;",
        "STR;B;x;RTCM 3.2;1005(10);2;GPS;SNIP;THA;13.75;100.50;1;0;sNTRIP;none;B;N;0;",
      ],
    });
    await tester.pump(const Duration(milliseconds: 100));
    expect(find.text("OK, the caster lists 2 streams"), findsOneWidget);
    expect(find.text("Choose a stream:"), findsNothing, reason: "Test does not open the list");
    await tester.tap(find.widgetWithText(OutlinedButton, "Test"));
    await tester.pump();
    fp.sendSettings({"callback_src": "get_mountpoint_list", "callback_payload": <String>[], "callback_error": "connection refused"});
    await tester.pump(const Duration(milliseconds: 100));
    expect(find.text("Could not get the stream list: connection refused"), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('NTRIP off: the caster fields are hidden and the service is told disable_ntrip', (tester) async {
    await start({"use_ntrip": true, "disable_ntrip": false, "ntrip_host": "caster.example"});
    tall(tester);
    await tester.pumpWidget(inApp(const SettingsScreen()));
    await tester.pump();
    expect(find.text("Caster host"), findsOneWidget);
    await tester.tap(find.text("Use RTK corrections (NTRIP)"));
    await tester.pump();
    await tester.pump();
    expect(app.prefService.get<bool>("disable_ntrip"), isTrue);
    expect(find.text("Caster host"), findsNothing);
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('Settings > Look: Light switches the whole app, and it is kept', (tester) async {
    await start({"app_theme": "navy"});
    tall(tester);
    app.themeId.value = "navy";
    await tester.pumpWidget(PrefService(
        service: app.prefService,
        child: ValueListenableBuilder<String>(
            valueListenable: app.themeId,
            builder: (context, id, _) => MaterialApp(theme: themeFor(id), home: const Scaffold(body: SettingsScreen())))));
    await tester.pump(const Duration(milliseconds: 300));
    expect(Theme.of(tester.element(find.text("Look"))).colorScheme.brightness, Brightness.dark);
    await tester.tap(find.text("Dark navy (default)"));
    await tester.pumpAndSettle();
    await tester.tap(find.text("Light").last);
    await tester.pumpAndSettle();
    expect(app.prefService.get('app_theme'), "light");
    expect(Theme.of(tester.element(find.text("Look"))).colorScheme.brightness, Brightness.light);
    app.themeId.value = "navy";
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('mock guide: a video link opens outside the app', (tester) async {
    await start();
    tall(tester);
    fp.devOptions = false;
    fp.mockApp = false;
    fp.deviceInfo = {"manufacturer": "samsung", "brand": "samsung", "model": "SM-S921B", "release": "16", "sdk": 36};
    final opened = <String>[];
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(const MethodChannel('plugins.flutter.io/url_launcher'), (call) async {
      final a = call.arguments as Map<Object?, Object?>;
      if (call.method == 'launch') {
        opened.add(a['url'] as String);
      }
      return true;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(const MethodChannel('plugins.flutter.io/url_launcher'), null));
    await tester.pumpWidget(inApp(const MockGuideScreen()));
    await tester.pump();
    await tester.pump();
    expect(find.textContaining("Samsung UK"), findsOneWidget);
    await tester.tap(find.textContaining("Samsung UK"));
    await tester.pump();
    expect(opened, ["https://www.youtube.com/watch?v=7817x7VsK1Y"]);
    await tester.pumpWidget(const SizedBox());
  });
}
