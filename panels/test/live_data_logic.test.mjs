// live-data-logic.js and nmea-decode-logic.js: rows taken, bounded and gapped; the values at any line; the search; what
// is said about a line; fields of the sentences; junk from anywhere. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as L from '../live-data-logic.js';
import { nmeaDecode } from '../nmea-decode-logic.js';

const t = (s, a) => s.replace(/\{(\w+)\}/g, (_, k) => String(a?.[k]));
const row = (seq, id, set = [], o = {}) => [seq, 1000 + seq, o.src ?? 'rx', o.kind ?? 'nmea', id, o.text ?? `$${id},x`, 10, o.verdict ?? 'ok', o.why ?? '', set];
const ans = (rows, vals = {}, o = {}) => ({ v: 1, rows, first: rows[0]?.[0] ?? 0, last: rows[rows.length - 1]?.[0] ?? 0, vals, connected: true, writable: true, ...o });

test('new rows, older rows, the cap, a gap that is said', () => {
	const s = L.liveState(6);
	assert.equal(L.liveTake(s, ans([row(5, 'GNGGA', [['alt', 1, 2]]), row(6, 'GNRMC')], { alt: 2 })), 2);
	assert.equal(L.liveTake(s, ans([row(3, 'GPGSV'), row(4, 'GNGGA')], { alt: 2 }, { last: 6 })), 2);
	assert.deepEqual(s.rows.map((r) => r[0]), [3, 4, 5, 6]);
	assert.equal(L.liveTake(s, ans([row(5, 'GNGGA'), row(6, 'GNRMC'), row(7, 'GNGGA')], { alt: 2 })), 1, 'a row is taken once');
	L.liveTake(s, ans([row(20, 'GNGGA')], { alt: 9 }));
	assert.ok(s.rows.some((r) => r[L.KIND] === 'gap'), 'lines that were missed are said');
	assert.ok(s.rows.length <= 6);
	let n = 0;
	for (const c of s.ids.values())
		n += c;
	assert.equal(n, s.rows.length, 'the counts are those of the kept lines');
});

test('the app started again: its lines count from 1 and are taken', () => {
	const s = L.liveState();
	L.liveTake(s, ans([row(900, 'GNGGA')], { alt: 5 }));
	L.liveTake(s, ans([row(1, 'GNRMC')], {}));
	assert.deepEqual(s.rows.map((r) => r[0]), [1]);
	assert.deepEqual(s.vals, {});
});

test('the values as they were at a line, and who set them', () => {
	const rows = [row(1, 'GNGGA', [['alt', null, 10], ['sats', null, 7]]), row(2, 'GNRMC', [['speed', null, 1]]), row(3, 'GNGGA', [['alt', 10, 11]])];
	const now = { alt: 11, sats: 7, speed: 1, geoid: 3 };
	assert.deepEqual(L.valuesAt(rows, 2, now), now);
	assert.deepEqual(L.valuesAt(rows, 1, now), { ...now, alt: 10 });
	assert.deepEqual(L.valuesAt(rows, 0, now), { alt: 10, sats: 7, geoid: 3 });
	assert.equal(L.setterOf(rows, 1, 'alt'), 0);
	assert.equal(L.setterOf(rows, 2, 'alt'), 2);
	assert.equal(L.setterOf(rows, 2, 'geoid'), -1, 'an older line set it');
	assert.equal(now.alt, 11, 'the newest values are not touched');
});

test('the search: ids, value words, sources, verdicts, not', () => {
	const rows = [row(1, 'GNGGA', [['alt', 1, 2]]), row(2, 'GPGGA'), row(3, 'GNRMC', [['speed', 1, 2]]), row(4, 'GNGGA', [], { verdict: 'refused', why: 'checksum' }),
		row(5, 'RTCM 1077', [], { src: 'corr', kind: 'rtcm', text: 'D3 00' }), row(6, 'UBX NAV-PVT', [], { kind: 'ubx', text: 'B5 62' }), row(7, 'PQTM', [], { src: 'tx', text: '' })];
	const ids = rows.map((r) => r[4]);
	const find = (q) => {
		const f = L.searchOf(q, ids);
		return f ? rows.filter(f).map((r) => r[0]) : null;
	};
	assert.equal(find('  '), null);
	assert.deepEqual(find('gga'), [1, 2, 4]);
	assert.deepEqual(find('gngga gnrmc'), [1, 3, 4], 'two kinds of line are either');
	assert.deepEqual(find('gga refused'), [4], 'a kind and a verdict are both');
	assert.deepEqual(find('height'), [1]);
	assert.deepEqual(find('changed'), [1, 3]);
	assert.deepEqual(find('changed:speed'), [3]);
	assert.deepEqual(find('corr'), [5]);
	assert.deepEqual(find('sent'), [7]);
	assert.deepEqual(find('1077'), [5]);
	assert.deepEqual(find('nav-pvt'), [6]);
	assert.deepEqual(find('!gga !corr'), [3, 6, 7]);
	assert.deepEqual(find('zzz'), []);
	for (const q of ['(', '[a', '\\', '!', 'constructor', '__proto__', '*'])
		assert.doesNotThrow(() => find(q), q);
	assert.equal(L.toggleWord('gga refused', 'GGA'), 'refused');
	assert.equal(L.toggleWord('refused', 'GGA'), 'refused GGA');
	assert.ok(L.hasWord('a GGA', 'gga'));
});

