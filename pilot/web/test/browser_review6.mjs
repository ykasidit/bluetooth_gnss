#!/usr/bin/env node
// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
//
// Review round 6: page-side findings, each a check that fails on the code as reviewed (f682c1d).
//   node pilot/web/test/browser_review6.mjs        exit 0 = every check passed, 1 = a check failed
//   R6_ONLY=a|b|c                                   one scenario
// Same sandbox as browser_review4.mjs (headless Chromium, software WebGL, a fake bridge).
//
// a. R6-W1 a Map tap while the map's FIRST style is still being fetched, and that fetch then fails (a slow, then failing
//    network at start). askStyle() gives setStyle a transformStyle; MapLibre 5.24.2 then holds a rebuild-from-scratch
//    until the style it replaces has LOADED (`_updateStyle`: `transformStyle && this.style && !this.style._loaded` ->
//    `this.style.once('style.load', ...)`), and a style whose fetch failed never loads. The picked style's JSON came,
//    is never shown, transformStyle never runs (read stays false), and the failed fetch's error carries the OLD
//    style's address, so mapCommand ignores it (`c.url !== mapStyle(styleId)`): no fallback either. The button names a
//    style on an empty map until the person taps again. (f682c1d found the same MapLibre hold for the inline style
//    and set it with diff:false; a style fetched by address still goes in with transformStyle.)
// b. R6-W2 `try { m.remove() } catch { $('map').replaceChildren() }` (mapRun after a loss, mapSupervise): when
//    remove() throws, emptying the box takes the old map's canvas out of the page but the map itself goes on: its
//    WebGL context is not lost, its ResizeObserver still watches #map, and it draws again on every resize of the box
//    (a rotation) - one live map, context and tile cache more per such throw, for the life of the page.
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
// one line appended to app.js as served: the length of panStart, a module variable (-1 = null)
const PROBE = '\nwindow.__pilot.panLen = () => (panStart === null ? -1 : panStart.length);\n';
const ONLY = process.env.R6_ONLY || '';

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
		if (rel === '/app.js') { // the page's own code, plus one line that lets the check read a module variable
			res.end(fs.readFileSync(file, 'utf8') + PROBE);
			return;
		}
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



const label = (page) => page.evaluate(() => document.getElementById('style').textContent);
const frames = (page) => page.evaluate(() => window.__frames);

async function ready(page, tag) {
	if (!check(tag + ': the page posts ready', await until(async () => kind(await msgs(page), 'ready')[0], 8000)))
		return false;
	return check(tag + ': premise - a map with a canvas', await until(() => page.evaluate(() => !!window.__pilot.map && !!document.querySelector('#map canvas.maplibregl-canvas')), 8000));
}

// noGl: no new WebGL context can be made until window.__glBack()
const lose = (page, noGl) => page.evaluate((off) => {
	const c = document.querySelector('#map canvas.maplibregl-canvas');
	const gl = c.getContext('webgl2') || c.getContext('webgl');
	const ext = gl && gl.getExtension('WEBGL_lose_context');
	if (!ext)
		return 'no WEBGL_lose_context';
	if (off) {
		const real = HTMLCanvasElement.prototype.getContext;
		window.__glBack = () => {
			HTMLCanvasElement.prototype.getContext = real;
		};
		HTMLCanvasElement.prototype.getContext = function (k, ...rest) {
			if (/webgl/i.test(String(k)))
				return null;
			return real.call(this, k, ...rest);
		};
	}
	ext.loseContext();
	return null;
}, noGl);

const sources = (page) => page.evaluate(() => {
	const m = window.__pilot.map;
	const s = m && m.getStyle();
	return s ? Object.keys(s.sources || {}) : [];
});

const CORS = { 'access-control-allow-origin': '*' };
// a style the test can recognise on the map: one background layer
const PICKED = JSON.stringify({ version: 8, sources: {}, layers: [{ id: 'r6', type: 'background', paint: { 'background-color': '#204060' } }] });
const shown = (page) => page.evaluate(() => {
	const m = window.__pilot.map;
	let s = null;
	try {
		s = m && m.getStyle();
	} catch {
		s = null;
	}
	if (!s)
		return 'nothing';
	if ((s.layers || []).some((l) => l.id === 'r6'))
		return 'Map: Light';
	return Object.keys(s.sources || {}).includes('osm') ? 'Map: OSM tiles' : 'another style';
});

const FIRST = JSON.stringify({ version: 8, sources: {}, layers: [{ id: 'first', type: 'background', paint: { 'background-color': '#602040' } }] });

