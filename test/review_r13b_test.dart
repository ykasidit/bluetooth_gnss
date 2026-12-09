// Review round R13, reviewer B (Dart logic, state and privacy). Findings R13-Bn fail on 3c6818b;
// the rest are the checks of this round kept as regression tests: the experimental gate from
// every Dart entry point, damaged track / RAWX files, and the road-trip path in two languages.
import 'dart:convert';
import 'dart:math';
import 'dart:typed_data';

import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connection_reach.dart';
import 'package:bluetooth_gnss/experimental.dart';
import 'package:bluetooth_gnss/l10n.dart';
import 'package:bluetooth_gnss/lang_settings.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/recording_logic.dart';
import 'package:bluetooth_gnss/rinex.dart';
import 'package:bluetooth_gnss/settings_file.dart';
import 'package:bluetooth_gnss/settings_transfer.dart';
import 'package:bluetooth_gnss/track_layers.dart';
import 'package:bluetooth_gnss/usb_radio_logic.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';

import 'support/fake_platform.dart';

const glo = "00:11:22:33:44:55";

String fileOf(Map<String, Object?> settings) =>
    jsonEncode({"app": settingsFileApp, "kind": settingsFileKind, "version": 1, "settings": settings});

List<String> shownTexts(WidgetTester tester) =>
    {for (final e in find.byType(RichText, skipOffstage: false).evaluate()) (e.widget as RichText).text.toPlainText()}.toList();

