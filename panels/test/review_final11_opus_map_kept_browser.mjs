// Final review round 11 (Opus), F1: what the person set on the full-screen map is forgotten each time the page is
// left. Dart kept it for the run of the app: lib/map_layers.dart `mapLayers` (the shown recordings and files),
// lib/map_screen.dart `showAccuracy` / `showSystemPositions`, lib/session_plot.dart `showTrack` / `showStoredPoints`
// are app-wide notifiers. pages/map.js state() makes `layers: []` and `show: { all true }` anew at every mount, so
// a second "Show on map" replaces the first recording (two drives cannot be compared that way), and Position scatter
// (a button of the map's own sheet) and Back loses the opened files and switches the track on again.
// Run: node test/review_final11_opus_map_kept_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const answers = {
	session_info: null, demo_session: '', take_track_import: null, view_track: { gen: 1, first_ms: 0, rows: [] },
	files_list: (a) => (a.dir === 'log' ? ['2026-12-01_10-00-00_location.csv', '2026-12-02_10-00-00_location.csv'].map((name) => ({ name, bytes: 300, mtime_ms: 1796637600000 })) : []),
	file_read: (a) => {
		const row = (i) => `2026-12-07 10:00:0${i}.000,48.1${i},11.5166667,545.4,2026-12-07T10:00:0${i}.000Z,0.9,1.2,3.0,5.0,8,2.5,84.4,1`;
		const b = 'time,lat,lon,alt,gnss_time,hdop,vdop,accuracy,vaccuracy,n_sats,speed_m_s,bearing,segment\n' + row(0) + '\n' + row(1) + '\n';
		return { b64: btoa(b.slice(a.offset, a.offset + a.len)), total: b.length };
	},
};
const check = (ok, m) => {
	console.log((ok ? 'ok: ' : 'FAIL: ') + m);
	if (!ok)
		process.exitCode = 1;
};
const h = await harness();
try {
	const p = await h.open({ prefs: { map_base: 'osm' }, answers, viewport: { width: 360, height: 640 } });
	await p.page.route(/^https:/, (r) => r.abort());
	const showOnMap = async (stamp) => {
		await p.go('#/recorded');
		await p.page.click(`.recrow[data-name^="${stamp}"] button`);
		await p.page.locator('dialog[open] button', { hasText: 'Show on map' }).click();
		await p.page.waitForSelector('#fmlayersbtn');
	};
	const sheet = async () => {
		await p.page.click('#fmlayersbtn');
		await p.page.waitForSelector('[data-key^="layer_"]');
		await p.page.waitForFunction(() => !document.querySelector('.fmsheet').textContent.includes('Reading...'));
		return p.page.evaluate(() => ({
			layers: [...document.querySelectorAll('[data-key^="layer_"] input')].filter((x) => /** @type {any} */ (x).checked).length,
			track: /** @type {any} */ (document.querySelector('#fmttrack')).checked,
		}));
	};
	await showOnMap('2026-12-01');
	let s = await sheet();
	check(s.layers === 1 && s.track, `premise: the first recording is on the map (${s.layers} shown)`);
	await p.page.click('#fmttrack');
	await p.page.locator('dialog[open] button', { hasText: 'Close' }).click();
	await showOnMap('2026-12-02');
	s = await sheet();
	check(s.layers === 2, `F1 a second recording shown on the map joins the first: ${s.layers} of 2 on the map`);
	check(!s.track, 'F1 the session track the person switched off stays off when the map is opened again');
	await p.close();
} finally {
	await h.close();
}
