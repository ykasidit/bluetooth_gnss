// Review round 3 (Fable) of the web screen's offline maps (phase 7), in headless Chromium over a fake bridge
// (as offline_browser.mjs). First a check that holds: a vector map (tile_type 1) is drawn. Then two that fail:
//
// R3-W1  A download belongs to the process, the page that shows it does not: web_activity gives offline_map.start
// a report callback bound to the activity instance that started it, and the page takes "a download runs" only from
// progress messages. A page that starts while a download runs (the person went to the classic screen and came
// back: finish() and a new activity; Android destroyed the activity in the background) is told
// {k:'offline', running:true} at "ready" and nothing more: every report, the end included, goes to the old
// instance, whose `web` is null. This page shows no progress and no Cancel, offers Download (answered
// "A download is already running."), and is never told that the map was saved.
//
// R3-J3 (the page's half)  onData keeps offFiles = drawable(o.files): a saved file the page cannot draw
// (tile_type 0 or 5; offline_map saves any type) is not in the list at all, so it has no Delete button, while it
// takes one of the ten places and its space.
// Run: node test/review_r3_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';
const require = createRequire(import.meta.url);
const { chromium } = require('playwright');

const fails = [];
function fail(why) {
	console.error('FAIL: ' + why);
	fails.push(why);
}

// ---- one Mapbox Vector Tile: layer "water", one polygon over the whole tile (extent 4096) ----
function varint(n) {
	const out = [];
	while (n >= 0x80) {
		out.push((n & 0x7f) | 0x80);
		n = Math.floor(n / 128);
	}
	out.push(n);
	return out;
}
const field = (no, bytes) => [(no << 3) | 2, ...varint(bytes.length), ...bytes];
const num = (no, v) => [no << 3, ...varint(v)];
const zz = (v) => (v << 1) ^ (v >> 31);
const geom = [9, zz(0), zz(0), 26, zz(4096), zz(0), zz(0), zz(4096), zz(-4096), zz(0), 15].flatMap(varint);
const feature = [...num(3, 3), ...field(4, geom)];
const layer = [...field(1, [...Buffer.from('water')]), ...field(2, feature), ...num(5, 4096), ...num(15, 2)];
const MVT = Buffer.from(field(3, layer));

// ---- the pixel in the middle of a PNG screenshot ----
function middlePixel(png) {
	let at = 8, w = 0, h = 0, bpp = 0;
	const idat = [];
	while (at < png.length) {
		const len = png.readUInt32BE(at), type = png.toString('latin1', at + 4, at + 8);
		if (type === 'IHDR') {
			w = png.readUInt32BE(at + 8);
			h = png.readUInt32BE(at + 12);
			bpp = png[at + 17] === 6 ? 4 : 3;
		}
		if (type === 'IDAT')
			idat.push(png.subarray(at + 8, at + 8 + len));
		at += 12 + len;
	}
	const raw = zlib.inflateSync(Buffer.concat(idat)), row = w * bpp;
	const img = Buffer.alloc(h * row);
	for (let y = 0; y < h; y++) {
		const f = raw[y * (row + 1)];
		for (let x = 0; x < row; x++) {
			const a = x >= bpp ? img[y * row + x - bpp] : 0, b = y > 0 ? img[(y - 1) * row + x] : 0, c = x >= bpp && y > 0 ? img[(y - 1) * row + x - bpp] : 0;
			let p = 0;
			if (f === 1)
				p = a;
			else if (f === 2)
				p = b;
			else if (f === 3)
				p = (a + b) >> 1;
			else if (f === 4) {
				const q = a + b - c, pa = Math.abs(q - a), pb = Math.abs(q - b), pc = Math.abs(q - c);
				p = pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
			}
			img[y * row + x] = (raw[y * (row + 1) + 1 + x] + p) & 0xff;
		}
	}
	const i = (h >> 1) * row + (w >> 1) * bpp;
	return [img[i], img[i + 1], img[i + 2]];
}

