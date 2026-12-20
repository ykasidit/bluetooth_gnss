// The Position scatter's pure logic (plot-logic.js), ported from test/plot_logic_test.dart (samples, statistics,
// stored points) and the length / coordinate parts of test/wp15_test.dart. Copyright (C) 2026 Kasidit Yusuf. GPL v2.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as P from '../plot-logic.js';
import * as F from '../coord-format-logic.js';

const lat0 = 48.1173, lon0 = 11.5167;
const mLat = 1 / (P.EARTH_RADIUS_M * Math.PI / 180);
const mLon = (lat) => mLat / Math.cos(lat * Math.PI / 180);
const near = (a, b, e) => assert.ok(Math.abs(a - b) <= e, `${a} is not ${b}`);
const ring = (rows) => P.samplesOf(rows); // rows [lat, lon, alt, fix, ms]

test('a known cloud: mean, sd E/N/U, DRMS, CEP, ellipse', () => {
	const pts = [[1, 0, 13], [-1, 0, 7], [0, 2, 13], [0, -2, 7]];
	const s = P.plotStats(ring(pts.map(([e, n, h], i) => [lat0 + n * mLat, lon0 + e * mLon(lat0), h, 4, i * 100])));
	assert.equal(s.n, 4);
	assert.equal(s.spanMs, 300);
	near(s.meanLat, lat0, 1e-9);
	near(s.meanLon, lon0, 1e-9);
	near(s.meanAlt, 10, 1e-9);
	near(s.sdE, Math.sqrt(2 / 3), 1e-4);
	near(s.sdN, Math.sqrt(8 / 3), 1e-4);
	near(s.sdU, Math.sqrt(12), 1e-9);
	near(s.drms, Math.sqrt(10 / 3), 1e-4);
	near(s.cep50, 1, 1e-4);
	near(s.cep95, 2, 1e-4);
	near(s.maxH, 2, 1e-4);
	near(s.ellA, s.sdN, 1e-4);
	near(s.ellB, s.sdE, 1e-4);
	assert.ok(Math.abs(s.ellDeg % 180) < 0.01 || Math.abs(s.ellDeg % 180 - 180) < 0.01);
	assert.equal(s.byFix[4], 4);
	assert.equal(P.mainFix(s.byFix), 'RTK fixed');
});

test('a tilted line: the ellipse points along it (north-east = 45 deg); no height is unknown, not 0', () => {
	const rows = [];
	for (let i = -5; i <= 5; i++)
		rows.push([lat0 + i * mLat, lon0 + i * mLon(lat0), null, 1, (i + 5) * 1000]);
	const s = P.plotStats(ring(rows));
	near(s.ellDeg, 45, 0.01);
	near(s.ellB, 0, 1e-3);
	assert.equal(s.meanAlt, null);
	assert.equal(s.sdU, null);
	assert.equal(s.nAlt, 0);
});

test('a random cloud: CEP50 near 1.1774 sigma, CEP95 near 2.4477 sigma', () => {
	let seed = 7;
	const rnd = () => (seed = (seed * 1103515245 + 12345) % 2147483648) / 2147483648;
	const g = () => Math.sqrt(-2 * Math.log(1 - rnd())) * Math.cos(2 * Math.PI * rnd());
	const rows = [];
	for (let i = 0; i < 20000; i++)
		rows.push([lat0 + 0.02 * g() * mLat, lon0 + 0.02 * g() * mLon(lat0), 500 + 0.03 * g(), 4, i * 100]);
	const s = P.plotStats(ring(rows));
	near(s.sdE, 0.02, 0.0007);
	near(s.sdN, 0.02, 0.0007);
	near(s.sdU, 0.03, 0.001);
	near(s.cep50, 1.1774 * 0.02, 0.001);
	near(s.cep95, 2.4477 * 0.02, 0.002);
	near(s.meanAlt, 500, 0.002);
});

