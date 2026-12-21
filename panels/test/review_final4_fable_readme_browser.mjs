// Final review round 4 (reviewer Fable) F5: README's troubleshooting sends the person to "the menu > Mock location
// setup" and the menu has no such row. The Dart drawer's row was "Mock location setup" (lib/home.dart; the page it
// opened was headed "Let Android use your receiver"); the web menu takes each page's heading as its row (nav.js
// buildMenu: tr(p.title)), so the row now reads "Let Android use your receiver" (Japanese: the heading's words) and
// the Help page's own button still says "Mock location setup". A person who follows README, or who used the
// Flutter app, looks for a row that is not there. The check reads the rows README names after "menu >" / "Menu >"
// and looks for each in the menu.
// Run: node test/review_final4_fable_readme_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import fs from 'node:fs';
import path from 'node:path';
import { harness, WEB } from './support/page_harness.mjs';

let bad = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	bad++;
};
const ok = (m) => console.log('ok: ' + m);
const readme = fs.readFileSync(path.join(WEB, '..', 'README.md'), 'utf8');
// "menu > Mock location setup)", "Menu > **Full-screen map**", "Menu > **Log** > Report"
const named = [...readme.matchAll(/\bmenu > (?:\*\*([^*]+)\*\*|([A-Z][A-Za-z-]*(?: [a-z-]+)*))/gi)].map((m) => (m[1] || m[2]).trim());
if (named.length < 3 || !named.includes('Mock location setup'))
	fail(`premise: README names these menu rows: ${named.join(', ')}`);

const answers = {
	permissions_state: { missing: [], blocked: false }, is_bluetooth_on: true, is_mock_location_enabled: true, battery_optimization_ignored: true,
	get_last_end: { reason: '', ts: 0 }, alarm_status: { active: [], silenced: false }, ntrip_status: {}, get_log_dir: '/data/log', clear_last_end: true,
	dlog: null, keep_screen_on: null, session_info: false, demo_session: '', is_conn_thread_alive: false, is_auto_reconnecting: false, is_bt_connected: false,
	get_bd_list: [], get_bd_map: {}, settings_args: true, set_app_lang: 0, set_experimental: 0, files_list: [], take_track_import: false,
	take_ntrip_import: false, is_ntrip_connected: false, get_ntrip_cb_count: 0, managed_config: {}, list_launchable_apps: [],
};
const h = await harness();
try {
	const p = await h.open({ prefs: { app_lang: 'en' }, answers });
	if (await p.page.isVisible('#menubtn')) // a wide screen has the menu beside the page
		await p.page.click('#menubtn');
	const rows = await p.page.$$eval('#menu a, #menu button', (l) => l.map((a) => (a.textContent || '').trim()));
	if (rows.length < 8)
		fail(`premise: the menu has ${rows.length} rows`);
	for (const n of [...new Set(named)])
		if (rows.includes(n))
			ok(`the menu has README's "${n}"`);
		else
			fail(`F5: README says "menu > ${n}" and the menu has no row of that name (rows: ${rows.join(', ')})`);
	await p.close();
} finally {
	await h.close();
}
process.exit(bad ? 1 : 0);
