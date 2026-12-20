// Final review round 2 (reviewer Fable): the web screen on an Android System WebView older than the page needs.
//   F3  The page calls AbortSignal.throwIfAborted() on its start paths (main-connect.js start(), app.js mapRun,
//       nav.js, main-view.js; Chromium 100, March 2022). minSdk is 26: Android 8 - 11 tablets and car head units
//       whose WebView is not updated through a store (the app's largest user group is tablets used for car
//       navigation) run Chromium 58 - 99. There the first check never runs: the screen stays on "Loading
//       status..." for good under a map that is built again and again, with no word why and nothing in the app
//       that says what to update. The Flutter build did not depend on the WebView at all, so for these people
//       the update turns a working app into a blank one. Nothing in index.html / MainActivity checks the
//       WebView (no classic-script feature test, no WebViewCompat.getCurrentWebViewPackage() version check).
// The check: with that one method missing (as on Chromium 99) the page must either work (the Setup list or
// the Connect button shows) or say that the phone's WebView must be updated. Fails on 1b73e9e.
// Run: node test/review_final2_fable_webview_browser.mjs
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
	is_bt_connected: false, settings_args: true, set_app_lang: 0, set_experimental: 0, take_track_import: false, take_ntrip_import: false, files_list: [],
};

try {
	const p = await h.open({ prefs: { target_bdaddr: GLO }, answers });
	// premise: on a current WebView the idle card comes up
	await p.page.waitForSelector('#connect', { state: 'visible', timeout: 8000 });
	// the same page on Chromium 99: AbortSignal has no throwIfAborted
	await p.page.addInitScript(() => {
		delete AbortSignal.prototype.throwIfAborted;
	});
	await p.page.reload();
	await p.page.waitForFunction(() => /** @type {any} */ (window).__posted.some((m) => m.k === 'ready'), null, { timeout: 8000 }).catch(() => undefined);
	await p.page.waitForTimeout(6000); // three checks
	const s = await p.page.evaluate(() => {
		const shown = (id) => {
			const e = document.getElementById(id);
			return !!e && e.getClientRects().length > 0;
		};
		return { connect: shown('connect'), checklist: shown('checklist'), loading: shown('loading'), text: document.body.innerText };
	});
	const works = s.connect || s.checklist;
	const says = /WebView/i.test(s.text);
	if (!works && !says)
		fail(`F3: on a WebView without AbortSignal.throwIfAborted (Chromium < 100) the screen ${s.loading ? 'stays on "Loading status..."' : 'shows no Connect button and no Setup list'} and nowhere says the WebView must be updated; page errors: ${p.errors.filter((e) => /throwIfAborted/.test(e)).slice(0, 1).join('')}`);
	else
		ok(works ? 'F3: the page works without AbortSignal.throwIfAborted' : 'F3: the page says the WebView must be updated');
	await p.close();
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