test('window and fix filter; one sample has no spread; nothing is null', () => {
	const rows = [];
	for (let i = 0; i < 600; i++)
		rows.push([lat0 + (i % 3) * mLat, lon0, 1, i < 300 ? 5 : 4, i * 1000]);
	const r = ring(rows);
	assert.equal(P.plotStats(r).n, 600);
	assert.equal(P.plotStats(r, 60000).n, 61, 'the newest and the 60 s before it');
	assert.equal(P.plotStats(r, 0, P.FIX_RTK_FLOAT).n, 300);
	assert.equal(P.plotStats(r, 0, 2), null);
	const s = P.plotStats(ring([[lat0, lon0, 1, -1, 0]]));
	assert.equal(s.n, 1);
	assert.equal(s.sdE, null, 'one sample: no standard deviation');
	assert.equal(s.cep95, null);
	assert.equal(s.byFix[s.byFix.length - 1], 1, 'unknown fix type counted apart');
	assert.equal(P.plotStats(ring([])), null);
});

test('Java\'s rows are checked: not a position, out of order, a bad fix is unknown', () => {
	const s = P.samplesOf([[lat0, lon0, 1, 1, 10], [NaN, lon0, 1, 1, 20], [0, 0, 1, 1, 30], [lat0, lon0, 1, 1, 5], [lat0, lon0, 'x', 99, 40], 'junk', [95, 1, 1, 1, 50]]);
	assert.deepEqual(s.ms, [10, 40]);
	assert.ok(Number.isNaN(s.alt[1]));
	assert.equal(s.fix[1], -1);
	assert.deepEqual(P.samplesOf(null).ms, []);
});

test('across the antimeridian: no 360 degree jumps', () => {
	const s = P.plotStats(ring([[10, 179.9999999, 0, 1, 0], [10, -179.9999999, 0, 1, 100]]));
	assert.ok(s.maxH < 0.05);
	near(Math.abs(s.meanLon), 180, 1e-6);
});

test('fix types from every form the parser sends', () => {
	assert.equal(P.fixIndex(4), 4);
	assert.equal(P.fixIndex('5'), 5);
	assert.equal(P.fixIndex('FloatRtk'), 5);
	assert.equal(P.fixIndex('Rtk'), 4);
	assert.equal(P.fixIndex('Gps'), 1);
	for (const bad of [9, 'x', null, '', 2.5])
		assert.equal(P.fixIndex(bad), -1, String(bad));
});

test('plot radius: plain numbers around the 95 % circle; thin keeps the last', () => {
	near(P.niceUp(0.013), 0.02, 1e-12);
	near(P.niceUp(0.2), 0.2, 1e-12);
	assert.equal(P.niceUp(3.1), 5);
	assert.equal(P.niceUp(7), 10);
	assert.deepEqual(P.thin(10, 20), [...Array(10).keys()]);
	const t = P.thin(36000, 500);
	assert.equal(t.length, 500);
	assert.equal(t[0], 0);
	assert.equal(t[t.length - 1], 35999);
	assert.equal(F.ringLabel(0.25, 'metric'), '0.25 m');
	assert.equal(F.ringLabel(20, 'metric'), '20 m');
	assert.equal(F.ringLabel(0.3048, 'feet'), '1 ft');
});

test('stored points: from the mean, through JSON and back, and the CSV', () => {
	const rows = [];
	for (let i = 0; i < 10; i++)
		rows.push([lat0 + (i % 2 === 0 ? 1 : -1) * 0.01 * mLat, lon0, 520.5, 4, i * 1000]);
	const p = P.storedFrom(P.plotStats(ring(rows)), Date.UTC(2026, 11, 8, 10), 'ellipsoidal');
	const back = P.storedFromJson(JSON.parse(JSON.stringify(P.storedToJson(p))));
	near(back.lat, lat0, 1e-10);
	near(back.alt, 520.5, 1e-9);
	assert.equal(back.n, 10);
	assert.equal(back.spanS, 9);
	assert.equal(back.fix, 'RTK fixed');
	const csv = P.storedCsv([back]);
	assert.ok(csv.split('\n')[0].startsWith('time_utc,lat,lon,height_m,height_ref,samples'));
	assert.ok(csv.includes('2026-12-08T10:00:00.000Z,48.117300000,11.516700000,520.500,ellipsoidal,10,9,'), csv);
	assert.deepEqual(P.storedParse(P.storedText([back])), [back]);
	assert.equal(P.storedCopyText(back, 'dd'), '48.1173000,11.5167000\nheight 520.500 m (ellipsoidal)');
});

