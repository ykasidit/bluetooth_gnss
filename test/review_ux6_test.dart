// UX review round 6 (Dec 2026: what round 5 changed): one failing test per finding (UX6-n).
// Production code is not changed here. UX6-1 and UX6-2 are Java (test_review_ux6.java).
import 'dart:async';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

void main() {
  // UX6-3 lib/channels.dart:210-224 with bluetooth_gnss_service.java:931-940. The service's
  // counts-only event ("gga_only": GGA arrives, no RMC for 3 s) carries one <talker>_GGA_count
  // and no RMC count. The handler sums the counts found in EACH event and writes both sums, so
  // this event writes 0 into "RMC count" (Receiver details): a receiver whose RMC stops in the
  // middle of a session (reconfigured from another port, RMC refused by the parser for a while)
  // shows "RMC count 0" after thousands of RMC were received - the row that would tell the
  // person "RMC came and then stopped" is the one that is wiped.
  testWidgets('UX6-3 the GGA-only event does not set the RMC count to 0 after RMC had arrived', (tester) async {
    paramMap.clear();
    mockStatusReset();
    final fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": "00:11:22:33:44:55"});
    final sub = initEventChannels();
    paramMapSubscribe("ALL_RMC_count");
    paramMapSubscribe("ALL_GGA_count");
    // a normal epoch: the parser's state with both counts
    fp.send({"GN_GGA_count": 5000, "GN_RMC_count": 5000, "lat": 1.0, "lon": 2.0});
    await tester.pump(const Duration(milliseconds: 100));
    expect(paramMap["ALL_RMC_count"]!.value, 5000);
    // RMC stops; 3 s later the service's counts-only event, once a second
    fp.send({"GN_GGA_count": 5030, "gga_only": true});
    await tester.pump(const Duration(milliseconds: 100));
    final rmc = paramMap["ALL_RMC_count"]!.value;
    final gga = paramMap["ALL_GGA_count"]!.value;
    unawaited(sub.cancel());
    expect(gga, 5030);
    expect(rmc, 5000, reason: "5000 RMC sentences were received this session; the row 'RMC count' now shows $rmc");
  });
}
