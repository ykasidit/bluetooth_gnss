// Decoded frames on the Receiver data page (ported from test/wp15_test.dart "decoded frames": pyubx2 / pyrtcm
// reference values), damage, every truncation, garbage.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { hexBytes, msmOf, rxDecode } from '../rx-decode-logic.js';
import { RX_HEX_SHOWN, rxHexCut } from '../rx-data-logic.js';
import { ack1, navPvt, r1005, r1077, r1087, r1097, r1127, r1230 } from './support/rx_frames_samples.mjs';

const hex = (b) => b.map((x) => x.toString(16).padStart(2, '0').toUpperCase()).join(' ');
function ubx(cls, id, p) {
	const f = [0xb5, 0x62, cls, id, p.length & 0xff, p.length >> 8, ...p];
	let a = 0, c = 0;
	for (let k = 2; k < f.length; k++) {
		a = (a + f[k]) & 0xff;
		c = (c + a) & 0xff;
	}
	return [...f, a, c];
}
const chars = (s, n) => [...Array.from(s, (c) => c.charCodeAt(0)), ...new Array(n - s.length).fill(0)];
const row = (d, name) => {
	const r = d.rows.find(([k]) => k === name);
	return r ? r[1] : null;
};

test('NAV-PVT: the fields as pyubx2 reads them', () => {
	const d = rxDecode('ubx', navPvt);
	assert.equal(d.title, 'UBX NAV-PVT');
	const want = { Checksum: 'OK', UTC: '2022-02-08 08:41:59', fixType: '5 time only', numSV: '31', lon: '34.7738190 deg', lat: '32.0658325 deg',
		height: '72.134 m', hMSL: '54.642 m', hAcc: '0.685 m', vAcc: '0.484 m', headMot: '290.13822 deg', pDOP: '99.99', gnssFixOK: '1', diffSoln: '1' };
	for (const [k, v] of Object.entries(want))
		assert.equal(row(d, k), v, k);
	assert.deepEqual(d.notes, []);
});

test('NAV-SAT, MON-VER, ACK', () => {
	const sat = rxDecode('ubx', hex([0xb5, 0x62, 0x01, 0x35, 0x14, 0x00, 0, 0, 0, 0, 1, 1, 0, 0, 0, 0, 0x2b, 0x2a, 0xf0, 0x00, 0xfd, 0xff, 0x07, 0x07, 0, 0, 0x9b, 0x74]));
	assert.equal(sat.title, 'UBX NAV-SAT');
	assert.equal(row(sat, 'Checksum'), 'OK');
	assert.equal(row(sat, 'numSvs'), '1');
	assert.equal(row(sat, 'G00'), 'cno 43  elev 42  azim 240  prRes -0.3  qualityInd 7  svUsed 0');
	const ver = rxDecode('ubx', hex(ubx(0x0a, 0x04, [...chars('EXT CORE 1.00 (f17067)', 30), ...chars('00190000', 10), ...chars('ROM BASE 0x118B2060', 30), ...chars('FWVER=HPG 1.50', 30)])));
	assert.equal(ver.title, 'UBX MON-VER');
	assert.equal(row(ver, 'swVersion'), 'EXT CORE 1.00 (f17067)');
	assert.equal(row(ver, 'hwVersion'), '00190000');
	assert.deepEqual(ver.rows.filter(([k]) => k === 'extension').map(([, v]) => v), ['ROM BASE 0x118B2060', 'FWVER=HPG 1.50']);
	const ack = rxDecode('ubx', ack1);
	assert.equal(ack.title, 'UBX ACK-ACK');
	assert.equal(row(ack, 'clsID / msgID'), '0x06 / 0x01');
	assert.equal(row(ack, 'Checksum'), 'OK');
	assert.equal(rxDecode('ubx', hex(ubx(0x05, 0x00, [0x06, 0x8a]))).title, 'UBX ACK-NAK');
});

test('RTCM 1005 station coordinates as pyrtcm reads them', () => {
	const d = rxDecode('rtcm', r1005);
	assert.equal(row(d, 'CRC-24Q'), 'OK');
	assert.equal(row(d, 'DF002 message number'), '1005');
	assert.equal(row(d, 'DF003 reference station ID'), '0');
	assert.equal(row(d, 'DF025 ECEF X'), '4444030.8028 m');
	assert.equal(row(d, 'DF026 ECEF Y'), '3085671.2349 m');
	assert.equal(row(d, 'DF027 ECEF Z'), '3366658.2560 m');
});

