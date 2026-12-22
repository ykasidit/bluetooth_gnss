// Shared by the review_final5_opus_*_browser.mjs checks (final review round 5, reviewer Opus): the fake Java answers of
// a phone that is set up, a connected view state, the ok / fail lines and the exit code.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './page_harness.mjs';

export const PHONE = { width: 360, height: 640 };
export const PREFS = { use_ntrip: true, disable_ntrip: false, ntrip_host: 'caster.example', ntrip_port: '2101', ntrip_mountpoint: 'MA' };
export const ANSWERS = {
	permissions_state: { missing: [], blocked: false }, is_bluetooth_on: true, is_mock_location_enabled: true, battery_optimization_ignored: true,
	get_last_end: { reason: '', ts: 0 }, alarm_status: { active: [], silenced: false }, ntrip_status: {}, get_log_dir: '/data/log', clear_last_end: true,
	dlog: null, keep_screen_on: null, session_info: false, demo_session: '', is_conn_thread_alive: false, is_auto_reconnecting: false, is_bt_connected: true,
	get_bd_list: [], get_bd_map: {}, settings_args: true, set_app_lang: 0, set_experimental: 0, files_list: [], take_track_import: false,
	take_ntrip_import: false, is_ntrip_connected: false, get_ntrip_cb_count: 0, managed_config: {}, list_launchable_apps: [], list_usb_devices: [],
	geoid_info: null, setLiveArgs: true, set_alarms: true, usable_bytes: 5e9, get_mountpoint_list: 0, view_track: { rows: [] },
};
export const VIEW = { k: 'view', link: 'connected', view: { view_v: 1,
	send: { state: 'sending', age_s: 0, live: true, values_live: true, fix_word_live: true, pvt_off: '' },
	mock_line: { kind: 'sent', ago_s: 0, expired: false, held: false }, held_kmh: 0, position_live: true,
	sats: { list: [{ sys: 'GP', prn: 5, el: 40, az: 120, cn0: 42, used: true }, { sys: 'GL', prn: 65, el: 70, az: 20, cn0: 32, used: true }], stale: false, used_prns: [], no_gsv: false },
	pos: { marker: [35.68, 139.76], antenna: [35.68, 139.76], by_sys: {} },
	params: { lat: 35.68, lon: 139.76, ANY_fix_quality: 1, mock_location_set_ts: 1766200000000, n_sats: 9 },
	track: { n: 0, segments: 0, last: null }, trip: { distance_m: 2500, session_ms: 65000, moving_ms: 60000 }, samples: { n: 0, last: null } } };

/** Runs body(t) with one browser: t.h the harness, t.check(condition, message), exit code 1 on any failure. */
export async function review(body) {
	const h = await harness({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'] });
	let bad = 0;
	const check = (c, m) => {
		console.log((c ? 'ok: ' : 'FAIL: ') + m);
		if (!c)
			bad++;
		return c;
	};
	try {
		await body({ h, check });
	} catch (e) {
		check(false, 'the check itself threw: ' + (e && e.stack || e));
	}
	await h.close();
	process.exit(bad ? 1 : 0);
}

/** What a finger meets at the middle of the first element of sel: { w, h, hit: that element (or a child) is on top }. */
export const under = (p, sel) => p.page.evaluate((s) => {
	const e = document.querySelector(s);
	if (!e)
		return null;
	const b = e.getBoundingClientRect();
	const t = document.elementFromPoint(b.left + b.width / 2, b.top + b.height / 2);
	return { w: Math.round(b.width), h: Math.round(b.height), hit: !!t && (t === e || e.contains(t)), by: t ? t.id || t.className || t.tagName : 'nothing' };
}, sel);

/** WCAG contrast of an element's text (or of the css colour given) on the nearest solid background behind it. */
export const contrast = (p, sel, colour = null) => p.page.evaluate(([s, c]) => {
	const e = document.querySelector(s);
	if (!e)
		return -1;
	const rgb = (x) => {
		const d = document.createElement('canvas').getContext('2d');
		d.fillStyle = x;
		d.fillRect(0, 0, 1, 1);
		return [...d.getImageData(0, 0, 1, 1).data];
	};
	const lum = (v) => {
		const f = v.slice(0, 3).map((x) => (x / 255 <= 0.03928 ? x / 255 / 12.92 : ((x / 255 + 0.055) / 1.055) ** 2.4));
		return 0.2126 * f[0] + 0.7152 * f[1] + 0.0722 * f[2];
	};
	let n = e;
	while (n.parentElement && rgb(getComputedStyle(n).backgroundColor)[3] < 250)
		n = n.parentElement;
	const a = lum(rgb(c || getComputedStyle(e).color)), b = lum(rgb(getComputedStyle(n).backgroundColor));
	return Math.round((Math.max(a, b) + 0.05) / (Math.min(a, b) + 0.05) * 10) / 10;
}, [sel, colour]);
