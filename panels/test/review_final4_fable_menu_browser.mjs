// Final review round 4 (reviewer Fable) F2: the menu has lost the main screen's sections. The Dart drawer
// (lib/home.dart _sections, owner's navigation decision: "the drawer jumps to them with Scrollable.ensureVisible")
// listed Status, Position, Signal levels, Sky view, Trip, Map and Corrections (NTRIP) above the tools, enabled while
// connected, and a tap scrolled the main screen to that section. The web menu (nav.js buildMenu) has "Main screen"
// and the pages only; router-logic.js still exports SECTIONS "the drawer jumps to them" and nothing reads it. The
// connected main screen is one column of about 3400 px on a 360 x 640 phone (over 10000 px at text size 1.5): to
// read the Corrections section or the Trip a person now drags through every row above it, where one tap did it.
// The check: connected, the menu names each section, and a tap on "Corrections (NTRIP)" (then "Trip") closes the
// menu and brings that section into view.
// Run: node test/review_final4_fable_menu_browser.mjs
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
	sats: { list: [{ sys: 'GP', prn: 5, el: 40, az: 120, cn0: 42, used: true }], stale: false, used_prns: [], no_gsv: false },
	pos: { marker: [35.68, 139.76], antenna: [35.68, 139.76], by_sys: {} },
	params: { lat: 35.68, lon: 139.76, ANY_fix_quality: 1, mock_location_set_ts: 1766200000000, n_sats: 9 },
	track: { n: 0, segments: 0, last: null }, trip: { distance_m: 2500, session_ms: 65000, moving_ms: 60000 }, samples: { n: 0, last: null } } };
// the Dart drawer's section rows (lib/home.dart _sections) and where each is on the web main screen
const SECTIONS = [['Status', '状態', 'status'], ['Position', '位置', 'position'], ['Signal levels', '信号レベル', 'sats'], ['Sky view', 'スカイビュー', 'sats'],
	['Trip', 'トリップ', 'tripsec'], ['Map', '地図', 'mapsec'], ['Corrections (NTRIP)', '補正情報 (NTRIP)', 'corrections']];

/** Whether #id's top is inside the window. */
const inView = (p, id) => p.page.evaluate((x) => {
	const b = document.getElementById(x).getBoundingClientRect();
	return b.height > 0 && b.top >= -2 && b.top < window.innerHeight;
}, id);

const h = await harness();
try {
	for (const lang of ['en', 'ja']) {
		const p = await h.open({ prefs: { app_lang: lang, source: 'bt', target_bdaddr: GLO }, answers, viewport: { width: 360, height: 640 }, lang: lang === 'ja' ? 'ja-JP' : 'en-US' });
		await p.page.waitForSelector('#status', { state: 'visible', timeout: 10000 });
		await p.send(VIEW);
		await p.page.waitForTimeout(2500); // the Corrections card's first poll
		const tall = await p.page.evaluate(() => document.documentElement.scrollHeight);
		if (tall < 2000 || await inView(p, 'corrections'))
			fail(`${lang}: premise: the connected screen is ${tall} px, Corrections already in view`);
		await p.page.click('#menubtn');
		const rows = await p.page.$$eval('#menu a, #menu button', (l) => l.map((a) => (a.textContent || '').trim()));
		const missing = SECTIONS.map((s) => s[lang === 'ja' ? 1 : 0]).filter((t) => !rows.includes(t));
		if (missing.length) {
			fail(`${lang}: F2: the menu has no row for the main screen's sections: ${missing.join(', ')} (it has: ${rows.join(', ')})`);
			await p.close();
			continue;
		}
		for (const [en, ja, id] of [SECTIONS[6], SECTIONS[4]]) {
			if (await p.page.evaluate(() => document.getElementById('menu').hidden))
				await p.page.click('#menubtn');
			await p.page.locator('#menu a, #menu button', { hasText: lang === 'ja' ? ja : en }).first().click();
			await p.page.waitForTimeout(800);
			if (!(await p.page.evaluate(() => document.getElementById('menu').hidden)))
				fail(`${lang}: F2: the menu stays open after "${en}"`);
			else if (!(await inView(p, id)))
				fail(`${lang}: F2: a tap on "${en}" does not bring that section into view`);
			else
				ok(`${lang}: "${en}" jumps to its section`);
		}
		await p.close();
	}
} finally {
	await h.close();
}
process.exit(bad ? 1 : 0);
