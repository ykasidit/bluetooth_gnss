// Review round "log 16" of the trace-log work (commit ae3722c), Dart side. Read for this
// round: the NTRIP and logging settings as they reach the trace (app_log.dart
// logSettingChanges / settingLogText), the Corrections line (ui_logic.dart ntripLine) and
// the engine-event handler (channels.dart). No finding met the round's bar on the Dart
// side; the tests below PASS and record what was checked. Production code is not changed.
import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/ui_logic.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

void main() {
  late FakePlatform fp;

  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    lastEnd.value = ("", 0);
    mockStatusReset();
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs(prefs);
  }

  // Checked (PASSES): a person sets up their own caster and switches the rx log and the
  // location CSV on. Each change is one line, and no host, mountpoint, account, password,
  // reference position or chosen folder is in it.
  testWidgets('L16 checked: setting up a caster and the logs writes one masked line per change', (tester) async {
    await start({"use_ntrip": false, "log_bt_rx": false});
    final sub = logSettingChanges(app.prefService, app.appDefaults.keys);
    addTearDown(sub);
    const personal = {
      "ntrip_host": "rtk.roe-farm.example.org",
      "ntrip_mountpoint": "MYBASE01",
      "ntrip_user": "jane.roe@example.org",
      "ntrip_pass": "s3cretPw",
      "ref_lat_lon": "35.6812362,139.7671248",
      "log_bt_rx_log_uri": "content://com.android.externalstorage.documents/tree/primary%3ASurveys%2FRoe",
      "tcp_host": "192.168.1.77",
    };
    for (final e in personal.entries) {
      await app.prefService.set(e.key, e.value);
    }
    await app.prefService.set("use_ntrip", true);
    await app.prefService.set("log_bt_rx", true);
    await tester.pump();
    final s = fp.dlogTail.join("\n");
    for (final e in personal.entries) {
      expect(s, contains("setting: ${e.key} = (set)"));
      expect(s, isNot(contains(e.value)), reason: e.key);
    }
    for (final w in ["roe", "MYBASE", "35.68", "139.76", "Surveys", "192.168"]) {
      expect(s, isNot(contains(w)), reason: w);
    }
    expect(s, contains("setting: log_bt_rx = true"));
    expect(fp.dlogCount, lessThanOrEqualTo(personal.length + 4), reason: s);
  });

  // Checked (PASSES): the Corrections line follows the service's word. (The Java finding
  // l16_j2 is about the count the service hands over, not about this function.)
  test('L16 checked: the Corrections line says waiting until a packet is counted', () {
    expect(ntripLine(configured: true, enabled: true, connected: true, packets: 0), "Connected, waiting for data");
    expect(ntripLine(configured: true, enabled: true, connected: true, packets: 3), "Connected, 3 packets received");
    expect(ntripLine(configured: true, enabled: true, connected: false, packets: 3), "Not connected");
    expect(ntripLine(configured: false, enabled: true, connected: false, packets: 0), "Not set up");
    expect(ntripLine(configured: true, enabled: false, connected: false, packets: 0), "Off");
  });
}
