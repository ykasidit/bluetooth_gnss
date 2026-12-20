// Output to other apps (WP6, WP17): the connect args, the checks that mirror Java, the status rows; ports of
// test/output_test.dart, test/wp17_test.dart (the NTRIP server / caster / UDP / Bluetooth group) and
// test/wp17_idle_test.dart. Run: node --test test/output_logic.test.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { trIn } from '../i18n-logic.js';
import { APP_DEFAULTS } from '../settings-tables.js';
import {
	NMEA_OUT_KINDS, expAllowedOf, extrasRows, nmeaOutKindPref, nmeaOutWanted, ntripSrvAnswerText, ntripSrvMissing, outExtraArgs,
	outExtraStatusRows, outputArgs, outputStatusRows, rtcmOutWanted, validateNmeaOutHost, validateNmeaOutPort,
	validateNtripSrvMount, validateNtripSrvPort,
} from '../output-logic.js';

const t = (en, a) => trIn('en', en, a);
const tj = (en, a) => trIn('ja', en, a);
const getOf = (m) => (k) => (Object.prototype.hasOwnProperty.call(m, k) ? m[k] : null);
const withDefaults = (m) => (k) => (Object.prototype.hasOwnProperty.call(m, k) ? m[k] : (Object.prototype.hasOwnProperty.call(APP_DEFAULTS, k) ? APP_DEFAULTS[k] : null));

test('defaults: everything off, every sentence kind on, port 10110', () => {
	for (const [k] of NMEA_OUT_KINDS)
		assert.equal(APP_DEFAULTS[nmeaOutKindPref(k)], true, k);
	assert.equal(APP_DEFAULTS.nmea_out_server, false);
	assert.equal(APP_DEFAULTS.nmea_out_client, false);
	assert.equal(APP_DEFAULTS.nmea_out_lan, false);
	assert.equal(APP_DEFAULTS.nmea_out_port, '10110');
});

test('validators: ports 1024..65535 decimal only, a host or address but not a URL', () => {
	for (const ok of ['1024', '10110', ' 65535 '])
		assert.equal(validateNmeaOutPort(ok, t), null, ok);
	for (const bad of ['', '80', '1023', '65536', 'x', '-5', null, '0x2776'])
		assert.notEqual(validateNmeaOutPort(bad, t), null, String(bad));
	for (const ok of ['', '192.168.1.20', 'pc.local', 'fe80::1'])
		assert.equal(validateNmeaOutHost(ok, t), null, ok);
	for (const bad of ['http://x', 'user@host', 'a b', 'host/path', 'a'.repeat(300), 'h\u00e9st'])
		assert.notEqual(validateNmeaOutHost(bad, t), null, bad);
	assert.equal(validateNmeaOutPort('1', t), 'A port from 1024 to 65535');
	assert.notEqual(validateNmeaOutPort('1', tj), 'A port from 1024 to 65535', 'Japanese');
});

test('outputArgs: the switches, ports, trimmed host and the sentence list; unstored = defaults', () => {
	const a = outputArgs(getOf({ nmea_out_server: true, nmea_out_port: ' 20175 ', nmea_out_client: true, nmea_out_client_host: ' 192.168.7.77 ',
		nmea_out_client_port: '5000', nmea_out_s_gsv: false, nmea_out_s_other: false }));
	assert.equal(a.nmea_out_server, true);
	assert.equal(a.nmea_out_lan, false);
	assert.equal(a.nmea_out_port, '20175');
	assert.equal(a.nmea_out_client_host, '192.168.7.77');
	assert.equal(a.nmea_out_client_port, '5000');
	assert.equal(a.nmea_out_sentences, 'GGA,RMC,VTG,GSA,GLL', 'a kind never switched is on');
	assert.deepEqual(outputArgs(getOf({})), {
		nmea_out_server: false, nmea_out_lan: false, nmea_out_port: '10110', nmea_out_client: false, nmea_out_client_host: '',
		nmea_out_client_port: '10110', nmea_out_sentences: 'GGA,RMC,VTG,GSA,GSV,GLL,OTHER',
		ntrip_srv_on: false, ntrip_srv_host: '', ntrip_srv_port: '2101', ntrip_srv_mount: '', ntrip_srv_user: '', ntrip_srv_pass: '',
		ntrip_srv_version: '2', ntrip_srv_tls: false, caster_on: false, caster_port: '2101', caster_lan: false, caster_mount: 'BTGNSS',
		udp_out_on: false, udp_out_host: '127.0.0.1', udp_out_port: '10110', bt_out_on: false,
	});
	assert.deepEqual(outputArgs(withDefaults({})), outputArgs(getOf({})), 'the stored defaults give the same args');
	const x = outExtraArgs(getOf({}));
	for (const k of Object.keys(x))
		assert.ok(k in outputArgs(getOf({})), `${k} sent with the connect args`);
});

