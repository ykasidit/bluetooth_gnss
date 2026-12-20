// RINEX 3.04 from UBX RXM-RAWX (the port of test/wp18_test.dart's RINEX groups): the framer, the RAWX decode, the
// signal tables, the header and epoch records, and the two passes over a whole file with damage counted.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as R from '../rinex-logic.js';

const M = (gnss, sv, sig, o = {}) => ({ pr: 21000000.123, cp: 110000000.456, dopp: -1234.5, freq: 0, lock: 64500, cno: 42, trk: 7, ...o, gnss, sv, sig });

export function rawxPayload(week, tow, ms, leap = 18) {
	const b = new DataView(new ArrayBuffer(16 + 32 * ms.length));
	b.setFloat64(0, tow, true);
	b.setUint16(8, week, true);
	b.setInt8(10, leap);
	b.setUint8(11, ms.length);
	b.setUint8(12, 1);
	ms.forEach((m, k) => {
		const o = 16 + 32 * k;
		b.setFloat64(o, m.pr, true);
		b.setFloat64(o + 8, m.cp, true);
		b.setFloat32(o + 16, m.dopp, true);
		b.setUint8(o + 20, m.gnss);
		b.setUint8(o + 21, m.sv);
		b.setUint8(o + 22, m.sig);
		b.setUint8(o + 23, m.freq);
		b.setUint16(o + 24, m.lock, true);
		b.setUint8(o + 26, m.cno);
		b.setUint8(o + 30, m.trk);
	});
	return new Uint8Array(b.buffer);
}

export function ubx(cls, id, p) {
	const f = new Uint8Array(8 + p.length);
	f.set([0xB5, 0x62, cls, id, p.length & 0xff, p.length >> 8]);
	f.set(p, 6);
	let a = 0, c = 0;
	for (let k = 2; k < 6 + p.length; k++) {
		a = (a + f[k]) & 0xff;
		c = (c + a) & 0xff;
	}
	f[6 + p.length] = a;
	f[7 + p.length] = c;
	return f;
}

export const rawx = (week, tow, ms) => ubx(R.RAWX_CLASS, R.RAWX_ID, rawxPayload(week, tow, ms));
const WEEK = 2448; // + tow 208800 = 2026-12-08 10:00:00 GPS time
const TOW0 = 208800.0;
const ascii = (s) => Uint8Array.from(s, (c) => c.charCodeAt(0));
const cat = (...a) => {
	const n = a.reduce((x, y) => x + y.length, 0);
	const o = new Uint8Array(n);
	let i = 0;
	for (const x of a) {
		o.set(x, i);
		i += x.length;
	}
	return o;
};
const headerLines = (text) => text.slice(0, text.indexOf('END OF HEADER') + 13).split('\n');

test('the UBX framer: split anywhere, text between, bad checksum and junk skipped', () => {
	const f = rawx(WEEK, TOW0, [M(0, 5, 0)]);
	const stream = cat(ascii('$GPGGA,1*00\r\n# Bluetooth GNSS: start\n'), f, Uint8Array.of(0xB5, 0x00), f);
	for (const cut of [1, 2, 5, 7, 13, 50, stream.length - 3]) {
		const s = R.ubxScan();
		const got = [...R.ubxFeed(s, stream.subarray(0, cut)), ...R.ubxFeed(s, stream.subarray(cut))];
		assert.equal(got.length, 2, 'cut ' + cut);
		assert.equal(got[0].cls, R.RAWX_CLASS);
	}
	const bad = Uint8Array.from(f);
	bad[f.length - 1] ^= 1;
	const s = R.ubxScan();
	assert.equal(R.ubxFeed(s, cat(bad, f)).length, 1);
	assert.equal(s.badChecksum, 1);
	const s2 = R.ubxScan();
	assert.equal(R.ubxFeed(s2, cat(Uint8Array.of(0xB5, 0x62, 2, 0x15, 0xff, 0xff), f)).length, 1);
	const s3 = R.ubxScan();
	assert.equal(R.ubxFeed(s3, f.subarray(0, f.length - 1)).length, 0);
	assert.equal(R.ubxFeed(s3, f.subarray(f.length - 1)).length, 1);
});

