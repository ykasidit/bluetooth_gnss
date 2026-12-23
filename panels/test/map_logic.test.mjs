// The full-screen map's pure logic (map-logic.js), ported from test/map_base_test.dart and the map parts of
// test/wp11_map_plot_test.dart, plus the web screen's own rules (default vector map, merge of Java's answers).
// Run: node --test test/map_logic.test.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as M from '../map-logic.js';
import * as CA from '../connect-args-logic.js';
import * as D from '../datum-logic.js';

const DAY = 86400000;
const utc = (y, m, d, h = 0) => Date.UTC(y, m - 1, d, h);

test('a typed tile address: accepted forms', () => {
	for (const ok of ['https://tiles.example.com/{z}/{x}/{y}.png', 'https://example.com/wmts/{z}/{y}/{x}.jpg?key=abc&style=1',
		'https://example.com/tms/{z}/{x}/{-y}.png', '  https://example.com/{z}/{x}/{y}.png  ']) {
		assert.equal(M.customUrlError(ok), null, ok);
		assert.notEqual(M.customTemplate(ok), null, ok);
	}
	assert.deepEqual(M.customTemplate('https://example.com/tms/{z}/{x}/{-y}.png'), { url: 'https://example.com/tms/{z}/{x}/{y}.png', tms: true });
	assert.deepEqual(M.customTemplate('https://example.com/{z}/{x}/{y}.png'), { url: 'https://example.com/{z}/{x}/{y}.png', tms: false });
	// P46-O3: the web screen is https: an http:// source would be blocked as mixed content
	assert.notEqual(M.customUrlError('http://10.0.0.5:8080/t/{z}/{x}/{y}'), null);
});

test('a typed tile address: refused forms, each with a reason', () => {
	for (const bad of ['', '   ', 'ftp://example.com/{z}/{x}/{y}', 'example.com/{z}/{x}/{y}.png', 'https:///{z}/{x}/{y}.png', 'https://exa mple.com/{z}/{x}/{y}.png',
		'https://example.com/{z}/{x}.png', 'https://example.com/{z}/{x}/{y}/{y}.png', 'https://example.com/{z}/{x}/{y}/{-y}.png', 'https://example.com/{z}/{z}/{x}/{y}.png',
		'https://{s}.example.com/{z}/{x}/{y}.png', 'https://example.com/{z}/{x}/{y}.png?k={key}', 'https://example.com/{z}/{x}/{y}.png?' + 'a'.repeat(2100),
		'javascript:alert(1)//{z}{x}{y}', 'file:///sdcard/{z}/{x}/{y}.png', null, 7]) {
		assert.equal(typeof M.customUrlError(bad), 'string', String(bad));
		assert.equal(M.customTemplate(bad), null, String(bad));
	}
	assert.match(M.customUrlError(''), /Enter the tile address/);
	assert.match(M.customUrlError('https://example.com/{z}/{x}.png'), /once each/);
});

