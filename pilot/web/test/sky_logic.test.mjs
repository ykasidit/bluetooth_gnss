// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
// Contract of ../sky-logic.js (docs/pilot_spec.md "Panels", amendments A12, A14). Run: node --test pilot/web/test
import test from 'node:test';
import assert from 'node:assert/strict';
import { skyPoint, bars, skySummary, sysName, mapStyle, MAP_STYLES, DEFAULT_MAP, nextMapStyle, mapStyleName,
	mapFallback } from '../sky-logic.js';

const near = (a, b, eps = 1e-9) => assert.ok(Math.abs(a - b) <= eps, `${a} is not ${b}`);

const sat = (sys, prn, more = {}) => ({ sys, prn, el: 40, az: 100, cn0: 40, used: true, ...more });

test('skyPoint: north up, east right, zenith at the centre, horizon at r', () => {
	let p = skyPoint(0, 0, 100);
	near(p.x, 0); near(p.y, -100);
	p = skyPoint(0, 90, 100);
	near(p.x, 100); near(p.y, 0);
	p = skyPoint(0, 180, 100);
	near(p.x, 0); near(p.y, 100);
	p = skyPoint(0, 270, 100);
	near(p.x, -100); near(p.y, 0);
	p = skyPoint(90, 123, 100);
	near(p.x, 0); near(p.y, 0);
});

test('skyPoint: the radius is linear in elevation', () => {
	const p = skyPoint(45, 90, 100);
	near(p.x, 50); near(p.y, 0);
	const q = skyPoint(30, 45, 90);
	near(Math.hypot(q.x, q.y), 60);
	assert.ok(q.x > 0 && q.y < 0, 'north-east quadrant');
});

test('skyPoint: az 360 is north, the edges are inside', () => {
	const a = skyPoint(10, 360, 100), b = skyPoint(10, 0, 100);
	near(a.x, b.x); near(a.y, b.y);
	assert.notEqual(skyPoint(0, 0, 1), null);
	assert.notEqual(skyPoint(90, 360, 1), null);
});

test('skyPoint: out of range, missing or not a number is null, never a point', () => {
	for (const [el, az] of [[-0.1, 10], [90.1, 10], [10, -1], [10, 360.5], [NaN, 10], [10, NaN],
		[undefined, 10], [10, undefined], [null, 10], [10, null], ['40', 10], [10, '100'],
		[Infinity, 10], [10, -Infinity]])
		assert.equal(skyPoint(el, az, 100), null, `el=${String(el)} az=${String(az)}`);
});

test('skyPoint: a radius that is not a positive finite number is null', () => {
	for (const r of [0, -5, NaN, Infinity, undefined, null, '100'])
		assert.equal(skyPoint(10, 10, r), null, `r=${String(r)}`);
});

test('skyPoint: never NaN for any valid input', () => {
	for (let el = 0; el <= 90; el += 7.5)
		for (let az = 0; az <= 360; az += 22.5) {
			const p = skyPoint(el, az, 120);
			assert.ok(Number.isFinite(p.x) && Number.isFinite(p.y));
			assert.ok(Math.hypot(p.x, p.y) <= 120 + 1e-9);
		}
});

test('bars: one bar per signal, the satellite cn0 when it has no sigs', () => {
	const b = bars([
		sat('GP', 5, { sigs: [[1, 42], [8, 38.5]] }),
		sat('GA', 11, { cn0: 33, used: false }),
	]);
	assert.equal(b.length, 3);
	assert.deepEqual(b.map((x) => [x.sys, x.prn, x.sig, x.cn0, x.used]),
		[['GP', 5, 1, 42, true], ['GP', 5, 8, 38.5, true], ['GA', 11, null, 33, false]]);
});

