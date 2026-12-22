// Final review round 10 (Fable), F2: the session's track on the full-screen map after the app was behind another one.
// The shell sends no view state while the screen is hidden (web_logic.send_due: `visible`; MainActivity.onStop), and
// the map page keeps its own copy of the track: view_track once at the mount, then only the newest point of each view
// state (pages/map.js trackFollow). Full map open -> the person switches to their map app and drives -> back in
// Bluetooth GNSS: the first view state brings the newest point, the page appends it, and the track is a straight
// line from where the screen was left to where the receiver is now - across the blocks the drive went around - until
// the page is left and opened again. The engine holds the whole path all along (view_track answers it, track.n
// says how many points there are). Here: 3 points north, the screen hidden, 120 points east then north (a corner),
// then view states again. The track drawn must pass the corner.
// Run: node test/review_final10_fable_trackgap_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const answers = {
	session_info: null, demo_session: '', take_track_import: null,
	// the engine's track as it is at the time of the call (the test moves window.__rows on)
	view_track: () => ({ gen: 1, first_ms: 1000, rows: window.__rows || [[13.75, 100.5, 1000, true], [13.7501, 100.5, 2000, false], [13.7502, 100.5, 3000, false]] }),
};
const view = (n, last) => ({ view_v: 1, position_live: true, send: { state: 'sending', live: true, values_live: true, fix_word_live: true },
	pos: { marker: [last[0], last[1]], antenna: null, by_sys: {} }, params: { mock_location_set_accuracy: 3.5, speed_m_s: 10, mock_location_gnss_bearing: 0 },
	track: { n, segments: 1, last } });

// the drive while the screen was hidden: 60 s east along the street, then 60 s north (a corner at 13.7502, 100.506)
const rows = [[13.75, 100.5, 1000, true], [13.7501, 100.5, 2000, false], [13.7502, 100.5, 3000, false]];
for (let i = 1; i <= 60; i++)
	rows.push([13.7502, 100.5 + i * 1e-4, 3000 + i * 1000, false]);
for (let i = 1; i <= 60; i++)
	rows.push([13.7502 + i * 1e-4, 100.506, 63000 + i * 1000, false]);
const CORNER = [100.506, 13.7502];

const coords = (p) => p.page.evaluate(() => {
	const m = window.__map, s = m && m.getSource('fm-track');
	const d = s ? s.serialize().data : null;
	return d && d.features ? d.features.flatMap((f) => f.geometry.coordinates) : [];
});
const fail = (m) => {
	console.log('FAIL: ' + m);
	process.exitCode = 1;
};
const h = await harness({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'] });
try {
	const p = await h.open({ prefs: { map_base: 'osm' }, answers, viewport: { width: 360, height: 640 } });
	await p.page.route(/^https:/, (r) => r.abort());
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
	await p.send({ k: 'view', view: view(3, rows[2]), link: 'connected' });
	await p.page.waitForFunction(() => {
		const s = window.__map.getSource('fm-track');
		return s && s.serialize().data.features.length === 1;
	}, null, { timeout: 8000 });
	const before = await coords(p);
	// the screen is hidden: no view state comes; the engine's track goes on
	await p.page.evaluate((r) => { window.__rows = r; }, rows);
	// back: view states again, as the shell sends them (each with the track's count and newest point)
	for (let i = 0; i < 6; i++) {
		await p.send({ k: 'view', view: view(rows.length, rows[rows.length - 1]), link: 'connected' });
		await p.page.waitForTimeout(500);
	}
	const after = await coords(p);
	const near = (c, q) => Math.hypot(c[0] - q[0], c[1] - q[1]) < 2e-4;
	const end = rows[rows.length - 1];
	if (before.length !== 3 || !after.some((c) => near(c, [end[1], end[0]])))
		fail(`F2 premise: ${before.length} points before, the newest point drawn after: ${after.some((c) => near(c, [end[1], end[0]]))}`);
	else if (!after.some((c) => near(c, CORNER)))
		fail(`F2 back from another app after a 2 minute drive around a corner: the track has ${after.length} points (the engine holds ${rows.length}) and is a straight line from where the screen was left to the receiver, not the path driven (3 s after the view states came back)`);
	else
		console.log('ok: F2 the track drawn after the screen was hidden is the path driven');
	await p.close();
} finally {
	await h.close();
}