test('credits: each source its own words, a file credit as one plain line', () => {
	assert.match(M.baseCredit(M.BASE_OSM), /OpenStreetMap/);
	assert.equal(M.baseCredit(M.BASE_USGS), M.USGS_CREDIT);
	assert.equal(M.baseCredit(M.BASE_CUSTOM, { customCredit: '  County orthophoto 2025 ' }), 'County orthophoto 2025');
	assert.ok(M.baseCredit(M.BASE_CUSTOM).length > 0);
	assert.equal(M.baseCredit(M.BASE_FILE, { fileCredit: '<a href="https://x.org">&copy; Someone &amp; Co</a>' }), '\u00A9 Someone & Co');
	assert.ok(!M.baseCredit(M.BASE_FILE, { fileCredit: '<b></b>  ' }).includes('<'));
	assert.equal(M.fileCreditText('x'.repeat(500)).length, M.CREDIT_MAX);
	assert.equal(M.fileCreditText('a\n\tb'), 'a b');
	assert.equal(M.baseOf('usgs'), M.BASE_USGS);
	assert.equal(M.baseOf('satellite'), M.BASE_LIBERTY, 'web screen: anything unknown is the vector street map');
	assert.equal(M.baseOf(3), M.BASE_LIBERTY);
	assert.equal(M.baseOf(null), M.BASE_LIBERTY, 'never set: the vector street map (owner, 2026-12-19)');
	assert.equal(M.baseOf('osm'), M.BASE_OSM, 'a stored OpenStreetMap choice stays');
	assert.equal(new Set(M.BASE_IDS).size, M.BASE_IDS.length);
	assert.equal(M.baseStored(M.BASE_LIBERTY), null, 'the default is no stored value (Dart knows only its own ids)');
	assert.equal(M.baseStored(M.BASE_TOPO), 'topo');
	for (const id of M.BASE_IDS) {
		assert.ok(M.baseLabel(id).length > 0 && M.baseNote(id).length > 0, id);
		assert.ok(M.baseCredit(id).length > 0, id);
	}
});

test('recent satellite days, own-key presets, the last map view', () => {
	const latest = M.satLatest(utc(2026, 12, 19, 3));
	assert.equal(latest, utc(2026, 12, 17));
	assert.equal(M.satLatest(utc(2027, 1, 1)), utc(2026, 12, 30), 'across a year end');
	assert.equal(M.satStep(latest, -1, latest), utc(2026, 12, 16));
	assert.equal(M.satStep(latest, 1, latest), latest, 'never after the newest day');
	assert.equal(M.satStep(utc(2026, 3, 1), -1, latest), utc(2026, 2, 28));
	assert.equal(M.satUrl('S30', utc(2026, 12, 3)),
		'https://gibs.earthdata.nasa.gov/wmts/epsg3857/best/HLS_S30_Nadir_BRDF_Adjusted_Reflectance/default/2026-12-03/GoogleMapsCompatible_Level12/{z}/{y}/{x}.png');
	for (const [name, url, credit] of M.KEY_PRESETS) {
		assert.ok(M.hasKeyPlaceholder(url), name);
		assert.equal(M.customUrlError(url), null, `${name}: the form is accepted once the key is in`);
		assert.ok(credit.length > 0, name);
	}
	assert.equal(M.hasKeyPlaceholder('https://a.b/{z}/{x}/{y}.png?key=abc'), false);
	assert.deepEqual(M.startViewOf(null), { lat: 18.7972, lon: 99.01055, zoom: 15 }, 'a new install: McCormick Hospital, Chiang Mai');
	assert.deepEqual(M.startViewOf('6.7,101.62,14'), { lat: 6.7, lon: 101.62, zoom: 14 }, 'the last view wins');
	assert.deepEqual(M.lastViewOf(M.lastViewText(6.7, 101.62, 14)), { lat: 6.7, lon: 101.62, zoom: 14 });
	for (const bad of [null, 3, '', '1,2', 'a,b,c', '91,0,3', '0,181,3', '0,0,-1', '0,0,40', 'NaN,0,3', '1,2,3,4', '0x1,2,3', 'Infinity,0,3'])
		assert.equal(M.lastViewOf(bad), null, String(bad));
	assert.equal(M.dayText(utc(2026, 1, 5) + DAY - 1), '2026-01-05');
});