test('bars: sorted by system (GP GL GA GB GQ GI, then others), PRN, signal', () => {
	const b = bars([
		sat('ZZ', 1), sat('GI', 2), sat('GQ', 3), sat('GB', 4), sat('GA', 9), sat('GA', 2),
		sat('GL', 70), sat('GP', 30, { sigs: [[8, 30], [1, 31]] }), sat('GP', 4), sat('AA', 1),
	]);
	assert.deepEqual(b.map((x) => `${x.sys}${x.prn}/${x.sig}`),
		['GP4/null', 'GP30/1', 'GP30/8', 'GL70/null', 'GA2/null', 'GA9/null', 'GB4/null',
			'GQ3/null', 'GI2/null', 'AA1/null', 'ZZ1/null']);
});

test('bars: PRN order is numeric, not text', () => {
	const b = bars([sat('GP', 10), sat('GP', 9), sat('GP', 2)]);
	assert.deepEqual(b.map((x) => x.prn), [2, 9, 10]);
});

test('bars: labels are text that names the system and the satellite, one per signal', () => {
	const b = bars([sat('GP', 5, { sigs: [[1, 42], [8, 38]] }), sat('GL', 70)]);
	for (const x of b) {
		assert.equal(typeof x.label, 'string');
		assert.ok(x.label.includes(sysName(x.sys)), x.label);
		assert.ok(x.label.includes(String(x.prn)), x.label);
	}
	assert.notEqual(b[0].label, b[1].label, 'two signals of one satellite read differently');
});

test('bars: no cn0, no bar; unknown is never drawn as 0', () => {
	const noCn0 = { sys: 'GP', prn: 7, el: 10, az: 10, used: false };
	assert.deepEqual(bars([noCn0]), []);
	for (const cn0 of [NaN, null, undefined, '40', Infinity])
		assert.deepEqual(bars([{ ...noCn0, cn0 }]), [], `cn0=${String(cn0)}`);
	const b = bars([{ ...noCn0, cn0: 0 }]);
	assert.equal(b.length, 1, 'a real 0 dB-Hz is a value');
	assert.equal(b[0].cn0, 0);
});

test('bars: empty sigs is no sigs; a bad pair in sigs is skipped', () => {
	assert.deepEqual(bars([sat('GP', 5, { sigs: [], cn0: 41 })]).map((x) => [x.sig, x.cn0]), [[null, 41]]);
	const b = bars([sat('GP', 5, { sigs: [[1, NaN], [8, 38], 'x', [3], null, [NaN, 20]] })]);
	assert.deepEqual(b.map((x) => [x.sig, x.cn0]), [[8, 38]]);
});

test('bars: used is a boolean, false when the state does not say', () => {
	const b = bars([{ sys: 'GP', prn: 1, cn0: 30 }, { sys: 'GP', prn: 2, cn0: 30, used: 1 }]);
	assert.equal(b[0].used, false);
	assert.equal(typeof b[1].used, 'boolean');
});

test('bars: garbage in, empty out, no throw', () => {
	for (const v of [undefined, null, 'sats', 42, {}, NaN])
		assert.deepEqual(bars(v), []);
	assert.deepEqual(bars([]), []);
	assert.deepEqual(bars([null, 7, 'x', {}, { sys: 'GP' }, { prn: 3, cn0: 30 }, { sys: 5, prn: 3, cn0: 30 }]), []);
});

test('bars: does not change its input', () => {
	const sats = [sat('GL', 70), sat('GP', 5, { sigs: [[8, 30], [1, 31]] })];
	const before = JSON.stringify(sats);
	bars(sats);
	assert.equal(JSON.stringify(sats), before);
});

test('bars: at most 512 bars', () => {
	const sats = [];
	for (let i = 1; i <= 400; i++)
		sats.push(sat('GP', i, { sigs: [[1, 40], [8, 35]] }));
	assert.equal(bars(sats).length, 512);
});

test('sysName', () => {
	assert.deepEqual(['GP', 'GL', 'GA', 'GB', 'GQ', 'GI'].map(sysName),
		['GPS', 'GLONASS', 'Galileo', 'BeiDou', 'QZSS', 'NavIC']);
	assert.equal(sysName('XX'), 'XX');
	for (const v of [undefined, null, 5, {}, NaN])
		assert.equal(sysName(v), '?');
});

