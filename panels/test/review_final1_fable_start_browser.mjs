// Final review round 1 (reviewer Fable), F7: when the page cannot read the stored settings at its start (prefs_all
// unanswered: today every start on a phone, finding F1; after that fix any start where the one call fails), nav.js
// says "the defaults apply" and runs the start steps of app-start.js on an empty settings cache. Those steps WRITE:
// ensureProfiles() sees no `ntrip_profiles` and stores a new one-profile list made from the defaults over the
// stored list (every saved caster, user and password gone), followSettings() gives Java the default connect
// settings (settings_args: Tasker / tile / boot starts then run with them) and set_experimental says every
// experimental feature is off. A start that could not read the settings must store and push nothing made from
// defaults. The fake Java here never answers prefs_all and answers everything else; the page's own CALL_MS (20 s)
// passes first, so this check takes about half a minute. Failed on 0a7b45d.
// Run: node test/review_final1_fable_start_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { createRequire } from 'node:module';
import { WEB } from './support/page_harness.mjs';
const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const TYPES = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.json': 'application/json' };
const srv = http.createServer((q, r) => {
	const f = path.join(WEB, decodeURIComponent(q.url.split('?')[0].split('#')[0]));
	if (!f.startsWith(WEB) || !fs.existsSync(f) || fs.statSync(f).isDirectory()) {
		r.writeHead(404);
		r.end();
		return;
	}
	r.writeHead(200, { 'content-type': TYPES[path.extname(f)] || 'application/octet-stream' });
	r.end(fs.readFileSync(f));
});
await new Promise((ok) => srv.listen(0, '127.0.0.1', ok));
const browser = await chromium.launch();
let bad = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	bad++;
};
try {
	const page = await (await browser.newContext({ viewport: { width: 412, height: 900 } })).newPage();
	await page.addInitScript(() => {
		window.__calls = [];
		window.btgnss = {
			onmessage: null,
			postMessage: (s) => {
				const m = JSON.parse(s);
				if (m.k !== 'call')
					return;
				window.__calls.push({ method: m.method, key: m.args && m.args.key });
				if (m.method === 'prefs_all')
					return; // the one call that is not answered
				const value = m.method === 'prefs_set' || m.method === 'settings_args' ? true : m.method === 'get_log_dir' ? '/data/log' : null;
				setTimeout(() => window.btgnss.onmessage({ data: JSON.stringify({ k: 'answer', id: m.id, ok: true, value }) }), 2);
			},
		};
	});
	await page.goto(`http://127.0.0.1:${srv.address().port}/index.html`);
	await page.waitForFunction(() => document.documentElement.dataset.navStarted === '1', null, { timeout: 60000 }); // after CALL_MS
	await page.waitForTimeout(3000); // followSettings and the pushes run after the start steps
	const calls = await page.evaluate(() => window.__calls);
	if (!calls.some((c) => c.method === 'prefs_all'))
		fail('premise: the page did not ask for its settings');
	const wrote = calls.filter((c) => c.method === 'prefs_set').map((c) => c.key);
	if (wrote.length)
		fail(`F7: the settings were not read, and the start stored ${wrote.length} settings made from defaults over what is stored: ${wrote.join(', ')}`);
	else
		console.log('ok: F7: nothing stored by a start that could not read the settings');
	const pushed = calls.filter((c) => c.method === 'settings_args' || c.method === 'set_experimental').map((c) => c.method);
	if (pushed.length)
		fail(`F7: the settings were not read, and the start gave Java the defaults as the person's settings: ${[...new Set(pushed)].join(', ')}`);
	else
		console.log('ok: F7: nothing pushed to Java by a start that could not read the settings');
} catch (e) {
	fail('the check itself failed: ' + (e && e.stack || e));
} finally {
	await browser.close();
	srv.close();
}
process.exitCode = bad ? 1 : 0;