void main() {
  late FakePlatform fp;
  final js = JavaSide();
  var simT = 100.0;

  Future<void> start(Map<String, Object> prefs) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    connectStatus.value = "";
    lastEnd.value = ("", 0);
    granted_perm = false;
    mockStatusReset();
    sessionReceiverName.value = "";
    sessionSeen = false;
    demoSession.value = "";
    sessionRecording.value = RecState.off;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs({"target_bdaddr": glo, "source": "bt", "mock_send": true, "demo_mock": false, ...prefs});
    for (final k in [...expPrefKeys, ...radioPrefKeys, 'ble_scan_addr', 'ble_scan_name']) {
      if (!prefs.containsKey(k)) {
        await app.prefService.remove(k);
      }
    }
    await app.prefService.setDefaultValues(app.appDefaults);
    fp.bdMap = {glo: "Garmin GLO 2"};
    js.reset();
  }

  Future<void> tick(WidgetTester tester) async {
    await checkConnectState();
    await tester.pump();
    await tester.pump(const Duration(milliseconds: 300));
  }

  Future<void> idleAgain(WidgetTester tester) async {
    fp.btConnected = false;
    fp.autoReconnecting = false;
    fp.connecting = false;
    await setAppLang(langEn);
    await tester.pumpWidget(const SizedBox());
    for (var i = 0; i < refusalHoldChecks + 2; i++) {
      await checkConnectState();
    }
    await tester.pump(const Duration(seconds: 1));
    sessionSeen = false;
  }

  // R13-B1: a settings file (or link) imported while a session runs changed what the screen
  // says and not what the session does. The banners, the status block and the alarm settings
  // read the stored values; the service got them only at the next Connect. A file that sets the
  // test offsets to 0 took the "test offset" banner away while the position sent to other apps
  // stayed shifted; one that turns "Send positions to Android" off left the session sending.
  // In Settings each of these goes to the service at once (setLiveArgs, set_alarms).
  testWidgets('R13-B1 imported mock and alarm settings reach the running session at once', (tester) async {
    await start({
      'mock_lat_offset_meters': '25',
      'mock_lon_offset_meters': '0.0',
      'mock_alt_offset_meters': '0.0',
      'alarm_link': false,
      'app_theme': 'navy',
    });
    final p = app.prefService;
    expect(fp.lastLiveArgs, isNull, reason: "premise");
    final stamp = setLiveArgsTs.value;

    // a setting the service does not read: nothing is sent
    var read = settingsImport(fileOf({'app_theme': 'light'}));
    expect(read.ok, isTrue, reason: "${read.refused}");
    await storeSettings(p, read.values);
    expect(fp.lastLiveArgs, isNull, reason: "a look setting is no live setting");
    expect(fp.calls['set_alarms'] ?? 0, 0);

    read = settingsImport(fileOf({'mock_lat_offset_meters': '0.0', 'mock_send': false}));
    expect(read.ok, isTrue, reason: "${read.refused}");
    await storeSettings(p, read.values);
    expect(p.get('mock_lat_offset_meters'), '0.0', reason: "premise: stored, so the offset banner goes");
    expect(fp.lastLiveArgs, isNotNull, reason: "the session keeps the 25 m offset and keeps sending while the screen says neither");
    expect(fp.lastLiveArgs!['mock_lat_offset_meters'], 0.0);
    expect(fp.lastLiveArgs!['mock_send'], isFalse);
    expect(setLiveArgsTs.value, isNot(stamp), reason: "the banners read the stored values again");

    read = settingsImport(fileOf({'alarm_link': true, 'alarm_nofix_s': 30}));
    expect(read.ok, isTrue, reason: "${read.refused}");
    await storeSettings(p, read.values);
    expect(fp.calls['set_alarms'], 1, reason: "the alarm settings go to the service (and to the saved connect args)");
    final a = fp.lastArgs['set_alarms'] as Map<Object?, Object?>;
    expect(a['alarm_link'], isTrue);
    expect(a['alarm_nofix_s'], 30);

    // the accuracy alarm is worded in the length unit: an imported unit goes too
    read = settingsImport(fileOf({'len_unit': 'feet'}));
    await storeSettings(p, read.values);
    expect(fp.calls['set_alarms'], 2);
    expect((fp.lastArgs['set_alarms'] as Map<Object?, Object?>)['alarm_feet'], isTrue);

    // a service that does not answer does not stop the import
    fp.failing.addAll({'setLiveArgs', 'set_alarms'});
    read = settingsImport(fileOf({'mock_lat_offset_meters': '3', 'alarm_link': false}));
    await storeSettings(p, read.values);
    expect(p.get('mock_lat_offset_meters'), '3');
    expect(p.get('alarm_link'), isFalse);
    fp.failing.clear();
    await p.set('mock_lat_offset_meters', '0.0');
    await p.set('mock_send', true);
    await p.set('len_unit', 'metric');
    await p.set('app_theme', 'navy');
    app.themeId.value = 'navy';
  });

  // R13-B2: the GeoJSON reader kept every number of one "coordinates" array until the array
  // closed. A position is 2 to 4 numbers, but a damaged or hostile file with one flat array of
  // numbers (an import may be 200 MB) grew that list without a bound, in the app's own process.
  test('R13-B2 a flat "coordinates" array of any length keeps a bounded number of values', () {
    final s = JsonScan();
    final a = LayerAcc();
    jsonFeed(s, a, '{"type":"LineString","coordinates":[');
    final chunk = List.filled(5000, "1.5").join(",");
    var most = 0;
    for (var i = 0; i < 40; i++) {
      jsonFeed(s, a, "$chunk,");
      most = max(most, s.nums.fold(0, (n, l) => n + l.length));
    }
    expect(most, lessThanOrEqualTo(16), reason: "200000 numbers in one array: $most kept");
    jsonFeed(s, a, '2]}');
    jsonEnd(s, a);
    expect(a.seen, 0, reason: "not a position");
    expect(a.skipped, 1, reason: "counted once as damaged");
    // the same inside a line: the good positions around it are kept
    final d = LayerAcc();
    final t = JsonScan();
    jsonFeed(t, d, '{"type":"LineString","coordinates":[[100.5,13.7],[${List.filled(1000, "7").join(",")}],[100.6,13.8,5],[1]]}');
    jsonEnd(t, d);
    expect(d.seen, 2);
    expect(d.skipped, 2);
    expect(accResult(d).lines.single, [13.7, 100.5, 13.8, 100.6]);
  });

  // ---- checks of this round, no finding ----

  // The experimental gate from Dart: for each built id, what Dart itself can start is refused
  // while its switch (or the master) is off. The service refuses again (Java tests).
  testWidgets('experimental gate: Connect starts nothing for a receiver whose feature is off', (tester) async {
    const usb = {"source": "usb", "usb_device_name": "/dev/bus/usb/001/004", "usb_vendor_id": "5446", "usb_product_id": "425", "usb_product_name": "u-blox GNSS receiver"};
    const le = "AA:BB:CC:DD:EE:01";
    final cases = <(String, Map<String, Object>, void Function())>[
      ("usb", usb, () => fp.usbDevices = [{"name": "/dev/bus/usb/001/004", "vendor_id": 5446, "product_id": 425, "product_name": "u-blox GNSS receiver", "has_permission": true}]),
      ("tcp", {"source": "tcp", "tcp_host": "192.168.1.9", "tcp_port": "5000"}, () {}),
      ("serial_port", {"source": "serial", "serial_path": "/dev/ttyS1", "serial_baud": "115200"}, () {}),
      ("ble", {"target_bdaddr": le, "ble_scan_addr": le, "ble_scan_name": "GNSS UART"}, () => fp.bdMap = {}), // from the scan, not paired
      ("ble", {"target_bdaddr": le}, () {
        fp.bdMap = {le: "LE only receiver"};
        fp.bdType = {le: 2};
      }),
      ("ble", {"target_bdaddr": le}, () => fp.bdMap = {le: "QSTARZ 818"}),
      ("racebox", {"target_bdaddr": le, "ble_scan_addr": le, "ble_scan_name": "RaceBox Mini 123", "exp_on": true, "exp_ble": true}, () => fp.bdMap = {}),
    ];
    for (final (id, prefs, arrange) in cases) {
      for (final off in [
        const <String, Object>{}, // never turned on
        {...expAllOn, "exp_on": false}, // the master off
        {...expAllOn, "exp_$id": false}, // its own switch off
      ]) {
        await start({...prefs, ...off});
        arrange();
        Object? said;
        try {
          await connect();
        } catch (e) {
          said = e;
        }
        expect(fp.connectCalls, 0, reason: "$id with $off: the service must not be asked");
        // a RaceBox needs Bluetooth LE too: with the master off that is the first one named
        final named = id == "racebox" && off["exp_on"] == false ? "ble" : id;
        expect("$said", expRefusalText(named), reason: "$id with $off");
      }
      // and with it on the same choice connects
      await start({...expAllOn, ...prefs});
      arrange();
      await connect();
      expect(fp.connectCalls, 1, reason: "$id on: ${connectStatus.value}");
      fp.connecting = false;
      await idleAgain(tester);
    }
  });

  testWidgets('experimental gate: what a settings file brings cannot start a feature', (tester) async {
    // a file that chooses a network receiver, a USB radio and every experimental output, and
    // asks for every switch
    await start({});
    final read = settingsImport(fileOf({
      for (final k in expPrefKeys) k: true,
      'source': 'tcp',
      'tcp_host': '10.0.0.7',
      'tcp_port': '4000',
      'corr_src': 'usb_radio',
      'usb_radio_vid': '1027',
      'usb_radio_pid': '24577',
      'ntrip_srv_on': true,
      'caster_on': true,
      'udp_out_on': true,
      'bt_out_on': true,
    }));
    expect(read.ok, isTrue, reason: "${read.refused}");
    expect(read.expLeftOut.toSet(), expPrefKeys.toSet());
    await storeSettings(app.prefService, read.values);
    for (final f in expShown) {
      expect(expAllowed(f.id, app.prefService), isFalse, reason: f.id);
    }
    expect(fp.experimental?["on"], isNot(true), reason: "the service is told nothing is on");
    Object? said;
    try {
      await connect();
    } catch (e) {
      said = e;
    }
    expect(fp.connectCalls, 0);
    expect("$said", expRefusalText("tcp"));
    // back on Bluetooth: the session is a plain one, the radio is not sent
    await app.prefService.set('source', 'bt');
    await connect();
    expect(fp.connectCalls, 1);
    expect(fp.lastConnectArgs!.containsKey(corrSrcKey), isFalse);
    fp.connecting = false;
    for (final k in ['ntrip_srv_on', 'caster_on', 'udp_out_on', 'bt_out_on']) {
      await app.prefService.set(k, false);
    }
    await idleAgain(tester);
  });

  test('every built experimental id has its switch in the settings table, and only "off" travels', () {
    for (final f in expFeatures.where((f) => f.built)) {
      final k = expPref(f.id);
      expect(settingSpecs.containsKey(k), isTrue, reason: k);
      expect(settingsCheck({k: true}).values, isEmpty, reason: k);
      expect(settingsCheck({k: false}).values, {k: false}, reason: k);
      expect(managedCheck({k: true}).values, isEmpty, reason: k);
    }
    expect(settingsCheck({prefExpOn: true}).values, isEmpty);
  });

  // Damaged, huge, nested and wrongly encoded files: nothing throws, the caps hold.
  test('track readers: fuzzed files never throw and never keep more than the caps', () async {
    final rnd = Random(13);
    const seeds = {
      LayerFormat.gpx: '<?xml version="1.0"?><gpx><trk><trkseg><trkpt lat="13.7" lon="100.5"><ele>3</ele></trkpt><trkpt lat="13.8" lon="100.6"/></trkseg></trk><wpt lat="1" lon="2"/></gpx>',
      LayerFormat.kml: '<kml><Placemark><LineString><coordinates>100.5,13.7,0 100.6,13.8,0</coordinates></LineString></Placemark><gx:Track><gx:coord>100.5 13.7 0</gx:coord></gx:Track></kml>',
      LayerFormat.geojson: '{"type":"FeatureCollection","features":[{"type":"Feature","geometry":{"type":"LineString","coordinates":[[100.5,13.7],[100.6,13.8]]}},{"type":"Feature","geometry":{"type":"MultiPoint","coordinates":[[1,2],[3,4]]}}]}',
      LayerFormat.nmea: '\$GPRMC,010203.00,A,1342.000,N,10030.000,E,0.5,10.0,091226,,,A*6B\r\n\$GPGGA,010204.00,1342.001,N,10030.001,E,1,08,1.0,5.0,M,-30.0,M,,*4E\r\n',
      LayerFormat.csv: 'time,lat,lon\n2026-12-09T01:02:03Z,13.7,100.5\n',
    };
    for (final e in seeds.entries) {
      final base = utf8.encode(e.value);
      for (var n = 0; n < 300; n++) {
        final b = Uint8List.fromList(base);
        final kind = n % 5;
        List<int> bytes;
        if (kind == 0) {
          bytes = b.sublist(0, rnd.nextInt(b.length + 1)); // torn
        } else if (kind == 1) {
          for (var k = 0; k < 1 + rnd.nextInt(6); k++) {
            b[rnd.nextInt(b.length)] = rnd.nextInt(256); // damaged, any encoding
          }
          bytes = b;
        } else if (kind == 2) {
          final at = rnd.nextInt(b.length);
          bytes = [...b.sublist(0, at), ...List.filled(20000, b[rnd.nextInt(b.length)]), ...b.sublist(at)]; // one huge token
        } else if (kind == 3) {
          final open = [0x5B, 0x7B, 0x3C, 0x22][rnd.nextInt(4)];
          final at = rnd.nextInt(b.length);
          bytes = [...b.sublist(0, at), ...List.filled(3000, open), ...b.sublist(at)]; // deep nesting
        } else {
          bytes = [0xFF, 0xFE, for (final c in b) ...[c, 0]]; // UTF-16
        }
        final chunks = <List<int>>[];
        for (var i = 0; i < bytes.length;) {
          final len = 1 + rnd.nextInt(700);
          chunks.add(bytes.sublist(i, min(bytes.length, i + len)));
          i += len;
        }
        final d = await readLayer(Stream.fromIterable(chunks), e.key, cap: 50);
        expect(d.kept, lessThanOrEqualTo(51), reason: "${e.key} $n");
        for (final l in d.lines) {
          for (var i = 0; i < l.length; i += 2) {
            expect(l[i].abs() <= 90 && l[i + 1].abs() <= 180, isTrue, reason: "${e.key} $n: a position outside the earth");
          }
        }
      }
    }
    // a scanner's own buffers under a long stream of one kind of byte
    final x = XmlScan(true);
    final j = JsonScan();
    final nm = NmeaScan();
    final a = LayerAcc(50);
    for (final c in ["<", "a", "[", "{", '"', "1", "\\", ","]) {
      for (var i = 0; i < 30; i++) {
        xmlFeed(x, a, c * 4000);
        jsonFeed(j, a, c * 4000);
        nmeaFeed(nm, a, utf8.encode(c * 4000));
      }
      expect(x.tag.length, lessThanOrEqualTo(tokenMax + 1));
      expect(x.text.length, lessThanOrEqualTo(201));
      expect(j.stack.length, lessThanOrEqualTo(jsonDepthMax));
      expect(j.sb.length, lessThanOrEqualTo(65));
      expect(j.num.length, lessThanOrEqualTo(42));
      expect(j.nums.fold(0, (n, l) => n + l.length), lessThanOrEqualTo(jsonDepthMax * 5));
      expect(nm.line.length, lessThanOrEqualTo(tokenMax));
    }
  });

  test('RINEX: fuzzed receiver data never throws and the framer keeps at most one frame', () {
    final rnd = Random(14);
    Uint8List frame(int cls, int id, List<int> payload) {
      final b = [0xB5, 0x62, cls, id, payload.length & 0xff, payload.length >> 8, ...payload];
      var a = 0, c = 0;
      for (var k = 2; k < b.length; k++) {
        a = (a + b[k]) & 0xff;
        c = (c + a) & 0xff;
      }
      return Uint8List.fromList([...b, a, c]);
    }

    List<int> rawx(int n) {
      final p = ByteData(16 + 32 * n);
      p.setFloat64(0, 1000.0 + rnd.nextDouble(), Endian.little);
      p.setUint16(8, 2400, Endian.little);
      p.setUint8(11, n);
      for (var k = 0; k < n; k++) {
        final o = 16 + 32 * k;
        p.setFloat64(o, 2.1e7, Endian.little);
        p.setFloat64(o + 8, 1.1e8, Endian.little);
        p.setUint8(o + 20, rnd.nextInt(8));
        p.setUint8(o + 21, 1 + rnd.nextInt(40));
        p.setUint8(o + 22, rnd.nextInt(9));
        p.setUint8(o + 30, rnd.nextInt(8));
      }
      return p.buffer.asUint8List();
    }

    for (var n = 0; n < 400; n++) {
      final data = <int>[
        for (var k = 0; k < 6; k++) ...[
          ...frame(0x02, 0x15, rawx(rnd.nextInt(12))),
          ...utf8.encode("\$GPGGA,junk*00\r\n# Bluetooth GNSS: paused\n"),
        ],
      ];
      for (var k = 0; k < rnd.nextInt(30); k++) {
        data[rnd.nextInt(data.length)] = rnd.nextInt(256);
      }
      if (n % 7 == 0) {
        data.insertAll(rnd.nextInt(data.length), List.filled(30000, 0xB5)); // sync bytes without end
      }
      final s = UbxScan();
      final scan = RinexScan();
      final w = RinexWrite();
      final epochs = <RawxEpoch>[];
      for (var i = 0; i < data.length;) {
        final len = 1 + rnd.nextInt(900);
        for (final f in ubxFeed(s, data.sublist(i, min(data.length, i + len)))) {
          expect(f.payload.length, lessThanOrEqualTo(ubxMaxPayload));
          if (f.cls == rawxClass && f.id == rawxId) {
            final e = rawxDecode(f.payload);
            if (e != null) {
              rinexScanEpoch(scan, e);
              epochs.add(e);
            }
          }
        }
        i += len;
      }
      rinexHeader(scan, DateTime.utc(2026, 12, 9));
      for (final e in epochs) {
        for (final line in rinexEpoch(w, scan, e).split("\n")) {
          expect(line.length, lessThanOrEqualTo(3 + 16 * 4 * 40), reason: "one record line");
        }
      }
      expect(w.epochs, lessThanOrEqualTo(scan.epochs));
    }
    expect(rawxDecode(Uint8List(15)), isNull);
    expect(rawxDecode(Uint8List(16 + 31)), isNull);
  });

  // The owner's road trip: Bluetooth Classic receiver, sending on, recording on, NTRIP client,
  // auto-reconnect through a tunnel, then Disconnect; English and Japanese.
  for (final lang in [langEn, langJa]) {
    testWidgets('road trip ($lang): connect, link lost, reconnect, Disconnect', (tester) async {
      await start({
        'reconnect': true,
        'reconnect_interval_secs': 15,
        'log_bt_rx': true,
        'use_ntrip': true,
        'disable_ntrip': false,
        'ntrip_host': 'caster.example',
        'ntrip_port': '2101',
        'ntrip_mountpoint': 'NEAR',
        'ntrip_user': 'me',
        'ntrip_pass': 'secret',
      });
      tester.view.physicalSize = const Size(1000, 4000);
      tester.view.devicePixelRatio = 1;
      addTearDown(tester.view.reset);
      await setAppLang(lang);
      await tester.pumpWidget(const app.App());
      await tick(tester);
      expect(connectState.value, ConnectState.ReadyToConnect, reason: "premise: ${connectStatus.value}");
      // every text on the idle screen is in the chosen language (the receiver's name is its own)
      if (lang == langJa) {
        expect(find.textContaining("Connect to"), findsNothing, reason: "${shownTexts(tester)}");
      }
      await tester.tap(find.textContaining("Garmin GLO 2").first);
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      expect(fp.connectCalls, 1, reason: connectStatus.value);
      final args = fp.lastConnectArgs!;
      expect(args['reconnect'], isTrue);
      expect(args['disable_ntrip'], isFalse);
      expect(args['ntrip_host'], 'caster.example');
      expect(args['mock_send'], isTrue);
      expect(args.containsKey(corrSrcKey), isFalse);
      expect(args['bt_le'], isFalse);
      expect(connectState.value, ConnectState.Connecting);

      // the link comes up, fixes flow
      fp.connecting = false;
      fp.btConnected = true;
      fp.ntripConnected = true;
      fp.sessionInfo = {"reconnect_secs": 15, "recording": true, "rec_paused": false};
      await tick(tester);
      expect(connectState.value, ConnectState.Connected);
      for (var i = 0; i < 12; i++) {
        final now = DateTime.now().millisecondsSinceEpoch;
        fp.send(js.event(simT, now, now));
        simT += 0.1;
        await tester.pump(const Duration(milliseconds: 100));
      }
      await tick(tester);
      expect(find.textContaining("Garmin GLO 2"), findsWidgets);
      expect(find.textContaining(tr("NOT SENT")), findsNothing, reason: "${shownTexts(tester)}");

      // a tunnel: the link is lost, the service tries again, the caster is kept
      fp.btConnected = false;
      fp.autoReconnecting = true;
      fp.ntripStatusExtra = {"kept_away_s": 12, "dropped_away_bytes": 800};
      await tick(tester);
      expect(connectState.value, ConnectState.Connecting, reason: "between two tries the screen keeps Disconnect");
      final shown = shownTexts(tester).join("\n");
      expect(find.byKey(const ValueKey("connecting_caster_kept")), findsOneWidget, reason: shown);
      expect(shown, contains(tr("Corrections: the caster stays connected for up to 10 min while the receiver is away.")));
      if (lang == langJa) {
        expect(shown, isNot(contains("Link lost")), reason: "the lost-link line is translated");
        expect(shown, isNot(contains("caster stays connected")));
      } else {
        expect(shown, contains("Link lost. Trying again every 15 seconds."));
      }
      expect(lastEnd.value.$1, isEmpty, reason: "no end reason while the session lives");

      // out of the tunnel
      fp.autoReconnecting = false;
      fp.btConnected = true;
      fp.ntripStatusExtra = {};
      await tick(tester);
      expect(connectState.value, ConnectState.Connected);
      expect(find.byKey(const ValueKey("connecting_caster_kept")), findsNothing);
      for (var i = 0; i < 5; i++) {
        final now = DateTime.now().millisecondsSinceEpoch;
        fp.send(js.event(simT, now, now));
        simT += 0.1;
        await tester.pump(const Duration(milliseconds: 100));
      }

      // the person's Disconnect: idle at once, no "lost the connection"
      fp.sessionInfo = null;
      fp.ntripConnected = false;
      await disconnect();
      await tester.pump();
      await tester.pump(const Duration(milliseconds: 300));
      expect(fp.disconnectCalls, 1);
      expect(connectState.value, ConnectState.ReadyToConnect);
      expect(lastEnd.value.$1, isEmpty);
      expect(sessionRecording.value, RecState.off);

      // nothing personal in what Dart logged on the way
      final log = fp.dlogTail.join("\n");
      for (final secret in ["caster.example", "NEAR", "secret", glo, "13.7", "100.5"]) {
        expect(log.contains(secret), isFalse, reason: "'$secret' in the log: $log");
      }
      await idleAgain(tester);
    });
  }
}
