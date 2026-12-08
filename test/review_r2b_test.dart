// Review round R2, reviewer B (Dart/Flutter correctness and privacy).
import 'dart:async';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/output_settings.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

void main() {
  // R2-B3 (Dart half)  app_log.dart maskUrls: a raw-TCP corrections link (tcp://host:port, the
  // form ntrip_profiles.dart imports and exports) in an error text kept its host; ntrip://,
  // http(s), ws(s) and ftp were masked.
  test('R2-B3: a tcp:// corrections link in an error is masked like the other network URLs', () {
    final t = uncaughtText(const FormatException("bad link tcp://base.home.lan:5017 given"), null);
    expect(t, isNot(contains("base.home.lan")), reason: t);
    expect(t, contains("(url) given"));
    expect(maskUrls("TCP://192.168.1.9:5017"), "(url)");
    // negative: words that only look similar, and the app's own stack frames, stay
    expect(maskUrls("ntrip: tcp: ok (file:///lib/app_log.dart:1) tcp:/x"), "ntrip: tcp: ok (file:///lib/app_log.dart:1) tcp:/x");
  });

  // R2-B4  output_settings.dart _OutputStatusPageState._poll: an answer that arrives after the
  // page was closed is written into the disposed notifier inside the poll's own try, so the
  // "used after being disposed" error is caught there and logged as "nmea_out_status failed".
  // (The error is a debug assert: a release build writes nothing. The page must still not
  // touch its state after dispose.)
  testWidgets('R2-B4: Output status page: an answer after the page closed touches nothing', (tester) async {
    final logged = <String>[];
    final answer = Completer<Object?>();
    var asked = 0;
    tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(engineChannel, (MethodCall c) async {
      if (c.method == 'nmea_out_status') {
        asked++;
        return answer.future;
      }
      if (c.method == 'dlog' && c.arguments is Map) {
        logged.add("${(c.arguments as Map)['msg']}");
      }
      return null;
    });
    addTearDown(() => tester.binding.defaultBinaryMessenger.setMockMethodCallHandler(engineChannel, null));
    await tester.pumpWidget(const MaterialApp(home: OutputStatusPage()));
    await tester.pump();
    expect(asked, 1, reason: 'premise: one poll is in flight');
    await tester.pumpWidget(const SizedBox()); // the page goes while the service has not answered
    answer.complete(<Object?, Object?>{"server": "listening", "port": 10110, "clients": 1, "client": "off"});
    await tester.pump();
    await tester.pump(const Duration(seconds: 10));
    expect(tester.takeException(), isNull);
    expect(logged.where((l) => l.contains("nmea_out_status failed")), isEmpty, reason: logged.join("\n"));
    expect(asked, 1, reason: 'no poll after the page went');
  });
}
