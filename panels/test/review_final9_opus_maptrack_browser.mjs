// Final review round 9 (Opus), F1 and F2: tracks that are not drawn on the full-screen map (pages/map.js paintSources).
// It draws only while MapLibre's isStyleLoaded() is true and else trusts "the styledata of the new style paints again".
// isStyleLoaded() is false while ANY tile is on its way, and no styledata follows a tile:
//   F1 no receiver connected (no view state comes, nothing else paints): Recorded files > Show selected on map zooms to
//      the recording and never draws its line. One paint later (sent below as a view state) it is there: the file was read.
//   F2 connected, tiles that hang (weak mobile network): the session's track, the accuracy circle and a recording are
//      not drawn at all, though the view state paints several times a second and the puck moves.
// Run: node test/review_final9_opus_maptrack_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const NAME = '2026-12-07_10-00-00_track.gpx';
const GPX = '<gpx><trk><trkseg><trkpt lat="13.74" lon="100.49"/><trkpt lat="13.745" lon="100.495"/><trkpt lat="13.746" lon="100.497"/></trkseg></trk></gpx>';
const answers = {
	files_list: [{ name: NAME, bytes: GPX.length, mtime_ms: 5 }],
	file_read: { b64: btoa(GPX), total: GPX.length },
	view_track: { gen: 1, first_ms: 1000, rows: [[13.75, 100.5, 1000, true], [13.7501, 100.5, 2000, false], [13.7502, 100.5, 3000, false]] },
};
const idle = { view_v: 1, send: { state: 'waiting' }, pos: { marker: null } };
const drive = (i) => ({ view_v: 1, position_live: true, send: { state: 'sending', live: true, values_live: true }, pos: { marker: [13.7502 + i * 1e-5, 100.5], antenna: null, by_sys: {} },
	params: { mock_location_set_accuracy: 3.5, speed_m_s: 3, mock_location_gnss_bearing: 0 }, track: { n: 4 + i, segments: 1, last: [13.7502 + i * 1e-5, 100.5, 4000 + i * 1000, false] } });

const lines = (p, layer) => p.page.evaluate((l) => {
	const m = window.__map;
	return m && m.getLayer(l) ? m.queryRenderedFeatures({ layers: [l] }).length : 0;
}, layer);
async function drawn(p, layer, ms) {
	for (let t = 0; t < ms; t += 250) {
		if ((await lines(p, layer)) > 0)
			return true;
		await p.page.waitForTimeout(250);
	}
	return false;
}

const h = await harness({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'] });
const fail = (m) => {
	console.log('FAIL: ' + m);
	process.exitCode = 1;
};
async function open(tile) {
	const p = await h.open({ prefs: { map_base: 'osm' }, answers });
	await p.page.route(/^https:/, tile);
	await p.page.evaluate(() => { // the page's own map, seen by the test
		const M = window.maplibregl.Map;
		window.maplibregl.Map = class extends M {
			constructor(o) {
				super(o);
				window.__map = this;
			}
		};
	});
	return p;
}
try {
	{
		const p = await open((r) => r.abort());
		await p.go('#/recorded');
		await p.page.waitForSelector('.recrow input');
		await p.page.click('.recrow input');
		await p.page.click('#rec_selmap');
		await p.page.waitForFunction(() => window.__map && window.__map.getZoom() > 10); // zoomed to the recording: it was read
		const first = await drawn(p, 'fm-layers-line', 6000);
		await p.send({ k: 'view', view: idle, link: 'idle' });
		const later = await drawn(p, 'fm-layers-line', 3000);
		if (!later)
			fail('F1 premise: the line is not drawn after a paint either (another reason)');
		else if (!first)
			fail('F1 Show selected on map without a receiver: the map zooms to the recording and its line is not drawn (6 s; one more paint draws it)');
		else
			console.log('ok: F1 a recording shown on the map without a receiver is drawn');
		await p.close();
	}
	{
		let held = [];
		const p = await open((r) => {
			held.push(r); // no answer: a weak network
		});
		await p.go('#/fullmap');
		await p.page.waitForFunction(() => window.__map);
		let track = false;
		for (let i = 0; i < 24 && !track; i++) {
			await p.send({ k: 'view', view: drive(i), link: 'connected' });
			track = await drawn(p, 'fm-track-line', 250);
		}
		const puck = await p.page.evaluate(() => !!document.querySelector('.fmpuck'));
		const asked = held.length;
		for (const r of held)
			await r.abort().catch(() => {});
		held = [];
		await p.page.waitForTimeout(500);
		await p.send({ k: 'view', view: drive(30), link: 'connected' });
		const later = await drawn(p, 'fm-track-line', 5000);
		if (!puck || !asked || !later)
			fail(`F2 premise: puck ${puck}, tiles asked ${asked}, drawn once the tiles ended ${later}`);
		else if (!track)
			fail('F2 driving with tiles that hang: the puck moves and the session\'s track is not drawn (24 view states; drawn once the tiles ended)');
		else
			console.log('ok: F2 the track is drawn while tiles are on their way');
		await p.close();
	}
} finally {
	await h.close();
}