test('styles: the default is OpenFreeMap; raster bases carry their limits; nothing drawable falls back', () => {
	assert.equal(M.baseStyle(M.BASE_LIBERTY), 'https://tiles.openfreemap.org/styles/liberty');
	const topo = M.baseStyle(M.BASE_TOPO);
	assert.equal(topo.sources.topo.maxzoom, M.TOPO_MAX_ZOOM);
	assert.equal(M.baseStyle(M.BASE_USGS).sources.usgs.maxzoom, 16);
	const sat = M.baseStyle(M.BASE_SAT, { satDay: utc(2026, 12, 3) });
	assert.deepEqual(Object.keys(sat.sources), ['osm', 'sat_l30', 'sat_s30'], 'the street map under the two sensors of one day');
	assert.ok(sat.sources.sat_s30.tiles[0].includes('2026-12-03'));
	assert.deepEqual(M.baseStyle(M.BASE_CUSTOM, { customUrl: 'nope' }), M.baseStyle(M.BASE_OSM), 'not set up: the street map');
	const tms = M.baseStyle(M.BASE_CUSTOM, { customUrl: 'https://e.org/{z}/{x}/{-y}.png', customCredit: 'Mine' });
	assert.equal(tms.sources.custom.scheme, 'tms');
	assert.equal(tms.sources.custom.attribution, 'Mine');
	assert.equal(M.baseStyle(M.BASE_FILE).layers[0].type, 'background', 'a file not open: no network tiles in its place');
	const f = M.baseStyle(M.BASE_FILE, { file: { url: 'https://appassets.androidplatform.net/mapfile/3/{z}/{x}/{y}', minZoom: 2, maxZoom: 9 } });
	assert.equal(f.sources.file.maxzoom, 9);
	assert.equal(f.sources.file.minzoom, 2);
	assert.equal(M.baseStyle(M.BASE_OFFLINE, { offline: null }), M.baseStyle(M.BASE_LIBERTY), 'no saved map: the street map');
	const off = { version: 8, sources: {}, layers: [] };
	assert.equal(M.baseStyle(M.BASE_OFFLINE, { offline: off }), off);
	assert.equal(M.baseNeedsNetwork(M.BASE_FILE), false);
	assert.equal(M.baseNeedsNetwork(M.BASE_TOPO), true);
});

test('words that follow the session: sent, shown here, DEMO shown here only (R11-A2, R20-A, R26-A2)', () => {
	assert.match(M.accuracyCircleNote(true, ''), /sent to Android/);
	assert.match(M.accuracyCircleNote(false, ''), /shown here/);
	assert.match(M.accuracyCircleNote(true, 'local'), /shown here/);
	assert.match(M.systemsNote('GPS', undefined, ''), /combined/);
	assert.doesNotMatch(M.systemsNote('GPS', false, ''), /combined/);
	assert.match(M.oldPositionHint(true, '', false), /no new fix is being sent/);
	assert.match(M.oldPositionHint(true, '', true), /Android did not take it/);
	assert.match(M.oldPositionHint(false, '', true), /no new position is arriving/);
	assert.equal(M.mapOffsetQuestion(true, 'x', 'local'), null, 'a DEMO replay shown here only takes no offset');
	assert.match(M.mapOffsetQuestion(true, '12 m north, 3 m east', ''), /Every app will get a position 12 m north, 3 m east of the receiver/);
	assert.match(M.mapOffsetQuestion(false, 'w', ''), /Other apps get no position/);
	assert.equal(M.offsetText(12.4, -3.6), '12 m north, 4 m west');
	assert.equal(M.offsetText(-1500, 2000), '1.5 km south, 2.0 km east');
	const hint = (o) => M.mapHint({ connected: true, marker: true, live: true, notTaken: false, send: true, demo: '', ...o });
	assert.equal(hint({ connected: false }), 'Not connected');
	assert.equal(hint({ marker: false }), 'Waiting for the receiver\'s position');
	assert.match(hint({ live: false }), /Last known position/);
	assert.match(hint({ demo: 'local' }), /DEMO replay shown here only/);
	assert.match(hint({}), /Long press the map/);
});

