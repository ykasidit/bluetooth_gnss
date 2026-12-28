// Final review round 1 (reviewer Fable), F6: with Japanese chosen (Settings > Look and language > Language; WP10: every text the
// person sees goes through tr(), keyed by the English) the main screen keeps English where app.js / index.html (the
// first beta drawing) write literals: the link line "Not connected" until the first view state (so for the whole
// idle screen), the Fix tile's value ("Autonomous": the Dart tile showed fixQualityText through tr(), 単独測位 is in
// strings-ja.js), the map style button "Map: Streets", every line of the Offline maps section, and the spoken
// names of the sky plot and the signal bars. Each check failed on 0a7b45d.
// Run: node test/review_final1_fable_ja_browser.mjs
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
const base = {
	permissions_state: { missing: [], blocked: false }, is_bluetooth_on: true, is_mock_location_enabled: true, battery_optimization_ignored: true,
	get_last_end: { reason: '', ts: 0 }, alarm_status: { active: [], silenced: false }, ntrip_status: {}, get_log_dir: '/data/log', clear_last_end: true,
	dlog: null, keep_screen_on: null, session_info: null, demo_session: '', is_conn_thread_alive: false, is_auto_reconnecting: false,
	get_bd_list: [{ addr: GLO, name: 'Garmin GLO 2', major_class: -1, spp: true, type: 1 }], get_bd_map: { [GLO]: 'Garmin GLO 2' },
};
const english = (t) => /^[\x20-\x7e]+$/.test(t) && /[A-Za-z]{3}/.test(t);
const check = (what, text, isBad) => {
	if (isBad)
		fail(`F6 (ja): ${what} is English: ${JSON.stringify(text)}`);
	else
		ok(`F6 (ja): ${what}`);
};

try {
	// the idle screen: no view state has come yet
	{
		const p = await h.open({ prefs: { target_bdaddr: GLO, app_lang: 'ja' }, answers: { ...base, is_bt_connected: false } });
		await p.page.waitForFunction(() => document.getElementById('connect').textContent.includes('Garmin GLO 2'), null, { timeout: 8000 });
		const link = (await p.text('#link')).trim();
		check('the link line under the title on the idle screen', link, link === 'Not connected');
		const style = (await p.text('#style')).trim();
		check('the map style button', style, english(style));
		const off = await p.page.evaluate(() => {
			const r = [];
			const w = document.createTreeWalker(document.getElementById('offline'), NodeFilter.SHOW_TEXT);
			for (let n = w.nextNode(); n; n = w.nextNode()) {
				const e = n.parentElement;
				const t = (n.textContent || '').trim();
				if (e && e.offsetParent && e.tagName !== 'OPTION' && t.length > 3)
					r.push(t);
			}
			return r;
		});
		const offEn = off.filter(english);
		check('the Offline maps section', offEn.map((t) => t.slice(0, 40)), offEn.length > 0);
		// the area is chosen on the full-screen map: its Offline maps panel, with a saved map and a running download
		await p.page.click('#offopen');
		await p.page.waitForSelector('#fmoff:not([hidden])', { timeout: 8000 });
		await p.send({ k: 'offline', files: [{ id: 2, tile_type: 2, min_zoom: 0, max_zoom: 9, bytes: 123456 }], broken: [], running: false, seq: 1 });
		await p.send({ k: 'offline_job', job: { phase: 'tiles', done: 1024, total: 4096, n: 1 } });
		await p.send({ k: 'offline_job', job: { phase: 'error', error: 'already_running' } });
		const panel = await p.page.evaluate(() => {
			const r = [];
			const w = document.createTreeWalker(document.getElementById('fmoff'), NodeFilter.SHOW_TEXT);
			for (let n = w.nextNode(); n; n = w.nextNode()) {
				const e = n.parentElement;
				const t = (n.textContent || '').trim();
				if (e && e.offsetParent && e.tagName !== 'OPTION' && t.length > 3)
					r.push(t);
			}
			for (const e of document.querySelectorAll('#fmoff [aria-label], #fmoffbtn'))
				r.push(e.getAttribute('aria-label') || '');
			return r;
		});
		const panelEn = panel.filter((t) => english(t) && t !== 'https://example.org/map.pmtiles');
		check('the full map\'s Offline maps panel', panelEn.map((t) => t.slice(0, 40)), panelEn.length > 0 || panel.length < 8);
		await p.close();
	}
	// the connected screen
	{
		const p = await h.open({ prefs: { target_bdaddr: GLO, app_lang: 'ja' }, answers: { ...base, is_bt_connected: true } });
		await p.page.waitForSelector('#status', { state: 'visible', timeout: 8000 });
		await p.send({ k: 'view', link: 'connected', view: { view_v: 1, send: { state: 'sending', age_s: 0, live: true, values_live: true, fix_word_live: true, pvt_off: '' },
			mock_line: { kind: 'sent', age_s: 0 }, held_kmh: 0, position_live: true,
			sats: { list: [{ sys: 'GP', prn: 2, el: 40, az: 120, cn0: 41, used: true, sigs: [] }], stale: false, used_prns: [], no_gsv: false }, pos: { marker: [13, 100] },
			params: { lat: 13, lon: 100, ANY_fix_quality: 1, n_sats: 9, speed_kmh: 10 }, track: {}, trip: {}, samples: {} } });
		await p.page.waitForFunction(() => document.querySelectorAll('#glance .tile').length > 0 && document.querySelectorAll('#bars .bar').length > 0, null, { timeout: 8000 });
		const fix = (await p.page.locator('#glance .tile').first().locator('.tv').textContent() || '').trim();
		check('the Fix tile ("Autonomous" is 単独測位 in strings-ja.js)', fix, fix !== '単独測位');
		const sky = await p.page.locator('#sky').getAttribute('aria-label') || '';
		check('the sky plot\'s spoken name', sky, english(sky));
		const bar = await p.page.locator('#bars .bar').first().getAttribute('aria-label') || '';
		check('a signal bar\'s spoken name', bar, /\bused\b|\bsignal\b/.test(bar));
		const bars = await p.page.locator('#bars').getAttribute('aria-label') || '';
		check('the signal bars\' spoken name', bars, english(bars));
		await p.close();
	}
} catch (e) {
	fail('the check itself failed: ' + (e && e.stack || e));
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
