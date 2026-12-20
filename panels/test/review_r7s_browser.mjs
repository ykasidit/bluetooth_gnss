// Review round 7 (Sonnet) R7S-4, headless Chromium over a fake bridge (as review_r6s_browser.mjs).
// Run: node test/review_r7s_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

function fail(why) {
	console.error('FAIL: ' + why);
	process.exit(1);
}
const WEB = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const TYPES = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css' };
const srv = http.createServer((q, r) => {
	const u = q.url.split('?')[0];
	const f = path.join(WEB, decodeURIComponent(u));
	if (!f.startsWith(WEB) || !fs.existsSync(f) || fs.statSync(f).isDirectory()) {
		r.writeHead(404);
		r.end();
		return;
	}
	r.writeHead(200, { 'content-type': TYPES[path.extname(f)] || 'application/octet-stream' });
	r.end(fs.readFileSync(f));
});
await new Promise((ok) => srv.listen(0, '127.0.0.1', ok));
const url = `http://127.0.0.1:${srv.address().port}/index.html`;
const b = await chromium.launch({ args: ['--use-gl=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'] });
try {
	const page = await b.newPage({ viewport: { width: 500, height: 900 } });
	await page.addInitScript(() => {
		window.__posted = [];
		window.btgnss = { postMessage: (s) => window.__posted.push(JSON.parse(s)), onmessage: null };
	});
	await page.goto(url);
	await page.waitForFunction(() => window.__posted.some((m) => m.k === 'ready'));
	const send = (o) => page.evaluate((s) => window.btgnssReceive(s), JSON.stringify(o));
	// R7S-4: a download runs (reading the index: no report for seconds on a slow server); a second Download tapped in the
	// instant before the page heard of the first one is answered by the app with an error JOB ("already_running"),
	// which the page takes as the state of THE download: Cancel goes, the bar goes, "Download" is enabled, and the
	// running one cannot be cancelled until its next progress report.
	await send({ k: 'offline_job', job: { phase: 'index' } });
	await send({ k: 'offline_job', job: { phase: 'error', error: 'already_running' } });
	const hidden = await page.evaluate(() => document.getElementById('offcancel').hidden);
	if (hidden)
		fail('a download is running (the app said so) but Cancel is hidden; #offjob: "' + await page.textContent('#offjob') + '"');
	console.log('ok');
} finally {
	await b.close();
	srv.close();
}
