// Shared by the review_ui2_*_browser.mjs checks (UI review round 2, reviewer Fable): the fake Java answers of a phone
// that is set up with a paired receiver (window.__conn = true: a session runs; window.__mockOff / __btOff / __perm:
// a Setup step is open; window.__ntripDown: the service's ntrip_status), a connected view state, the ok / FAIL lines and the exit code.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './page_harness.mjs';

export const GLO = '00:11:22:33:44:55';
export const PREFS = { app_lang: 'en', target_bdaddr: GLO, auto_offer_done: true };
export const ANSWERS = {
	permissions_state: () => (window.__perm ? { missing: ['android.permission.BLUETOOTH_CONNECT'], blocked: window.__perm === 'blocked' } : { missing: [], blocked: false }),
	request_permissions: true, open_app_settings: true, request_enable_bluetooth: true,
	is_bluetooth_on: () => !window.__btOff, is_mock_location_enabled: () => !window.__mockOff, battery_optimization_ignored: true, dev_options_enabled: true,
	get_last_end: { reason: '', ts: 0 }, clear_last_end: true, alarm_status: { active: [], silenced: false },
	ntrip_status: () => window.__ntripDown || (window.__conn ? { session_on: false } : {}), is_ntrip_connected: false, get_ntrip_cb_count: 0,
	get_log_dir: '/data/log', dlog: null, keep_screen_on: null, demo_session: '', is_conn_thread_alive: false, is_auto_reconnecting: false,
	session_info: () => (window.__conn ? { reconnect_secs: 15 } : null),
	get_bd_list: [{ addr: '00:11:22:33:44:55', name: 'Garmin GLO 2', major_class: -1, spp: true, type: 1 },
		{ addr: '66:55:44:33:22:11', name: 'Second receiver', major_class: -1, spp: true, type: 1 }],
	get_bd_map: { '00:11:22:33:44:55': 'Garmin GLO 2', '66:55:44:33:22:11': 'Second receiver' }, view_clear_trip: null, is_bt_connected: () => window.__conn === true,
	connect: () => {
		window.__conn = true;
		return true;
	},
	disconnect: () => {
		window.__conn = false;
		return true;
	},
	files_list: [], usable_bytes: 5000000000, app_info: { version: '2026.12.201', build: '202612201' }, open_url: true,
	managed_config: {}, geoid_info: null, list_launchable_apps: () => Array.from({ length: 30 }, (_, i) => ({ package: 'org.example.app' + i, label: 'Map app ' + (i + 1) })),
	list_usb_devices: [], list_serial_ports: [], rx_tap_open: true, rx_tap_poll: { reads: [], dropped: 0 }, rx_tap_close: true, nmea_out_status: {},
	view_track: { rows: [] }, view_samples: { rows: [] }, compass_declination: null, settings_args: true, setLiveArgs: true, set_alarms: true,
	set_experimental: true, set_app_lang: true, take_track_import: false, take_ntrip_import: false, share_status: null,
	file_read: () => {
		throw new Error('not_found');
	},
};
const SATS = [];
for (const [sys, n] of [['GP', 9], ['GL', 6], ['GA', 7], ['GB', 8]])
	for (let i = 1; i <= n; i++)
		SATS.push({ sys, prn: i * 3, el: (i * 17) % 85 + 3, az: (i * 67 + n * 30) % 360, cn0: 22 + (i * 7) % 26, used: i % 3 !== 0 });
/** An everyday receiver (a Garmin GLO class one: a fix, no RTK, no model name). */
export const VIEW = { k: 'view', link: 'connected', view: {
	view_v: 1, send: { state: 'sending', age_s: 0.4, live: true, values_live: true, fix_word_live: true, pvt_off: '' },
	mock_line: { kind: 'sent', ago_s: 0.4 }, held_kmh: 0, position_live: true,
	sats: { list: SATS, stale: false, used_prns: [], no_gsv: false }, pos: { marker: [13.7, 100.5] },
	params: { lat: 13.7, lon: 100.5, ANY_fix_quality: 1, n_sats: 9, mock_location_set_accuracy: 2.5, speed_kmh: 12.3, ANY_alt: 4.5,
		ANY_rmc_ts: Date.UTC(2026, 11, 20, 1, 2, 3) },
	track: {}, trip: { distance_m: 2500, session_ms: 65000, moving_ms: 60000, avg_moving_speed: 10, max_speed: 20, ascent_m: 12, descent_m: 3 }, samples: {},
} };

/** Runs body(t) with one browser: t.h the harness, t.check(condition, message), t.open(opts) a page (opts.connected:
 *  a session runs and a view state came; opts.flags: the page flags the answers read), exit code 1 on a failure. */
export async function review(body) {
	const h = await harness({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'] });
	let bad = 0;
	const check = (c, m) => {
		console.log((c ? 'ok: ' : 'FAIL: ') + m);
		if (!c)
			bad++;
		return c;
	};
	const open = async ({ viewport = { width: 360, height: 640 }, prefs = {}, connected = false, flags = {}, lang = 'en' } = {}) => {
		const fl = { ...flags, ...(connected ? { __conn: true } : {}) };
		const p = await h.open({ prefs: { ...PREFS, app_lang: lang, ...prefs }, answers: ANSWERS, viewport, lang: lang === 'en' ? 'en-US' : lang === 'ja' ? 'ja-JP' : lang });
		await p.page.route(/^https:/, (r) => r.abort());
		await p.page.evaluate((f) => Object.assign(window, f), fl);
		await p.page.waitForTimeout(2400); // the 2 s check has seen the flags
		if (connected) {
			await p.send(VIEW);
			await p.page.waitForTimeout(400);
		}
		return p;
	};
	try {
		await body({ h, check, open });
	} catch (e) {
		check(false, 'the check itself threw: ' + (e && e.stack || e));
	}
	await h.close();
	process.exit(bad ? 1 : 0);
}
