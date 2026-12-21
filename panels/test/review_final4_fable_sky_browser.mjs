// Final review round 4 (reviewer Fable) F1: the Sky view's plot is never shown. index.html carries `<svg id="sky"
// ... hidden>` and main-view.js renderSky shows it with `sky.hidden = !placed`. `hidden` is an IDL attribute of
// HTMLElement only: on an SVG element the assignment makes a plain JS property and leaves the content attribute,
// so `[hidden] { display: none !important }` keeps the plot away for good. A person with a receiver that sends GSV
// (elevation and azimuth for every satellite) gets the "Sky view" heading, the North up button and nothing under
// them; the Dart screen drew the plot there (lib/connect_screen_connected.dart SkySection). The satellites are
// placed in the hidden SVG (its aria-label even says "N satellites placed"), which is why the checks that read
// only the label pass.
// Run: node test/review_final4_fable_sky_browser.mjs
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
	dlog: null, keep_screen_on: null, session_info: false, demo_session: '', is_conn_thread_alive: false, is_auto_reconnecting: false, is_bt_connected: true,
	get_bd_list: [{ addr: GLO, name: 'Garmin GLO 2', major_class: -1, spp: true, type: 1 }], get_bd_map: { [GLO]: 'Garmin GLO 2' },
	settings_args: true, set_app_lang: 0, set_experimental: 0, files_list: [], take_track_import: false, take_ntrip_import: false,
	is_ntrip_connected: false, get_ntrip_cb_count: 0, managed_config: {}, list_launchable_apps: [],
};
const VIEW = { k: 'view', link: 'connected', view: { view_v: 1,
	send: { state: 'sending', age_s: 0, live: true, values_live: true, fix_word_live: true, pvt_off: '' },
	mock_line: { kind: 'sent', ago_s: 0, expired: false, held: false }, held_kmh: 0, position_live: true,
	sats: { list: [{ sys: 'GP', prn: 5, el: 40, az: 120, cn0: 42, used: true }, { sys: 'GP', prn: 12, el: 70, az: 300, cn0: 38, used: true },
		{ sys: 'GL', prn: 70, el: 20, az: 20, cn0: 30, used: false }], stale: false, used_prns: [], no_gsv: false },
	pos: { marker: [35.68, 139.76], antenna: [35.68, 139.76], by_sys: {} },
	params: { lat: 35.68, lon: 139.76, ANY_fix_quality: 1, mock_location_set_ts: 1766200000000, n_sats: 9 },
	track: { n: 0, segments: 0, last: null }, trip: {}, samples: { n: 0, last: null } } };

const h = await harness();
try {
	for (const [lang, viewport] of [['en', { width: 360, height: 640 }], ['ja', { width: 1280, height: 720 }]]) {
		const where = `${lang} ${viewport.width}x${viewport.height}`;
		const p = await h.open({ prefs: { app_lang: lang, source: 'bt', target_bdaddr: GLO }, answers, viewport, lang: lang === 'ja' ? 'ja-JP' : 'en-US' });
		await p.page.waitForSelector('#sats', { state: 'visible', timeout: 10000 });
		await p.send(VIEW);
		await p.page.waitForFunction(() => document.querySelectorAll('#satg g').length === 3, null, { timeout: 5000 });
		const r = await p.page.evaluate(() => {
			const sky = document.getElementById('sky');
			const b = sky.getBoundingClientRect();
			return { label: sky.getAttribute('aria-label'), msg: document.getElementById('skymsg').textContent, bars: document.querySelectorAll('#bars .bar').length,
				w: Math.round(b.width), h: Math.round(b.height), display: getComputedStyle(sky).display };
		});
		// premises: the section is up, the satellites are placed, nothing says they are not
		if (r.bars !== 3 || r.msg !== '' || !/3/.test(r.label || ''))
			fail(`${where}: premise: bars ${r.bars}, message "${r.msg}", plot label "${r.label}"`);
		else if (r.w < 100 || r.h < 100)
			fail(`${where}: F1: three satellites with elevation and azimuth are placed ("${r.label}") but the sky plot is not on screen: ${r.w} x ${r.h} px, display ${r.display}`);
		else
			ok(`${where}: the sky plot is shown (${r.w} x ${r.h} px)`);
		await p.close();
	}
} finally {
	await h.close();
}
process.exit(bad ? 1 : 0);
