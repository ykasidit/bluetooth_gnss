// The connect args the web screen gives the service, against the Flutter screen's own golden
// (test/golden/connect_args.txt, written by test/bm_connect_args_test.dart): every scenario's stored settings rebuild the
// same `connect`, `settings_args`, `setLiveArgs`, `set_alarms` and `set_experimental` keys, types and values.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import * as A from '../connect-args-logic.js';
import { APP_DEFAULTS } from '../settings-tables.js';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..');
const GOLDEN = fs.readFileSync(path.join(ROOT, 'test', 'golden', 'connect_args.txt'), 'utf8');

/** scenario -> what -> key -> [dart type, value] */
function parse() {
	const out = {};
	let cur = null;
	for (const line of GOLDEN.split('\n')) {
		if (line.startsWith('## ')) {
			cur = {};
			out[line.slice(3)] = cur;
			continue;
		}
		const m = /^(\w+) \| (\S+) \| (\S+) \| (.*)$/.exec(line);
		if (!m || !cur)
			continue;
		(cur[m[1]] ||= {})[m[2]] = [m[3], JSON.parse(m[4])];
	}
	return out;
}
const SC = parse();

const typeOf = (k, v) => {
	if (typeof v === 'boolean')
		return 'bool';
	if (typeof v === 'string')
		return 'String';
	if (Array.isArray(v))
		return 'List<Object?>';
	if (typeof v === 'number')
		return A.DOUBLE_KEYS.includes(k) ? 'double' : (Number.isInteger(v) ? 'int' : 'double');
	return typeof v;
};

function same(name, what, got, want) {
	const g = Object.keys(got).sort(), w = Object.keys(want).sort();
	assert.deepEqual(g, w, `${name} ${what}: keys`);
	for (const k of w) {
		assert.equal(typeOf(k, got[k]), want[k][0], `${name} ${what} ${k}: type`);
		assert.deepEqual(got[k], want[k][1], `${name} ${what} ${k}: value`);
	}
}

for (const [name, sc] of Object.entries(SC)) {
	const stored = Object.fromEntries(Object.entries(sc.stored).map(([k, [, v]]) => [k, v]));
	// the store as Dart reads it (absent = null), and as prefs.js reads it (absent = APP_DEFAULTS): the same args
	const gets = {
		store: (k) => (k in stored ? stored[k] : null),
		web: (k) => (k in stored ? stored[k] : (k in APP_DEFAULTS ? APP_DEFAULTS[k] : null)),
	};
	for (const [how, get] of Object.entries(gets))
		test(`golden ${name} (${how}): connect, settings_args and the live pushes`, () => {
			const bdMap = { '00:11:22:33:44:55': 'Garmin GLO 2' };
			const btScan = A.sourceOf(get('source')) === 'bt' ? A.btScanArgs(String(get('target_bdaddr') ?? ''), bdMap, get) : {};
			same(name, 'connect', A.connectArgs(get, { logDir: '/data/log', btScan }), sc.connect);
			same(name, 'settings_args', A.settingsConnectArgs(get, '/data/log'), sc.settings_args);
			same(name, 'setLiveArgs', A.liveArgs(get), sc.setLiveArgs);
			same(name, 'set_alarms', A.alarmArgs(get), sc.set_alarms);
			same(name, 'set_experimental', A.experimentalArgs(get), sc.set_experimental);
		});
}

test('the golden has the four scenarios', () => {
	assert.deepEqual(Object.keys(SC), ['fresh', 'upgrade_215_plain', 'upgrade_215', 'current']);
});

const g = (o) => (k) => (k in o ? o[k] : null);

test('an offset that is no number: no call (Dart double.parse throws, connect() says why)', () => {
	assert.throws(() => A.connectArgs(g({ mock_lat_offset_meters: 'abc' })), /FormatException/);
	assert.throws(() => A.connectArgs(g({ mock_lat_offset_meters: '' })), /FormatException/);
	assert.throws(() => A.connectArgs(g({ mock_lat_offset_meters: '0x10' })), /FormatException/);
	assert.equal(A.connectArgs(g({ mock_lat_offset_meters: ' 1.5 ' })).mock_lat_offset_meters, 1.5);
	assert.equal(A.connectArgs(g({ mock_lat_offset_meters: '-18' })).mock_lat_offset_meters, -18);
});

