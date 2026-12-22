// Final review round 11 (Opus), F5: the main screen's map draws neither the session's track nor the accuracy circle.
// Dart's MapPreviewSection had both (lib/map_screen.dart: baseTiles, trackLayer, puckLayers); app.js draws a bare pin.
// docs/web_pages.md says the main screen's map is Dart's preview and names no part as left out.
// Run: node test/review_final11_opus_preview_track_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
import { ANSWERS } from './support/review_final5_opus.mjs';

const N = 30;
const rows = Array.from({ length: N }, (_, i) => [13.75 + i * 1e-4, 100.5, 1000 * (i + 1), i === 0]);
const view = (n) => ({ view_v: 1, position_live: true, send: { state: 'sending', live: true, values_live: true, fix_word_live: true },
	pos: { marker: rows[n - 1].slice(0, 2), antenna: null, by_sys: {} }, params: { mock_location_set_accuracy: 30, speed_m_s: 10 },
	track: { n, segments: 1, last: rows[n - 1] } });
const check = (ok, m) => {
	console.log((ok ? 'ok: ' : 'FAIL: ') + m);
	if (!ok)
		process.exitCode = 1;
};
const h = await harness({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'] });
try {
	const p = await h.open({ prefs: { map_base: 'osm' }, answers: { ...ANSWERS, view_track: { gen: 1, first_ms: 1000, rows } } });
	await p.page.route(/^https:/, (r) => r.abort());
	await p.page.evaluate(() => {
		const M = window.maplibregl.Map;
		window.maplibregl.Map = class extends M {
			constructor(o) {
				super(o);
				window.__maps = (window.__maps || []).concat({ m: this });
			}
		};
	});
	/** Point counts of the geojson sources of the newest map, and whether it is up. */
	const drawn = () => p.page.evaluate(() => {
		const maps = window.__maps || [];
		const last = maps[maps.length - 1];
		if (!last)
			return { map: false, line: 0, area: 0 };
		const src = Object.values((last.m.getStyle() || {}).sources || {}).filter((s) => s.type === 'geojson');
		const feats = src.flatMap((s) => (s.data && s.data.features) || (s.data && s.data.type === 'Feature' ? [s.data] : []));
		return { map: true, line: feats.filter((f) => /LineString/.test(f.geometry.type)).length, area: feats.filter((f) => /Polygon/.test(f.geometry.type)).length };
	});
	for (let n = 1; n <= N; n++)
		await p.send({ k: 'view', view: view(n), link: 'connected' });
	await p.page.evaluate(() => document.querySelector('#mapsec').scrollIntoView());
	await p.page.waitForFunction(() => window.__maps, null, { timeout: 10000 });
	await p.page.waitForTimeout(14000); // past the 10 s a style may take: the raster fallback is in
	await p.send({ k: 'view', view: view(N), link: 'connected' });
	await p.page.waitForTimeout(1000);
	const main = await drawn();
	await p.go('#/fullmap');
	await p.page.waitForFunction(() => window.__maps.length > 1, null, { timeout: 10000 });
	await p.send({ k: 'view', view: view(N), link: 'connected' });
	await p.page.waitForTimeout(3000);
	const full = await drawn();
	check(main.map && full.line > 0 && full.area > 0, `premise: the full-screen map draws both for the same session (${JSON.stringify(full)})`);
	check(main.line > 0, `F5 the main screen's map draws the session's track (${main.line} lines)`);
	check(main.area > 0, `F5 the main screen's map draws the accuracy circle (${main.area} areas)`);
	await p.close();
} finally {
	await h.close();
}