test('a long press: true metres at the receiver\'s latitude; offsets; the live args the service reads', () => {
	const o = M.pressOffset([60, 10], [60 + 10 / M.METRES_PER_DEG, 10 + 10 / M.METRES_PER_DEG]);
	assert.ok(Math.abs(o.latM - 10) < 1e-6);
	assert.ok(Math.abs(o.lonM - 5) < 1e-6, 'cos(60) = 0.5: a degree of longitude is half as long there');
	assert.equal(M.pressOffset(null, [1, 2]), null);
	assert.equal(M.pressOffset([NaN, 1], [1, 2]), null);
	assert.equal(M.offsetsActive(() => '0.0'), false);
	assert.equal(M.offsetsActive((k) => (k === 'mock_lon_offset_meters' ? '3.5' : '0')), true);
	assert.equal(M.offsetsActive(() => 'garbage'), false);
	// the map's long press sends through the one builder (connect-args-logic.js liveArgs)
	assert.throws(() => CA.liveArgs((k) => ({ mock_lon_offset_meters: 'x' })[k] ?? null), /FormatException/, 'an offset Dart cannot parse: nothing is sent');
	const a = CA.liveArgs((k) => ({ mock_lat_offset_meters: '12.5', mock_hold_kmh: 4, mock_datum: 'custom', mock_datum_custom: 'bad', mock_antenna_height_m: '1.8' })[k] ?? null);
	assert.equal(a.mock_lat_offset_meters, 12.5);
	assert.equal(a.mock_hold_kmh, 0, '4 km/h is not offered');
	assert.equal(a.mock_datum, 'off', 'a custom datum Java would refuse is sent as off');
	assert.equal(a.mock_antenna_height_m, 1.8);
	assert.equal(a.mock_send, true);
	assert.equal(a.mock_timestamp_use_system_time, true);
	assert.equal(a.mock_alt_ref, 'ellipsoidal');
	assert.equal(D.datumCustomOf('1,2,3,0.1,0.2,0.3,1.5,cf,grs80') !== null, true);
	assert.equal(D.datumCustomOf('1,2,3,0.1,0.2,0.3,1.5,cf,mars'), null);
	assert.equal(D.datumCustomOf('1,2,3,0.1,0.2,\u00a00.3,1.5,cf,grs80'), null, 'a no-break space: Java refuses it');
	assert.equal(M.demoSessionOf('demo', true), 'sent');
	assert.equal(M.demoSessionOf('demo', null), 'local');
	assert.equal(M.demoSessionOf('bt', true), '');
});

test('the puck: course only above 1.5 m/s; an accuracy ring only for a real accuracy', () => {
	assert.equal(M.headingOf(90, 1.5), null);
	assert.equal(M.headingOf(370, 2), 10);
	assert.equal(M.headingOf(NaN, 3), null);
	assert.equal(M.headingOf('90', 3), null);
	assert.equal(M.accuracyRadius(0), null);
	assert.equal(M.accuracyRadius(0.1), 0.5);
	assert.equal(M.accuracyRadius(1e9), 5000);
	assert.equal(M.accuracyRadius(null), null);
	const r = M.ringOf(10, 20, 100, 4);
	assert.equal(r.length, 5);
	assert.deepEqual(r[0], r[4]);
	assert.ok(Math.abs((r[0][1] - 10) * M.METRES_PER_DEG - 100) < 1e-6);
});

