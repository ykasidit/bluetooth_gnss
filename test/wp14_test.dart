// WP14 (Dec 2026): the phone's position as the caster's GGA source, the corrections stream's
// systems / bands / station, RTK check hints, corrections data to a file, and the course filter.
// Pure rules first (positive and negative), then the real widgets and connect() args over the
// fake Java side.
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/corrections_view.dart';
import 'package:bluetooth_gnss/gnss_view.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/mock_options_logic.dart';
import 'package:bluetooth_gnss/ntrip_profiles.dart';
import 'package:bluetooth_gnss/recording_logic.dart';
import 'package:bluetooth_gnss/rtk_diag.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const gpsGal = {
  "GPS": {"bands": ["L1", "L2", "L5"], "msm": 7},
  "Galileo": {"bands": ["E1", "E5b"], "msm": 4},
};

RtkInputs inp({
  bool on = true,
  bool connected = true,
  int? up = 120,
  int? last = 1,
  Map<String, Object?> sys = gpsGal,
  Set<String> rx = const {"GPS"},
  int fix = 4,
  int? floatS,
  double? km,
  double? age = 1.0,
}) =>
    RtkInputs(
        on: on, connected: connected, upS: up, lastDataS: last, stream: streamSystems(sys), rxUsed: rx, fix: fix, floatS: floatS, baseKm: km, rxAgeS: age);

List<String> ids(RtkInputs i) => [for (final h in rtkHints(i)) h.id];

