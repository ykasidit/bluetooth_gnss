// Final review round 4 (reviewer Fable) F3: at Android's text size 1.5 on a 360 px phone two Settings buttons do not
// wrap and push the page wider than the screen (the whole page then scrolls sideways and every row's switch moves
// off the right edge): "Turn off all experimental features" (Settings > Experimental features, English and
// Japanese) and "Reset all position offsets" in Japanese (Settings > Advanced). A button in a `.row` is
// `flex: 0 0 auto` (index.html), so it keeps its one-line width. The rule the Dart screen was held to (R13-A): a
// heading, title or button wraps, it is never cut and never wider than the screen, checked at 360 x 640 and text
// 1.0 / 1.5 in both languages.
// The WebView applies the system font scale as its text zoom (MainActivity sets none): every font size times 1.5,
// the layout's px unchanged. The check does the same to the laid-out page: each element's computed font size x 1.5.
// At text 1.0 both pages fit (premise).
// Run: node test/review_final4_fable_textsize_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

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
	get_bd_list: [], get_bd_map: {}, settings_args: true, set_app_lang: 0, set_experimental: 0, files_list: [], take_track_import: false,
	take_ntrip_import: false, is_ntrip_connected: false, get_ntrip_cb_count: 0, managed_config: {}, list_launchable_apps: [], list_usb_devices: [],
	geoid_info: null, setLiveArgs: true, set_alarms: true,
};
const WIDTH = 360;

/** The page's width and its widest visible elements after every font size was multiplied by zoom. */
const measure = (p, zoom) => p.page.evaluate((z) => {
	for (const d of document.querySelectorAll('#page details'))
		/** @type {HTMLDetailsElement} */ (d).open = true;
	const all = [...document.querySelectorAll('body *')].filter((e) => e instanceof HTMLElement);
	const sizes = all.map((e) => parseFloat(getComputedStyle(e).fontSize));
	all.forEach((e, i) => {
		/** @type {HTMLElement} */ (e).style.fontSize = (sizes[i] * z) + 'px';
	});
	const wide = [];
	for (const e of all) {
		const b = e.getBoundingClientRect();
		if (b.width > 0 && b.height > 0 && b.right > window.innerWidth + 1 && e.tagName === 'BUTTON')
			wide.push(`"${(e.textContent || '').trim()}" ends at ${Math.round(b.right)} px`);
	}
	return { page: document.documentElement.scrollWidth, wide };
}, zoom);

const h = await harness();
try {
	for (const lang of ['en', 'ja'])
		for (const hash of ['#/settings/experimental', '#/settings']) {
			const res = {};
			for (const zoom of [1, 1.5]) {
				const p = await h.open({ prefs: { app_lang: lang }, answers, viewport: { width: WIDTH, height: 640 }, lang: lang === 'ja' ? 'ja-JP' : 'en-US', hash });
				await p.page.waitForSelector('#page .row', { timeout: 10000 });
				await p.page.waitForTimeout(400);
				res[zoom] = await measure(p, zoom);
				await p.close();
			}
			const where = `${lang} ${hash}`;
			if (res[1].page > WIDTH + 1)
				fail(`${where}: premise: at text 1.0 the page is already ${res[1].page} px wide`);
			else if (res[1.5].page > WIDTH + 1)
				fail(`${where}: F3: at text 1.5 the page is ${res[1.5].page} px wide on a ${WIDTH} px screen: ${res[1.5].wide.join('; ')}`);
			else
				ok(`${where}: fits ${WIDTH} px at text 1.0 and 1.5`);
		}
} finally {
	await h.close();
}
process.exit(bad ? 1 : 0);
