// Review p46 (sonnet) F2: leaving a page while a button's action waits on a Java call must end quietly. The pages'
// buttons run their action as `void pressed(fn)` (ui.js button()), and bridge.callOr / select rethrow the page's
// AbortError, so an action that does not catch it ends as an unhandled rejection that app-log.js writes into the
// trace as "WEB UNCAUGHT AbortError: aborted" - the trace the person sends to the owner. Settings rows use runQuiet
// for this; button() and the page-level flows (Load from a link, Report, Delete, ...) do not.
// Run: node test/review_p46_sonnet_leave_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
let failed = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	failed++;
	process.exitCode = 1;
};
const uncaught = (p) => p.page.evaluate(() => window.__calls.filter((c) => c.method === 'dlog' && /UNCAUGHT|AbortError/.test(String(c.args && c.args.msg))).map((c) => c.args.msg));

try {
	// Settings > Settings file > Load from a link: the person leaves while the link is being fetched
	{
		const p = await h.open({ hash: '#/settingsfile', answers: { settings_fetch: '__never__', settings_fetch_cancel: null, dlog: null, managed_config: null } });
		await p.page.waitForSelector('#settings_link');
		await p.page.click('#settings_link');
		await p.page.waitForSelector('#settings_link_field');
		await p.page.fill('#settings_link_field', 'https://example.org/settings.json');
		await p.page.click('dialog button.main');
		await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'settings_fetch'));
		await p.go('#/');
		await new Promise((r) => setTimeout(r, 800));
		const u = await uncaught(p);
		if (u.length)
			fail('Load from a link, page left while fetching: ' + u.join(' | '));
		await p.close();
	}
	// Log > Report > Open a GitHub issue: the page is left while the app version is asked
	{
		const p = await h.open({ hash: '#/log', answers: { app_info: '__never__', files_list: [], file_read: { b64: '', total: 0 }, dlog: null, get_log_dir: '', usable_bytes: -1 } });
		await p.page.waitForSelector('#logreport');
		await p.page.click('#logreport');
		await p.page.click('#report_github');
		await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'app_info' && true), null, { timeout: 5000 });
		await p.go('#/');
		await new Promise((r) => setTimeout(r, 800));
		const u = await uncaught(p);
		if (u.length)
			fail('Log Report, page left while the version is asked: ' + u.join(' | '));
		await p.close();
	}
	// Choose your receiver > Scan for Bluetooth LE receivers (10 s): the person presses Back during the scan
	{
		const p = await h.open({ hash: '#/picker', prefs: { exp_on: true, exp_ble: true }, answers: { get_bd_list: [], get_bd_map: {}, ble_scan: '__never__', dlog: null } });
		await p.page.waitForSelector('.blescan button.tile');
		await p.page.click('.blescan button.tile');
		await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'ble_scan'));
		await p.go('#/');
		await new Promise((r) => setTimeout(r, 800));
		const u = await uncaught(p);
		if (u.length)
			fail('BLE scan, page left while scanning: ' + u.join(' | '));
		await p.close();
	}
} finally {
	await h.close();
}
if (!failed)
	console.log('ok');
