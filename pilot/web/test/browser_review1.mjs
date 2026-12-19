#!/usr/bin/env node
// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
//
// Review round 1: page-side findings, each a check that fails on the code as reviewed (d991111).
//   node pilot/web/test/browser_review1.mjs        exit 0 = every check passed, 1 = a check failed
//   R1_ONLY=a|b|c                                   one scenario
// Same sandbox as browser_check.mjs (headless Chromium, software WebGL, a fake bridge).
//
// a. R1-W1 a sprite (or glyph, or tile) that cannot be fetched is not "the style cannot be read": the Streets
//    style stays. app.js takes any error whose text has style / fetch / load / network, before the style is
//    fully loaded, as an unreadable style.
// b. R1-W2 a rebuild after a context loss that cannot make a map is not counted as a rebuild, and the map
//    comes back once WebGL does.
// c. R1-W3 the time the page spent frozen / hidden is not a frame gap: fps and jank of a measure taken right
//    after the page runs again are the page's, not the pause's.
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const WEB = path.resolve(process.env.PILOT_WEB_DIR || path.join(HERE, '..'));
const FIXTURE = path.resolve(process.env.PILOT_FIXTURE || path.join(HERE, 'fixtures', 'states.ndjson'));
const GL_FLAGS = ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'];
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8',
	'.css': 'text/css; charset=utf-8', '.json': 'application/json', '.txt': 'text/plain; charset=utf-8' };
const ONLY = process.env.R1_ONLY || '';

const results = [];
function check(name, ok, why = '') {
	results.push({ name, ok: !!ok });
	console.log(`${ok ? 'ok  ' : 'FAIL'} - ${name}${ok || !why ? '' : ': ' + why}`);
	return !!ok;
}
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function until(fn, ms, step = 50) {
	const end = Date.now() + ms;
	for (;;) {
		const v = await fn();
		if (v)
			return v;
		if (Date.now() >= end)
			return null;
		await sleep(step);
	}
}

function serve(dir) {
	const server = http.createServer((req, res) => {
		const rel = decodeURIComponent(new URL(req.url, 'http://x').pathname);
		const file = path.join(dir, rel.endsWith('/') ? rel + 'index.html' : rel);
		if (!file.startsWith(dir + path.sep) || !fs.existsSync(file) || !fs.statSync(file).isFile()) {
			res.writeHead(404).end('not found');
			return;
		}
		res.writeHead(200, { 'content-type': MIME[path.extname(file)] || 'application/octet-stream',
			'cache-control': 'no-store' });
		fs.createReadStream(file).pipe(res);
	});
	return new Promise((resolve) => server.listen(0, '127.0.0.1', () => resolve(server)));
}

function fakeBridge() {
	// A hidden WebView makes no frames: __pause(true) holds requestAnimationFrame callbacks and says hidden.
	const raf = window.requestAnimationFrame.bind(window);
	let paused = false, held = [], heldId = 0;
	const caf = window.cancelAnimationFrame.bind(window);
	window.cancelAnimationFrame = (id) => {
		if (id < 0)
			held = held.filter((h) => h[0] !== id);
		else
			caf(id);
	};
	window.__frames = 0;
	window.requestAnimationFrame = (cb) => {
		if (paused) { // held with an id, so cancelAnimationFrame can drop it (R10-T1: MapLibre cancels a repaint)
			const id = --heldId;
			held.push([id, cb]);
			return id;
		}
		return raf((t) => {
			window.__frames++;
			cb(t);
		});
	};
	Object.defineProperty(document, 'hidden', { configurable: true, get: () => paused });
	Object.defineProperty(document, 'visibilityState', { configurable: true, get: () => paused ? 'hidden' : 'visible' });
	window.__pause = (on) => {
		paused = on;
		document.dispatchEvent(new Event('visibilitychange'));
		if (!on) {
			const h = held;
			held = [];
			for (const [, cb] of h)
				window.requestAnimationFrame(cb);
		}
	};
	window.__out = [];
	window.btgnss = {
		postMessage(s) {
			window.__out.push(String(s));
		},
		onmessage: null,
	};
}

