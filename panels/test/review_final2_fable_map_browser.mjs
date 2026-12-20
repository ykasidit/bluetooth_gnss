// Final review round 2 (reviewer Fable): the main screen's Map against the Dart screen's map card
// (git show 040daf2:lib/map_screen.dart MapPreviewSection: shown once there is a position, not interactive
// (InteractiveFlag.none), "_FollowPreview: Keeps the preview centred on the receiver", a tap opens the full map).
// app.js still draws the pilot's map: a free 320 px map on the scrolling main screen, jumped to the receiver once.
//   F6a The map does not follow the receiver: frame() jumps to the first position only (`if (!lastView)`, and
//       that jump's own moveend sets lastView). On a drive the marker leaves the map within a few hundred metres
//       and the main screen shows the place the session started at, with no follow button (owner's road test).
//   F6b A map touched before the first position never shows the receiver at all: any pan (it is on the idle
//       screen too, centred on a fixed default place, and it is in the way of every scroll) sets lastView, so the
//       first position does not even jump there: the marker is drawn half a world away from what the map shows.
//   F6c The map takes every one-finger drag that starts on it (MapLibre's touch-action: none; no
//       cooperativeGestures, not made non-interactive): on a phone the main screen cannot be scrolled with a
//       finger on the 320 px map, and each such try pans it (and arms F6b). The Dart card ignored drags.
// Each check fails on 1b73e9e. Needs WebGL in the headless browser (the checks say so when there is none).
// Run: node test/review_final2_fable_map_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const GLO = '00:11:22:33:44:55';
const h = await harness();
let bad = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	bad++;
};
const ok = (m) => console.log('ok: ' + m);
const answers = {
	permissions_state: { missing: [], blocked: false }, is_bluetooth_on: true, is_mock_location_enabled: true, battery_optimization_ignored: true,
	get_last_end: { reason: '', ts: 0 }, alarm_status: { active: [], silenced: false }, ntrip_status: {}, get_log_dir: '/data/log', clear_last_end: true,
	dlog: null, keep_screen_on: null, session_info: false, demo_session: '', is_conn_thread_alive: false, is_auto_reconnecting: false,
	get_bd_list: [{ addr: GLO, name: 'Garmin GLO 2', major_class: -1, spp: true, type: 1 }], get_bd_map: { [GLO]: 'Garmin GLO 2' },
	is_bt_connected: true, settings_args: true, set_app_lang: 0, set_experimental: 0, files_list: [], take_track_import: false, take_ntrip_import: false,
	is_ntrip_connected: false, get_ntrip_cb_count: 0,
};
const LAT = 35.6812, LON = 139.7671;
const view = (lat, lon) => ({ k: 'view', link: 'connected', view: { view_v: 1,
	send: { state: 'sending', age_s: 0, live: true, values_live: true, fix_word_live: true, pvt_off: '' },
	mock_line: { kind: 'sent', ago_s: 0, expired: false, held: false }, held_kmh: 0, position_live: true,
	sats: { list: [], stale: false, used_prns: [], no_gsv: false }, pos: { marker: [lat, lon], antenna: [lat, lon], by_sys: {} },
	params: { lat, lon, ANY_fix_quality: 1, mock_location_set_ts: 1766200000000, n_sats: 9, speed_kmh: 60, speed_m_s: 16.7 },
	track: { n: 0, segments: 0, last: null }, trip: {}, samples: { n: 0, last: null } } });

/** Where the receiver's marker is drawn against the map's box: null without a marker. */
const marker = (p) => p.page.evaluate(() => {
	const m = document.getElementById('map').getBoundingClientRect();
	const k = /** @type {HTMLElement|null} */ (document.querySelector('#map .maplibregl-marker'));
	if (!k || k.hidden)
		return null;
	const r = k.getBoundingClientRect();
	return { dx: Math.round(r.x + r.width / 2 - m.x - m.width / 2), inside: r.right > m.x && r.x < m.right && r.bottom > m.y && r.y < m.bottom };
});

