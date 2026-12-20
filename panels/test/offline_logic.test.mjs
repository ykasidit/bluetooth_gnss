// Offline maps on the web screen (phase 7): the area, the tile count, the style and the words.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { drawable, fileText, jobShare, jobText, offlineStyle, planOk, planText, regionOf, running, sizeText, tileCount, tileOf, TILES_MAX }
	from '../offline-logic.js';
import { mapStyle, mapStyleName, nextMapStyle, OFFLINE, DEFAULT_MAP } from '../sky-logic.js';

test('regionOf: the map box from its zoom down, clamped to the tile world', () => {
	assert.deepEqual(regionOf({ w: 100, s: 13, e: 101, n: 14 }, 9.7, 3), { min_lon: 100, min_lat: 13, max_lon: 101, max_lat: 14, min_zoom: 9, max_zoom: 12 });
	assert.deepEqual([regionOf({ w: -200, s: -89, e: 200, n: 89 }, -2, 99)].map((x) => [x.min_lon, x.max_lon])[0], [-180, 180], 'wider than the world is the whole world (R8-W3)');
	assert.equal(regionOf({ w: 170, s: 0, e: 190, n: 1 }, 5, 3), null, 'a box across 180 degrees is refused, not cut (R7S-3)');
	assert.deepEqual([regionOf({ w: 190, s: 0, e: 210, n: 1 }, 5, 3)].map((x) => [x.min_lon, x.max_lon])[0], [-170, -150], 'the next world copy is the same area');
	const r = regionOf({ w: -180, s: -89, e: 180, n: 89 }, -2, 99);
	assert.deepEqual([r.min_lon, r.max_lon, r.min_zoom, r.max_zoom], [-180, 180, 0, 6]);
	assert.ok(r.max_lat < 85.06 && r.min_lat > -85.06);
	assert.equal(regionOf({ w: 17.5, s: 0, e: 18, n: 1 }, 17.9, 3).max_zoom, 18, 'never past zoom 18');
	assert.equal(regionOf(null, 5, 3), null);
	assert.equal(regionOf({ w: 1, s: 0, e: 1, n: 1 }, 5, 3), null, 'an empty box');
	assert.equal(regionOf({ w: 0, s: 0, e: NaN, n: 1 }, 5, 3), null);
	assert.equal(regionOf({ w: 0, s: 0, e: 1, n: 1 }, 5, NaN), null);
});

test('tileOf and tileCount: as the engine counts (tile_of)', () => {
	assert.deepEqual(tileOf(0, 0, 1), [1, 1]);
	assert.deepEqual(tileOf(-180, 85.06, 3), [0, 0]);
	assert.deepEqual(tileOf(180, -85.06, 3), [7, 7]);
	assert.deepEqual(tileOf(100.5018, 13.7563, 10), [797, 472]); // the engine's pmtiles_tests value
	assert.equal(tileCount({ min_lon: -180, min_lat: -85, max_lon: 180, max_lat: 85, min_zoom: 0, max_zoom: 2 }), 1 + 4 + 16);
	const big = regionOf({ w: -180, s: -85, e: 180, n: 85 }, 4, 6);
	assert.ok(!planOk(big) && planText(big).includes('more than ' + TILES_MAX));
	const small = regionOf({ w: 100, s: 13, e: 100.2, n: 13.2 }, 12, 3);
	assert.ok(planOk(small) && /^Zoom 12 to 15, at most \d+ tiles\.$/.test(planText(small)));
	assert.ok(!planOk(null) && planText(null).length > 0);
});

const FILES = [{ id: 2, tile_type: 2, min_zoom: 0, max_zoom: 8, bounds: [-10, 35, 30, 60], bytes: 123456 },
	{ id: 1, tile_type: 1, min_zoom: 0, max_zoom: 14, bounds: [100, 13, 101, 14], bytes: 5 * 1024 * 1024 }];