test('RAWX decode: length must match numMeas, a time that is not one is refused', () => {
	assert.equal(R.rawxDecode(rawxPayload(WEEK, TOW0, [M(0, 5, 0), M(2, 11, 0)])).meas.length, 2);
	const p = rawxPayload(WEEK, TOW0, [M(0, 5, 0)]);
	assert.equal(R.rawxDecode(p.subarray(0, p.length - 1)), null);
	assert.equal(R.rawxDecode(new Uint8Array(10)), null);
	assert.equal(R.rawxDecode(rawxPayload(0, TOW0, [M(0, 5, 0)])), null, 'week 0');
	assert.equal(R.rawxDecode(rawxPayload(WEEK, 604800, [M(0, 5, 0)])), null);
	assert.equal(R.rawxDecode(rawxPayload(WEEK, NaN, [M(0, 5, 0)])), null);
	assert.equal(R.rawxDecode(rawxPayload(WEEK, -1, [M(0, 5, 0)])), null);
});

test('satellite names and signal codes (u-blox gnssId / sigId -> RINEX 3.04 tables)', () => {
	assert.equal(R.rinexSat(0, 5), 'G05');
	assert.equal(R.rinexSat(1, 123), 'S23');
	assert.equal(R.rinexSat(1, 99), null);
	assert.equal(R.rinexSat(6, 24), 'R24');
	assert.equal(R.rinexSat(4, 1), null, 'IMES');
	assert.equal(R.rinexSat(0, 0), null);
	assert.equal(R.rinexCode(0, 0), '1C');
	assert.equal(R.rinexCode(0, 3), '2L');
	assert.equal(R.rinexCode(2, 1), '1B');
	assert.equal(R.rinexCode(3, 0), '2I');
	assert.equal(R.rinexCode(6, 2), '2C');
	assert.equal(R.rinexCode(0, 99), null);
	assert.deepEqual([0, 5, 42, 60].map(R.rinexSsi), [0, 1, 7, 9]);
	assert.deepEqual(R.rinexTime(WEEK, TOW0 + 1.5), [2026, 12, 8, 10, 0, 1, 5000000]);
	assert.deepEqual(R.rinexTime(WEEK, TOW0 + 0.99999999), [2026, 12, 8, 10, 0, 1, 0], 'rounding carries into the second');
});

const scanOf = (es) => {
	const s = R.rinexScan();
	for (const e of es)
		R.rinexScanEpoch(s, e);
	return s;
};

test('header: 60 columns + label, observation types, times, GLONASS slots', () => {
	const e1 = R.rawxDecode(rawxPayload(WEEK, TOW0, [M(0, 5, 0), M(0, 5, 3), M(6, 24, 0, { freq: 9 }), M(2, 11, 1), M(4, 1, 0)]));
	const e2 = R.rawxDecode(rawxPayload(WEEK, TOW0 + 1, [M(0, 5, 0)]));
	const s = scanOf([e1, e2]);
	assert.equal(s.unknownSignals, 1, 'IMES');
	const lines = headerLines(R.rinexHeader(s, Date.UTC(2026, 11, 9, 1, 2, 3)));
	for (const l of lines)
		assert.ok(l.length <= 80 && l.length > 60, l);
	assert.equal(lines[0], '     3.04           OBSERVATION DATA    M                   RINEX VERSION / TYPE');
	assert.equal(lines[1].slice(40, 60), '20261209 010203 UTC ');
	assert.deepEqual(lines.filter((l) => l.endsWith('SYS / # / OBS TYPES')), [
		'G    8 C1C L1C D1C S1C C2L L2L D2L S2L                      SYS / # / OBS TYPES',
		'R    4 C1C L1C D1C S1C                                      SYS / # / OBS TYPES',
		'E    4 C1B L1B D1B S1B                                      SYS / # / OBS TYPES',
	]);
	assert.equal(lines.find((l) => l.endsWith('TIME OF FIRST OBS')), '  2026    12     8    10     0    0.0000000     GPS         TIME OF FIRST OBS');
	assert.equal(lines.find((l) => l.endsWith('TIME OF LAST OBS')).slice(0, 43), '  2026    12     8    10     0    1.0000000');
	assert.equal(lines.find((l) => l.endsWith('GLONASS SLOT / FRQ #')).slice(0, 11), '  1 R24  2 ');
	assert.equal(lines[lines.length - 1], ' '.repeat(60) + 'END OF HEADER');
	const g = headerLines(R.rinexHeader(scanOf([e2]), Date.UTC(2026, 0, 1)));
	assert.equal(g[0][40], 'G');
	assert.equal(g.find((l) => l.endsWith('GLONASS SLOT / FRQ #')).trimEnd(), '  0' + ' '.repeat(57) + 'GLONASS SLOT / FRQ #');
});

