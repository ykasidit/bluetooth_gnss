// Review round 2 (Fable) of the web screen, in headless Chromium over a fake bridge (as
// browser_check.mjs). Run: node test/review_r2_browser.mjs
//
// R2-W1  app.js render(): the map marker is moved when the view state has pos.marker, and never
// taken away when it has none. After a Disconnect, a lost link or a new Connect the service resets
// the view (view_feed.reset: pos.marker null, send "waiting" with age 0, so position_live is true:
// "a session start has no marker", test_review_p45_view_session p4_2). The page then keeps the
// last session's marker on the map, drawn as this moment's (opacity 1), beside "Not connected" /
// "Waiting for data from the receiver". The Flutter map draws no marker then (mapExternalDevPos is
// null after mockStatusReset).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const WEB = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const TYPES = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css' };
const srv = http.createServer((q, r) => {
	const f = path.join(WEB, decodeURIComponent(q.url.split('?')[0]));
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
const sending = {
	view_v: 1,
	send: { state: 'sending', age_s: 0.4, live: true, values_live: true, fix_word_live: true, pvt_off: '' },
	mock_line: { kind: 'sent', ago_s: 0.4, expired: false, held: false }, held_kmh: 0, position_live: true,
	sats: { list: [], stale: false, used_prns: [], no_gsv: false },
	pos: { marker: [13.7563, 100.5018], antenna: [13.7563, 100.5018], by_sys: {} },
	params: { lat: 13.7563, lon: 100.5018 },
	track: { n: 1, segments: 1, last: null }, trip: { distance_m: 12.3 }, samples: { n: 1 },
};
// what view_json gives after view_reset_status (Disconnect, link lost, the next Connect)
const reset = {
	view_v: 1,
	send: { state: 'waiting', age_s: 0, live: false, values_live: false, fix_word_live: false, pvt_off: '' },
	mock_line: { kind: 'waiting' }, held_kmh: 0, position_live: true,
	sats: { list: [], stale: false, used_prns: [], no_gsv: false },
	pos: { marker: null, antenna: null, by_sys: {} },
	params: { lat: '', lon: '' },
	track: { n: 1, segments: 1, last: null }, trip: { distance_m: 12.3 }, samples: { n: 1 },
};
const b = await chromium.launch();
const page = await b.newPage();
await page.addInitScript(() => {
	window.__posted = [];
	window.btgnss = { postMessage: (s) => window.__posted.push(JSON.parse(s)), onmessage: null };
});
await page.goto(url);
await page.waitForFunction(() => window.__posted.some((m) => m.k === 'ready'));
const send = (view, link) => page.evaluate(([v, l]) => window.btgnss.onmessage({ data: JSON.stringify({ k: 'view', link: l, view: v }) }), [view, link]);
await send(sending, 'connected');
let has = true;
try {
	await page.waitForSelector('.maplibregl-marker', { timeout: 15000, state: 'attached' });
} catch {
	has = false;
}
if (!has) {
	console.log('skipped: no map in this browser (no WebGL), so no marker to check');
	await b.close();
	srv.close();
	process.exit(0);
}
await send(reset, 'idle');
await page.waitForTimeout(1000);
const got = await page.evaluate(() => {
	const m = [...document.querySelectorAll('.maplibregl-marker')];
	return { link: document.getElementById('link').textContent, headline: document.getElementById('headline').textContent,
		shown: m.filter((e) => getComputedStyle(e).display !== 'none' && getComputedStyle(e).visibility !== 'hidden').map((e) => getComputedStyle(e).opacity) };
});
await b.close();
srv.close();
const bad = [];
if (got.link !== 'Not connected' || got.headline !== 'Waiting for data from the receiver')
	bad.push('premise: the page shows the reset state: ' + JSON.stringify(got));
if (got.shown.length !== 0)
	bad.push(`after the reset (no marker in the view state) the map still shows ${got.shown.length} marker(s), opacity ${got.shown.join(',')}, beside "${got.link}" / "${got.headline}"`);
console.log(bad.length ? 'FAIL\n' + bad.join('\n') : 'ok: no marker is left on the map after a reset');
process.exit(bad.length ? 1 : 0);