// outside(url, route) -> true when it answered the request itself; everything else outside the server is blocked.
async function open(browser, origin, outside) {
	const ctx = await browser.newContext({ viewport: { width: 412, height: 915 } });
	const page = await ctx.newPage();
	const st = { page, ctx, errors: [], asked: [] };
	page.on('pageerror', (e) => st.errors.push(String(e && e.stack || e)));
	await page.route('**/*', async (route) => {
		const url = route.request().url();
		if (url.startsWith(origin + '/'))
			return route.continue();
		st.asked.push(url);
		if (outside && await outside(url, route))
			return undefined;
		return route.abort();
	});
	await page.addInitScript(fakeBridge);
	await page.goto(origin + '/index.html', { waitUntil: 'load' });
	return st;
}

const msgs = (page) => page.evaluate(() => window.__out.map((s) => {
	try {
		return JSON.parse(s);
	} catch {
		return {};
	}
}));
const kind = (list, k) => list.filter((m) => m.k === k);
const send = (page, text) => page.evaluate((s) => window.btgnss.onmessage({ data: s }), text);

async function measure(page) {
	const n = kind(await msgs(page), 'measure').length;
	await send(page, '{"k":"measure?"}');
	return until(async () => {
		const m = kind(await msgs(page), 'measure');
		return m.length > n ? m[m.length - 1] : null;
	}, 3000);
}

// A vector style the page can read, whose sprite cannot be fetched (a phone on a weak network, one request failing).
const STYLE_OK = JSON.stringify({
	version: 8,
	sprite: 'https://tiles.openfreemap.org/sprites/x/ofm',
	sources: { openmaptiles: { type: 'vector', tiles: ['https://tiles.openfreemap.org/planet/x/{z}/{x}/{y}.pbf'], maxzoom: 14 } },
	layers: [
		{ id: 'background', type: 'background', paint: { 'background-color': '#f8f4f0' } },
		{ id: 'water', type: 'fill', source: 'openmaptiles', 'source-layer': 'water', paint: { 'fill-color': '#9cc0f9' } },
	],
});

async function spriteErrorIsNotAStyleError(browser, origin) {
	const st = await open(browser, origin, async (url, route) => {
		if (url === 'https://tiles.openfreemap.org/styles/liberty') {
			await route.fulfill({ status: 200, contentType: 'application/json',
				headers: { 'access-control-allow-origin': '*' }, body: STYLE_OK });
			return true;
		}
		return false; // the sprite, tiles and anything else: blocked
	});
	const { page } = st;
	if (!check('a: the page posts ready', await until(async () => kind(await msgs(page), 'ready')[0], 8000)))
		return st;
	// the style was read; its sprite fails
	const spriteAsked = await until(() => st.asked.some((u) => u.includes('/sprites/x/')), 8000);
	check('a: premise - the readable style was taken and its sprite was asked for', spriteAsked,
		st.asked.slice(0, 4).join(' '));
	await sleep(3000);
	const label = await page.evaluate(() => document.getElementById('style').textContent);
	const osm = st.asked.filter((u) => u.includes('tile.openstreetmap.org')).length;
	check('a: R1-W1 a failed sprite of a style that was read does not switch the map to OSM tiles', label === 'Map: Streets' && osm === 0,
		`button says "${label}", ${osm} requests to tile.openstreetmap.org`);
	return st;
}

