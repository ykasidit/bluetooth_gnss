// Offline maps on the web screen (phase 7), in headless Chromium over a fake bridge (as browser_check.mjs):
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
	const send = (o) => page.evaluate((s) => window.btgnssReceive(s), JSON.stringify(o));
	await send({ k: 'view', link: 'connected', view });
	const files = [{ id: 2, tile_type: 2, min_zoom: 0, max_zoom: 18, bounds: [100, 13, 101, 14], bytes: 123456 }];
	await send({ k: 'offline', files, running: false });
	const list = await page.textContent('#offlist');
	if (!list.includes('Map 2: 121 KB, image'))
		fail('the saved map is not listed: ' + list);
	if (await page.evaluate(() => document.getElementById('map').hidden))
		fail('no map in this Chromium (WebGL): the check needs one');
	for (let i = 0; i < 4 && !(await page.textContent('#style')).includes('Offline'); i++)
		await page.click('#style');
	if (!(await page.textContent('#style')).includes('Map: Offline'))
		fail('no Offline choice: ' + await page.textContent('#style'));
	for (let i = 0; i < 100 && tiles.length === 0; i++)
		await page.waitForTimeout(100);
	if (!tiles.some((t) => t.startsWith('/offline/2/')))
		fail('the Offline map asked for no tile of map 2');
	// the plan line and the download request
	await page.waitForFunction(() => /^Zoom \d+ to \d+, at most \d+ tiles\.$/.test(document.getElementById('offplan').textContent));
	await page.fill('#offurl', ' https://example.org/m.pmtiles ');
	await page.selectOption('#offzoom', '2');
	await page.click('#offget');
	const get = await page.evaluate(() => window.__posted.find((m) => m.k === 'offline_get'));
	if (!get || get.url !== 'https://example.org/m.pmtiles' || !get.region || get.region.max_zoom - get.region.min_zoom !== 2
		|| !(get.region.min_lon < 100.5018 && 100.5018 < get.region.max_lon && get.region.min_lat < 13.7563 && 13.7563 < get.region.max_lat))
		fail('the download request is not the map area: ' + JSON.stringify(get));
	await send({ k: 'offline_job', job: { phase: 'tiles', done: 1024 * 1024, total: 4 * 1024 * 1024, tiles: 0 } });
	if (await page.isHidden('#offcancel') || await page.isHidden('#offprog') || !(await page.isDisabled('#offget')))
		fail('a running download shows no Cancel / progress, or Download is not disabled');
	if (await page.evaluate(() => document.getElementById('offprog').value) !== 0.25)
		fail('progress is not a quarter');
	await page.click('#offcancel');
	if (!(await page.evaluate(() => window.__posted.some((m) => m.k === 'offline_cancel'))))
		fail('Cancel posted nothing');
	await send({ k: 'offline', files, running: false, job: { phase: 'cancelled' } });
	if (!(await page.isHidden('#offcancel')) || (await page.textContent('#offjob')) !== 'Download cancelled.')
		fail('after the cancel: ' + await page.textContent('#offjob'));
	// delete: the button posts, and when the app says none is left the map leaves Offline
	await page.click('#offlist button');
	const del = await page.evaluate(() => window.__posted.find((m) => m.k === 'offline_delete'));
	if (!del || del.id !== 2)
		fail('Delete posted ' + JSON.stringify(del));
	await send({ k: 'offline', files: [], running: false });
	await page.waitForFunction(() => !document.getElementById('style').textContent.includes('Offline'));
	if ((await page.textContent('#offlist')).trim() !== '')
		fail('the list still shows a map');
	console.log('ok: offline maps listed, drawn from /offline/, downloaded by area, cancelled and deleted');
} finally {
	await b.close();
	srv.close();
}
