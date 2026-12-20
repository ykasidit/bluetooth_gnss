// Review round 8 (Opus) R8-W1, R8-W2: the R7S-4 "A download is already running." note, headless Chromium over a fake
// bridge (as review_r7s_browser.mjs). W1: the note is never taken away when that download ends, so with no receiver
// connected it says a download runs while none does. W2: with a receiver connected the next view (up to 20 a second)
// clears it at once (render's "an earlier could not start is over"), so the person who tapped never sees it.
// Run: node test/review_r8opus_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const fails = [];
function fail(why) {
	console.error('FAIL: ' + why);
	fails.push(why);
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
const view = {
	view_v: 1,
	send: { state: 'sending', age_s: 0.4, live: true, values_live: true, fix_word_live: true, pvt_off: '' },
	mock_line: { kind: 'sent', ago_s: 0.4, expired: false, held: false }, held_kmh: 0, position_live: true,
	sats: { list: [], stale: false, used_prns: [], no_gsv: false },
	pos: { marker: [13.7563, 100.5018], antenna: [13.7563, 100.5018], by_sys: {} },
	params: { lat: 13.7563, lon: 100.5018 },
	track: { n: 1, segments: 1, last: null }, trip: { distance_m: 0 }, samples: { n: 1 },
};
const b = await chromium.launch({ args: ['--use-gl=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'] });
try {
	const open = async () => {
		const page = await b.newPage({ viewport: { width: 500, height: 900 } });
		await page.addInitScript(() => {
			window.__posted = [];
			window.btgnss = { postMessage: (s) => window.__posted.push(JSON.parse(s)), onmessage: null };
		});
		await page.goto(url);
		await page.waitForFunction(() => window.__posted.some((m) => m.k === 'ready'));
		return page;
	};
	const note = (page) => page.$eval('#note', (e) => (e.hidden ? '' : e.textContent));

	// W1: no receiver connected; a download runs, a second tap is refused, the download ends
	{
		const page = await open();
		const send = (o) => page.evaluate((s) => window.btgnssReceive(s), JSON.stringify(o));
		await send({ k: 'offline_job', job: { phase: 'tiles', done: 1, total: 4, n: 1 } });
		await send({ k: 'offline_job', job: { phase: 'error', error: 'already_running' } });
		await send({ k: 'offline', files: [{ id: 1, bytes: 9000, tile_type: 2, min_zoom: 5, max_zoom: 9 }], broken: [],
			running: false, seq: 1, job: { phase: 'done', done: 4, total: 4, tiles: 2, n: 1 } });
		const t = await note(page);
		if (t.includes('already running'))
			fail('R8-W1: the download ended (#offjob "' + await page.textContent('#offjob') + '") but the note still says "' + t + '"');
		await page.close();
	}
	// W2: a receiver is connected (views arrive); the refusal's note is wiped by the next view
	{
		const page = await open();
		const send = (o) => page.evaluate((s) => window.btgnssReceive(s), JSON.stringify(o));
		await send({ k: 'view', link: 'connected', view });
		await send({ k: 'offline_job', job: { phase: 'tiles', done: 1, total: 4, n: 1 } });
		await send({ k: 'offline_job', job: { phase: 'error', error: 'already_running' } });
		await send({ k: 'view', link: 'connected', view }); // the next state, 50 ms later
		const t = await note(page);
		if (!t.includes('already running'))
			fail('R8-W2: the refusal\'s note was cleared by the next view 50 ms later; #note "' + t + '"');
		await page.close();
	}
	if (fails.length === 0)
		console.log('ok');
} finally {
	await b.close();
	srv.close();
}
process.exit(fails.length ? 1 : 0);
