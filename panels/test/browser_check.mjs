// The web screen in headless Chromium over a fake bridge: a view state renders every panel, the
// buttons post their commands, no page error. Run: node test/browser_check.mjs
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
const view = {
	view_v: 1,
	send: { state: 'sending', age_s: 0.4, live: true, values_live: true, fix_word_live: true, pvt_off: '' },
	mock_line: { kind: 'sent', ago_s: 0.4, expired: false, held: false }, held_kmh: 0, position_live: true,
	sats: { list: [{ sys: 'GP', prn: 5, el: 45, az: 90, cn0: 40, used: true, sigs: [] }, { sys: 'GL', prn: 70, el: 10, az: 200, cn0: 22, used: false, sigs: [[1, 22], [3, 30]] }], stale: false, used_prns: [], no_gsv: false },
	pos: { marker: [13.7563, 100.5018], antenna: [13.7563, 100.5018], by_sys: {} },
	params: { lat: 13.7563, lon: 100.5018, n_sats: 9, hdop: 0.81, ANY_fix_quality: 1, mock_location_set_accuracy: 3.2, speed_kmh: 12.34, ANY_alt: 4.5 },
	track: { n: 1, segments: 1, last: null }, trip: { distance_m: 12.3 }, samples: { n: 1 },
};
const b = await chromium.launch();
const page = await b.newPage();
const errors = [];
page.on('pageerror', (e) => errors.push(String(e)));
await page.addInitScript(() => {
	window.__posted = [];
	// the service has a session: the 2 s check (main-connect.js) puts up the connected screen (WP-P2)
	const answers = { is_bt_connected: true, prefs_all: {}, session_info: null, demo_session: '', alarm_status: { active: [] }, ntrip_status: {}, get_bd_map: {} };
	window.btgnss = { postMessage: (s) => {
		const m = JSON.parse(s);
		window.__posted.push(m);
		if (m.k === 'call')
			setTimeout(() => window.btgnss.onmessage({ data: JSON.stringify({ k: 'answer', id: m.id, ok: true, value: m.method in answers ? answers[m.method] : null }) }), 2);
	}, onmessage: null };
});
await page.goto(url);
await page.waitForFunction(() => window.__posted.some((m) => m.k === 'ready'));
await page.evaluate((v) => window.btgnss.onmessage({ data: JSON.stringify({ k: 'view', link: 'connected', view: v }) }), view);
await page.waitForSelector('#status', { state: 'visible' });
const got = await page.evaluate(() => ({
	headline: document.getElementById('headline').textContent,
	mock: document.getElementById('mockline').textContent,
	tiles: [...document.querySelectorAll('#glance .tv')].map((e) => e.textContent),
	lat: document.getElementById('lat').textContent,
	bars: document.querySelectorAll('#bars .b').length, // one bar per band, under each satellite's column (FR1-F5)
	sats: document.querySelectorAll('#satg circle').length,
	connectHidden: document.getElementById('connect').offsetParent === null,
	sky: document.getElementById('sky').getAttribute('aria-label'),
}));
await page.waitForSelector('#disconnect', { state: 'visible' });
await page.click('#disconnect');
await page.evaluate(() => window.btgnss.onmessage({ data: JSON.stringify({ k: 'note', text: 'no_saved_receiver' }) }));
const posted = await page.evaluate(() => window.__posted.map((m) => (m.k === 'call' ? m.method : m.k)));
const note = await page.textContent('#note');
await b.close();
srv.close();
const want = { headline: 'Sending location to your apps', mock: 'OK - location sent 0.4 s ago', tiles: ['Autonomous', '3.2 m', '9', '7.7 mph', '4.5 m', '0.81'], // Speed unit Automatic in en-US: mph (FR1-F3)
	lat: '13.7563000 N', bars: 3, sats: 2, connectHidden: true, sky: 'Sky view, north up: 2 satellites placed, 1 used in the fix.' };
const bad = [];
for (const [k, v] of Object.entries(want))
	if (JSON.stringify(got[k]) !== JSON.stringify(v))
		bad.push(`${k}: want ${JSON.stringify(v)}, got ${JSON.stringify(got[k])}`);
if (!posted.includes('disconnect'))
	bad.push('Disconnect posted nothing: ' + posted.join(','));
if (!note.startsWith('No receiver chosen yet'))
	bad.push('note: ' + note);
if (errors.length)
	bad.push('page errors: ' + errors.join(' | '));
console.log(bad.length ? 'FAIL\n' + bad.join('\n') : 'ok: the page renders a view state and posts its commands');
process.exit(bad.length ? 1 : 0);