async function connected() {
	const p = await h.open({ prefs: { target_bdaddr: GLO }, answers });
	await p.page.waitForSelector('#status', { state: 'visible', timeout: 8000 });
	// WebGL in this browser: since final 3 F2a no map is made before a position, so its canvas is no premise here
	const gl = await p.page.evaluate(() => !!(document.createElement('canvas').getContext('webgl2') || document.createElement('canvas').getContext('webgl')));
	await p.page.waitForTimeout(1000);
	return { p, gl };
}

try {
	// F6a: a drive of 3.6 km east at 10 positions a second
	{
		const { p, gl } = await connected();
		if (!gl)
			fail('F6a: premise: no map in this browser (WebGL)');
		else {
			await p.send(view(LAT, LON));
			await p.page.waitForFunction(() => document.querySelector('#map .maplibregl-marker') !== null, null, { timeout: 8000 });
			await p.page.waitForTimeout(800);
			const first = await marker(p);
			for (let i = 1; i <= 20; i++) {
				await p.send(view(LAT, LON + i * 0.002));
				await p.page.waitForTimeout(100);
			}
			await p.page.waitForTimeout(1000);
			const now = await marker(p);
			if (!first || !first.inside)
				fail(`F6a: premise: the first position is not on the map (${JSON.stringify(first)})`);
			else if (!now || !now.inside)
				fail(`F6a: after 3.6 km the receiver's marker is ${now ? now.dx + ' px from the middle of the 376 px map, outside it' : 'gone'}: the main screen's map stays where the session started (Dart: "Keeps the preview centred on the receiver")`);
			else
				ok('F6a: the main screen\'s map follows the receiver');
		}
		await p.close();
	}

	// F6b: the map dragged once before the first position
	{
		const { p, gl } = await connected();
		if (!gl)
			fail('F6b: premise: no map in this browser (WebGL)');
		else {
			await p.page.evaluate(() => document.getElementById('map').scrollIntoView({ block: 'center' }));
			const b = await p.page.evaluate(() => {
				const m = document.getElementById('map').getBoundingClientRect();
				return { x: m.x + m.width / 2, y: m.y + m.height / 2 };
			});
			await p.page.mouse.move(b.x, b.y);
			await p.page.mouse.down();
			await p.page.mouse.move(b.x + 40, b.y + 30, { steps: 5 });
			await p.page.mouse.up();
			await p.page.waitForTimeout(1500);
			await p.send(view(LAT, LON));
			await p.page.waitForTimeout(2500);
			const m = await marker(p);
			if (!m || !m.inside)
				fail(`F6b: the map was dragged 50 px before the first position: the receiver's first position is not shown on it (${m ? 'marker ' + m.dx + ' px from the middle of the map' : 'no marker'}) - the map still shows its start place`);
			else
				ok('F6b: the first position is shown on a map that was touched before');
		}
		await p.close();
	}

	// F6c: whose are the one-finger drags that start on the map
	{
		const { p, gl } = await connected();
		if (!gl)
			fail('F6c: premise: no map in this browser (WebGL)');
		else {
			await p.send(view(LAT, LON)); // the map is made once there is a position (final 3 F2a)
			await p.page.waitForSelector('#map canvas', { state: 'attached', timeout: 8000 });
			const ta = await p.page.evaluate(() => getComputedStyle(/** @type {Element} */ (document.querySelector('#map canvas'))).touchAction);
			if (ta === 'none')
				fail('F6c: the main screen\'s map canvas has touch-action: none: a finger that starts on the 320 px map pans the map and never scrolls the main screen (the Dart map card took no drags: InteractiveFlag.none, a tap opened the full map)');
			else
				ok(`F6c: a one-finger drag on the main screen's map is left to the page (touch-action: ${ta})`);
		}
		await p.close();
	}
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
