// The Receiver data page's logic (ported from test/rx_data_test.dart "logic" and the wp15 cut test): the tap's
// answer, the ring, counts and rates, filter, line texts, text / hex / file sends, the Save and status lines, the
// event keys, base64. Positive and negative cases.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as L from '../rx-data-logic.js';
import * as E from '../experimental-logic.js';

const GGA = '$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47';
const RMC = '$GNRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W*7B';
const bytes = (s) => Uint8Array.from(s, (c) => c.charCodeAt(0));
const str = (b) => String.fromCharCode(...b);
const hex = L.hexText;

test("the tap's answer is read with type checks; garbage is skipped, never thrown", () => {
	assert.equal(L.rxPollFrom(null), null);
	assert.equal(L.rxPollFrom([1, 2]), null);
	assert.equal(L.rxPollFrom('x'), null);
	const p = L.rxPollFrom({
		lines: [
			{ k: 'nmea', id: 'GPGGA', t: GGA, i: '', ts: 5, cs: 1, n: 70 },
			{ k: 'nmea', t: RMC },
			{ k: 5, t: 'x' },
			{ t: 'no kind' },
			'not a map',
			null,
		],
		dropped_bytes: 1024, dropped_lines: 'x', connected: true, writable: 'yes',
	});
	assert.deepEqual(p.lines.map((l) => l.id), ['GPGGA', '?']);
	assert.equal(p.lines[0].cs, 1);
	assert.equal(p.lines[0].ts, 5);
	assert.equal(p.droppedBytes, 1024);
	assert.equal(p.droppedLines, 0);
	assert.equal(p.connected, true);
	assert.equal(p.writable, false);
	assert.deepEqual(L.rxPollFrom({ lines: 'x' }).lines, []);
});

test('the ring keeps the newest lines and counts all', () => {
	const r = L.ringOf(5);
	L.ringAdd(r, [0, 1, 2].map((i) => L.rxLine('text', 'text', String(i))));
	L.ringAdd(r, [3, 4, 5, 6, 7, 8, 9, 10, 11].map((i) => L.rxLine('text', 'text', String(i))));
	assert.deepEqual(r.lines.map((l) => l.text), ['7', '8', '9', '10', '11']);
	assert.equal(r.total, 12);
	L.ringClear(r);
	assert.deepEqual(r.lines, []);
	assert.equal(r.total, 0);
	assert.equal(L.ringOf().cap, L.RX_LINES_MAX);
	const big = L.ringOf();
	for (let round = 0; round < 6; round++)
		L.ringAdd(big, Array.from({ length: 1000 }, () => L.rxLine('nmea', 'GPGGA', GGA)));
	assert.equal(big.lines.length, L.RX_LINES_MAX);
	assert.equal(big.total, 6000);
});

test('counts and rates per sentence id, on a monotonic clock', () => {
	const s = L.statsOf();
	for (let ms = 0; ms < 20000; ms += 100) {
		L.statsAdd(s, 'GPGGA', ms);
		if (ms % 1000 === 0)
			L.statsAdd(s, 'GNRMC', ms);
	}
	let snap = L.statsSnapshot(s, 20000);
	assert.deepEqual(snap.map((c) => c.id), ['GNRMC', 'GPGGA']);
	assert.equal(snap[1].count, 200);
	assert.ok(Math.abs(snap[1].rate - 10) <= 1.01);
	assert.ok(Math.abs(snap[0].rate - 1) <= 0.11);
	L.statsAdd(s, 'GPGSV', 18000);
	L.statsAdd(s, 'GPGSV', 19000);
	assert.ok(Math.abs(L.statsSnapshot(s, 19500).find((c) => c.id === 'GPGSV').rate - 1) <= 0.01, 'rate over the 2 s it was seen');
	snap = L.statsSnapshot(s, 60000);
	assert.ok(snap.every((c) => c.rate === 0));
	assert.equal(snap.find((c) => c.id === 'GPGGA').count, 200);
	const t = L.statsOf();
	for (let i = 0; i < L.RX_IDS_MAX + 10; i++)
		L.statsAdd(t, `ID${i}`, 0);
	const ts = L.statsSnapshot(t, 0);
	assert.equal(ts.length, L.RX_IDS_MAX + 1);
	assert.equal(ts.find((c) => c.id === L.OTHER).count, 10);
	L.statsClear(t);
	assert.deepEqual(L.statsSnapshot(t, 0), []);
	assert.equal(L.chipText({ id: 'GPGGA', count: 6000, rate: 10 }), 'GPGGA  6000  10.0/s');
});