void main() {
  group('stream summary', () {
    test('systems in a fixed order, bands and MSM level; malformed entries skipped', () {
      final s = streamSystems({
        "Galileo": {"bands": ["E1"], "msm": 4},
        "GPS": {"bands": ["L1", "L2"], "msm": 7},
        "GLONASS": {"bands": ["G1", "G2"], "msm": 0},
        "BeiDou": "garbage",
        "Mars": {"bands": ["X"], "msm": 7},
      });
      expect([for (final x in s) x.name], ["GPS", "GLONASS", "Galileo"]);
      expect(streamSystemLine(s[0]), "GPS  L1, L2 (MSM7)");
      expect(streamSystemLine(s[1]), "GLONASS  G1, G2 (legacy messages)");
      expect(streamSystems(null), isEmpty);
      expect(streamSystems("x"), isEmpty);
      expect(streamSystemLine(streamSystems({"GPS": {"bands": "L1", "msm": "7"}}).single), "GPS  - (legacy messages)");
    });

    test('station, antenna and GLONASS bias messages by type', () {
      final e = streamExtras({"1005": 3, "1077": 9, "1033": 1, "1230": 2}, glonass: true);
      expect(e, [("Station position", "1005"), ("Antenna description", "1033"), ("GLONASS biases", "1230")]);
      final none = streamExtras({"1077": 9}, glonass: false);
      expect(none, [("Station position", "not sent"), ("Antenna description", "not sent")]);
      expect(streamExtras(null, glonass: true), isEmpty);
      expect(streamExtras({"x": 1}, glonass: true), isEmpty);
    });

    test('receiver systems from the satellites used; talkers unknown or unused are left out', () {
      const sats = [
        Sat("GP", 1, 40, 10, 40, true),
        Sat("GA", 3, 40, 10, 40, true),
        Sat("GL", 70, 40, 10, 40, false),
        Sat("GX", 9, 40, 10, 40, true),
      ];
      expect(receiverSystemsUsed(sats), {"GPS", "Galileo"});
      expect(receiverSystemsUsed(const []), isEmpty);
    });

    test('base distance only with both positions known and sane', () {
      final s = {"base_lat": 13.7563, "base_lon": 100.5018};
      expect(baseDistanceKm(s, 13.7563, 100.5018), closeTo(0, 1e-6));
      expect(baseDistanceKm(s, 14.0, 100.5018)!, closeTo(27.1, 0.2));
      expect(baseDistanceKm(const {}, 14.0, 100.5), isNull);
      expect(baseDistanceKm(s, null, 100.5), isNull);
      expect(baseDistanceKm(s, double.nan, 100.5), isNull);
      expect(baseDistanceKm(s, 91, 100.5), isNull);
      expect(baseDistanceKm({"base_lat": "13", "base_lon": 100}, 14, 100), isNull);
    });

    test('float clock starts at float and stops at anything else', () {
      int? since;
      since = floatSinceStep(since, 5, 1000);
      expect(since, 1000);
      since = floatSinceStep(since, 5, 61000);
      expect(floatSeconds(since, 61000), 60);
      since = floatSinceStep(since, 4, 62000);
      expect(since, isNull);
      expect(floatSeconds(since, 62000), isNull);
      expect(floatSinceStep(null, -1, 5), isNull);
    });
  });

  group('RTK check rules', () {
    test('corrections off: nothing; RTK fixed with data flowing: nothing', () {
      expect(ids(inp(on: false, connected: false)), isEmpty);
      expect(ids(inp()), isEmpty);
    });

    test('no corrections arriving', () {
      expect(ids(inp(connected: false)), ["none"]);
    });

    test('stale stream: from 10 s without data, not before', () {
      expect(ids(inp(last: 9)), isEmpty);
      expect(ids(inp(last: 10)), ["stale"]);
      expect(rtkHints(inp(last: 75)).single.cause, "The caster sends nothing for 1 min 15 s");
      expect(ids(inp(last: null)), isEmpty, reason: "unknown is not stale");
    });

    test("the receiver's own age of corrections too old while data flows", () {
      expect(ids(inp(fix: 5, age: 31)), ["rx_old"]);
      expect(ids(inp(fix: 5, age: 30)), isEmpty);
      expect(ids(inp(fix: 5, age: 45, last: 20)), ["stale"], reason: "the stream itself is stale: that is the cause");
    });

    test('stream without the systems the receiver uses', () {
      expect(ids(inp(fix: 1, rx: {"BeiDou"}, age: null, up: 5)), ["no_common"]);
      expect(rtkHints(inp(fix: 1, rx: {"BeiDou", "QZSS"}, age: null, up: 5)).single.cause,
          "The stream has no data for the systems the receiver uses (QZSS, BeiDou)");
      expect(ids(inp(fix: 5, rx: {"GPS", "BeiDou"})), ["missing"]);
      expect(ids(inp(fix: 4, rx: {"GPS", "BeiDou"})), isEmpty, reason: "fixed: no advice about extra systems");
      expect(ids(inp(fix: 5, rx: {"GPS", "SBAS"})), isEmpty, reason: "SBAS is not an RTK system");
      expect(ids(inp(fix: 5, rx: const {})), isEmpty, reason: "unknown receiver systems say nothing");
      expect(ids(inp(fix: 5, rx: {"BeiDou"}, sys: const {})), isEmpty, reason: "an unknown stream says nothing");
    });

    test('corrections arrive, the fix stays autonomous after a minute', () {
      expect(ids(inp(fix: 1, age: null, up: 60)), ["not_used"]);
      expect(ids(inp(fix: 1, age: null, up: 59)), isEmpty);
      expect(ids(inp(fix: 1, age: 2, up: 600)), isEmpty, reason: "the receiver reports an age: it uses them");
      expect(ids(inp(fix: 2, age: null, up: 600)), isEmpty, reason: "DGNSS uses them");
      expect(ids(inp(fix: 0, age: null, up: 600)), isEmpty, reason: "no fix is not this cause");
      expect(ids(inp(fix: -1, age: null, up: 600)), isEmpty);
    });

    test('RTK float for 5 min', () {
      expect(ids(inp(fix: 5, floatS: 299)), isEmpty);
      expect(ids(inp(fix: 5, floatS: 300)), ["float"]);
      expect(rtkHints(inp(fix: 5, floatS: 3700)).single.cause, "RTK float for 1 h 1 min");
      expect(ids(inp(fix: 4, floatS: 900)), isEmpty);
    });

    test('a base farther than 30 km, unless fixed', () {
      expect(ids(inp(fix: 5, km: 30)), isEmpty);
      expect(ids(inp(fix: 5, km: 42.4)), ["far"]);
      expect(rtkHints(inp(fix: 5, km: 42.4)).single.cause, "The base station is 42 km away");
      expect(ids(inp(fix: 4, km: 80)), isEmpty);
    });

    test('several causes at once, most basic first', () {
      expect(ids(inp(fix: 5, rx: {"GPS", "BeiDou"}, floatS: 600, km: 50)), ["missing", "float", "far"]);
    });
  });

  group('session rows', () {
    test('phone position reason, caster kept over a lost link, retry wait, file', () {
      final r = correctionsLinkRows({
        "gga_reason": "Waiting for the phone's own position to send to the caster",
        "kept_away_s": 42,
        "dropped_away_bytes": 1500,
        "retry_s": 20,
        "rec_rtcm": true,
      }, connected: false);
      expect(r, [
        ("Position to the caster", "Waiting for the phone's own position to send to the caster"),
        ("Receiver link", "lost 42 s ago; caster kept up to 10 min"),
        ("Not sent meanwhile", "1500 B"),
        ("Next try", "20 s after the last one"),
        ("Saved to a file", "Yes, with the recording"),
      ]);
      expect(correctionsLinkRows({"retry_s": 20, "kept_away_s": "x", "rec_rtcm": "true", "gga_reason": ""}, connected: true), isEmpty);
      expect(correctionsLinkRows(const {}, connected: false), isEmpty);
      expect(correctionsLinkRows({"kept_away_s": 5, "dropped_away_bytes": 0}, connected: true).length, 1);
    });
  });

  group('choices and files', () {
    test("the phone's position is a GGA source, sent under the name the service reads", () {
      expect(ggaSources, contains('phone'));
      expect(ggaSourceLabels['phone'], "The phone's position");
      final p = {"ntrip_gga_src": "phone"};
      expect(ntripArgs((k) => p[k])['ntrip_gga_src'], 'phone');
      final bad = {"ntrip_gga_src": "satellite"};
      expect(ntripArgs((k) => bad[k])['ntrip_gga_src'], 'receiver');
    });

    test('course filter: 0..5, anything else off', () {
      for (final (v, want) in <(Object?, int)>[(null, 0), (0, 0), (3, 3), (5, 5), ("2", 2), (6, 0), (-1, 0), (2.5, 0), ("x", 0), (double.nan, 0)]) {
        expect(courseFilterOf(v), want, reason: "$v");
      }
      expect(mockOptArgs((k) => k == prefMockCourseFilter ? 4 : null)[prefMockCourseFilter], 4);
      expect(courseFilterLabel(0), "Off");
      expect(courseFilterLabel(2), "Level 2");
    });

    test('corrections files are recordings of their own kind', () {
      expect(recordedKind("2026-12-08_10-00-00_rtcm.bin"), RecKind.corrections);
      expect(recordedKind("2026-12-08_10-00-00_2_rtcm.bin"), RecKind.corrections);
      expect(recordedKind("2026-12-08_10-00-00_rtcm.bin.tmp"), isNull);
      expect(recordedKind("rtcm.bin"), isNull);
      expect(recKindMime(RecKind.corrections), "application/octet-stream");
      expect(recKindLabel(RecKind.corrections), "Corrections data (RTCM)");
      expect(recKindShort(RecKind.corrections), "RTCM");
      expect(recLayerFormat(RecKind.corrections), isNull, reason: "not a track: never a map layer");
      expect(recKindMime(RecKind.positions), "text/csv");
    });
  });

  group('widgets and args', () {
    late FakePlatform fp;
    Future<void> start([Map<String, Object> prefs = const {}]) async {
      paramMap.clear();
      connectState.value = ConnectState.Loading;
      fp = FakePlatform()..install();
      addTearDown(fp.uninstall);
      await initPrefs(prefs);
      for (final k in ["ntrip_rec", prefMockCourseFilter]) {
        if (!prefs.containsKey(k)) {
          await app.prefService.remove(k);
        }
      }
    }

    Widget inApp(Widget child) =>
        PrefService(service: app.prefService, child: MaterialApp(home: Scaffold(body: SingleChildScrollView(child: child))));

    testWidgets('connect and live args carry the corrections file switch and the course filter', (tester) async {
      await start({"source": "bt", "target_bdaddr": "AA:BB:CC:DD:EE:01", "ntrip_rec": true, prefMockCourseFilter: 3});
      fp.bdMap = {"AA:BB:CC:DD:EE:01": "GNSS 200"};
      await connect();
      expect(fp.lastConnectArgs!["ntrip_rec"], true);
      expect(fp.lastConnectArgs![prefMockCourseFilter], 3);
      await setLiveArgs();
      expect(fp.lastLiveArgs![prefMockCourseFilter], 3);
      await start({"source": "bt", "target_bdaddr": "AA:BB:CC:DD:EE:01"});
      fp.bdMap = {"AA:BB:CC:DD:EE:01": "GNSS 200"};
      await connect();
      expect(fp.lastConnectArgs!["ntrip_rec"], false, reason: "off unless switched on");
      expect(fp.lastConnectArgs![prefMockCourseFilter], 0);
    });

    testWidgets('the Corrections section shows the stream summary and the RTK check', (tester) async {
      await start({"use_ntrip": true});
      tester.view.physicalSize = const Size(1000, 3000);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
      isNtripConnected.value = false;
      ntripStatus.value = {
        "session_on": true,
        "type": "ntrip",
        "host": "h",
        "port": 2101,
        "connected": false,
        "systems": gpsGal,
        "types": {"1077": 3, "1094": 3, "1005": 1},
        "retry_s": 40,
      };
      addTearDown(() => ntripStatus.value = const {});
      await tester.pumpWidget(inApp(const CorrectionsDetails()));
      await tester.pump();
      expect(find.text("Systems and bands in the stream"), findsOneWidget);
      expect(find.text("GPS  L1, L2, L5 (MSM7)"), findsOneWidget);
      expect(find.text("Galileo  E1, E5b (MSM4)"), findsOneWidget);
      expect(find.text("Next try"), findsOneWidget);
      expect(find.byKey(const ValueKey("rtk_hint_none")), findsOneWidget);
      expect(find.text("No corrections are arriving"), findsOneWidget);
      // connected with data flowing and no receiver fix known: nothing to say
      isNtripConnected.value = true;
      ntripStatus.value = {...ntripStatus.value, "connected": true, "last_data_s": 0.5, "up_s": 30};
      await tester.pump();
      expect(find.text("RTK check"), findsNothing);
      // the stream goes quiet
      ntripStatus.value = {...ntripStatus.value, "last_data_s": 12.0};
      await tester.pump();
      expect(find.byKey(const ValueKey("rtk_hint_stale")), findsOneWidget);
      isNtripConnected.value = false;
    });
  });
}