test('the track as lines: broken at a gap, a lone point draws nothing; layers and their colours', () => {
	const pts = [[1, 2, 0, true], [1.1, 2, 1000, false], [1.2, 2, 2000, false], [5, 5, 9000, true], [6, 6, 20000, true], [6.1, 6, 21000, false], ['x', 1, 22000, false]];
	const l = M.trackLines(pts);
	assert.equal(l.length, 2);
	assert.deepEqual(l[0][0], [2, 1], 'GeoJSON is [lon, lat]');
	assert.deepEqual(M.trackLines(null), []);
	assert.equal(M.freeColor([0, 1, 3]), 2);
	assert.equal(M.freeColor([...Array(10).keys()]), 0);
	const g = M.layerGeo({ lines: [[1, 2, 3, 4, 5, 6], [7, 8], [9]] });
	assert.deepEqual(g.lines, [[[2, 1], [4, 3], [6, 5]]]);
	assert.deepEqual(g.dots, [[8, 7]]);
	assert.deepEqual(M.boundsOf([[1, 2], [3, -4]]), [[1, -4], [3, 2]]);
	assert.equal(M.boundsOf([]), null);
	assert.equal(M.layerInfoText(null), 'Reading...');
	assert.equal(M.layerInfoText({ points: 30, kept: 20, thinned: true, skipped: 2 }, 'GPX'), 'GPX, 30 points, 20 shown (thinned evenly); 2 damaged parts skipped');
	assert.equal(M.recLayerKind('2026_track.gpx'), 'gpx');
	assert.equal(M.recLayerKind('2026_rx.txt'), null, 'never the raw log');
	assert.equal(M.recLayerKind('2026_rtcm.bin'), null);
	assert.equal(M.recLayerKind(3), null);
});

test('the page\'s copy of Java\'s rows: appended, trimmed, a new generation replaces or refetches', () => {
	let h = { gen: null, rows: [] };
	let m = M.rowsMerge(h, -1, { gen: 1, first_ms: 0, rows: [[0, 0, 1], [0, 0, 2]] }, 2, 3);
	assert.deepEqual(m, { gen: 1, rows: [[0, 0, 1], [0, 0, 2]], refetch: false });
	h = m;
	m = M.rowsMerge(h, 2, { gen: 1, first_ms: 2, rows: [[0, 0, 2], [0, 0, 3], [0, 0, 4]] }, 2, 3);
	assert.deepEqual(m.rows.map((r) => r[2]), [2, 3, 4], 'the ring dropped 1; 2 is not taken twice');
	m = M.rowsMerge(m, 4, { gen: 2, first_ms: 9, rows: [[0, 0, 9]] }, 2, 3);
	assert.equal(m.refetch, true, 'a reset seen in an incremental answer: ask from the start');
	assert.deepEqual(M.rowsMerge(h, -1, null, 2, 3), { gen: h.gen, rows: h.rows, refetch: false }, 'no answer keeps the copy');
	assert.equal(M.rowsMerge(h, -1, { gen: 1, rows: [[0, 0, 'x']] }, 2, 3).rows.length, 2, 'a bad row is left out');
});

test('map file refusals have their own words', () => {
	for (const w of ['notMapFile', 'vector', 'unsupported', 'noIndex', 'corrupt', 'whatever'])
		assert.ok(M.mapFileRefusalText(w).endsWith('.'), w);
	assert.match(M.mapFileRefusalText('vector'), /vector tiles/);
});

test('the layers a page asks the map to show: Recorded files\' list and one imported file; bad names refused', () => {
	assert.deepEqual(M.layersParam({ layers: 'log:a_location.csv|log:b_track.gpx' }, 10).map((l) => [l.dir, l.name]), [['log', 'a_location.csv'], ['log', 'b_track.gpx']]);
	assert.deepEqual(M.layersParam({ layer: 'x.gpx', dir: 'track_layers', label: 'My walk' }, 10), [{ dir: 'track_layers', name: 'x.gpx', label: 'My walk' }]);
	assert.deepEqual(M.layersParam({ layer: 'y.csv' }, 10), [{ dir: 'log', name: 'y.csv', label: 'y.csv' }]);
	assert.deepEqual(M.layersParam({ layers: 'etc:passwd|log:../x|log:a/b|:x|log:|log:a|log:a' }, 10).map((l) => l.name), ['a'], 'other folders, paths, empties and repeats are left out');
	assert.equal(M.layersParam({ layers: Array.from({ length: 12 }, (_, i) => `log:f${i}.gpx`).join('|') }, 10).length, 10);
	assert.deepEqual(M.layersParam({}, 10), []);
	assert.deepEqual(M.layersParam(null, 10), []);
});
