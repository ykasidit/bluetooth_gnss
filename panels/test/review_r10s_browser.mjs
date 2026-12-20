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
	// final review 2 F6: the main screen's map is Dart's preview - shown once there is a position, not interactive,
	// centred on each position. The person cannot pan or zoom it any more (the old check zoomed it with the keyboard),
	// so what R10S-2 asked for is checked where the map does move: in the frame after a position, not in the view
	// message's own render. The download asks for the area the map shows now.
	const at = (lat, lon) => ({ k: 'view', link: 'connected', view: { view_v: 1, send: { state: 'sending', age_s: 0, live: true, values_live: true, fix_word_live: true, pvt_off: '' },
		mock_line: { kind: 'sent', ago_s: 0, expired: false, held: false }, held_kmh: 0, position_live: true,
		sats: { list: [], stale: false, used_prns: [], no_gsv: false }, pos: { marker: [lat, lon], antenna: [lat, lon], by_sys: {} }, params: { lat, lon },
		track: { n: 0, segments: 0, last: null }, trip: { distance_m: 0 }, samples: { n: 0 } } });
	const ask = async () => {
		await page.fill('#offurl', 'https://example.org/m.pmtiles');
		await page.evaluate(() => {
			window.__posted = window.__posted.filter((m) => m.k !== 'offline_get');
		});
		await page.click('#offget');
		return page.evaluate(() => (window.__posted.find((m) => m.k === 'offline_get') || {}).region || null);
	};
	await send(at(13.7563, 100.5018));
	await page.waitForTimeout(1500);
	const r1 = await ask();
	if (!r1 || !(r1.min_lon < 100.5018 && 100.5018 < r1.max_lon))
		fail('control: the download area is not around the first position: ' + JSON.stringify(r1));
	await send(at(35.6812, 139.7671)); // one view message; the map moves in the frame after it
	await page.waitForTimeout(1500);
	const r2 = await ask();
	if (!r2 || !(r2.min_lon < 139.7671 && 139.7671 < r2.max_lon && r2.min_lat < 35.6812 && 35.6812 < r2.max_lat))
		fail('R10S-2: the map followed the receiver but the download area is still the old one: ' + JSON.stringify(r2));
	await page.close();
	if (fails.length === 0)
		console.log('ok');
} finally {
	await b.close();
	srv.close();
}
process.exit(fails.length ? 1 : 0);