test('offlineStyle: one source per saved map, newest on top; vector layers need no glyphs', () => {
	const st = offlineStyle(FILES, 'https://appassets.androidplatform.net');
	assert.equal(st.version, 8);
	assert.deepEqual(Object.keys(st.sources).sort(), ['m1', 'm2']);
	assert.deepEqual(st.sources.m2.tiles, ['https://appassets.androidplatform.net/offline/2/{z}/{x}/{y}']);
	assert.equal(st.sources.m2.type, 'raster');
	assert.equal(st.sources.m1.type, 'vector');
	assert.deepEqual(st.sources.m2.bounds, [-10, 35, 30, 60]);
	assert.equal(st.sources.m1.maxzoom, 14);
	const order = st.layers.map((l) => l.source || l.id);
	assert.equal(order[0], 'bg');
	assert.ok(order.lastIndexOf('m1') < order.indexOf('m2'), 'the newest (first in the list) is drawn last, on top');
	assert.ok(st.layers.every((l) => l.type !== 'symbol'), 'no text layer: no glyphs to fetch offline');
	assert.equal(st.glyphs, undefined);
	assert.equal(offlineStyle([], 'x'), null);
	assert.equal(offlineStyle([{ id: 3, tile_type: 6 }], 'x'), null, 'an AVIF / unknown tile type is not drawn');
	assert.deepEqual(drawable([{ id: 0, tile_type: 2 }, { id: 'a', tile_type: 2 }, null, { id: 4, tile_type: 3 }]).map((f) => f.id), [4]);
	assert.deepEqual(drawable('x'), []);
});

test('the map choice: Offline only while a map is saved', () => {
	const st = offlineStyle(FILES, 'o');
	assert.equal(nextMapStyle('osm', true), OFFLINE);
	assert.equal(nextMapStyle(OFFLINE, true), 'liberty');
	assert.equal(nextMapStyle('osm', false), 'liberty', 'without a map the cycle is the old one');
	assert.equal(mapStyleName(OFFLINE, true), 'Offline');
	assert.equal(mapStyleName(OFFLINE, false), mapStyleName(DEFAULT_MAP));
	assert.equal(mapStyle(OFFLINE, st), st);
	assert.equal(mapStyle(OFFLINE, null), mapStyle(DEFAULT_MAP), 'no saved map: the default');
	assert.equal(mapStyle('osm', st).sources.osm.type, 'raster', 'the other styles are unchanged');
});

test('the download in words', () => {
	assert.equal(jobText({ phase: 'tiles', done: 512 * 1024, total: 2 * 1024 * 1024 }), 'Downloading: 512 KB of 2.0 MB');
	assert.equal(jobShare({ phase: 'tiles', done: 1, total: 4 }), 0.25);
	assert.equal(jobShare({ phase: 'tiles', done: 1, total: 0 }), null);
	assert.equal(jobShare({ phase: 'index' }), null);
	assert.ok(running({ phase: 'index' }) && running({ phase: 'write' }) && !running({ phase: 'done' }) && !running(null));
	assert.match(jobText({ phase: 'error', error: 'no_range_support' }), /only the whole file/);
	assert.match(jobText({ phase: 'error', error: 'file: not a PMTiles v3 file' }), /not a PMTiles map file .*not a PMTiles v3 file/);
	assert.equal(jobText({ phase: 'error', error: 'toString' }), 'The download failed.', 'no prototype key is a known code');
	assert.equal(jobText({ phase: 'error' }), 'The download failed.');
	assert.equal(jobText({ phase: 'nope' }), '');
	assert.equal(jobText(null), '');
	for (const e of ['url_not_https', 'url_has_password', 'too_many_maps', 'no_space', 'network', 'not_found', 'bad_area'])
		assert.ok(jobText({ phase: 'error', error: e }).length > 10, e);
	assert.equal(sizeText(3 * 1024 * 1024 * 1024), '3.00 GB');
	assert.equal(sizeText(-1), '-');
	assert.equal(fileText(FILES[1]), 'Map 1: 5.0 MB, vector, zoom 0-14');
	assert.equal(fileText({ id: 7, tile_type: 2, bytes: 2048 }), 'Map 7: 2 KB, image');
});