test('values not offered are off; garbage never throws', () => {
	const a = A.alarmArgs(g({ alarm_acc_cm: 7, alarm_nofix_s: '10', alarm_pdop: 2.5, alarm_link: 'yes', len_unit: 'yards' }));
	assert.equal(a.alarm_acc_m, 0);
	assert.equal(a.alarm_nofix_s, 10);
	assert.equal(a.alarm_pdop, 0);
	assert.equal(a.alarm_link, false);
	assert.equal(a.alarm_len_unit, 'metric');
	const r = A.reachArgs(g({ reconnect_interval_secs: '0x0f', reconnect_max_tries: 7, open_app: '  ' }));
	assert.equal(r.reconnect_interval_secs, 15); // Dart int.tryParse takes 0x0f = 15
	assert.equal(r.reconnect_max_tries, 0);
	assert.equal('open_app' in r, false);
	const m = A.mockOptArgs(g({ mock_antenna_height_m: '101', mock_hold_kmh: 4, mock_datum: 'custom', mock_datum_custom: '1,2,3' }));
	assert.equal(m.mock_antenna_height_m, 0);
	assert.equal(m.mock_hold_kmh, 0);
	assert.equal(m.mock_datum, 'off');
	assert.equal(A.mockOptArgs(g({ mock_datum: 'custom', mock_datum_custom: '1,2,3,0.1,0.2,0.3,1.5,cf,grs80' })).mock_datum, 'custom');
	assert.equal(A.mockOptArgs(g({ mock_datum: 'custom', mock_datum_custom: '1,2,3,0.1,0.2,0.3,1.5\u00a0,cf,grs80' })).mock_datum, 'off');
});

test('sources: args and names', () => {
	const T = (en, a) => (a ? en.replace(/\{(\w+)\}/g, (x, k) => a[k]) : en);
	assert.deepEqual(A.sourceArgs('usb', { usb_device_name: '/dev/bus/usb/001/002' }), { source: 'usb', usb_device_name: '/dev/bus/usb/001/002', usb_vendor_id: '',
		usb_product_id: '', usb_baud: '9600', usb_port: '0' });
	assert.deepEqual(A.sourceArgs('demo', { demo_uri: '', demo_mock: 'true' }), { source: 'demo', demo_uri: '', demo_mock: false });
	assert.equal(A.streamName(T, 'tcp', { tcp_host: '192.168.4.1', tcp_port: '10110' }), '192.168.4.1:10110');
	assert.equal(A.streamName(T, 'tcp', { tcp_host: 'host:1', tcp_port: '10110' }), '');
	assert.equal(A.streamName(T, 'tcp', { tcp_host: 'h', tcp_port: '70000' }), '');
	assert.equal(A.streamName(T, 'serial', { serial_path: '/dev/ttyS1' }), '/dev/ttyS1');
	assert.equal(A.streamName(T, 'serial', { serial_path: '/dev/tty../x' }), '');
	assert.equal(A.streamName(T, 'demo', { demo_uri: 'content://x', demo_name: 'a.nmea' }), 'DEMO replay (a.nmea)');
	assert.equal(A.streamName(T, 'usb', { usb_vendor_id: '1546' }), 'USB receiver');
	assert.equal(A.sourceOf('ble'), 'bt');
	assert.equal(A.sourceOf('demo'), 'demo');
});

test('findUsbDevice: ids first, name picks between two of one model, the only one when nothing is named (UX5)', () => {
	const d1 = { name: '/dev/bus/usb/1', vendor_id: 0x1546, product_id: 0x1a8 }, d2 = { name: '/dev/bus/usb/2', vendor_id: 0x1546, product_id: 0x1a8 };
	assert.equal(A.findUsbDevice([d1, d2], { usb_vendor_id: '5446', usb_product_id: '424', usb_device_name: '/dev/bus/usb/2' }), d2);
	assert.equal(A.findUsbDevice([d1], { usb_vendor_id: '0x1546', usb_product_id: '0x01a8', usb_device_name: '/dev/bus/usb/9' }), d1);
	assert.equal(A.findUsbDevice([d1], { usb_vendor_id: '1', usb_product_id: '2' }), null);
	assert.equal(A.findUsbDevice([d1], {}), d1);
	assert.equal(A.findUsbDevice([d1, d2], {}), null);
	assert.equal(A.findUsbDevice([d1], { usb_device_name: '/dev/bus/usb/3' }), null);
});