const demoSky = () => {
	const sats = [];
	const add = (sys, n, used) => {
		for (let i = 1; i <= n; i++)
			sats.push(sat(sys, i, { used: i <= used }));
	};
	add('GP', 8, 6); add('GL', 5, 4); add('GA', 6, 4); add('GB', 5, 4);
	return sats;
};

test('skySummary: one sentence, DEMO first, used per system', () => {
	assert.equal(skySummary({ v: 1, demo: true, sats: demoSky() }),
		'DEMO. 18 of 24 satellites used: GPS 6, GLONASS 4, Galileo 4, BeiDou 4.');
});

test('skySummary: no DEMO word unless the state says demo', () => {
	const s = skySummary({ v: 1, sats: demoSky() });
	assert.equal(s, '18 of 24 satellites used: GPS 6, GLONASS 4, Galileo 4, BeiDou 4.');
	assert.ok(!skySummary({ v: 1, demo: false, sats: demoSky() }).includes('DEMO'));
});

test('skySummary: a system with none used is left out; none used at all', () => {
	const sats = [sat('GP', 1), sat('GP', 2, { used: false }), sat('GA', 3, { used: false })];
	assert.equal(skySummary({ sats }), '1 of 3 satellites used: GPS 1.');
	assert.equal(skySummary({ demo: true, sats: sats.map((s) => ({ ...s, used: false })) }),
		'DEMO. 0 of 3 satellites used.');
});

test('skySummary: order does not follow the input', () => {
	const sats = [sat('GB', 1), sat('GA', 1), sat('GL', 1), sat('GP', 1)];
	assert.equal(skySummary({ sats }), '4 of 4 satellites used: GPS 1, GLONASS 1, Galileo 1, BeiDou 1.');
});

test('skySummary: empty state, no list, garbage', () => {
	assert.equal(skySummary({ v: 1, demo: true, sats: [] }), 'DEMO. No satellites.');
	assert.equal(skySummary({ v: 1, demo: true }), 'DEMO. No satellites.');
	assert.equal(skySummary({}), 'No satellites.');
	for (const v of [undefined, null, 'x', 5])
		assert.equal(skySummary(v), 'No satellites.');
	assert.equal(skySummary({ sats: 'x' }), 'No satellites.');
	assert.equal(skySummary({ sats: [null, 4, {}] }), 'No satellites.', 'entries that are no satellites do not count');
});

test('skySummary: never prints NaN or undefined', () => {
	const s = skySummary({ demo: true, sats: [{ sys: 'GP', prn: NaN, used: true }, sat(undefined, 3), sat('GP', 2)] });
	assert.ok(!/NaN|undefined|null/.test(s), s);
});

test('MAP_STYLES: Streets (default), Light, OSM tiles, in cycle order, frozen', () => {
	assert.deepEqual(MAP_STYLES, [{ id: 'liberty', name: 'Streets' }, { id: 'positron', name: 'Light' },
		{ id: 'osm', name: 'OSM tiles' }]);
	assert.equal(DEFAULT_MAP, 'liberty');
	assert.equal(MAP_STYLES[0].id, DEFAULT_MAP, 'the default is first');
	assert.ok(Object.isFrozen(MAP_STYLES) && MAP_STYLES.every(Object.isFrozen), 'a shared table nobody can edit');
});

test('mapStyle: the vector styles are OpenFreeMap addresses', () => {
	assert.equal(mapStyle('liberty'), 'https://tiles.openfreemap.org/styles/liberty');
	assert.equal(mapStyle('positron'), 'https://tiles.openfreemap.org/styles/positron');
	assert.equal(mapStyle('ofm'), mapStyle('liberty'), 'ofm is an alias of liberty');
});

test('mapStyle: osm is a raster style with the OpenStreetMap credit', () => {
	const st = mapStyle('osm');
	assert.equal(st.version, 8);
	const srcs = Object.values(st.sources);
	assert.equal(srcs.length, 1);
	assert.equal(srcs[0].type, 'raster');
	assert.deepEqual(srcs[0].tiles, ['https://tile.openstreetmap.org/{z}/{x}/{y}.png']);
	assert.equal(srcs[0].tileSize, 256);
	assert.ok(srcs[0].attribution.includes('OpenStreetMap contributors'));
	assert.ok(srcs[0].maxzoom <= 19);
	assert.equal(st.layers.length, 1);
	assert.equal(st.layers[0].type, 'raster');
	assert.equal(st.layers[0].source, Object.keys(st.sources)[0]);
});