const WEB = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const TYPES = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css' };
const tiles = [];
const srv = http.createServer((q, r) => {
	const u = q.url.split('?')[0];
	if (/^\/offline\/(\d+)\/(\d+)\/(\d+)\/(\d+)$/.test(u)) {
		tiles.push(u);
		r.writeHead(200, { 'content-type': 'application/x-protobuf' });
		r.end(MVT);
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
	send: { state: 'waiting', age_s: 0, live: false, values_live: false, fix_word_live: false, pvt_off: '' },
	mock_line: { kind: 'waiting', ago_s: 0, expired: false, held: false }, held_kmh: 0, position_live: false,
	sats: { list: [], stale: false, used_prns: [], no_gsv: false },
	pos: { marker: null, antenna: null, by_sys: {} },
	params: {},
	track: { n: 0, segments: 0, last: null }, trip: { distance_m: 0 }, samples: { n: 0 },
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
	const send = (page, o) => page.evaluate((s) => window.btgnssReceive(s), JSON.stringify(o));

	// ---- holds: a vector map is drawn (its "water" layer fills the map with the style's water colour) ----
	{
		const page = await open();
		// the main screen's map is shown once there is a position (Dart's MapPreviewSection, final review 2 F6)
		await send(page, { k: 'view', link: 'idle', view: { ...view, pos: { marker: [13.7563, 100.5018], antenna: [13.7563, 100.5018], by_sys: {} } } });
		await send(page, { k: 'offline', files: [{ id: 3, tile_type: 1, min_zoom: 0, max_zoom: 14, bounds: [-180, -85, 180, 85], bytes: 5000000 }], running: false });
		if (await page.evaluate(() => document.getElementById('map').hidden))
			throw new Error('no map in this Chromium (WebGL): the check needs one');
		if (!(await page.textContent('#offlist')).includes('Map 3: 4.8 MB, vector'))
			fail('the vector map is not listed: ' + await page.textContent('#offlist'));
		for (let i = 0; i < 4 && !(await page.textContent('#style')).includes('Offline'); i++)
			await page.click('#style');
		let px = [0, 0, 0];
		for (let i = 0; i < 100; i++) {
			await page.waitForTimeout(100);
			// the receiver's marker sits in the middle of the followed map: the pixel is the map's, not the marker's
			await page.evaluate(() => document.querySelectorAll('#map .maplibregl-marker').forEach((m) => { m.style.visibility = 'hidden'; }));
			px = middlePixel(await page.locator('#map canvas').first().screenshot());
			if (Math.abs(px[0] - 0x1d) < 12 && Math.abs(px[1] - 0x4a) < 12 && Math.abs(px[2] - 0x6b) < 12)
				break;
		}
		if (!tiles.some((t) => t.startsWith('/offline/3/')))
			fail('the Offline map asked for no tile of the vector map');
		if (!(Math.abs(px[0] - 0x1d) < 12 && Math.abs(px[1] - 0x4a) < 12 && Math.abs(px[2] - 0x6b) < 12))
			fail('a vector map draws nothing: the middle of the map is rgb(' + px.join(',') + '), the water colour is rgb(29,74,107)');
		else
			console.log('ok: a vector map (tile_type 1) is drawn from /offline/<id>/...');
		await page.close();
	}

	// ---- R3-W1: a page that starts while a download runs ----
	{
		const page = await open();
		await send(page, { k: 'view', link: 'idle', view });
		await send(page, { k: 'offline', files: [], running: true }); // web_activity "ready" -> send_maps(null), a download is running
		await page.waitForFunction(() => /tiles/.test(document.getElementById('offplan').textContent));
		const s = { cancel: !(await page.isHidden('#offcancel')), prog: !(await page.isHidden('#offprog')), get: !(await page.isDisabled('#offget')), text: await page.textContent('#offjob') };
		if (!s.cancel || s.get)
			fail('R3-W1 a page opened while a download runs: Cancel shown ' + s.cancel + ', progress shown ' + s.prog + ', Download enabled ' + s.get + ', status "' + s.text + '"');
		await page.close();
	}

	// ---- R3-J3 (page): a saved map the page cannot draw is still listed, with its Delete ----
	{
		const page = await open();
		await send(page, { k: 'offline', files: [{ id: 4, tile_type: 5, min_zoom: 0, max_zoom: 8, bounds: [-180, -85, 180, 85], bytes: 300 << 20 }], running: false });
		const n = await page.locator('#offlist button').count();
		if (n !== 1)
			fail('R3-J3 a saved map of a tile type the page cannot draw (300 MB, one of the ten places): Delete buttons ' + n + ', list "' + (await page.textContent('#offlist')).trim() + '"');
		await page.close();
	}
	if (fails.length > 0)
		process.exitCode = 1;
} finally {
	await b.close();
	srv.close();
}
