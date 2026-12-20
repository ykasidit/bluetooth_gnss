// Review round 7 (Opus) R7-W1. A late list's terminal job (R6S-3) is the end of an EARLIER download: applied
// over a download that runs now, the page says "Saved.", enables Download and hides Cancel while the new one runs.
// Based on: Based on: offline maps on the web screen (phase 7), in headless Chromium over a fake bridge (as browser_check.mjs):
// the saved list, the Offline map choice drawing tiles from /offline/<id>/..., the download request with the
// map's area, its progress and Cancel, and the choice leaving when the last map is deleted.
// Run: node test/offline_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

function fail(why) {
	console.error('FAIL: ' + why);
	process.exit(1);
}

// a 256x256 grey PNG, made here (no binary in the repo)
function png() {
	const crcT = Array.from({ length: 256 }, (_, n) => {
		let c = n;
		for (let k = 0; k < 8; k++)
			c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
		return c >>> 0;
	});
	const crc = (b) => {
		let c = 0xffffffff;
		for (const x of b)
			c = crcT[(c ^ x) & 0xff] ^ (c >>> 8);
		return (c ^ 0xffffffff) >>> 0;
	};
	const chunk = (t, d) => {
		const len = Buffer.alloc(4);
		len.writeUInt32BE(d.length);
		const td = Buffer.concat([Buffer.from(t), d]);
		const c = Buffer.alloc(4);
		c.writeUInt32BE(crc(td));
		return Buffer.concat([len, td, c]);
	};
	const ihdr = Buffer.alloc(13);
	ihdr.writeUInt32BE(256, 0);
	ihdr.writeUInt32BE(256, 4);
	ihdr[8] = 8;
	ihdr[9] = 0; // grey
	const raw = Buffer.alloc(257 * 256, 0x55);
	for (let y = 0; y < 256; y++)
		raw[y * 257] = 0;
	return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]);
}
const TILE = png();

const WEB = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const TYPES = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css' };
const tiles = [];
const srv = http.createServer((q, r) => {
	const u = q.url.split('?')[0];
	const m = /^\/offline\/(\d+)\/(\d+)\/(\d+)\/(\d+)$/.exec(u);
	if (m) {
		tiles.push(u);
		r.writeHead(200, { 'content-type': 'image/png' });
		r.end(TILE);
		return;
	}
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
	const page = await b.newPage({ viewport: { width: 500, height: 900 } });
	await page.addInitScript(() => {
		window.__posted = [];
		window.btgnss = { postMessage: (s) => window.__posted.push(JSON.parse(s)), onmessage: null };
	});
	await page.goto(url);
	await page.waitForFunction(() => window.__posted.some((m) => m.k === 'ready'));
	// reports carry the download's number n (offline_map job.n, R7-W1 fix): A is 1, B is 2
	const send = (o) => page.evaluate((s) => window.btgnssReceive(s), JSON.stringify(o));
	await send({ k: 'view', link: 'connected', view });
	// download A runs and ends: the app asks for the end-of-download list (seq 5, carrying A's "done"); it is slow
	await send({ k: 'offline_job', job: { phase: 'tiles', done: 3, total: 4, n: 1 } });
	// the person starts download B at once; its first report reaches the page
	await send({ k: 'offline_job', job: { phase: 'index', done: 0, total: 0, tiles: 0, n: 2 } });
	// a list asked later (a Delete, a page reload) finishes first: B runs
	await send({ k: 'offline', files: [], broken: [], running: true, seq: 6, job: { phase: 'tiles', done: 1, total: 9, n: 2 } });
	// then A's end-of-download list arrives late
	await send({ k: 'offline', files: [], broken: [], running: true, seq: 5, job: { phase: 'done', done: 4, total: 4, tiles: 2, n: 1 } });
	const t = await page.textContent('#offjob');
	const cancelHidden = await page.$eval('#offcancel', (e) => e.hidden);
	if (t.includes('Saved') || cancelHidden)
		fail('download B runs, but the late end report of download A took over: #offjob "' + t + '", Cancel hidden: ' + cancelHidden);
	console.log('ok');
} finally {
	await b.close();
	srv.close();
}