test('more than 13 types continue on the next line', () => {
	const ms = [0, 3, 4, 6, 7].map((sig) => M(0, 5, sig));
	const h = headerLines(R.rinexHeader(scanOf([R.rawxDecode(rawxPayload(WEEK, TOW0, ms))]), Date.UTC(2026, 0, 1)));
	const t = h.filter((l) => l.endsWith('SYS / # / OBS TYPES'));
	assert.equal(t.length, 2);
	assert.equal(t[0].slice(0, 6), 'G   20');
	assert.equal(t[1].slice(0, 6), '      ');
	assert.equal(t[1].slice(6, 60).trim().split(' ').length, 7);
});

test('epoch records: F14.3 + LLI + SSI per field, blanks for what was not measured', () => {
	const e1 = R.rawxDecode(rawxPayload(WEEK, TOW0, [M(0, 5, 0), M(0, 5, 3, { cno: 30 }), M(2, 11, 1, { trk: 3 })]));
	const e2 = R.rawxDecode(rawxPayload(WEEK, TOW0 + 1, [M(0, 5, 0, { lock: 100 }), M(0, 7, 0, { trk: 1 })]));
	const s = scanOf([e1, e2]);
	const w = R.rinexWrite();
	const r1 = R.rinexEpoch(w, s, e1).split('\n');
	assert.equal(r1[0], '> 2026 12 08 10 00  0.0000000  0  2');
	const g = r1[1];
	assert.equal(g.slice(0, 3), 'G05');
	assert.equal(g.slice(3, 19), '  21000000.123 7');
	assert.equal(g.slice(19, 35), ' 110000000.456 7');
	assert.equal(g.slice(35, 51), '     -1234.500 7');
	assert.equal(g.slice(51, 67), '        42.000  ');
	assert.equal(g.slice(67, 83), '  21000000.123 5', 'cno 30 -> SSI 5');
	assert.equal(r1[2].slice(0, 3), 'E11');
	assert.equal(r1[2].slice(19, 35), ' 110000000.45627');
	const r2 = R.rinexEpoch(w, s, e2).split('\n');
	assert.equal(r2[1].slice(19, 35), ' 110000000.45617', 'lock time went back: LLI bit 0');
	assert.equal(r2[2].slice(0, 3), 'G07');
	assert.equal(r2[2].slice(19, 35), ' '.repeat(16), 'carrier phase not valid: blank');
	assert.ok(r2[1].length <= 3 + 16 * 8);
	assert.equal(r2[1], r2[1].trimEnd());
	assert.equal(R.rinexEpoch(w, s, e1), '');
	assert.equal(w.skipped, 1);
	assert.equal(w.epochs, 2);
});