async function failedRebuild(browser, origin) {
	const st = await open(browser, origin, null);
	const { page } = st;
	if (!check('b: the page posts ready', await until(async () => kind(await msgs(page), 'ready')[0], 8000)))
		return st;
	if (!check('b: premise - a map with a canvas', await until(() => page.evaluate(() => !!document.querySelector('#map canvas.maplibregl-canvas')), 8000)))
		return st;
	// The GPU goes away: the map's context is lost and no new WebGL context can be made for a while
	// (a phone: GPU process restart, or too many contexts while the page is in the background).
	const err = await page.evaluate(() => {
		const c = document.querySelector('#map canvas.maplibregl-canvas');
		const gl = c.getContext('webgl2') || c.getContext('webgl');
		const ext = gl && gl.getExtension('WEBGL_lose_context');
		if (!ext)
			return 'no WEBGL_lose_context';
		const real = HTMLCanvasElement.prototype.getContext;
		window.__glBack = () => {
			HTMLCanvasElement.prototype.getContext = real;
		};
		HTMLCanvasElement.prototype.getContext = function (k, ...rest) {
			if (/webgl/i.test(String(k)))
				return null;
			return real.call(this, k, ...rest);
		};
		ext.loseContext();
		return null;
	});
	if (!check('b: premise - a loss can be forced', err === null, err || ''))
		return st;
	check('b: premise - ctxlost is posted', await until(async () => kind(await msgs(page), 'ctxlost').length === 1, 2000));
	await sleep(3500); // past the 2 s rule
	const s1 = await page.evaluate(() => ({ map: !!window.__pilot.map, rebuilt: window.__pilot.counts.ctxRebuilt,
		canvas: !!document.querySelector('#map canvas.maplibregl-canvas') }));
	check('b: premise - the rebuild could not make a map', !s1.map, JSON.stringify(s1));
	check('b: R1-W2 a map that could not be made leaves no canvas behind in #map', !s1.canvas, JSON.stringify(s1));
	const restored = kind(await msgs(page), 'ctxrestored').length;
	check('b: R1-W2 a rebuild that made no map is not counted or reported as a rebuild', s1.rebuilt === 0 && restored === 0,
		`ctxRebuilt ${s1.rebuilt}, ${restored} ctxrestored posted, map ${s1.map}`);
	await page.evaluate(() => window.__glBack()); // WebGL is back
	const back = await until(() => page.evaluate(() => !!window.__pilot.map && !!document.querySelector('#map canvas.maplibregl-canvas')), 15000, 250);
	const msg = await page.evaluate(() => {
		const m = document.getElementById('mapmsg');
		return m.hidden ? '' : m.textContent;
	});
	check('b: R1-W2 the map comes back once WebGL does (the page tries again)', back,
		`15 s after WebGL returned there is still no map; the page says "${msg}"`);
	return st;
}

async function pauseIsNotAFrameGap(browser, origin, states) {
	const st = await open(browser, origin, null);
	const { page } = st;
	if (!check('c: the page posts ready', await until(async () => kind(await msgs(page), 'ready')[0], 8000)))
		return st;
	for (const s of states.slice(0, 20)) {
		await send(page, s);
		await sleep(100);
	}
	await sleep(4000); // 6 s of frames in all
	const m0 = await measure(page);
	if (!check('c: premise - a measure with fps before the pause', m0 && Number.isFinite(m0.fps) && m0.fps > 5, JSON.stringify(m0)))
		return st;
	// The page is paused the way a WebView in a stopped activity is: no frames for 8 s.
	await page.evaluate(() => window.__pause(true));
	await sleep(300);
	const frames0 = await page.evaluate(() => window.__frames);
	await sleep(8000);
	const frames1 = await page.evaluate(() => window.__frames);
	await page.evaluate(() => window.__pause(false));
	// A measure soon after the page shows again: the page's overdue 60 s timer, or Java's ask at the next onPause.
	await sleep(500);
	const m1 = await measure(page);
	check('c: premise - the page made no frame for the 8 s it was hidden', frames1 === frames0 && m1,
		`${frames1 - frames0} frames while hidden`);
	if (m1) {
		check('c: R1-W3 fps right after a pause is the fps of the frames drawn, not frames / (run time + pause)',
			Number.isFinite(m1.fps) && m1.fps >= 0.8 * m0.fps, `${m0.fps.toFixed(1)} fps before, ${Number(m1.fps).toFixed(1)} fps after an 8 s pause`);
		check('c: R1-W3 the pause is not counted as a janky frame', m1.jank <= m0.jank,
			`jank ${m0.jank} before, ${m1.jank} after`);
	}
	return st;
}

async function main() {
	const states = fs.readFileSync(FIXTURE, 'utf8').split('\n').filter((l) => l !== '');
	const { chromium } = createRequire(import.meta.url)('playwright');
	const server = await serve(WEB);
	const origin = `http://127.0.0.1:${server.address().port}`;
	const browser = await chromium.launch({ args: GL_FLAGS });
	try {
		console.log(`# Chromium ${browser.version()}, bundle ${WEB}`);
		const runs = { a: () => spriteErrorIsNotAStyleError(browser, origin), b: () => failedRebuild(browser, origin),
			c: () => pauseIsNotAFrameGap(browser, origin, states) };
		for (const k of Object.keys(runs)) {
			if (ONLY && ONLY !== k)
				continue;
			const st = await runs[k]();
			await st.ctx.close();
		}
	} finally {
		await browser.close();
		server.close();
	}
	const failed = results.filter((r) => !r.ok);
	console.log(`# ${results.length} checks, ${failed.length} failed`);
	process.exit(failed.length ? 1 : 0);
}

main().catch((e) => {
	console.log(`FAIL - ${e && e.stack || e}`);
	process.exit(1);
});
