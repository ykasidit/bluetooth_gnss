// prefs.js: a stored change reaches the watchers once. Java echoes the page's own prefs_set on the settings channel;
// that echo is dropped (setPref tells the watchers itself), a change Java made is still heard (FR1 unverified note c).
// Run: node test/prefs_echo_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
let bad = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	bad++;
};
try {
	const p = await h.open({ prefs: {}, answers: { get_log_dir: '/data/log', settings_args: true } });
	await p.page.evaluate(async () => {
		const P = await import('./prefs.js');
		window.__heard = [];
		P.watchPrefs((k, v) => window.__heard.push([k, v]));
		await P.setPref('fr1_echo', 3);
	});
	await p.event('settings', { key: 'fr1_echo', value: 3 }); // Java's echo of the write above
	await p.event('settings', { key: 'fr1_echo', value: 4 }); // a change Java made (an import)
	await p.event('settings', { key: 'fr1_echo', value: 3 }); // the same value again from Java: no echo left, heard
	const heard = await p.page.evaluate(() => window.__heard);
	if (JSON.stringify(heard) !== JSON.stringify([['fr1_echo', 3], ['fr1_echo', 4], ['fr1_echo', 3]]))
		fail(`watchers heard ${JSON.stringify(heard)}`);
	else
		console.log('ok: a stored change is heard once, its echo dropped, Java\'s own changes heard');
	const v = await p.page.evaluate(async () => (await import('./prefs.js')).pref('fr1_echo'));
	if (v !== 3)
		fail(`cache holds ${v}`);
	if (p.errors.length)
		fail('page errors: ' + p.errors.join(' | '));
	await p.close();
} catch (e) {
	fail('the check itself failed: ' + (e && e.stack || e));
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