test('filter by sentence id; empty filter shows all', () => {
	const l = [L.rxLine('nmea', 'GPGGA', GGA), L.rxLine('nmea', 'GNRMC', RMC), L.rxLine('ubx', 'UBX NAV-PVT', 'B5 62')];
	assert.equal(L.rxFiltered(l, new Set()), l);
	assert.deepEqual(L.rxFiltered(l, new Set(['GNRMC', 'UBX NAV-PVT'])).map((x) => x.id), ['GNRMC', 'UBX NAV-PVT']);
	assert.deepEqual(L.rxFiltered(l, new Set(['none'])), []);
});

test('lines as shown and shared', () => {
	assert.equal(L.rxLineText(L.rxLine('nmea', 'GPGGA', GGA, { cs: 1 })), GGA);
	assert.equal(L.rxLineText(L.rxLine('nmea', 'GPGGA', GGA, { cs: -1 })), `${GGA}  (wrong checksum)`);
	assert.equal(L.rxLineText(L.rxLine('ubx', 'UBX ACK-ACK', 'B5 62 05 01', { info: 'accepted: CFG-MSG' })), 'UBX ACK-ACK  B5 62 05 01\n    UBX ACK-ACK: accepted: CFG-MSG');
	assert.equal(L.rxLineText(L.rxLine('decoded', 'NAV-PVT', '3D, 11 sats')), 'NAV-PVT: 3D, 11 sats');
	const ts = new Date(2026, 11, 8, 9, 5, 7, 42).getTime();
	assert.equal(L.rxShareText([L.rxLine('text', 'text', 'OK', { ts })]), '09:05:07.042  OK\n');
	assert.equal(L.rxShareName(new Date(2026, 11, 8, 9, 5)), 'receiver_data_20261208-0905.txt');
});

test('the page cuts long frames for display; the full bytes stay for the decoder', () => {
	const b = Array.from({ length: 100 }, (_, i) => i);
	const full = hex(b);
	const cut = L.rxHexCut(full);
	assert.ok(cut.endsWith(`... (+${100 - L.RX_HEX_SHOWN} bytes)`));
	assert.equal(cut.split(' ... ')[0].split(' ').length, L.RX_HEX_SHOWN);
	assert.equal(L.rxHexCut('B5 62 05 01 02 00 06 01 0F 38'), 'B5 62 05 01 02 00 06 01 0F 38');
	assert.ok(L.rxHexCut(`${full} ... (+20 bytes)`).endsWith('(+56 bytes)'));
	assert.ok(L.rxViewText(L.rxLine('ubx', 'UBX', full)).includes('(+36 bytes)'));
	assert.equal(L.rxViewText(L.rxLine('text', 'text', full)), full, 'text lines are not cut');
});

test('text commands: NMEA checksum and CR LF on request', () => {
	assert.equal(L.nmeaChecksum(GGA.slice(0, GGA.indexOf('*'))), '47');
	assert.equal(L.nmeaChecksum('$PUBX,00'), '33');
	assert.equal(str(L.rxTextBytes('$PUBX,00', { checksum: true, crlf: true }).bytes), '$PUBX,00*33\r\n');
	assert.equal(str(L.rxTextBytes('$PUBX,00*33  ', { checksum: true, crlf: false }).bytes), '$PUBX,00*33');
	assert.equal(str(L.rxTextBytes('AT', { checksum: false, crlf: true }).bytes), 'AT\r\n');
	assert.equal(str(L.rxTextBytes('AT', { checksum: false, crlf: false }).bytes), 'AT');
	assert.ok(L.rxTextBytes('  ', { checksum: false, crlf: true }).error);
	assert.match(L.rxTextBytes('AT', { checksum: true, crlf: true }).error, /starts with \$/);
	assert.match(L.rxTextBytes('$PUBX,00*', { checksum: true, crlf: true }).error, /\*/);
	assert.match(L.rxTextBytes('$PUBX,é', { checksum: false, crlf: true }).error, /ASCII/);
	assert.ok(L.rxTextBytes('A'.repeat(L.RX_TEXT_MAX + 1), { checksum: false, crlf: true }).error);
	const s = str(L.rxTextBytes('$PQTMCFGSVIN,W,2,0,0,-1234567.8901,5432109.8765,1234567.1234', { checksum: true, crlf: true }).bytes);
	assert.ok(s.endsWith(`*${L.nmeaChecksum(s.trim())}\r\n`));
});

