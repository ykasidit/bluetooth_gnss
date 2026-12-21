// Final review round 4 (reviewer Fable) F6: the title bar's "Map: Streets" button outlived its map. It cycles the
// style of the main screen's map preview (app.js mapCommand 'pick'). Since final round 3 that preview exists only
// on the connected screen, once there is a position; the button stayed in the title bar of every screen:
//   a) On the first-run and idle screens (no Map section at all) a tap changes the button's own words ("Map:
//      Streets" -> "Map: OpenStreetMap" ...) and nothing else: a control that does nothing, on the first screen a new
//      person sees, taking a third of the title bar on a 360 px phone.
//   b) On the full-screen map it names a map that page does not show: the page has its own base map (Map layers >
//      Base map, stored as map_base). With "OpenStreetMap" chosen there the title bar above it still says "Map:
//      Streets", and a tap on it changes the words while the map in front stays as it is.
// The Dart screen had no such button (the preview had no style choice; the full map's layers sheet has the base
// maps). The check: the button is on screen only while the Map section it acts on is.
// Run: node test/review_final4_fable_stylebtn_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const GLO = '00:11:22:33:44:55';
let bad = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	bad++;
};
const ok = (m) => console.log('ok: ' + m);
const answers = {
	permissions_state: { missing: [], blocked: false }, is_bluetooth_on: true, is_mock_location_enabled: true, battery_optimization_ignored: true,
	get_last_end: { reason: '', ts: 0 }, alarm_status: { active: [], silenced: false }, ntrip_status: {}, get_log_dir: '/data/log', clear_last_end: true,
	dlog: null, keep_screen_on: null, session_info: false, demo_session: '', is_conn_thread_alive: false, is_auto_reconnecting: false, is_bt_connected: false,
	get_bd_list: [{ addr: GLO, name: 'Garmin GLO 2', major_class: -1, spp: true, type: 1 }], get_bd_map: { [GLO]: 'Garmin GLO 2' },
	settings_args: true, set_app_lang: 0, set_experimental: 0, files_list: [], take_track_import: false, take_ntrip_import: false,
	is_ntrip_connected: false, get_ntrip_cb_count: 0, managed_config: {}, list_launchable_apps: [], view_track: { gen: 1, first_ms: null, rows: [] },
	compass_declination: null,
};
/** The style button as the person meets it: its words when it is laid out, else null; and whether the Map section is. */
const look = (p) => p.page.evaluate(() => {
	const b = document.getElementById('style');
	return { style: b.getClientRects().length > 0 ? b.textContent : null, mapsec: document.getElementById('mapsec').getClientRects().length > 0 };
});

const h = await harness();
try {
	// a) the idle screen: no Map section
	{
		const p = await h.open({ prefs: { app_lang: 'en', source: 'bt', target_bdaddr: GLO }, answers, viewport: { width: 360, height: 640 } });
		await p.page.waitForSelector('#idle', { state: 'visible', timeout: 10000 });
		const a = await look(p);
		if (a.mapsec)
			fail('a: premise: the Map section is on the idle screen');
		else if (a.style !== null) {
			await p.page.click('#style');
			await p.page.waitForTimeout(300);
			const b = await look(p);
			fail(`a: F6: the idle screen has no map, and its title bar offers "${a.style}"; a tap makes it "${b.style}" and changes nothing else`);
		} else
			ok('a: no map style button on a screen without the map');
		await p.close();
	}
	// b) the full-screen map with its own base map
	{
		const p = await h.open({ prefs: { app_lang: 'en', source: 'bt', target_bdaddr: GLO, map_base: 'osm' }, answers, viewport: { width: 360, height: 640 }, hash: '#/fullmap' });
		await p.page.waitForSelector('#fmlayersbtn', { timeout: 10000 });
		const a = await look(p);
		if (a.mapsec)
			fail('b: premise: the main screen\'s Map section is laid out under the full-screen map');
		else if (a.style !== null)
			fail(`b: F6: over the full-screen map (base map: OpenStreetMap) the title bar says "${a.style}"`);
		else
			ok('b: no preview style button over the full-screen map');
		await p.close();
	}
} finally {
	await h.close();
}
process.exit(bad ? 1 : 0);
