// Final review round 3 (reviewer Fable): round 2 made the main screen's map Dart's preview (final 2 F6: hidden
// behind "Waiting for the receiver's position" until there is one, then centred on every position). The MapLibre
// map behind it is still built at page load and moved whether or not anyone can see it (app.js makeMap / frame):
//   F2a Before any position - on the first-run Setup screen, on every start of the app - the hidden map loads its
//       style, sprites, fonts and the tiles of its default place (Bangkok, zoom 16) from the map service: a
//       download nobody is shown, and a request to a third party at every app start. The Dart preview built its
//       map only once there was a position (lib/map_screen.dart MapPreviewSection: `if (p == null) return Text`).
//   F2b With another page over the main screen (Settings, the Log, Receiver data, the full-screen map with its own
//       map) the hidden preview keeps following the receiver: on a drive it downloads and draws the tiles of every
//       place passed, a second time when the full-screen map is the page in front (mobile data and GPU work at
//       the receiver's rate for a map that is display: none).
//   F3  The Map section itself ("Map", Open map, "Waiting for the receiver's position") stands on the first-run
//       Setup screen, the idle screen and the Connecting screen. The Dart screen had the map card on the connected
//       screen only (lib/connect_screen_connected.dart: MapPreviewSection; the idle screen was one card and the Setup
//       list). A person who has not connected anything - "Allow Nearby devices and Location to continue." - reads
//       under the Setup list that the app is waiting for the receiver's position.
// The map service is answered by the test (no network needed): a one-layer vector style, empty tiles, each
// request counted. Each check fails on 57de26d. Needs WebGL in the headless browser (premise probed with a canvas of
// its own, main session: the fixed page has no map canvas before a position).
// Run: node test/review_final3_fable_hiddenmap_browser.mjs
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
	settings_args: true, set_app_lang: 0, set_experimental: 0, files_list: [], take_track_import: false, take_ntrip_import: false,
	is_ntrip_connected: false, get_ntrip_cb_count: 0, managed_config: {}, list_launchable_apps: [],
};
const LAT = 35.6812, LON = 139.7671;
const view = (lat, lon) => ({ k: 'view', link: 'connected', view: { view_v: 1,
	send: { state: 'sending', age_s: 0, live: true, values_live: true, fix_word_live: true, pvt_off: '' },
	mock_line: { kind: 'sent', ago_s: 0, expired: false, held: false }, held_kmh: 0, position_live: true,
	sats: { list: [], stale: false, used_prns: [], no_gsv: false }, pos: { marker: [lat, lon], antenna: [lat, lon], by_sys: {} },
	params: { lat, lon, ANY_fix_quality: 1, mock_location_set_ts: 1766200000000, n_sats: 9, speed_kmh: 60, speed_m_s: 16.7 },
	track: { n: 0, segments: 0, last: null }, trip: {}, samples: { n: 0, last: null } } });
const STYLE = { version: 8, sources: { o: { type: 'vector', tiles: ['https://tiles.openfreemap.org/t/{z}/{x}/{y}.pbf'], maxzoom: 14 } },
	layers: [{ id: 'l', type: 'line', source: 'o', 'source-layer': 'roads' }] };
const CORS = { 'access-control-allow-origin': '*' };