// firstMs: how long the first style (Streets) takes; firstOk: it then arrives, or its fetch fails
async function pickWhileFirstStyleIsFetched(browser, origin, firstMs, firstOk, tag) {
	const st = await open(browser, origin, async (url, route) => {
		if (url.endsWith('/styles/liberty')) {
			await sleep(firstMs);
			if (firstOk)
				await route.fulfill({ status: 200, headers: CORS, contentType: 'application/json', body: FIRST });
			else
				await route.fulfill({ status: 503, headers: CORS, contentType: 'text/plain', body: 'unavailable' });
			return true;
		}
		if (url.endsWith('/styles/positron')) {
			await route.fulfill({ status: 200, headers: CORS, contentType: 'application/json', body: PICKED });
			return true;
		}
		return false;
	});
	const { page } = st;
	if (!check(tag + ': the page posts ready', await until(async () => kind(await msgs(page), 'ready')[0], 8000)))
		return st;
	if (!check(tag + ': premise - a map', await until(() => page.evaluate(() => !!window.__pilot.map), 8000)))
		return st;
	await page.click('#style'); // Streets -> Light
	await sleep(firstMs + 5000);
	const l = await label(page);
	const s = await shown(page);
	check(tag + ': premise - both styles were asked for', st.asked.some((u) => u.endsWith('/styles/liberty')) && st.asked.some((u) => u.endsWith('/styles/positron')), st.asked.join(' '));
	return { st, l, s };
}

async function firstStyleFails(browser, origin) {
	// premise: the same tap while the first style is slow but then ARRIVES shows the picked style
	const p = await pickWhileFirstStyleIsFetched(browser, origin, 1500, true, 'a premise');
	if (!p.st)
		return p;
	check('a: premise - a Map tap while the first style is still being fetched, which then arrives, shows the picked style',
		p.l === 'Map: Light' && p.s === 'Map: Light', `button "${p.l}", the map shows ${p.s}`);
	await p.st.ctx.close();
	const r = await pickWhileFirstStyleIsFetched(browser, origin, 1500, false, 'a');
	if (!r.st)
		return r;
	check('a: R6-W1 a Map tap while the first style is still being fetched (its fetch then fails): the button names the style the map shows',
		r.l === r.s, `button says "${r.l}", the map shows ${r.s}: the picked style's JSON came and was never put on the map, and nothing fell back`);
	check('a: no page error', r.st.errors.length === 0, r.st.errors.join(' | '));
	return r.st;
}

async function failedRemoveLeavesNoLiveMap(browser, origin) {
	const st = await open(browser, origin, null);
	const { page } = st;
	if (!await ready(page, 'b'))
		return st;
	await until(() => page.evaluate(() => window.__pilot.map.isStyleLoaded()), 8000);
	// as browser_review5 c: a pick throws inside mapRun, and the map's remove() throws too
	await page.evaluate(() => {
		const m = window.__pilot.map;
		window.__old = m;
		window.__oldRenders = 0;
		m.on('render', () => {
			window.__oldRenders++;
		});
		const real = m.setStyle;
		m.setStyle = function () {
			m.setStyle = real;
			throw new Error('review 6: setStyle failed once');
		};
		m.remove = function () {
			throw new Error('review 6: remove failed');
		};
	});
	await page.click('#style');
	if (!check('b: premise - the throw is counted and a new map is made',
		await until(() => page.evaluate(() => window.__pilot.counts.loopErrors === 1 && !!window.__pilot.map && window.__pilot.map !== window.__old), 20000, 100)))
		return st;
	check('b: premise - one canvas in the map box (R5-W3)', await page.evaluate(() => document.querySelectorAll('#map canvas').length) === 1);
	await until(() => page.evaluate(() => window.__pilot.map.isStyleLoaded()), 8000);
	await sleep(1000);
	const before = await page.evaluate(() => window.__oldRenders);
	// the box changes size (a rotation): whoever still watches it draws again
	await page.evaluate(() => {
		document.getElementById('map').style.height = '200px';
	});
	await sleep(1500);
	await page.evaluate(() => {
		document.getElementById('map').style.height = '260px';
	});
	await sleep(1500);
	const r = await page.evaluate(() => {
		const c = window.__old.getCanvas();
		const g = c.getContext('webgl2') || c.getContext('webgl');
		return { renders: window.__oldRenders, lost: !g || g.isContextLost(), removed: window.__old._removed === true };
	});
	check('b: R6-W2 a map whose remove() threw is stopped, not only hidden: it draws nothing more when the map box changes size',
		r.renders === before, `the old map drew ${r.renders - before} more frames after two resizes of #map (WebGL context lost: ${r.lost})`);
	check('b: R6-W2 its WebGL context is released', r.lost, 'the old map\'s context is still alive beside the new map\'s');
	return st;
}

async function main() {
	const { chromium } = createRequire(import.meta.url)('playwright');
	const server = await serve(WEB);
	const origin = `http://127.0.0.1:${server.address().port}`;
	const browser = await chromium.launch({ args: GL_FLAGS });
	try {
		console.log(`# Chromium ${browser.version()}, bundle ${WEB}`);
		const runs = { a: () => firstStyleFails(browser, origin), b: () => failedRemoveLeavesNoLiveMap(browser, origin) };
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