test('stored points: damaged entries are skipped, never thrown; the cap', () => {
	for (const bad of [null, 3, 'x', [], { lat: 1 }, { lat: '1', lon: 2, n: 1, at_ms: 0 }, { lat: 95, lon: 2, n: 1, at_ms: 0 },
		{ lat: 1, lon: 2, n: 0, at_ms: 0 }, { lat: 1, lon: 2, n: 3 }, { lat: 1, lon: 2, n: 3, at_ms: 9e15 }])
		assert.equal(P.storedFromJson(bad), null, JSON.stringify(bad));
	const ok = P.storedFromJson({ lat: 1, lon: 2, n: 3, at_ms: 0, alt: 'x', fix: 7, span_s: -4 });
	assert.equal(ok.alt, null);
	assert.equal(ok.fix, '-');
	assert.equal(ok.spanS, 0);
	assert.equal(ok.heightRef, '');
	assert.deepEqual(P.storedParse('{not json'), []);
	assert.deepEqual(P.storedParse(5), []);
	const many = JSON.stringify(Array.from({ length: 250 }, (_, i) => ({ lat: 1, lon: 2, n: 1, at_ms: i })));
	assert.equal(P.storedParse(many).length, P.STORED_MAX);
});

test('lengths: feet and inches rounded as a whole, US survey foot, unknown is a dash', () => {
	assert.equal(F.feetInchesText(0.3048 * 12 / 12 * 1 - 0.0001, 2), '1\' 0.0"');
	assert.equal(F.feetInchesText(-0.01, 3), '-0\' 0.39"');
	near(F.lenPerMetre('us_ft'), 3937 / 1200, 1e-12);
	assert.notEqual(F.lenPerMetre('us_ft'), F.lenPerMetre('feet'));
	assert.deepEqual(F.lenText(null, 'metric', 3), ['-', 'm']);
	assert.deepEqual(F.lenText(1, 'ft_in', 2), ['3\' 3.4"', '']);
	assert.deepEqual(F.lenFine(0.0123, 'metric'), ['0.012', 'm']);
	assert.equal(F.lenUnitOf('garbage'), 'metric');
	assert.equal(F.lenSym('us_ft'), 'ftUS');
});

test('coordinates: the three formats carry their rounding (never 60\' or 60")', () => {
	assert.deepEqual(F.latFmt(48.1173, 'dd'), ['48.1173000', 'N']);
	assert.deepEqual(F.lonFmt(-11.5, 'dd'), ['11.5000000', 'W']);
	assert.deepEqual(F.latFmt(48.1173, 'dm'), ['48\u00b0 07.03800\'', 'N']);
	assert.deepEqual(F.latFmt(48.1173, 'dms'), ['48\u00b0 07\' 02.280"', 'N']);
	assert.deepEqual(F.latFmt(9.99999999999, 'dm'), ['10\u00b0 00.00000\'', 'N']);
	assert.deepEqual(F.latFmt(91, 'dd'), ['-', '']);
	assert.equal(F.positionText(1, 2, 'dm'), '1\u00b0 00.00000\' N, 2\u00b0 00.00000\' E');
	assert.equal(F.positionText(null, 2, 'dd'), '');
	assert.equal(P.stampText(Date.UTC(2026, 11, 6, 14, 29, 58), 0), '2026-12-06 14:29:58');
	assert.equal(P.stampText(Date.UTC(2026, 11, 6, 23, 0, 0), 120), '2026-12-07 01:00:00');
	assert.equal(P.stampText(0, 0), '-');
});