/** Open the page with the map service answered here; n.all = every request to it, n.tiles = the tiles. */
async function open(o) {
	const p = await h.open(o);
	const n = { all: 0, tiles: 0 };
	await p.page.route(/^https?:\/\/(?!127\.0\.0\.1)/, (r) => {
		const u = r.request().url();
		n.all++;
		if (/\/styles\//.test(u))
			return r.fulfill({ status: 200, contentType: 'application/json', headers: CORS, body: JSON.stringify(STYLE) });
		if (/\.pbf$/.test(u))
			n.tiles++;
		return r.fulfill({ status: 204, headers: CORS, body: '' });
	});
	await p.page.reload(); // the first load ran before the route was set
	await p.page.waitForFunction(() => document.documentElement.dataset.navStarted === '1');
	return { p, n };
}
// WebGL in this browser (the fix builds no map before a position, so the map's own canvas is no premise any more)
const hasGl = (p) => p.page.evaluate(() => !!(document.createElement('canvas').getContext('webgl2') || document.createElement('canvas').getContext('webgl')));

try {
	// F2a: the first-run screen (nothing allowed yet), 6 s
	{
		const { p, n } = await open({ prefs: {}, answers: { ...answers, is_bt_connected: false, permissions_state: { missing: ['android.permission.BLUETOOTH_CONNECT'], blocked: false } } });
		await p.page.waitForSelector('#checklist', { state: 'visible', timeout: 8000 });
		const gl = await hasGl(p);
		await p.page.waitForTimeout(6000);
		const shown = await p.page.evaluate(() => !document.getElementById('map').hidden);
		if (!gl)
			fail('F2a: premise: no map in this browser (WebGL)');
		else if (shown)
			fail('F2a: premise: the map is shown without a position');
		else if (n.all > 0)
			fail(`F2a: the first-run Setup screen (no position, the map hidden behind "Waiting for the receiver's position") made ${n.all} requests to the map service in 6 s, ${n.tiles} of them tiles of the map's default place: a map nobody is shown is downloaded at every start of the app`);
		else
			ok('F2a: no map is downloaded while none is shown');
		const sec = await p.page.evaluate(() => {
			const m = /** @type {HTMLElement} */ (document.getElementById('mapsec'));
			return { shown: m.getClientRects().length > 0, text: m.innerText.replace(/\s+/g, ' ').trim(), link: /** @type {HTMLElement} */ (document.getElementById('link')).innerText };
		});
		if (sec.shown && /Waiting for the receiver's position/.test(sec.text))
			fail(`F3: the first-run Setup screen ("${sec.link}", nothing allowed or chosen yet) shows the Map section: "${sec.text}" - the Dart screen had the map card on the connected screen only`);
		else
			ok('F3: no "Waiting for the receiver\'s position" while nothing is connected');
		await p.close();
	}

	// F2b: a 4 km drive with Settings open over the main screen
	{
		const { p, n } = await open({ prefs: { target_bdaddr: GLO }, answers: { ...answers, is_bt_connected: true } });
		await p.page.waitForSelector('#status', { state: 'visible', timeout: 8000 });
		const gl = await hasGl(p);
		await p.send(view(LAT, LON));
		await p.page.waitForFunction(() => !document.getElementById('map').hidden, null, { timeout: 8000 }).catch(() => undefined);
		await p.page.waitForTimeout(2500); // the shown preview loads its place: wanted
		const first = n.tiles;
		await p.go('#/settings');
		await p.page.waitForFunction(() => !document.getElementById('page').hidden && document.getElementById('page-main').hidden, null, { timeout: 8000 });
		await p.page.waitForTimeout(1500);
		const before = n.tiles;
		for (let i = 1; i <= 20; i++) {
			await p.send(view(LAT, LON + i * 0.002));
			await p.page.waitForTimeout(150);
		}
		await p.page.waitForTimeout(2500);
		const under = n.tiles - before;
		if (!gl || first === 0)
			fail(`F2b: premise: the shown preview asked for no tile (WebGL ${gl}, ${first} tiles)`);
		else if (under > 0)
			fail(`F2b: with Settings open over the main screen, a 3.6 km drive made the hidden main-screen map ask the map service for ${under} tiles: it follows the receiver while it is not shown (the same under the full-screen map, which loads these places itself)`);
		else
			ok('F2b: the main screen\'s map loads nothing while another page covers it');
		// back on the main screen it must catch up with the receiver
		await p.go('#/');
		await p.page.waitForTimeout(2500);
		const m = await p.page.evaluate(() => {
			const b = document.getElementById('map').getBoundingClientRect();
			const k = document.querySelector('#map .maplibregl-marker');
			if (!k)
				return null;
			const r = k.getBoundingClientRect();
			return Math.round(r.x + r.width / 2 - b.x - b.width / 2);
		});
		if (m === null || Math.abs(m) > 5)
			fail(`F2b: back on the main screen the receiver's marker is ${m === null ? 'missing' : m + ' px from the middle of the map'}`);
		else
			ok('F2b: back on the main screen the map is on the receiver');
		await p.close();
	}
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