test('status rows: each state in words, unknown = "-", garbage never throws', () => {
	assert.deepEqual(outputStatusRows({}, t), [['TCP server', 'Off'], ['TCP client', 'Off']]);
	const r = outputStatusRows({ server: 'listening', port: 10110, lan: false, clients: 2, client: 'retrying', client_port: 5000, sentences: 1234, dropped_bytes: 0, refused: 0 }, t);
	assert.ok(r.some(([l, v]) => l === 'TCP server' && v === 'Listening on port 10110 (this device only)'));
	assert.ok(r.some(([l, v]) => l === 'Apps connected' && v === '2'));
	assert.ok(r.some(([l, v]) => l === 'TCP client' && v === 'Not connected - trying again every 5 s'));
	assert.ok(r.some(([l, v]) => l === 'Sentences sent' && v === '1234'));
	assert.ok(!r.some(([l]) => l.startsWith('Dropped')));
	const lan = outputStatusRows({ server: 'listening', port: 10110, lan: true, dropped_bytes: 4096, refused: 3 }, t);
	assert.ok(lan.some(([, v]) => v === 'Listening on port 10110 (this device and the network)'));
	assert.ok(lan.some(([l, v]) => l === 'Dropped for slow apps (bytes)' && v === '4096'));
	assert.ok(lan.some(([l, v]) => l === 'Refused (8 connected)' && v === '3'));
	assert.ok(lan.some(([l, v]) => l === 'Apps connected' && v === '-'));
	assert.ok(outputStatusRows({ server: 'port in use', port: 10110 }, t).some(([, v]) => v === 'Port 10110 is in use by another app - trying again'));
	for (const g of [{ server: 5, client: null }, { server: 'listening', port: 'x', clients: 'two', client: 'weird', dropped_bytes: 'a' }, { null: null }, null, 'junk', [1], { port: NaN, server: 'listening' }]) {
		const rows = outputStatusRows(g, t);
		assert.ok(rows.length > 0);
		for (const [, v] of rows)
			assert.ok(!v.includes('null') && !v.includes('undefined') && !v.includes('NaN'), JSON.stringify(g));
	}
	assert.deepEqual(extrasRows(null), []);
	assert.deepEqual(extrasRows('x'), []);
	assert.deepEqual(extrasRows({ hdop: '0.8', 3: 'x', satellites: 12, n: null }), [['hdop', '0.8'], ['satellites', '12']]);
});