test('RTCM MSM: satellites, signals and cells as pyrtcm reads them', () => {
	for (const [h, type, sats, sigs, cells] of [[r1077, '1077', 10, 2, 17], [r1087, '1087', 7, 2, 13], [r1097, '1097', 5, 2, 10], [r1127, '1127', 10, 2, 11]]) {
		const d = rxDecode('rtcm', h);
		assert.equal(row(d, 'CRC-24Q'), 'OK', type);
		assert.equal(row(d, 'DF002 message number'), type);
		assert.match(d.title, /MSM7/);
		assert.deepEqual(d.rows.filter(([k]) => k.startsWith('MSM7')).map(([, v]) => v), [`${sats} satellites`], type);
		assert.ok(row(d, 'DF395 signals').startsWith(`${sigs}:`), type);
		assert.equal(row(d, 'DF396 cells'), String(cells), type);
	}
	assert.equal(row(rxDecode('rtcm', r1077), 'DF394 satellites'), '5 7 9 13 14 15 17 19 20 30');
	assert.equal(row(rxDecode('rtcm', r1077), 'epoch time'), '204137001 ms');
	assert.equal(row(rxDecode('rtcm', r1087), 'DF034 epoch time'), '42119001 ms');
	assert.equal(row(rxDecode('rtcm', r1230), 'DF002 message number'), '1230');
	assert.deepEqual(msmOf(1077), ['GPS', 7]);
	assert.equal(msmOf(1070), null);
	assert.equal(msmOf(1138), null);
	assert.equal(msmOf(1078), null);
});

test('a damaged byte is a wrong checksum, not a silent value', () => {
	const b = hexBytes(navPvt)[0];
	b[40] ^= 0x01;
	assert.equal(row(rxDecode('ubx', hex(b)), 'Checksum'), 'wrong');
	const r = hexBytes(r1005)[0];
	r[10] ^= 0x10;
	assert.equal(row(rxDecode('rtcm', hex(r)), 'CRC-24Q'), 'wrong');
});

test('every truncation of every sample decodes or says so, never throws', () => {
	for (const [kind, h] of [['ubx', navPvt], ['ubx', ack1], ['rtcm', r1005], ['rtcm', r1077], ['rtcm', r1087], ['rtcm', r1230]]) {
		const b = hexBytes(h)[0];
		for (let n = 0; n <= b.length; n++) {
			const cut = hex(b.slice(0, n));
			const d = rxDecode(kind, n === b.length ? cut : `${cut} ... (+${b.length - n} bytes)`);
			if (n < b.length && d)
				assert.match(d.notes.join(), /Only part/, `${kind} cut at ${n}`);
		}
	}
});

test('garbage: null or a plain answer, never a throw', () => {
	let seed = 15;
	const rnd = (n) => {
		seed = (seed * 1103515245 + 12345) % 2147483648;
		return seed % n;
	};
	for (let i = 0; i < 3000; i++) {
		const b = Array.from({ length: rnd(80) }, () => rnd(256));
		if (b.length > 2 && i % 2 === 0) {
			b[0] = 0xb5;
			b[1] = 0x62;
		} else if (b.length && i % 3 === 0) {
			b[0] = 0xd3;
		}
		rxDecode('ubx', hex(b));
		rxDecode('rtcm', hex(b));
	}
	for (const t of ['', 'zz', 'B5 62 0', 'B5 62 01 07 FF FF', 'D3', 'D3 03 FF 3E', 'nmea', 'B5  62', 'D3 00 01 ... (+x bytes)']) {
		assert.doesNotThrow(() => rxDecode('ubx', t));
		assert.doesNotThrow(() => rxDecode('rtcm', t));
	}
	assert.equal(rxDecode('nmea', navPvt), null);
	assert.equal(rxDecode('ubx', 'not hex'), null);
	assert.equal(rxDecode('ubx', r1005), null, 'an RTCM frame is not UBX');
	assert.match(rxDecode('ubx', hex(ubx(0x02, 0x15, [1, 2, 3]))).notes.join(), /not decoded/);
});

test('the page cuts long frames for display; the full bytes stay for the decoder', () => {
	const b = hexBytes(r1077)[0];
	const cut = rxHexCut(r1077);
	assert.ok(cut.endsWith(`... (+${b.length - RX_HEX_SHOWN} bytes)`));
	assert.equal(hexBytes(cut)[0].length, RX_HEX_SHOWN);
	assert.equal(rxHexCut(ack1), ack1);
	assert.ok(rxHexCut(`${hex(b.slice(0, 100))} ... (+20 bytes)`).endsWith('(+56 bytes)'));
	assert.ok(rxHexCut(navPvt).endsWith('(+36 bytes)'), 'the NAV-PVT line shows 64 bytes');
});