test('hex commands, with the u-blox checksum on request', () => {
	assert.deepEqual([...L.rxHexBytes('B5 62 0A 04 00 00').bytes], [0xb5, 0x62, 0x0a, 0x04, 0, 0]);
	assert.deepEqual([...L.rxHexBytes('0xB5,0x62:0a\n04').bytes], [0xb5, 0x62, 0x0a, 0x04]);
	assert.equal(hex(L.rxHexBytes('b5620a040000', true).bytes), 'B5 62 0A 04 00 00 0E 34');
	assert.equal(hex(L.ubxFrame(0x0a, 0x28, [])), 'B5 62 0A 28 00 00 32 A0');
	assert.equal(hex(L.ubxFrame(0x06, 0x08, [0xe8, 0x03, 0x01, 0x00, 0x01, 0x00])), 'B5 62 06 08 06 00 E8 03 01 00 01 00 01 39');
	assert.match(L.rxHexBytes('B5 6').error, /two digits/);
	assert.match(L.rxHexBytes('GG').error, /hex digits/);
	assert.ok(L.rxHexBytes('').error);
	assert.ok(L.rxHexBytes('00'.repeat(L.RX_HEX_MAX + 1)).error);
	assert.match(L.rxHexBytes('B5 62 0A 04 02 00', true).error, /say 2/);
	assert.match(L.rxHexBytes('01 02', true).error, /B5 62/);
	assert.equal(L.rxPreview(bytes('$PUBX,00*33\r\n')), '$PUBX,00*33<CR><LF>');
	assert.equal(L.rxPreview(Uint8Array.from([0xb5, 0x62])), 'B5 62');
});

test('Send a file: a u-center configuration text becomes its CFG messages; other files go as they are', () => {
	const ucenter = 'MON-VER - 0A 04 28 00 52 4F 4D 20 43 4F 52 45 20 33 2E 30 31 20 28 31 30 37 38 38 38 29 00 00 00 00 00 00 00 00 30 30 30 38 30 30 30 30 00 00\n'
		+ 'CFG-RATE - 06 08 06 00 E8 03 01 00 01 00\r\n\nCFG-MSG - 06 01 08 00 F0 03 00 01 00 01 00 00\n';
	const p = L.rxPlanFile(bytes(ucenter));
	assert.equal(p.error, undefined);
	assert.deepEqual(p.plan.parts.map(hex), ['B5 62 06 08 06 00 E8 03 01 00 01 00 01 39', hex(L.ubxFrame(0x06, 0x01, [0xf0, 0x03, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00]))]);
	assert.match(p.plan.what, /2 u-blox CFG messages/);
	assert.match(p.plan.what, /1 other lines are not sent/);
	assert.match(L.rxPlanFile(bytes('[set]\n  RAM CFG-RATE-MEAS 0x3e8\n')).error, /Generation 9/);
	assert.match(L.rxPlanFile(bytes('CFG-RATE - 06 08 06 00 E8 03 01 00 01 00\nhello\n')).error, /Line 2/);
	assert.match(L.rxPlanFile(bytes('CFG-RATE - 06 08 07 00 E8 03 01 00 01 00\n')).error, /length bytes say 7/);
	assert.match(L.rxPlanFile(bytes('MON-VER - 0A 04 00 00\n')).error, /no CFG/);
	assert.match(L.rxPlanFile(new Uint8Array(0)).error, /empty/);
	assert.match(L.rxPlanFile(new Uint8Array(L.RX_SEND_FILE_MAX + 1)).error, /64 KB/);
	const raw = Uint8Array.from({ length: 2500 }, (_, i) => i & 0xff);
	const r = L.rxPlanFile(raw).plan;
	assert.deepEqual(r.parts.map((x) => x.length), [1024, 1024, 452]);
	assert.equal(r.bytes, 2500);
	const nmea = L.rxPlanFile(bytes('$PMTK220,1000*1F\r\n$PMTK314,0,1,0,1,1,5,0,0,0,0,0,0,0,0,0,0,0,0,0*2C\r\n')).plan;
	assert.equal(nmea.parts.length, 1, 'a text file of NMEA commands goes as it is');
	const two = L.rxPlanFile(bytes('CFG-RATE - 06 08 06 00 E8 03 01 00 01 00\nCFG-RATE - 06 08 06 00 C8 00 01 00 01 00\n')).plan;
	assert.equal(two.bytes, 28);
});

test('send status words and the file result and trace lines', () => {
	assert.equal(L.rxSendStatusText('sent', 13), 'Sent 13 bytes.');
	assert.match(L.rxSendStatusText('no_writes', 0), /Bluetooth LE/);
	assert.match(L.rxSendStatusText('not_connected', 0), /not connected/);
	assert.match(L.rxSendStatusText('exp_off', 0), /experimental feature/);
	assert.equal(L.rxSendStatusText('??', 0), 'Not sent.');
	assert.equal(L.rxFileOutcomeText('sent', 2, 2, 28), 'Sent the file: 2 parts, 28 bytes.');
	assert.equal(L.rxFileOutcomeText('stopped', 1, 3, 28), 'Stopped after 1 of 3 parts.');
	assert.equal(L.rxFileOutcomeText('no_writes', 0, 3, 28), 'Not sent: the app only reads from a Bluetooth LE receiver. 0 of 3 parts were sent.');
	assert.equal(L.rxFileLogText('sent', 2, 2, 28), 'receiver data: sent a file to the receiver (2 parts, 28 bytes)');
	assert.equal(L.rxFileLogText('not_connected', 1, 2, 28), 'receiver data: sending a file stopped after 1 of 2 parts (not_connected)');
});

