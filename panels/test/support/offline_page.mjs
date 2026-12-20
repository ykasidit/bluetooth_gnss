// The full-screen map with its Offline maps panel open (#/fullmap?offline=1), over the fake Java shell: what the
// offline review checks drive since the area is chosen there. Also the view the main-screen checks send.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
export const OFFLINE_ANSWERS = { view_track: { gen: 1, first_ms: null, rows: [] }, session_info: null, demo_session: '', take_track_import: null };
export const VIEW = {
	view_v: 1,
	send: { state: 'sending', age_s: 0.4, live: true, values_live: true, fix_word_live: true, pvt_off: '' },
	mock_line: { kind: 'sent', ago_s: 0.4, expired: false, held: false }, held_kmh: 0, position_live: true,
	sats: { list: [], stale: false, used_prns: [], no_gsv: false },
	pos: { marker: [13.7563, 100.5018], antenna: [13.7563, 100.5018], by_sys: {} },
	params: { lat: 13.7563, lon: 100.5018 },
	track: { n: 1, segments: 1, last: null }, trip: { distance_m: 0 }, samples: { n: 1 },
};

/** @param {any} h a page_harness harness */
export async function openOfflinePanel(h, prefs = {}) {
	const p = await h.open({ hash: '#/fullmap?offline=1', prefs: { map_base: 'osm', ...prefs }, answers: OFFLINE_ANSWERS, viewport: { width: 500, height: 900 } });
	await p.page.waitForSelector('#fmoff:not([hidden])', { timeout: 8000 });
	return p;
}

// A connected session as the main screen's 2 s check reads it (the Map section is one of the connected sections,
// final 3 F3): what a check of the main screen's map answers.
export const GLO = '00:11:22:33:44:55';
export const CONNECTED_PREFS = { target_bdaddr: GLO };
export const CONNECTED_ANSWERS = {
	permissions_state: { missing: [], blocked: false }, is_bluetooth_on: true, is_mock_location_enabled: true, battery_optimization_ignored: true,
	get_last_end: { reason: '', ts: 0 }, alarm_status: { active: [], silenced: false }, ntrip_status: {}, get_log_dir: '/data/log', clear_last_end: true,
	dlog: null, keep_screen_on: null, session_info: false, demo_session: '', is_conn_thread_alive: false, is_auto_reconnecting: false,
	get_bd_list: [{ addr: GLO, name: 'Garmin GLO 2', major_class: -1, spp: true, type: 1 }], get_bd_map: { [GLO]: 'Garmin GLO 2' },
	settings_args: true, set_app_lang: 0, set_experimental: 0, files_list: [], take_track_import: false, take_ntrip_import: false,
	is_ntrip_connected: false, get_ntrip_cb_count: 0, managed_config: {}, list_launchable_apps: [], is_bt_connected: true,
	view_track: { gen: 1, first_ms: null, rows: [] },
};
