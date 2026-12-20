// Review round 10 (Sonnet) R10S-2: the offline plan line ("Zoom a to b, at most N tiles") and the Download button's
// enabled state are recomputed only inside render() (a view message) and renderOffline(). The map's own moveend
// does not call renderPlan, and the app sends a view message only when the view version moved (no receiver: never).
// So with no receiver connected - the normal case when saving a map before a trip - panning or zooming the map
// leaves the plan line and the button as they were at the last list message.
// Run: node test/review_r10s_browser.mjs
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
const b = await chromium.launch({ args: ['--use-gl=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'] });
try {
	const page = await b.newPage({ viewport: { width: 700, height: 900 } });
	await page.addInitScript(() => {
		window.__posted = [];
		window.btgnss = { postMessage: (s) => window.__posted.push(JSON.parse(s)), onmessage: null };
	});
	await page.goto(url);
	await page.waitForFunction(() => window.__posted.some((m) => m.k === 'ready'));
	const send = (o) => page.evaluate((s) => window.btgnssReceive(s), JSON.stringify(o));
	await page.waitForTimeout(3000); // the map is made
	await send({ k: 'offline', files: [], broken: [], running: false, seq: 1 }); // the one list the app sends at start
	const plan = () => page.$eval('#offplan', (e) => e.textContent);
	const before = await plan();
	const box = await page.$eval('#map', (e) => { const r = e.getBoundingClientRect(); return [r.x + r.width / 2, r.y + r.height / 2]; });
	await page.mouse.move(box[0], box[1]);
	await page.focus('#map canvas');
	for (let i = 0; i < 8; i++) {
		await page.keyboard.press('Minus'); // zoom out several levels: the real area and levels change
		await page.waitForTimeout(600);
	}
	await page.waitForTimeout(1500);
	const after = await plan();
	// control: the same map state, once a view message comes, is shown (so the map did move)
	await send({ k: 'view', link: 'idle', view: { view_v: 1, send: { state: 'waiting', age_s: 0, live: false, values_live: false, fix_word_live: false, pvt_off: '' },
		mock_line: { kind: 'none', ago_s: 0, expired: false, held: false }, held_kmh: 0, position_live: false,
		sats: { list: [], stale: false, used_prns: [], no_gsv: false }, pos: { marker: null, antenna: null, by_sys: {} }, params: {},
		track: { n: 0, segments: 0, last: null }, trip: { distance_m: 0 }, samples: { n: 0 } } });
	const control = await plan();
	// (with the fix the plan is already current, so the view message changes nothing; the premise is that the map moved)
	if (control === before)
		fail('control: the plan after a view message is the one before the zoom (the map did not move): "' + control + '"');
	if (before === after)
		fail('R10S-2: the map was zoomed out with no view message coming; #offplan still says "' + after + '"');
	await page.close();
	if (fails.length === 0)
		console.log('ok');
} finally {
	await b.close();
	srv.close();
}
process.exit(fails.length ? 1 : 0);