test('mapStyle: an unknown id is the default, never the raster look', () => {
	for (const id of [undefined, null, '', 'nope', 7, {}, 'OSM', 'toString', '__proto__'])
		assert.equal(mapStyle(id), mapStyle(DEFAULT_MAP), `id ${String(id)}`);
});

test('mapStyle: each call gives its own osm object', () => {
	const a = mapStyle('osm');
	a.sources = {};
	a.layers.length = 0;
	const b = mapStyle('osm');
	assert.equal(Object.keys(b.sources).length, 1, 'MapLibre may mutate a style it was given');
	assert.equal(b.layers.length, 1);
});

test('nextMapStyle: cycles Streets -> Light -> OSM tiles -> Streets', () => {
	assert.equal(nextMapStyle('liberty'), 'positron');
	assert.equal(nextMapStyle('positron'), 'osm');
	assert.equal(nextMapStyle('osm'), 'liberty');
	let id = DEFAULT_MAP;
	const seen = [];
	for (let i = 0; i < MAP_STYLES.length; i++) {
		seen.push(id);
		id = nextMapStyle(id);
	}
	assert.deepEqual(seen, MAP_STYLES.map((s) => s.id));
	assert.equal(id, DEFAULT_MAP, 'back at the start');
});

test('nextMapStyle: the alias and an unknown id continue from the style they show', () => {
	assert.equal(nextMapStyle('ofm'), 'positron');
	for (const id of [undefined, null, '', 'nope', 7, 'toString'])
		assert.equal(nextMapStyle(id), 'positron', `id ${String(id)}`);
});

test('mapStyleName', () => {
	assert.deepEqual(['liberty', 'positron', 'osm'].map(mapStyleName), ['Streets', 'Light', 'OSM tiles']);
	assert.equal(mapStyleName('ofm'), 'Streets');
	for (const id of [undefined, null, '', 'nope', 7, 'constructor'])
		assert.equal(mapStyleName(id), 'Streets', `id ${String(id)}`);
});

test('mapFallback: a vector style that cannot be read falls back to osm, once', () => {
	assert.equal(mapFallback('liberty', []), 'osm');
	assert.equal(mapFallback('positron', []), 'osm');
	assert.equal(mapFallback('ofm', []), 'osm');
	assert.equal(mapFallback('nope', []), 'osm', 'an unknown id showed the default vector style');
	assert.equal(mapFallback('liberty', ['liberty']), 'osm');
});

test('mapFallback: never a loop', () => {
	assert.equal(mapFallback('osm', []), null, 'osm is the last resort: nothing after it');
	assert.equal(mapFallback('osm', ['liberty', 'osm']), null);
	assert.equal(mapFallback('liberty', ['osm']), null, 'osm already failed in this session');
	assert.equal(mapFallback('positron', ['liberty', 'osm']), null);
	for (const failed of [undefined, null, 'osm', 5, {}])
		assert.equal(mapFallback('liberty', failed), 'osm', 'no usable history = nothing failed yet');
	let id = DEFAULT_MAP;
	const failed = [];
	let tries = 0;
	while (id !== null && tries < 10) {
		failed.push(id);
		id = mapFallback(id, failed);
		tries++;
	}
	assert.equal(tries, 2, 'everything blocked: the default, then osm, then stop');
});

test('sky-logic is pure: no DOM, timers or network in the source', async () => {
	const { readFile } = await import('node:fs/promises');
	const src = await readFile(new URL('../sky-logic.js', import.meta.url), 'utf8');
	for (const word of ['document', 'window', 'setTimeout', 'setInterval', 'fetch(', 'requestAnimationFrame',
		'Date.now', 'performance.', 'localStorage', 'maplibregl'])
		assert.ok(!src.includes(word), `sky-logic.js mentions ${word}`);
});
