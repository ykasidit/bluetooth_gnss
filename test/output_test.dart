// Output to other apps and devices (WP6), Dart side: the connect args the service reads (Java
// nmea_out_rules), the validators, the status rows from nmea_out_status (garbage never throws,
// unknown = "-"), the Settings section and the Output status page through real widgets (one
// poll at a time, stops when the page goes), and the privacy rule for the client host.
import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/output_settings.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const _keys = [
  'nmea_out_server', 'nmea_out_lan', 'nmea_out_port', 'nmea_out_client', 'nmea_out_client_host', 'nmea_out_client_port',
  'nmea_out_s_gga', 'nmea_out_s_rmc', 'nmea_out_s_vtg', 'nmea_out_s_gsa', 'nmea_out_s_gsv', 'nmea_out_s_gll', 'nmea_out_s_other',
];

void main() {
  late FakePlatform fp;
  Future<void> start([Map<String, Object> prefs = const {}]) async {
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs(prefs);
    for (final k in _keys) {
      if (!prefs.containsKey(k)) {
        await app.prefService.remove(k);
      }
    }
  }

  Widget inApp(Widget child) => PrefService(service: app.prefService, child: MaterialApp(home: Scaffold(body: child)));

  test('defaults: everything off, every sentence kind on, port 10110', () {
    for (final k in _keys.where((k) => k.startsWith('nmea_out_s_'))) {
      expect(app.appDefaults[k], true, reason: k);
    }
    expect(app.appDefaults['nmea_out_server'], false);
    expect(app.appDefaults['nmea_out_client'], false);
    expect(app.appDefaults['nmea_out_lan'], false);
    expect(app.appDefaults['nmea_out_port'], "10110");
    expect(nmeaOutKinds.map((k) => nmeaOutKindPref(k.$1)).toSet(), _keys.where((k) => k.startsWith('nmea_out_s_')).toSet());
  });

  test('validators: ports 1024..65535, a host or address but not a URL', () {
    for (final ok in ["1024", "10110", " 65535 "]) {
      expect(validateNmeaOutPort(ok), isNull, reason: ok);
    }
    for (final bad in ["", "80", "1023", "65536", "x", "-5", null]) {
      expect(validateNmeaOutPort(bad), isNotNull, reason: "$bad");
    }
    for (final ok in ["", "192.168.1.20", "pc.local", "fe80::1"]) {
      expect(validateNmeaOutHost(ok), isNull, reason: ok);
    }
    for (final bad in ["http://x", "user@host", "a b", "host/path", "a" * 300]) {
      expect(validateNmeaOutHost(bad), isNotNull, reason: bad);
    }
  });

  testWidgets('connect sends the output switches, ports, trimmed host and the sentence list', (tester) async {
    await start({
      'target_bdaddr': '00:11:22:33:44:55',
      'nmea_out_server': true,
      'nmea_out_lan': false,
      'nmea_out_port': ' 20175 ',
      'nmea_out_client': true,
      'nmea_out_client_host': ' 192.168.7.77 ',
      'nmea_out_client_port': '5000',
      'nmea_out_s_gsv': false,
      'nmea_out_s_other': false,
    });
    await connect();
    final a = fp.lastArgs['connect'] as Map<Object?, Object?>;
    expect(a['nmea_out_server'], true);
    expect(a['nmea_out_lan'], false);
    expect(a['nmea_out_port'], '20175');
    expect(a['nmea_out_client'], true);
    expect(a['nmea_out_client_host'], '192.168.7.77');
    expect(a['nmea_out_client_port'], '5000');
    expect(a['nmea_out_sentences'], 'GGA,RMC,VTG,GSA,GLL', reason: 'a kind never switched is on');
  });

  test('outputArgs without any stored value: all off, all kinds, default ports', () async {
    await initPrefs();
    for (final k in _keys) {
      await app.prefService.remove(k);
    }
    expect(outputArgs(app.prefService), {
      "nmea_out_server": false,
      "nmea_out_lan": false,
      "nmea_out_port": "10110",
      "nmea_out_client": false,
      "nmea_out_client_host": "",
      "nmea_out_client_port": "10110",
      "nmea_out_sentences": "GGA,RMC,VTG,GSA,GSV,GLL,OTHER",
      // WP17: NTRIP server / local caster, UDP and Bluetooth output (all off)
      "ntrip_srv_on": false,
      "ntrip_srv_host": "",
      "ntrip_srv_port": "2101",
      "ntrip_srv_mount": "",
      "ntrip_srv_user": "",
      "ntrip_srv_pass": "",
      "ntrip_srv_version": "2",
      "ntrip_srv_tls": false,
      "caster_on": false,
      "caster_port": "2101",
      "caster_lan": false,
      "caster_mount": "BTGNSS",
      "udp_out_on": false,
      "udp_out_host": "127.0.0.1",
      "udp_out_port": "10110",
      "bt_out_on": false,
    });
  });

  test('status rows: each state in words, unknown = "-", garbage never throws', () {
    expect(outputStatusRows(const {}), [("TCP server", "Off"), ("TCP client", "Off")]);
    final r = outputStatusRows({
      "server": "listening", "port": 10110, "lan": false, "clients": 2, "client": "retrying", "client_port": 5000,
      "sentences": 1234, "dropped_bytes": 0, "refused": 0,
    });
    expect(r, contains(("TCP server", "Listening on port 10110 (this device only)")));
    expect(r, contains(("Apps connected", "2")));
    expect(r, contains(("TCP client", "Not connected - trying again every 5 s")));
    expect(r, contains(("Sentences sent", "1234")));
    expect(r.where((e) => e.$1.startsWith("Dropped")), isEmpty);
    final lan = outputStatusRows({"server": "listening", "port": 10110, "lan": true, "dropped_bytes": 4096, "refused": 3});
    expect(lan, contains(("TCP server", "Listening on port 10110 (this device and the network)")));
    expect(lan, contains(("Dropped for slow apps (bytes)", "4096")));
    expect(lan, contains(("Refused (8 connected)", "3")));
    expect(lan, contains(("Apps connected", "-")));
    expect(outputStatusRows({"server": "port in use", "port": 10110}), contains(("TCP server", "Port 10110 is in use by another app - trying again")));
    for (final g in <Map<Object?, Object?>>[
      {"server": 5, "client": null},
      {"server": "listening", "port": "x", "clients": "two", "client": "weird", "dropped_bytes": "a"},
      {null: null},
    ]) {
      final rows = outputStatusRows(g);
      expect(rows.isNotEmpty, isTrue);
      for (final (_, v) in rows) {
        expect(v.contains("null"), isFalse, reason: "$g -> $rows");
      }
    }
    expect(extrasRows(null), isEmpty);
    expect(extrasRows("x"), isEmpty);
    expect(extrasRows({"hdop": "0.8", 3: "x", "satellites": 12, "n": null}), [("hdop", "0.8"), ("satellites", "12")]);
  });

  test('the client host is masked in the settings log; switches and ports are not', () {
    expect(settingLogText('nmea_out_client_host', '192.168.7.77'), 'setting: nmea_out_client_host = (set)');
    expect(settingLogText('nmea_out_port', '10110'), 'setting: nmea_out_port = 10110');
    expect(otherSettings, contains('nmea_out_client_host'));
  });

  testWidgets('Settings section: the network switch and the fields show only when their switch is on', (tester) async {
    await start({'nmea_out_server': false, 'nmea_out_client': false});
    tester.view.physicalSize = const Size(412, 3000);
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
    await tester.pumpWidget(inApp(const SingleChildScrollView(child: OutputSettings())));
    await tester.pump();
    expect(find.text("NMEA TCP server"), findsOneWidget);
    expect(find.text("NMEA TCP client"), findsOneWidget);
    expect(find.text("Allow other devices on the network"), findsNothing);
    expect(find.text("Sentences to send"), findsNothing);
    await tester.tap(find.text("NMEA TCP server"));
    await tester.pump();
    expect(app.prefService.get('nmea_out_server'), true);
    expect(find.text("Allow other devices on the network"), findsOneWidget);
    expect(find.text("Server port"), findsOneWidget);
    expect(find.text("Sentences to send"), findsOneWidget);
    expect(app.prefService.get('nmea_out_lan') == true, isFalse, reason: 'the network stays a second, explicit switch');
    await tester.tap(find.text("NMEA TCP client"));
    await tester.pump();
    expect(find.text("Host"), findsOneWidget);
    await tester.tap(find.text("Sentences to send"));
    await tester.pumpAndSettle();
    await tester.tap(find.text("GSV - satellites in view"));
    await tester.pump();
    expect(app.prefService.get('nmea_out_s_gsv'), false);
    expect(outputArgs(app.prefService)["nmea_out_sentences"], isNot(contains("GSV")));
    await tester.pumpWidget(const SizedBox());
  });

  testWidgets('Output status page: polls one call at a time, shows the extras, stops when it goes', (tester) async {
    await start();
    fp.nmeaOutStatus = {
      "server": "listening", "port": 10110, "lan": false, "clients": 1, "client": "off", "sentences": 50, "dropped_bytes": 0,
      "extras": {"satellites": 12, "hdop": "0.8", "diffStatus": "4", "mockProvider": "BluetoothGNSS"},
    };
    await tester.pumpWidget(inApp(const OutputStatusPage()));
    await tester.pump();
    expect(find.text("Listening on port 10110 (this device only)"), findsOneWidget);
    expect(find.text("BluetoothGNSS"), findsOneWidget);
    expect(find.text("diffStatus"), findsOneWidget);
    final n = fp.calls['nmea_out_status']!;
    fp.nmeaOutStatus = {"server": "listening", "port": 10110, "clients": 3, "client": "off"};
    await tester.pump(const Duration(milliseconds: outputPollMs + 10));
    await tester.pump();
    expect(fp.calls['nmea_out_status'], n + 1);
    expect(find.text("3"), findsOneWidget);
    expect(find.text("-"), findsWidgets, reason: 'no extras: a dash');
    await tester.pumpWidget(const SizedBox());
    final after = fp.calls['nmea_out_status'];
    await tester.pump(const Duration(seconds: 10));
    expect(fp.calls['nmea_out_status'], after, reason: 'no poll after the page went');
  });
}
