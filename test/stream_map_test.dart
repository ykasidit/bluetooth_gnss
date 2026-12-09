// WP19 stream map: which streams can be placed (casters write 0.00 / 0.00 for "no position"),
// the first view, and the chooser's map: search filters the pins, a tap shows the stream, Choose
// returns its mountpoint, the list keeps working, nothing of it reaches the trace.
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_map/flutter_map.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:bluetooth_gnss/map_base.dart';
import 'package:bluetooth_gnss/ntrip_logic.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart';

import 'support/fake_platform.dart';

StreamRow row(String m, double? lat, double? lon, {String country = "THA"}) =>
    StreamRow(m, m.toLowerCase(), "RTCM 3.2", "", "GPS", "net", country, lat, lon, null);

void main() {
  test('placed streams: a position other than 0, 0 and in range; capped', () {
    expect(streamPlaced(row("A", 13.7, 100.5)), isTrue);
    expect(streamPlaced(row("B", 0, 0)), isFalse, reason: "0.00 / 0.00 = not given");
    expect(streamPlaced(row("C", 0, 12.5)), isTrue, reason: "on the equator is a position");
    expect(streamPlaced(row("D", null, 100)), isFalse);
    expect(streamPlaced(row("E", 91, 0)), isFalse);
    expect(streamPlaced(row("F", 10, -181)), isFalse);
    final many = [for (var i = 0; i < streamMapMax + 50; i++) row("M$i", 1 + i * 1e-3, 2)];
    expect(placedStreams(many).length, streamMapMax);
    expect(placedStreams([]), isEmpty);
  });

  test('first view: around the position and its nearest streams, else every stream, else none', () {
    final rows = [row("NEAR", 13.8, 100.6), row("FAR", 35.6, 139.7), row("MID", 18.8, 98.9)];
    expect(streamBounds(rows, (13.7, 100.5), near: 1), (13.7, 100.5, 13.8, 100.6));
    expect(streamBounds(rows, null), (13.8, 98.9, 35.6, 139.7));
    expect(streamBounds([], null), isNull);
    expect(streamBounds([], (13.7, 100.5)), (13.7, 100.5, 13.7, 100.5), reason: "the position alone");
  });

  testWidgets('the chooser on a map: pins filtered by the search, tap, Choose returns the mountpoint', (tester) async {
    final fp = FakePlatform()..install();
    mapBaseReset();
    final rows = [row("BKK1", 13.75, 100.5), row("CHIBA", 35.6, 140.1, country: "JPN"), row("NOPOS", 0, 0)];
    String? got = "unset";
    await tester.pumpWidget(MaterialApp(
      home: Builder(
        builder: (context) => TextButton(
          onPressed: () async => got = await showStreamChooser(context, rows, ref: (13.7, 100.5)),
          child: const Text("open"),
        ),
      ),
    ));
    await tester.tap(find.text("open"));
    await tester.pumpAndSettle();
    expect(find.text("3 of 3 streams"), findsOneWidget);
    await tester.enterText(find.byKey(const ValueKey('stream_search')), 'a');
    await tester.pump();
    await tester.tap(find.byKey(const ValueKey('stream_view_toggle')));
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 100));
    expect(find.byKey(const ValueKey("stream_map")), findsOneWidget);
    expect(tester.widget<TextField>(find.byKey(const ValueKey('stream_search'))).controller!.text, 'a',
        reason: "the search is kept across the switch");
    expect(find.text("2 of 3 streams have a position"), findsOneWidget, reason: "BKK1, CHIBA; NOPOS has none");
    expect(find.byKey(const ValueKey("stream_pin_NOPOS")), findsNothing);
    await tester.enterText(find.byKey(const ValueKey('stream_search')), 'jpn');
    await tester.pump();
    expect(find.text("1 of 1 streams have a position"), findsOneWidget);
    expect(find.byKey(const ValueKey("stream_pin_BKK1")), findsNothing);
    expect(find.byKey(const ValueKey("stream_map_picked")), findsNothing);
    // the map's first view is around the position and the nearest stream: the pin is on screen
    final pin = find.byKey(const ValueKey("stream_pin_CHIBA"));
    expect(pin, findsOneWidget);
    await tester.tap(pin);
    await tester.pump();
    expect(find.descendant(of: find.byKey(const ValueKey("stream_map_picked")), matching: find.text("CHIBA")), findsOneWidget);
    await tester.tap(find.byKey(const ValueKey("stream_map_choose")));
    await tester.pumpAndSettle();
    expect(got, "CHIBA");
    expect(find.byType(FlutterMap), findsNothing);
    final trace = fp.dlogTail.join("\n");
    expect(trace, isNot(contains("CHIBA")));
    expect(trace, isNot(contains("35.6")));

    // back to the list: it still answers by tap
    await tester.tap(find.text("open"));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('stream_view_toggle')));
    await tester.pump();
    await tester.tap(find.byKey(const ValueKey('stream_view_toggle')));
    await tester.pumpAndSettle();
    await tester.tap(find.text("BKK1"));
    await tester.pumpAndSettle();
    expect(got, "BKK1");

    // nothing placeable: the map says so and opens on the world
    await tester.pumpWidget(MaterialApp(
      home: Builder(
        builder: (context) => TextButton(
          onPressed: () async => got = await showStreamChooser(context, [row("NOPOS", 0, 0)]),
          child: const Text("open"),
        ),
      ),
    ));
    await tester.tap(find.text("open"));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const ValueKey('stream_view_toggle')));
    await tester.pump();
    expect(find.text("0 of 1 streams have a position"), findsOneWidget);
    await tester.pumpWidget(const SizedBox());
  });
}