test('every verdict the engine gives has a sentence', () => {
	for (const why of ['checksum', 'format', 'shape', 'page', 'text', 'no_checksum'])
		assert.match(L.verdictText(row(1, 'GNGGA', [], { verdict: 'refused', why })), /^Refused/);
	for (const why of ['no_fix', 'unsupported', 'unparsed'])
		assert.ok(L.verdictText(row(1, 'GNGGA', [], { verdict: 'unused', why })), why);
	assert.ok(L.verdictText(row(1, '?', [], { verdict: 'junk' })));
	assert.equal(L.verdictText(row(1, 'x', [], { src: 'tx' })), null);
});

test('junk answers change nothing', () => {
	const s = L.liveState();
	L.liveTake(s, ans([row(1, 'GNGGA')]));
	for (const a of [null, undefined, 5, 'x', [], {}, { rows: 5 }, { v: 2, rows: [row(2, 'A')] }, { v: 1, rows: [null, 5, [], ['a'], [2], [NaN, 1, 'rx', 'nmea', 'x', 'y', 1, 'ok', '', []]] }])
		assert.doesNotThrow(() => L.liveTake(s, a));
	assert.deepEqual(s.rows.map((r) => r[0]), [1]);
});

test('the viewer answers a page as the phone would', () => {
	const s = L.liveState();
	L.liveTake(s, ans([1, 2, 3, 4, 5].map((n) => row(n, 'GNGGA')), { alt: 3 }));
	assert.deepEqual(L.liveAnswer(s, -1, 0, 2).rows.map((r) => r[0]), [4, 5]);
	assert.deepEqual(L.liveAnswer(s, 2, 0, 2).rows.map((r) => r[0]), [3, 4]);
	assert.deepEqual(L.liveAnswer(s, -1, 3, 9).rows.map((r) => r[0]), [1, 2]);
	const p = L.liveState();
	L.liveTake(p, L.liveAnswer(s, -1, 0, 9));
	assert.deepEqual(p.vals, { alt: 3 });
});

test('fields of the sentences, and no crash on any cut of them', () => {
	const lines = ['$GNGGA,120001.00,1848.12345,N,09900.54321,E,4,12,0.8,310.2,M,-35.1,M,1.0,0123*41', '$GNRMC,120001.00,A,1848.12345,N,09900.54321,W,2.5,84.4,241226,,,R*0D', '$GNGLL,1848.12345,S,09900.54321,E,120001.00,A,A*5B',
		'$GNVTG,84.4,T,,M,2.5,N,4.6,K,R*1C', '$GNGST,120001.00,1.2,,,,0.012,0.010,0.02*5C', '$GPGSV,1,1,03,02,40,083,46,05,17,308,41,07,07,344,,1*66', '$GNGSA,A,3,02,05,07,,,,,,,,,,1.4,0.8,1.1,1*35', '$GNZDA,120001.00,24,12,2026,00,00*7A', '$GNTXT,01,01,02,ANTSTATUS=OK*25'];
	const g = nmeaDecode(lines[0], t).rows;
	const has = (rows, x) => rows.some((r) => r.join(' ').includes(x));
	assert.ok(has(g, '18.8020575') && has(g, '310.2') && has(g, 'RTK fixed'), JSON.stringify(g));
	const r = nmeaDecode(lines[1], t).rows;
	assert.ok(has(r, '99.0090535° W') && has(r, '2026'), JSON.stringify(r));
	assert.ok(has(nmeaDecode(lines[5], t).rows, '46'));
	for (const l of lines)
		for (let i = 0; i <= l.length; i++) {
			const d = nmeaDecode(l.slice(0, i), t);
			assert.ok(d === null || d.rows.every((x) => x.length === 2 && !/NaN|undefined|null/.test(x.join())), `${l.slice(0, i)} -> ${JSON.stringify(d)}`);
		}
	for (const x of ['', '$', '$PUBX,00,1', '$XXABC,1,2', 'junk', null, undefined])
		assert.doesNotThrow(() => nmeaDecode(/** @type {any} */ (x), t));
});