test('the Save line and the status line', () => {
	const dir = '/storage/emulated/0/Android/data/x/files';
	assert.equal(L.saveText({ save: false }), 'Off: nothing is saved.');
	assert.equal(L.saveText({ save: true, connected: true, name: '2026-12-08_10-00-00_rx.txt', bytes: 52000, paused: null, dir }),
		'Saving to 2026-12-08_10-00-00_rx.txt (52 kB) in Internal storage: Android/data/x/files');
	assert.match(L.saveText({ save: true, connected: true, name: 'a_rx.txt', bytes: 1, paused: true, dir }), /^Paused: nothing is saved to a_rx.txt/);
	assert.match(L.saveText({ save: true, connected: false, name: 'a_rx.txt', dir }), /^Saving starts with the next connection/);
	assert.match(L.saveText({ save: true, connected: true, name: '', dir }), /^Saving starts/);
	assert.equal(L.saveText({ save: true, connected: true, name: 'a', bytes: 'x', dir: '' }), 'Saving to a in ');
	assert.equal(L.statusLineText({ connected: true, droppedBytes: 0, droppedLines: 0 }), 'Connected. Tap a UBX or RTCM line to see its decoded fields.');
	assert.match(L.statusLineText({ connected: false, droppedBytes: 4096, droppedLines: 2 }), /^Not connected: no data comes in\..*4096 bytes, 2 lines\.$/);
	assert.deepEqual(L.recTypes(() => undefined), L.REC_FILE_TYPES);
	assert.equal(L.recTypes((k) => (k === 'rec_gpx' ? true : k === 'rec_csv' ? 'x' : undefined)).rec_gpx, true);
});

test('event keys: kept between events, cleared by a fix event that leaves them out', () => {
	const keys = ['rx_model', 'rx_protver', 'logfile_rx', 'other'];
	let v = L.paramsStep({}, { rx_model: 'ZED-F9P', rx_protver: '27.31', other: 1 }, keys);
	assert.deepEqual(v, { rx_model: 'ZED-F9P', rx_protver: '27.31', other: 1 });
	v = L.paramsStep(v, { gga_only: true }, keys);
	assert.equal(v.rx_model, 'ZED-F9P', 'an event that is not a fix keeps them');
	v = L.paramsStep(v, { lat: 1, rx_protver: '27.31' }, keys);
	assert.equal(v.rx_model, null, 'a fix event without it: unknown');
	assert.equal(v.rx_protver, '27.31');
	assert.equal(v.other, 1, 'a key that is not absent-is-unknown stays');
	assert.equal(L.paramsStep(v, null, keys), v);
	assert.equal(L.paramsStep(v, [1], keys), v);
});

test('experimental: both switches on, anything else off', () => {
	const g = (m) => (k) => m[k];
	assert.equal(E.expAllowed('ublox', g({ exp_on: true, exp_ublox: true })), true);
	assert.equal(E.expAllowed('ublox', g({ exp_on: true })), false);
	assert.equal(E.expAllowed('ublox', g({ exp_ublox: true })), false);
	assert.equal(E.expAllowed('ublox', g({ exp_on: 'true', exp_ublox: true })), false);
});

test('base64 both ways, refusals', () => {
	for (const n of [0, 1, 2, 3, 4, 5, 255, 1024]) {
		const b = Uint8Array.from({ length: n }, (_, i) => (i * 37 + 11) & 0xff);
		const s = L.b64Of(b);
		assert.equal(s, Buffer.from(b).toString('base64'));
		assert.deepEqual([...L.bytesOfB64(s)], [...b]);
	}
	assert.equal(L.bytesOfB64('abc'), null);
	assert.equal(L.bytesOfB64('ab!d'), null);
	assert.equal(L.bytesOfB64(5), null);
	assert.deepEqual([...L.pickedBytes({ data: { $b64: 'AAEC' } })], [0, 1, 2]);
	assert.equal(L.pickedBytes({ data: [1, 2] }), null, 'a list of bytes is not the bridge form');
	assert.equal(L.pickedBytes({ data: { $b64: 'A' } }), null);
	assert.equal(L.bytesOf({ $num: 'NaN' }), null);
	assert.equal(L.pickedBytes({ name: 'x' }), null);
	assert.equal(L.pickedBytes(null), null);
});