test('a saved map\'s own attribution is shown escaped (MapLibre renders it as HTML)', () => {
	const st = offlineStyle([{ id: 1, tile_type: 2, attribution: '<img src=x onerror=alert(1)> (c) OSM' }], 'o');
	assert.ok(!st.sources.m1.attribution.includes('<img'), st.sources.m1.attribution);
	assert.ok(st.sources.m1.attribution.includes('(c) OSM'));
	assert.equal(offlineStyle([{ id: 1, tile_type: 2, attribution: '  ' }], 'o').sources.m1.attribution, 'Offline map');
});

// ---- the download state (offlineStep), replayed from the review rounds' sequences
import { offlineState, offlineStep, savedCount } from '../offline-logic.js';

const replay = (msgs) => {
	const st = offlineState();
	const what = msgs.map((m) => offlineStep(st, m));
	return { st, what };
};

test('offlineStep: the list, a download that runs unseen (R3-W1) and one that ends', () => {
	const { st, what } = replay([{ k: 'offline', files: [{ id: 2, tile_type: 2 }, { id: 0 }], broken: [{ id: 3 }], running: true }]);
	assert.deepEqual(what, ['list']);
	assert.deepEqual(st.files.map((f) => f.id), [2]);
	assert.equal(savedCount(st), 2);
	assert.ok(running(st.job), 'a download runs that the page did not see start');
	assert.equal(offlineStep(st, { k: 'offline', files: [], running: false }), 'list');
	assert.equal(st.job, null);
});

test('offlineStep: an older list that came late still brings its download\'s end (R6S-3), not its files', () => {
	const { st } = replay([{ k: 'offline_job', job: { phase: 'tiles', done: 1, total: 4 } },
		{ k: 'offline', files: [], broken: [], running: false, seq: 6 },
		{ k: 'offline', files: [{ id: 9, tile_type: 2 }], broken: [], running: false, seq: 5, job: { phase: 'error', error: 'no_space' } }]);
	assert.equal(st.job.error, 'no_space');
	assert.deepEqual(st.files, []);
	assert.equal(st.seq, 6);
});

test('offlineStep: a late report of an older download is dropped (R7-W1)', () => {
	const { st, what } = replay([{ k: 'offline_job', job: { phase: 'tiles', done: 3, total: 4, n: 1 } },
		{ k: 'offline_job', job: { phase: 'index', n: 2 } },
		{ k: 'offline', files: [], broken: [], running: true, seq: 6, job: { phase: 'tiles', done: 1, total: 9, n: 2 } },
		{ k: 'offline', files: [], broken: [], running: true, seq: 5, job: { phase: 'done', n: 1 } },
		{ k: 'offline_job', job: { phase: 'done', n: 1 } }]);
	assert.equal(st.job.phase, 'tiles');
	assert.equal(st.job.n, 2);
	assert.deepEqual(what.slice(3), [null, null]);
});

test('offlineStep: a second Download refused keeps the running one, its note goes with the download (R7S-4, R8-W1)', () => {
	const st = offlineState();
	offlineStep(st, { k: 'offline_job', job: { phase: 'index' } });
	assert.equal(offlineStep(st, { k: 'offline_job', job: { phase: 'error', error: 'already_running' } }), 'already');
	assert.ok(running(st.job) && st.already);
	assert.equal(offlineStep(st, { k: 'offline_job', job: { phase: 'tiles', done: 1, total: 2 } }), 'job');
	assert.ok(st.already, 'still running: the note stays');
	offlineStep(st, { k: 'offline', files: [], broken: [], running: false, seq: 1, job: { phase: 'done', n: 1 } });
	assert.ok(!st.already, 'the download ended');
	// no download running: an already_running answer is the state of a download the page never saw
	assert.equal(offlineStep(st, { k: 'offline_job', job: { phase: 'error', error: 'already_running' } }), 'job');
	assert.ok(!st.already);
});

test('offlineStep: garbage changes nothing', () => {
	const st = offlineState();
	for (const m of [null, 1, 'x', [], {}, { k: 'offline_job' }, { k: 'offline_job', job: [] }, { k: 'other', files: [{ id: 1 }] }])
		assert.equal(offlineStep(st, m), null);
	assert.deepEqual(st, offlineState());
});
