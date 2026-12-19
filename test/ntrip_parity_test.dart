// WP1 NTRIP parity (Dec 2026): profiles, ntrip:// links, the stream list, the corrections status,
// through the pure logic and through the real screens over the fake Java side.
import 'dart:convert';
import 'dart:io';

import 'package:bluetooth_gnss/app_log.dart';
import 'package:bluetooth_gnss/channels.dart';
import 'package:bluetooth_gnss/connect.dart';
import 'package:bluetooth_gnss/connect_screen_connected.dart';
import 'package:bluetooth_gnss/main.dart' as app;
import 'package:bluetooth_gnss/map_screen.dart';
import 'package:bluetooth_gnss/ntrip_logic.dart';
import 'package:bluetooth_gnss/ntrip_profiles.dart';
import 'package:bluetooth_gnss/ntrip_settings.dart';
import 'package:bluetooth_gnss/settings_screen.dart';
// ignore: deprecated_member_use -- as lib/: pref and flutter_map still take package:flutter/material types
import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:pref/pref.dart';

import 'support/fake_platform.dart';

const _rows = [
  "CAS;caster.example;2101;Example;None;0;THA;13.7;100.5;0.0.0.0;0;http://example",
  "NET;EX;Example;B;N;http://example;none;none;",
  "STR;BKK1;Bangkok;RTCM 3.2;1005(10),1077(1);2;GPS+GLO+GAL;SNIP;THA;13.75;100.50;1;0;sNTRIP;none;B;N;5000;",
  "STR;CHIBA;Chiba;RTCM 3.3;1005(10),1074(1);2;GPS+QZS;SNIP;JPN;35.60;140.10;1;0;sNTRIP;none;B;N;5000;",
  "STR;NOPOS;Somewhere;RTCM 3.2;1005(10);2;GPS;SNIP;DEU;;;1;0;sNTRIP;none;B;N;5000;",
  "STR;SHORT;x;y",
  "STR;;empty name;RTCM 3;;2;GPS;N;THA;1;1;",
];