test('a phase too large for F14.3 is clipped by 1e9 with LLI bit 0', () => {
	const e = R.rawxDecode(rawxPayload(WEEK, TOW0, [M(0, 5, 0, { cp: 1234567890.5 })]));
	const w = R.rinexWrite();
	assert.equal(R.rinexEpoch(w, scanOf([e]), e).split('\n')[1].slice(19, 35), ' 234567890.50017');
	assert.equal(w.phaseClipped, 1);
});

/** Both passes over bytes in chunks, as the page runs them: [text or null (no RAWX), stats]. */
export function exportRinex(bytes, createdMs, chunk = 4096) {
	const st = R.rinexStats();
	const scan = R.rinexScan();
	let u = R.ubxScan();
	for (let i = 0; i < bytes.length; i += chunk)
		for (const e of R.rinexEpochsOf(u, st, bytes.subarray(i, i + chunk)))
			R.rinexScanEpoch(scan, e);
	st.badEpochs = 0;
	if (scan.epochs === 0)
		return [null, st];
	st.unknownSignals = scan.unknownSignals;
	let text = R.rinexHeader(scan, createdMs);
	const w = R.rinexWrite();
	u = R.ubxScan();
	for (let i = 0; i < bytes.length; i += chunk)
		for (const e of R.rinexEpochsOf(u, st, bytes.subarray(i, i + chunk)))
			text += R.rinexEpoch(w, scan, e);
	st.badChecksum = u.badChecksum;
	st.epochs = w.epochs;
	st.skipped = w.skipped;
	st.phaseClipped = w.phaseClipped;
	return [text, st];
}

export function session(n, junk = true) {
	const parts = [];
	for (let k = 0; k < n; k++) {
		if (junk)
			parts.push(ascii('$GNRMC,100000.00,A,4807.03800,N,01131.00000,E,0.0,,081226,,,A*00\r\n'));
		parts.push(rawx(WEEK, TOW0 + k, [M(0, 5, 0, { lock: 1000 + k }), M(2, 11, 1, { lock: 1000 + k })]));
		parts.push(ubx(0x01, 0x07, new Uint8Array(92)));
	}
	return cat(...parts);
}

test('end to end: header + one record per epoch, damage counted, nothing personal kept', () => {
	const bad = rawx(WEEK, TOW0 + 40, [M(0, 5, 0)]);
	bad[20] ^= 0xff;
	const bytes = cat(session(30), rawx(WEEK, TOW0 + 5, [M(0, 5, 0)]), bad, ubx(R.RAWX_CLASS, R.RAWX_ID, new Uint8Array(17)),
		rawx(WEEK, TOW0 + 31, [M(0, 5, 0)]).subarray(0, 30));
	for (const chunk of [7, 4096, 1 << 20]) {
		const [text, st] = exportRinex(bytes, Date.UTC(2026, 11, 9), chunk);
		assert.equal(st.epochs, 30);
		assert.equal(st.skipped, 1);
		assert.equal(st.badChecksum, 1);
		assert.equal(st.badEpochs, 1);
		assert.equal(text.split('>').length - 1, 30);
		assert.ok(!text.includes('4807'), 'no NMEA text is copied');
		assert.equal(R.rinexResultCounts(st), '30 epochs, 1 out of order, 1 bad checksums, 1 damaged RAWX, 0 unknown signals');
	}
	assert.ok(R.rinexName('2026-12-08_00-52-05_rx.txt') === '2026-12-08_00-52-05.obs');
});

test('no RAWX: nothing to write', () => {
	assert.equal(exportRinex(ascii('$GPGGA,1*00\r\n'), 0)[0], null);
	const garbage = Uint8Array.from({ length: 200000 }, (_, i) => (i * 7919) & 0xff);
	assert.equal(exportRinex(garbage, 0)[0], null);
});

test('a big file: 20000 epochs', () => {
	assert.equal(exportRinex(session(20000, false), 0, 1 << 20)[1].epochs, 20000);
});
