// Final review round 10 (Fable), F3: the full-screen map with the base "Offline maps saved on this phone", no map saved
// (none yet, or the last one deleted) and no network - the place the Offline base is chosen for. The base is then the
// OpenFreeMap style address (map-logic.js baseStyle BASE_OFFLINE), which cannot be read; every other base falls back to
// the inline OpenStreetMap style after its error or 10 s, but the Offline base is "not from the network"
// (baseNeedsNetwork) and never does. No style ever loads, so S.styled stays false and the session's track, the accuracy
// circle and recordings shown on the map are never drawn: the puck moves over an empty map without its path. With any
// other base and no network the same drive draws the track (on empty tiles) within the fallback's time.
// Run: node test/review_final10_fable_offfallback_browser.mjs   (about 30 s)
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const answers = {
	session_info: null, demo_session: '', take_track_import: null,
	view_track: { gen: 1, first_ms: 1000, rows: [[13.75, 100.5, 1000, true], [13.7501, 100.5, 2000, false], [13.7502, 100.5, 3000, false]] },
};
const drive = (i) => ({ view_v: 1, position_live: true, send: { state: 'sending', live: true, values_live: true, fix_word_live: true }, pos: { marker: [13.7502 + i * 1e-5, 100.5], antenna: null, by_sys: {} },
	params: { mock_location_set_accuracy: 3.5, speed_m_s: 3, mock_location_gnss_bearing: 0 }, track: { n: 4 + i, segments: 1, last: [13.7502 + i * 1e-5, 100.5, 4000 + i * 1000, false] } });
const fail = (m) => {
	console.log('FAIL: ' + m);
	process.exitCode = 1;
};
const h = await harness({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'] });
/** Whether the session's track is drawn within `secs` of a drive without a network, with `base` chosen. */
async function trackDrawn(base, secs) {
	const p = await h.open({ prefs: { map_base: base }, answers, viewport: { width: 360, height: 640 } });
	await p.page.route(/^https:/, (r) => r.abort()); // no network
	await p.page.evaluate(() => { // the page's own map, seen by the test
		const M = window.maplibregl.Map;
		window.maplibregl.Map = class extends M {
			constructor(o) {
				super(o);
				window.__map = this;
			}
		};
	});
	await p.go('#/fullmap');
	await p.page.waitForFunction(() => window.__map);
	await p.send({ k: 'offline', seq: 1, files: [], broken: [] }); // no map is saved
	let drawn = false;
	for (let i = 0; i < secs * 2 && !drawn; i++) {
		await p.send({ k: 'view', view: drive(i), link: 'connected' });
		await p.page.waitForTimeout(500);
		drawn = await p.page.evaluate(() => {
			const m = window.__map;
			return !!(m && m.style && m.style._loaded && m.getLayer('fm-track-line') && m.queryRenderedFeatures({ layers: ['fm-track-line'] }).length > 0);
		});
	}
	const puck = await p.page.evaluate(() => !!document.querySelector('.fmpuck'));
	await p.close();
	return { drawn, puck };
}
try {
	const other = await trackDrawn('liberty', 14); // the default base: its style cannot be read either, and it falls back
	const off = await trackDrawn('offline', 14);
	if (!other.drawn || !off.puck)
		fail(`F3 premise: the default base without a network draws the track: ${other.drawn}; the puck is shown with the Offline base: ${off.puck}`);
	else if (!off.drawn)
		fail('F3 Offline base, no map saved, no network: the puck moves and the session\'s track is never drawn (14 s; the default base draws it over empty tiles)');
	else
		console.log('ok: F3 the track is drawn with the Offline base while no map is saved and there is no network');
} finally {
	await h.close();
}
