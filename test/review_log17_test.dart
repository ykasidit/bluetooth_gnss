// Review round "log 17" of the trace-log work (commit 8d23de1), Dart side. Read for this
// round: the stream-list answer as the Java side really hands it over after L16
// (ntrip_conn_mgr.get_mount_point_list through the buffered stream: every line to the end of
// the answer, with its CR LF, header lines and "ENDSOURCETABLE" included, sorted) and what
// settings_screen.dart does with it and writes to the trace. No finding met the round's bar
// on the Dart side; the test below PASSES and records what was checked. Production code is
// not changed.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/settings_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

void main() {
  late FakePlatform fp;

  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs(prefs);
  }

  Widget inApp(Widget child) => PrefService(service: app.prefService, child: MaterialApp(home: Scaffold(body: child)));

  // Checked (PASSES): "Test" on the person's own caster. The list comes as the Java side
  // gives it: rows ending in CR LF, the answer's other header lines, a blank line, CAS / NET
  // rows, a short STR row and "ENDSOURCETABLE". The screen counts the stream rows only, and
  // the trace gets counts: no mountpoint, town, position or caster software line.
  testWidgets('L17 checked: a raw sourcetable answer is counted, and only counts reach the trace', (tester) async {
    await start({"use_ntrip": true, "ntrip_host": "rtk.roe-farm.example.org", "ntrip_port": "2101", "ntrip_mountpoint": "MYBASE01"});
    tester.view.physicalSize = const Size(1000, 3000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(inApp(const SettingsScreen()));
    await tester.pump();
    await tester.ensureVisible(find.widgetWithText(OutlinedButton, "Test"));
    await tester.pump(); // the Look section grew (WP10): lay out the scrolled list before the tap
    await tester.tap(find.widgetWithText(OutlinedButton, "Test"));
    await tester.pump();
    expect(fp.calls["get_mountpoint_list"], 1);
    final before = fp.dlogCount;
    fp.sendSettings({
      "callback_src": "get_mountpoint_list",
      "callback_payload": [
        "\r\n",
        "CAS;rtk.roe-farm.example.org;2101;RoeCaster;Roe;0;USA;39.80;-89.64;0.0.0.0;0;http://roe-farm.example.org\r\n",
        "Content-Length: 412\r\n",
        "Content-Type: text/plain\r\n",
        "ENDSOURCETABLE\r\n",
        "NET;RoeNet;Roe;B;N;http://roe-farm.example.org;none;jane.roe@example.org;none\r\n",
        "STR;MYBASE01;Springfield;RTCM 3.2;1005(10),1077(1);2;GPS;SNIP;USA;39.80;-89.64;1;0;sNTRIP;none;B;N;0;\r\n",
        "STR;OTHERBASE;Shelbyville;RTCM 3.2;1005(10),1077(1);2;GPS;SNIP;USA;39.41;-88.79;1;0;sNTRIP;none;B;N;0;\r\n",
        "STR;SHORT;x\r\n",
        "Server: NTRIP RoeCaster 2.0.45/2.0\r\n",
      ],
    });
    await tester.pump(const Duration(milliseconds: 100));
    // WP1: only streams that can be offered are counted (the short STR row is skipped)
    expect(find.text("OK, the caster lists 2 streams"), findsOneWidget);
    final s = fp.dlogTail.join("\n");
    for (final w in ["MYBASE", "OTHERBASE", "Springfield", "Shelbyville", "39.80", "39.41", "roe", "Roe", "jane", "SNIP", "2.0.45"]) {
      expect(s, isNot(contains(w)), reason: w);
    }
    expect(s, contains("got mpl: 10 rows"));
    expect(fp.dlogCount - before, lessThanOrEqualTo(6), reason: s);
    await tester.pumpWidget(const SizedBox());
  });
}