test('NTRIP server: what it still needs, as the service checks it', () => {
	const a = (o) => ({ ntrip_srv_host: 'caster.example', ntrip_srv_port: '2101', ntrip_srv_mount: 'BASE1', ntrip_srv_user: 'u', ntrip_srv_pass: 'p', ntrip_srv_version: '2', ...o });
	assert.deepEqual(ntripSrvMissing(a({}), t), []);
	assert.deepEqual(ntripSrvMissing(a({ ntrip_srv_host: '' }), t), ['caster host']);
	assert.deepEqual(ntripSrvMissing(a({ ntrip_srv_host: 'http://x' }), t), ['caster host']);
	assert.deepEqual(ntripSrvMissing(a({ ntrip_srv_port: '0x835' }), t), ['caster port']);
	assert.deepEqual(ntripSrvMissing(a({ ntrip_srv_port: '65536' }), t), ['caster port']);
	assert.deepEqual(ntripSrvMissing(a({ ntrip_srv_port: '80' }), t), [], 'a caster may listen below 1024');
	assert.deepEqual(ntripSrvMissing(a({ ntrip_srv_mount: 'my base' }), t), ['mountpoint']);
	assert.deepEqual(ntripSrvMissing(a({ ntrip_srv_mount: 'M'.repeat(65) }), t), ['mountpoint']);
	assert.deepEqual(ntripSrvMissing(a({ ntrip_srv_pass: '' }), t), ['password']);
	assert.deepEqual(ntripSrvMissing(a({ ntrip_srv_pass: 'a b' }), t), [], '2.0 takes a blank');
	assert.deepEqual(ntripSrvMissing(a({ ntrip_srv_pass: 'a b', ntrip_srv_version: '1' }), t), ['password'], '1.0 SOURCE ends at a blank');
	assert.deepEqual(ntripSrvMissing(a({ ntrip_srv_pass: 'p\u00e4' }), t), ['password']);
	assert.deepEqual(ntripSrvMissing(a({ ntrip_srv_user: 'x'.repeat(129) }), t), ['user']);
	assert.deepEqual(ntripSrvMissing(a({ ntrip_srv_user: 'a:b' }), t), ['user']);
	assert.deepEqual(ntripSrvMissing({}, t), ['caster host', 'mountpoint', 'password'], 'an absent port is the default, an empty user is one');
	assert.equal(validateNtripSrvMount('BASE_1.a-b', t), null);
	assert.notEqual(validateNtripSrvMount('BASE/1', t), null);
	assert.equal(validateNtripSrvPort('2101', t), null);
	assert.notEqual(validateNtripSrvPort('+2101', t), null);
});

test('extra status rows: off, refused by the gate, running, retrying with the caster\'s answer', () => {
	const rows = (s) => Object.fromEntries(outExtraStatusRows(s, t));
	const off = rows({});
	assert.equal(off['NTRIP server'], 'Off');
	assert.equal(off['Local caster'], 'Off');
	assert.equal(off['UDP output'], 'Off');
	assert.equal(off['Bluetooth output'], 'Off');
	assert.ok(!('RTCM frames sent' in off));
	const gate = rows({ server: 'exp_off', caster: 'exp_off', udp: 'exp_off', bt: 'exp_off' });
	assert.deepEqual(new Set(Object.values(gate)), new Set(['Experimental feature turned off - not started']));
	const run = rows({ server: 'sending', server_version: 1, server_frames: 42, server_dropped: 0, caster: 'listening', caster_port: 2101, caster_lan: false,
		caster_clients: 2, caster_refused: 1, rtcm_types: '1005,1074', udp: 'sending', udp_port: 10110, udp_where: 'broadcast', udp_dropped: 3, bt: 'listening', bt_clients: 1 });
	assert.equal(run['NTRIP server'], 'Sending corrections (NTRIP 1.0)');
	assert.equal(run['RTCM frames sent'], '42');
	assert.ok(!('Frames dropped (caster too slow)' in run));
	assert.equal(run['Local caster'], 'Listening on port 2101 (this device only)');
	assert.equal(run['NTRIP clients connected'], '2');
	assert.equal(run['Clients refused'], '1');
	assert.equal(run['RTCM from the receiver'], '1005,1074');
	assert.equal(run['UDP output'], 'Sending to the local network (broadcast), port 10110');
	assert.equal(run['UDP datagrams dropped'], '3');
	assert.equal(run['Bluetooth output'], 'Waiting for devices (1 connected)');
	const retry = rows({ server: 'retrying', server_answer: 'bad_password', server_retry_s: 20, caster: 'port in use', caster_port: 2101 });
	assert.equal(retry['NTRIP server'], 'Not connected (the caster refused the password) - trying again in 20 s');
	assert.equal(retry['Local caster'], 'Port 2101 is in use by another app - trying again');
	assert.equal(rows({ server: 'retrying', server_answer: '', server_retry_s: 5 })['NTRIP server'], 'Not connected - trying again in 5 s');
	assert.equal(rows({ server: 7, udp: null })['NTRIP server'], 'Off', 'a value that is not a state is off');
	assert.equal(outExtraStatusRows('junk', t).length, 4);
	assert.equal(rows({ server: 'retrying', server_answer: 'constructor' })['NTRIP server'], 'Not connected - trying again in - s', 'an inherited name is no answer code');
});