void main() {
  // ---- profiles

  test('a profile survives storage; garbage, duplicates and too many are dropped, never thrown', () {
    const p = NtripProfile(id: 3, name: 'Farm', host: 'caster.example', port: '2102', tls: true, version: '2', user: 'u', pass: 'p:w@x', mount: 'MP', gga: false, ggaSrc: 'fixed', ggaPos: '1,2', ggaEvery: 5);
    expect(parseProfiles(encodeProfiles([p])), [p]);
    expect(parseProfiles(null), isEmpty);
    expect(parseProfiles('{not json'), isEmpty);
    expect(parseProfiles('{"id":1}'), isEmpty);
    final mixed = parseProfiles(jsonEncode([
      {'id': 1, 'host': 'a', 'version': '9', 'gga_every': 7, 'type': 'x', 'gga_src': 'satellite'}, // 'phone' became a source in WP14
      {'id': 1, 'host': 'dup'},
      {'host': 'no id'},
      'text',
      {'id': 2, 'tls': 'yes', 'name': '  ${'n' * 80}  '},
    ]));
    expect(mixed.map((e) => e.id), [1, 2]);
    expect(mixed[0].version, 'auto');
    expect(mixed[0].ggaEvery, 29);
    expect(mixed[0].type, typeNtrip);
    expect(mixed[0].ggaSrc, 'receiver');
    expect(mixed[1].tls, isFalse);
    expect(mixed[1].name.length, nameMax);
    final many = jsonEncode([for (var i = 1; i < 80; i++) {'id': i}]);
    expect(parseProfiles(many).length, profilesMax);
  });

  test('the single caster set up before becomes profile 1, unchanged; never twice', () {
    final prefs = <String, Object?>{'ntrip_host': 'caster.example', 'ntrip_port': '443', 'ntrip_mountpoint': 'MP', 'ntrip_user': 'u', 'ntrip_pass': 'p'};
    final m = migrateProfiles((k) => prefs[k])!;
    final p1 = m.$1.single;
    expect(m.$2, 1);
    expect(p1.host, 'caster.example');
    expect(p1.tls, isTrue, reason: 'port 443 was TLS before');
    expect(p1.version, '1', reason: 'NTRIP 1.0 is what was sent before');
    expect(p1.gga, isTrue);
    expect(p1.ggaSrc, 'receiver');
    expect(p1.ggaEvery, 29);
    prefs[profilesKey] = encodeProfiles(m.$1);
    expect(migrateProfiles((k) => prefs[k]), isNull);
    // the flat prefs written for a profile read back as the same profile
    final back = profileFromPrefs((k) => prefsOfProfile(p1)[k], id: 1);
    expect(back, p1);
  });

  test('connect args: every key the service reads, for the active profile', () {
    final p = prefsOfProfile(const NtripProfile(id: 1, host: 'h', port: '2101', mount: 'M', version: '2', tls: true, ggaSrc: 'fixed', ggaPos: '1.5,2.5', ggaEvery: 10));
    final a = ntripArgs((k) => p[k]);
    expect(a['ntrip_host'], 'h');
    expect(a['ntrip_mountpoint'], 'M');
    expect(a['ntrip_version'], '2');
    expect(a['ntrip_tls'], 'true');
    expect(a['ntrip_gga_src'], 'fixed');
    expect(a['ntrip_gga_pos'], '1.5,2.5');
    expect(a['ntrip_gga_every'], '10');
    expect(a['ntrip_type'], 'ntrip');
  });

  test('add, copy, delete: ids unique, the last profile stays, the active one moves on', () {
    const a = NtripProfile(id: 1, name: 'A', host: 'a');
    final (l1, b) = addProfile([a], const NtripProfile(id: 0, host: 'b'))!;
    expect(b.id, 2);
    final (l2, c) = copyProfile(l1, a)!;
    expect(c.id, 3);
    expect(c.name, 'A (copy)');
    expect(c.host, 'a');
    expect(deleteProfile([a], 1, 1), isNull, reason: 'the last one');
    expect(deleteProfile(l2, 9, 1), isNull, reason: 'not in the list');
    final (l3, act) = deleteProfile(l2, 1, 1)!;
    expect(l3.map((e) => e.id), [2, 3]);
    expect(act.id, 2);
    final full = [for (var i = 1; i <= profilesMax; i++) NtripProfile(id: i)];
    expect(addProfile(full, a), isNull);
    expect(copyProfile(full, a), isNull);
  });

  test('ready only with host, port in range and a stream (a TCP source needs no stream)', () {
    expect(profileReady(const NtripProfile(id: 1, host: 'h', port: '2101', mount: 'M')), isTrue);
    expect(profileReady(const NtripProfile(id: 1, host: 'h', port: '2101')), isFalse);
    expect(profileReady(const NtripProfile(id: 1, host: 'h', port: '2101', type: typeTcp)), isTrue);
    expect(profileReady(const NtripProfile(id: 1, host: '', port: '2101', mount: 'M')), isFalse);
    expect(profileReady(const NtripProfile(id: 1, host: 'h', port: '0', mount: 'M')), isFalse);
    expect(profileReady(const NtripProfile(id: 1, host: 'h', port: '70000', mount: 'M')), isFalse);
    expect(profileReady(const NtripProfile(id: 1, host: 'h', port: 'x', mount: 'M')), isFalse);
  });

  // ---- links

  test('ntrip:// links: user, password, port, stream, our tls / version / name keys', () {
    final p = parseNtripUrl('ntrip://jane%40farm:p%3Aw%2Fd@caster.example:2102/MOUNT_1?tls=1&version=2&name=Farm%20base')!;
    expect(p.user, 'jane@farm');
    expect(p.pass, 'p:w/d');
    expect(p.host, 'caster.example');
    expect(p.port, '2102');
    expect(p.mount, 'MOUNT_1');
    expect(p.tls, isTrue);
    expect(p.version, '2');
    expect(p.name, 'Farm base');
    final d = parseNtripUrl(' NTRIP://caster.example/MP ')!;
    expect(d.port, '2101');
    expect(d.version, 'auto');
    expect(d.user, '');
    expect(parseNtripUrl('ntrip://caster.example:443/MP')!.tls, isTrue);
    final t = parseNtripUrl('tcp://192.168.4.1:5000')!;
    expect(t.type, typeTcp);
    expect(t.port, '5000');
    expect(parseNtripUrl('ntrip://[2001:db8::1]:2101/MP')!.host, '2001:db8::1');
  });

  test('links that are not corrections links are refused', () {
    for (final s in [
      '',
      'http://caster.example:2101/MP',
      'ntrip://',
      'ntrip://:2101/MP',
      'ntrip://caster.example:0/MP',
      'ntrip://caster.example:99999/MP',
      'tcp://host', // no port
      'tcp://host:5000/MP', // a raw stream has no mountpoint
      'ntrip://caster.example/${'x' * 3000}',
      'not a link at all',
    ]) {
      expect(parseNtripUrl(s), isNull, reason: s);
    }
  });

  test('export: the password only when asked; the link reads back as the same profile', () {
    const p = NtripProfile(id: 1, name: 'Farm base', host: 'caster.example', port: '2101', tls: true, version: '2', user: 'jane@farm', pass: 's3cr:et', mount: 'MP');
    final plain = ntripUrlOf(p);
    expect(plain, isNot(contains('s3cr')));
    expect(plain, startsWith('ntrip://jane%40farm@caster.example:2101/MP?'));
    final full = ntripUrlOf(p, withPassword: true);
    expect(full, contains('jane%40farm:s3cr%3Aet@'));
    expect(parseNtripUrl(full), p.copyWith(id: 0));
    expect(parseNtripUrl(plain)!.pass, '');
    expect(ntripUrlOf(const NtripProfile(id: 1, type: typeTcp, host: 'h', port: '5000', user: 'u', pass: 'p'), withPassword: true), 'tcp://h:5000');
  });

  // ---- stream list

  test('streams: STR rows only, format and systems kept, distance whenever a position is known', () {
    final rows = parseStreamRows(_rows, ref: (13.7, 100.5), nearestFirst: false);
    expect(rows.map((r) => r.mount), ['BKK1', 'CHIBA', 'NOPOS'], reason: 'sorted by name; CAS, NET, short and nameless rows skipped');
    expect(rows[0].format, 'RTCM 3.2');
    expect(rows[0].systems, 'GPS+GLO+GAL');
    expect(rows[0].country, 'THA');
    expect(rows[0].km, isNotNull, reason: 'distance shown even when not sorting by it');
    expect(rows[0].km!, lessThan(10));
    expect(rows[2].km, isNull, reason: 'no position in the row');
    expect(streamDetail(rows[0]), contains('RTCM 3.2 · GPS+GLO+GAL · THA · '));
    final near = parseStreamRows(_rows, ref: (35.6, 140.0));
    expect(near.map((r) => r.mount), ['CHIBA', 'BKK1', 'NOPOS'], reason: 'nearest first, no position last');
    final none = parseStreamRows(_rows);
    expect(none.every((r) => r.km == null), isTrue);
    expect(parseStreamRows([null, 42, 'STR;'], ref: (0, 0)), isEmpty);
  });

  test('stream search: every word, in name, place, format, systems or country', () {
    final rows = parseStreamRows(_rows);
    expect(filterStreams(rows, '').length, 3);
    expect(filterStreams(rows, 'jpn').map((r) => r.mount), ['CHIBA']);
    expect(filterStreams(rows, 'gal 3.2').map((r) => r.mount), ['BKK1']);
    expect(filterStreams(rows, 'GPS').length, 3);
    expect(filterStreams(rows, 'nowhere'), isEmpty);
  });

  // ---- status

  test('the status line: nothing when off or flowing, the reason when not connected', () {
    expect(correctionsLine(on: false, ready: true, connected: false), isNull);
    expect(correctionsLine(on: true, ready: false, connected: false), contains('not set up'));
    expect(correctionsLine(on: true, ready: true, connected: true, status: {'last_data_s': 2}), isNull);
    expect(correctionsLine(on: true, ready: true, connected: true, status: {'last_data_s': 25}), 'Corrections: connected, no data for 25 s');
    expect(correctionsLine(on: true, ready: true, connected: false, status: {'reason': 'The caster refused the user name or password'}),
        'Corrections: not connected - The caster refused the user name or password');
    expect(correctionsLine(on: true, ready: true, connected: false, status: {'reason': 42}), 'Corrections: not connected yet');
  });

  test('rows: bytes, rate, time connected, last data; RTCM types named and counted', () {
    final r = correctionsRows({'bytes': 123456, 'rate_bps': 410, 'up_s': 3725, 'last_data_s': 1}, connected: true);
    expect(r, [('Received', '120.6 KB'), ('Rate', '410 B/s'), ('Connected for', '1 h 2 min'), ('Last data', '1 s ago')]);
    expect(correctionsRows({'bytes': 5, 'rate_bps': 410, 'up_s': 9}, connected: false)[1], ('Rate', '-'));
    expect(correctionsRows(const {}, connected: true).map((e) => e.$2), ['-', '-', '-', '-']);
    expect(rtcmTypeLines({'1077': 120, '1005': 12, 'x': 1, '4072': 3, '1230': 'n'}),
        ['1005 Station position x12', '1077 GPS MSM7 x120', '4072 Proprietary x3']);
    expect(rtcmTypeLines(null), isEmpty);
    expect(rtcmName(1127), 'BeiDou MSM7');
    expect(rtcmName(1097), 'Galileo MSM7');
    expect(rtcmName(1), '');
  });

  // ---- the screens

  late FakePlatform fp;
  Future<void> start([Map<String, Object> prefs = const {}]) async {
    paramMap.clear();
    connectState.value = ConnectState.Loading;
    mockStatusReset();
    ntripStatus.value = const {};
    ntripImport.value = null;
    isBtConnected.value = false;
    isBtConnThreadConnecting.value = false;
    mapExternalDevPos.value = null;
    fp = FakePlatform()..install();
    addTearDown(fp.uninstall);
    await initPrefs(prefs);
    for (final k in [...profilePrefs.values, profilesKey, activeKey, 'use_ntrip', 'disable_ntrip', 'ref_lat_lon']) {
      if (!prefs.containsKey(k)) {
        await app.prefService.remove(k);
      }
    }
  }

  Widget inApp(Widget child) => PrefService(service: app.prefService, child: MaterialApp(home: Scaffold(body: child)));

  void big(WidgetTester tester) {
    tester.view.physicalSize = const Size(1600, 3400); // the whole Settings list built (a row added above pushes the rest down, R40-5)
    tester.view.devicePixelRatio = 1;
    addTearDown(tester.view.reset);
  }

  String texts(WidgetTester tester, Finder within) => find
      .descendant(of: within, matching: find.byType(Text))
      .evaluate()
      .map((e) => (e.widget as Text).data ?? (e.widget as Text).textSpan?.toPlainText() ?? '')
      .join('\n');

  testWidgets('the status block names the reason the service gives; the section shows types, bytes and the profile', (tester) async {
    await start({'use_ntrip': true, 'disable_ntrip': false, 'ntrip_host': 'caster.example', 'ntrip_port': '2101', 'ntrip_mountpoint': 'MP'});
    await ensureProfiles(app.prefService);
    big(tester);
    fp.btConnected = true;
    fp.ntripReason = 'The caster refused the user name or password';
    await tester.pumpWidget(inApp(Builder(builder: (c) => ListView(children: connectedRows(c)))));
    await checkConnectState();
    await tester.pump();
    final status = texts(tester, find.byType(SendStatusBlock));
    expect(status, contains('Corrections: not connected - The caster refused the user name or password'));
    expect(fp.calls['ntrip_status'], greaterThan(0));

    fp.ntripConnected = true;
    fp.ntripStatusExtra = {'bytes': 2048, 'rate_bps': 300, 'up_s': 65, 'last_data_s': 0, 'types': {'1005': 3, '1077': 60}};
    await checkConnectState();
    await tester.pump();
    final status2 = texts(tester, find.byType(SendStatusBlock));
    final corr = texts(tester, find.byType(CorrectionsSection));
    await tester.pumpWidget(const SizedBox());
    expect(status2, isNot(contains('Corrections')), reason: 'flowing: nothing to say');
    for (final s in ['2.0 KB', '300 B/s', '1 min 5 s', '1005 Station position x3', '1077 GPS MSM7 x60', 'caster.example / MP', 'Age of corrections']) {
      expect(corr, contains(s));
    }
  });

  testWidgets('connect sends the active profile, and Tasker-style keys stay the flat ones', (tester) async {
    await start({'ntrip_host': 'caster.example', 'ntrip_port': '2101', 'ntrip_mountpoint': 'MP', 'ntrip_version': '2', 'ntrip_tls': true,
      'ntrip_gga_src': 'fixed', 'ntrip_gga_pos': '13.75,100.5', 'ntrip_gga_every': '5', 'target_bdaddr': '00:11:22:33:44:55'});
    await ensureProfiles(app.prefService);
    await connect();
    final a = fp.lastArgs['connect'] as Map<Object?, Object?>;
    expect(a['ntrip_host'], 'caster.example');
    expect(a['ntrip_version'], '2');
    expect(a['ntrip_tls'], 'true');
    expect(a['ntrip_gga_src'], 'fixed');
    expect(a['ntrip_gga_pos'], '13.75,100.5');
    expect(a['ntrip_gga_every'], '5');
  });

  testWidgets('first start: a stream set up before keeps NTRIP 1.0, a new setup starts on Automatic', (tester) async {
    await start({'ntrip_host': 'caster.example', 'ntrip_port': '2101', 'ntrip_mountpoint': 'MP'});
    await ensureProfiles(app.prefService);
    expect(app.prefService.get('ntrip_version'), '1');
    expect(parseProfiles(app.prefService.get(profilesKey) as String?).single.mount, 'MP');
    await start({'ntrip_host': 'igs-ip.net', 'ntrip_port': '2101'});
    await ensureProfiles(app.prefService);
    expect(app.prefService.get('ntrip_version'), 'auto');
    final before = app.prefService.get(profilesKey);
    await ensureProfiles(app.prefService);
    expect(app.prefService.get(profilesKey), before, reason: 'once only');
  });

  testWidgets('Settings: a new profile, then switching back brings the first one\'s fields back', (tester) async {
    await start({'use_ntrip': true, 'ntrip_host': 'first.example', 'ntrip_port': '2101', 'ntrip_mountpoint': 'MP1'});
    await ensureProfiles(app.prefService);
    big(tester);
    await tester.pumpWidget(inApp(const SettingsScreen()));
    await tester.pump();
    expect(find.text('first.example / MP1'), findsOneWidget);
    await tester.tap(find.widgetWithText(OutlinedButton, 'New'));
    await tester.pumpAndSettle();
    expect(app.prefService.get('ntrip_host'), '');
    await tester.enterText(find.widgetWithText(TextFormField, 'Caster host'), 'second.example');
    await tester.pump();
    expect(app.prefService.get('ntrip_host'), 'second.example');
    await tester.tap(find.text('Change').last);
    await tester.pumpAndSettle();
    await tester.tap(find.text('first.example / MP1').last);
    await tester.pumpAndSettle();
    expect(app.prefService.get('ntrip_host'), 'first.example');
    final shown = find.widgetWithText(TextFormField, 'first.example').evaluate().length;
    final l = parseProfiles(app.prefService.get(profilesKey) as String?);
    await tester.pumpWidget(const SizedBox());
    expect(shown, 1, reason: 'the host field shows the profile switched to');
    expect(l.map((e) => e.host), ['first.example', 'second.example'], reason: 'the edit in the new profile was kept');
  });

  testWidgets('Settings: the stream list has a search box and the distance; the test request carries TLS and version', (tester) async {
    await start({'use_ntrip': true, 'ntrip_host': 'caster.example', 'ntrip_port': '2102', 'ntrip_tls': true, 'ntrip_version': '2',
      'ref_lat_lon': '13.7,100.5', 'list_nearest_streams_first': false});
    big(tester);
    await tester.pumpWidget(inApp(const SettingsScreen()));
    await tester.pump();
    await tester.ensureVisible(find.text('Choose stream...'));
    await tester.pump(); // the Look section grew (WP10)
    await tester.tap(find.text('Choose stream...'));
    await tester.pump();
    final args = fp.lastArgs['get_mountpoint_list'] as Map<Object?, Object?>;
    expect(args['ntrip_tls'], 'true');
    expect(args['ntrip_version'], '2');
    fp.sendSettings({'callback_src': 'get_mountpoint_list', 'callback_payload': _rows});
    await tester.pump(const Duration(milliseconds: 100));
    await tester.pump(const Duration(milliseconds: 100));
    expect(find.text('3 of 3 streams'), findsOneWidget);
    expect(find.textContaining('RTCM 3.2 · GPS+GLO+GAL · THA · '), findsOneWidget);
    await tester.enterText(find.byKey(const ValueKey('stream_search')), 'jpn');
    await tester.pump();
    expect(find.text('1 of 3 streams'), findsOneWidget);
    await tester.tap(find.text('CHIBA'));
    await tester.pumpAndSettle();
    final mp = app.prefService.get('ntrip_mountpoint');
    await tester.pumpWidget(const SizedBox());
    expect(mp, 'CHIBA');
  });

  testWidgets('a scanned link: asked first, then the active profile; Cancel saves nothing', (tester) async {
    await start({'ntrip_host': 'old.example', 'ntrip_port': '2101', 'ntrip_mountpoint': 'OLD'});
    await ensureProfiles(app.prefService);
    big(tester);
    await tester.pumpWidget(inApp(const NtripImportListener(child: SizedBox())));
    fp.ntripImportLink = 'ntrip://jane:pw@new.example:2102/NEW?name=Farm';
    await checkConnectState();
    await tester.pumpAndSettle();
    expect(find.text('Add this corrections profile?'), findsOneWidget);
    expect(find.textContaining('Password: included'), findsOneWidget);
    expect(find.textContaining('pw'), findsNothing, reason: 'the password itself is not shown');
    expect(app.prefService.get('ntrip_host'), 'old.example', reason: 'nothing saved before the answer');
    await tester.tap(find.text('Cancel'));
    await tester.pumpAndSettle();
    expect(app.prefService.get('ntrip_host'), 'old.example');
    expect(fp.calls['take_ntrip_import'], greaterThan(0));

    ntripImport.value = 'ntrip://jane:pw@new.example:2102/NEW?name=Farm';
    await tester.pumpAndSettle();
    await tester.tap(find.text('Add'));
    await tester.pumpAndSettle();
    final l = parseProfiles(app.prefService.get(profilesKey) as String?);
    await tester.pumpWidget(const SizedBox());
    expect(app.prefService.get('ntrip_host'), 'new.example');
    expect(app.prefService.get('ntrip_pass'), 'pw');
    expect(l.map((e) => e.host), ['old.example', 'new.example']);
    expect(l.last.name, 'Farm');
  });

  testWidgets('Share: the link without the password unless the person confirms', (tester) async {
    await start({'use_ntrip': true, 'ntrip_host': 'caster.example', 'ntrip_port': '2101', 'ntrip_mountpoint': 'MP', 'ntrip_user': 'jane', 'ntrip_pass': 'hunter2'});
    await ensureProfiles(app.prefService);
    big(tester);
    await tester.pumpWidget(inApp(const SettingsScreen()));
    await tester.pump();
    await tester.tap(find.widgetWithText(OutlinedButton, 'Share'));
    await tester.pumpAndSettle();
    String link() => (find.byKey(const ValueKey('export_link')).evaluate().single.widget as SelectableText).data!;
    expect(link(), 'ntrip://jane@caster.example:2101/MP?version=1');
    expect(find.byType(QrView), findsOneWidget);
    await tester.tap(find.text('Include the password'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Cancel'));
    await tester.pumpAndSettle();
    expect(link(), isNot(contains('hunter2')));
    await tester.tap(find.text('Include the password'));
    await tester.pumpAndSettle();
    await tester.tap(find.text('Include'));
    await tester.pumpAndSettle();
    final withPass = link();
    await tester.pumpWidget(const SizedBox());
    expect(withPass, 'ntrip://jane:hunter2@caster.example:2101/MP?version=1');
  });

  testWidgets('nothing of a profile reaches the trace: host, stream, login, typed position', (tester) async {
    final dir = Directory.systemTemp.createTempSync('wp1');
    addTearDown(() => dir.deleteSync(recursive: true));
    await start();
    final trace = File('${dir.path}/app_trace.txt')..writeAsStringSync('');
    fp.traceFile = trace;
    final stop = logSettingChanges(app.prefService, app.appDefaults.keys);
    addTearDown(stop);
    await app.prefService.set('ntrip_host', 'rtk-base.myfarm.example');
    await app.prefService.set('ntrip_gga_pos', '48.1173,11.5167');
    await ensureProfiles(app.prefService);
    await app.prefService.set('ntrip_pass', 'hunter2');
    await saveActive(app.prefService);
    await tester.pumpWidget(inApp(const NtripImportListener(child: SizedBox())));
    ntripImport.value = 'ntrip://jane:hunter2@rtk-base.myfarm.example:2101/MYBASE01';
    await tester.pumpAndSettle();
    await tester.tap(find.text('Add'));
    await tester.pumpAndSettle();
    await tester.pumpWidget(const SizedBox());
    final t = trace.readAsStringSync();
    expect(t, contains('setting: ntrip_profiles = (set)'), reason: 'premise: settings changes reach the trace');
    for (final s in ['myfarm', 'hunter2', '48.1173', 'MYBASE01', 'jane']) {
      expect(t, isNot(contains(s)), reason: s);
    }
  });
}