test('experimental gates and the radio', () => {
	const off = g({});
	assert.equal(A.expAllowed('ble', off), false);
	assert.equal(A.expAllowed('nonexistent', off), true);
	const on = g({ exp_on: true, exp_ble: true, exp_pointperfect: true });
	assert.equal(A.expAllowed('ble', on), true);
	assert.deepEqual(A.expOnIds(on), ['ble']); // pointperfect is not built
	assert.equal(A.expOffForBt('RaceBox Mini 123', false, (id) => A.expAllowed(id, off)), 'racebox');
	assert.equal(A.expOffForBt('QSTARZ 818', A.usesBle('QSTARZ 818', 1, false), (id) => A.expAllowed(id, off)), 'ble');
	assert.equal(A.expOffForBt('Garmin GLO', false, (id) => A.expAllowed(id, off)), null);
	assert.match(A.expRefusalText('usb'), /\(USB receivers\)/);
	const radio = g({ corr_src: 'usb_radio', usb_radio_name: 'r1' });
	assert.equal(A.radioChosen(radio), true);
	assert.equal(A.connectArgs(radio).corr_src, undefined); // its switch is off: not sent (R12-A2)
	assert.equal(A.settingsConnectArgs(radio, '').corr_src, 'ntrip');
	const allowed = g({ corr_src: 'usb_radio', usb_radio_name: 'r1', exp_on: true, exp_usb_radio: true });
	assert.equal(A.connectArgs(allowed).corr_src, 'usb_radio');
	assert.equal(A.findRadioDevice([{ name: 'r1' }], allowed, 'r1'), null); // never the receiver itself
	assert.deepEqual(A.findRadioDevice([{ name: 'r1' }, { name: 'r2' }], allowed, 'r2'), { name: 'r1' });
});

test('btScanArgs: a scanned, unpaired receiver connects over Bluetooth LE with its name', () => {
	const get = g({ ble_scan_addr: 'AA', ble_scan_name: ' Qstarz BT ' });
	assert.deepEqual(A.btScanArgs('AA', {}, get), { bt_le: true, bt_name: 'Qstarz BT' });
	assert.deepEqual(A.btScanArgs('AA', { AA: 'paired' }, get), { bt_le: false });
	assert.deepEqual(A.btScanArgs('BB', {}, get), { bt_le: false });
});

test('ntrip position: sent as numbers Java parses (R11-B2), the typed text otherwise', () => {
	assert.equal(A.ntripArgs(g({ ntrip_gga_pos: '13.75,\u00a0100.5' })).ntrip_gga_pos, '13.75,100.5');
	assert.equal(A.ntripArgs(g({ ntrip_gga_pos: '13,100' })).ntrip_gga_pos, '13.0,100.0');
	assert.equal(A.ntripArgs(g({ ntrip_gga_pos: '91,100' })).ntrip_gga_pos, '91,100');
	assert.equal(A.ntripArgs(g({ ntrip_port: '443' })).ntrip_tls, 'true');
	assert.equal(A.ntripArgs(g({ ntrip_version: '3', ntrip_gga_every: 7 })).ntrip_version, '1');
	assert.equal(A.ntripArgs(g({ ntrip_gga_every: '5' })).ntrip_gga_every, '5');
});

test('idleSendNow: what the session Connect would start gives other apps (R8-A2, R9-B1, WP17)', () => {
	assert.equal(A.idleSendNow(g({})), 'sends');
	assert.equal(A.idleSendNow(g({ source: 'demo' })), 'demo');
	assert.equal(A.idleSendNow(g({ source: 'demo', demo_mock: true })), 'sends');
	assert.equal(A.idleSendNow(g({ mock_send: false })), 'off');
	assert.equal(A.idleSendNow(g({ mock_send: false, nmea_out_server: true })), 'nmea');
	assert.equal(A.idleSendNow(g({ mock_send: false, nmea_out_server: true, nmea_out_port: '0x2776' })), 'off');
	assert.equal(A.idleSendNow(g({ mock_send: false, nmea_out_client: true, nmea_out_client_host: '' })), 'off');
	assert.equal(A.idleSendNow(g({ mock_send: false, udp_out_on: true })), 'off'); // its switch is off
	assert.equal(A.idleSendNow(g({ mock_send: false, udp_out_on: true, exp_on: true, exp_out_udp_bt: true })), 'nmea');
	assert.equal(A.idleSendNow(g({ mock_send: false, caster_on: true, exp_on: true, exp_ntrip_server: true })), 'rtcm');
	assert.equal(A.idleSendNow(g({ mock_send: false, ntrip_srv_on: true, ntrip_srv_host: 'c', ntrip_srv_mount: 'M', ntrip_srv_pass: 'p', ntrip_srv_user: 'u',
		exp_on: true, exp_ntrip_server: true })), 'rtcm');
	assert.equal(A.idleSendNow(g({ mock_send: false, ntrip_srv_on: true, ntrip_srv_host: 'c', ntrip_srv_mount: 'M', ntrip_srv_pass: '',
		exp_on: true, exp_ntrip_server: true })), 'off');
});