test('the answer codes are Java\'s reason_text words', () => {
	for (const [code, words] of [['ok', 'accepted'], ['bad_password', 'the caster refused the password'], ['mount_taken', 'the mountpoint is taken or not allowed'],
		['not_found', 'the caster does not know this mountpoint'], ['no_answer', 'no answer from the caster'], ['not_ntrip', 'the answer was not NTRIP'], ['refused', 'the caster refused']])
		assert.equal(ntripSrvAnswerText(code, t), words);
	assert.equal(ntripSrvAnswerText(null, t), '');
	assert.equal(ntripSrvAnswerText('toString', t), '');
});

test('idle line: outputs a session would start (same table as Java test_wp17_outputs)', () => {
	const cases = [
		[{}, false, false],
		[{ udp_out_on: true }, true, false],
		[{ udp_out_on: true, udp_out_port: '80' }, false, false],
		[{ udp_out_on: true, udp_out_host: 'http://x/' }, false, false],
		[{ bt_out_on: true }, true, false],
		[{ bt_out_on: true, nmea_out_sentences: '' }, false, false],
		[{ caster_on: true }, false, true],
		[{ caster_on: true, caster_port: '0x835' }, false, false],
		[{ ntrip_srv_on: true }, false, false],
		[{ ntrip_srv_on: true, ntrip_srv_host: 'caster.example', ntrip_srv_mount: 'M1', ntrip_srv_pass: 'p', ntrip_srv_user: 'u' }, false, true],
		[{ ntrip_srv_on: true, ntrip_srv_host: 'caster.example', ntrip_srv_mount: 'M1', ntrip_srv_pass: 'p', ntrip_srv_user: 'a:b' }, false, false],
		[{ ntrip_srv_on: true, ntrip_srv_host: 'caster.example', ntrip_srv_mount: 'M1', ntrip_srv_pass: 'p q', ntrip_srv_version: '1' }, false, false],
	];
	for (const [a, nmea, rtcm] of cases) {
		assert.equal(nmeaOutWanted(a, { udpBt: true }), nmea, JSON.stringify(a));
		assert.equal(rtcmOutWanted(a, { allowed: true }), rtcm, JSON.stringify(a));
		assert.equal(nmeaOutWanted(a), false, 'switch off: ' + JSON.stringify(a));
		assert.equal(rtcmOutWanted(a, { allowed: false }), false);
	}
	assert.equal(nmeaOutWanted({ nmea_out_server: true, nmea_out_port: '10110' }), true, 'the TCP output counts without any experimental switch');
	assert.equal(nmeaOutWanted({ nmea_out_client: true, nmea_out_client_host: '' }), false, 'a client without a host is off');
	assert.equal(nmeaOutWanted({ nmea_out_server: true, nmea_out_sentences: 'XYZ' }), false, 'no sentence known');
	assert.equal(nmeaOutWanted({ nmea_out_server: true, nmea_out_sentences: ' gga ' }), true);
});

test('experimental: master and feature switch both on', () => {
	assert.equal(expAllowedOf(true, true), true);
	assert.equal(expAllowedOf(true, false), false);
	assert.equal(expAllowedOf(false, true), false);
	assert.equal(expAllowedOf('true', true), false, 'only a stored boolean counts');
});
