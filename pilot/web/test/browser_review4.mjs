#!/usr/bin/env node
// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
//
// Review round 4: page-side findings, each a check that fails on the code as reviewed (f3ec451).
//   node pilot/web/test/browser_review4.mjs        exit 0 = every check passed, 1 = a check failed
//   R4_ONLY=a|b|c|d                                 one scenario
// Same sandbox as browser_review1.mjs (headless Chromium, software WebGL, a fake bridge).
//
// a. R4-W1 one state with a latitude MapLibre refuses (outside -90..90: view_logic passes any finite number on)
//    throws inside frame(), the rAF tick, before it asks for the next frame: the frame loop is dead for the rest
//    of the page's life - the marker never moves again, fps / jank / pan_fps are measured from nothing. e98955c
//    removed the try / catch that was around the marker lines.
// b. R4-W2 mapRun is started with `void mapRun(...)` and nothing looks after it: one throw inside the loop (here
//    setStyle, made to throw once) ends the map's whole life silently - the Map button is dead and a lost
//    context is never rebuilt (CLAUDE.md "Supervised loops": a lifecycle loop that throws is restarted, it never
//    ends silently).
// c. R4-W3 a Map-button pick during the 2 s restore wait is served the moment the new map is made, before that
//    map's first style was read: mapCommand clears the map's `read` Flag, then the FIRST style's styledata sets
//    it, so the picked style's failed fetch is taken for "a style that was read" and there is no fallback - the
//    button names a style the map does not show (R2-W2 again). Before e98955c a pick was served at the click.
// d. (kept as a regression check, passes) a pick while no map can be made is served, and the map made later has it.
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
const ONLY = process.env.R4_ONLY || '';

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



const PICKS = Number(process.env.R4_PICKS || 1);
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

async function badLatitude(browser, origin, states) {
	const st = await open(browser, origin, null);
	const { page } = st;
	if (!await ready(page, 'a'))
		return st;
	for (const s of states.slice(0, 5)) {
		await send(page, s);
		await sleep(100);
	}
	const f0 = await frames(page);
	await sleep(500);
	const f1 = await frames(page);
	if (!check('a: premise - the frame loop runs', f1 - f0 > 5, `${f1 - f0} frames in 0.5 s`))
		return st;
	const bad = JSON.parse(states[5]);
	bad.fix.lat = 95.5; // finite, so view_logic and render() pass it on
	await send(page, JSON.stringify(bad));
	await sleep(300);
	for (const s of states.slice(6, 12)) { // the receiver goes on with good positions
		await send(page, s);
		await sleep(100);
	}
	const f2 = await frames(page);
	await sleep(1000);
	const f3 = await frames(page);
	check('a: R4-W1 after one state with a latitude outside -90..90 the page still draws frames', f3 - f2 > 5,
		`${f3 - f2} frames in the second after it; page errors: ${st.errors.map((e) => e.split('\n')[0]).join(' | ')}`);
	const at = () => page.evaluate(() => {
		const el = document.querySelector('#map .maplibregl-marker');
		return el ? el.style.transform : null;
	});
	const t0 = await at();
	const far = JSON.parse(states[12]);
	far.fix.lon += 0.002; // about 220 m east: tens of pixels at zoom 15
	await send(page, JSON.stringify(far));
	await sleep(500);
	const t1 = await at();
	check('a: R4-W1 the marker still follows the positions after it', t0 !== null && t1 !== t0, `marker transform "${t0}" -> "${t1}"`);
	return st;
}

async function loopThatThrows(browser, origin) {
	const st = await open(browser, origin, null);
	const { page } = st;
	if (!await ready(page, 'b'))
		return st;
	await until(() => page.evaluate(() => window.__pilot.map.isStyleLoaded()), 8000);
	// one failure inside the loop: the map refuses one setStyle
	await page.evaluate(() => {
		const m = window.__pilot.map;
		const real = m.setStyle;
		m.setStyle = function (...a) {
			m.setStyle = real;
			throw new Error('review 4: setStyle failed once');
		};
	});
	const l0 = await label(page);
	await page.click('#style');
	await sleep(300);
	await page.click('#style');
	await sleep(500);
	const l2 = await label(page);
	// Offline, a picked vector style cannot be read and falls back to OSM tiles at once (R4-W3), so the label ends
	// where it was; what shows the loop is alive is that a click still makes the map ask for the picked style.
	const styleAsks = () => st.asked.filter((u) => u.includes('tiles.openfreemap.org/styles/')).length;
	const a0 = styleAsks();
	await page.click('#style');
	await sleep(500);
	const l3 = await label(page);
	check('b: R4-W2 after one throw inside mapRun the Map button still reaches the map (the picked style is asked for)',
		styleAsks() > a0, `labels: "${l0}" -> (throw) -> "${l2}" -> "${l3}", style requests ${a0} -> ${styleAsks()}`);
	const err = await lose(page, false);
	if (!check('b: premise - a loss can be forced', err === null, err || ''))
		return st;
	const back = await until(() => page.evaluate(() => window.__pilot.counts.ctxRebuilt >= 1), 8000, 250);
	check('b: R4-W2 after one throw inside mapRun a lost context is still rebuilt', back,
		`8 s after the loss: ${JSON.stringify(await page.evaluate(() => window.__pilot.counts))}`);
	return st;
}

const sources = (page) => page.evaluate(() => {
	const m = window.__pilot.map;
	const s = m && m.getStyle();
	return s ? Object.keys(s.sources || {}) : [];
});

// Offline phone (nothing outside the bundle answers): the map shows the OSM fallback. Its context is lost and the
// person taps Map during the 2 s restore wait.
async function pickDuringRestoreWait(browser, origin) {
	// a fetch that fails takes a moment on a real network (name lookup, timeout): 400 ms here
	const st = await open(browser, origin, async (url, route) => {
		if (!url.includes('/styles/'))
			return false;
		await sleep(400);
		await route.abort();
		return true;
	});
	const { page } = st;
	if (!await ready(page, 'c'))
		return st;
	if (!check('c: premise - the blocked default style fell back to OSM tiles', await until(async () => await label(page) === 'Map: OSM tiles', 8000), await label(page)))
		return st;
	await until(() => page.evaluate(() => window.__pilot.map.isStyleLoaded()), 8000);
	const err = await lose(page, false);
	if (!check('c: premise - a loss can be forced', err === null, err || ''))
		return st;
	check('c: premise - ctxlost is posted', await until(async () => kind(await msgs(page), 'ctxlost').length === 1, 2000));
	const asked0 = st.asked.filter((u) => u.includes('/styles/')).length;
	for (let k = 0; k < PICKS; k++)
		await page.click('#style'); // OSM tiles -> Streets (-> ...), none of which can be read
	const back = await until(() => page.evaluate(() => window.__pilot.counts.ctxRebuilt === 1 && !!window.__pilot.map), 8000, 100);
	check('c: premise - the map is rebuilt once', back, JSON.stringify(await page.evaluate(() => window.__pilot.counts)));
	check('c: premise - the pick was served after the rebuild (the picked style was asked for)',
		await until(() => st.asked.filter((u) => u.includes('/styles/')).length > asked0, 5000));
	await sleep(4000);
	const l = await label(page);
	const src = await sources(page);
	const shown = src.includes('osm') ? 'Map: OSM tiles' : 'another style';
	check('c: R4-W3 a pick made during the restore wait, of a style that cannot be read, falls back: the button names the style the map shows',
		l === shown, `button says "${l}", the map's sources are [${src}] (${shown})`);
	check('c: no page error', st.errors.length === 0, st.errors.join(' | '));
	return st;
}

async function pickWhileNoMap(browser, origin) {
	const st = await open(browser, origin, null);
	const { page } = st;
	if (!await ready(page, 'd'))
		return st;
	await until(async () => await label(page) === 'Map: OSM tiles', 8000);
	const l0 = await label(page);
	const err = await lose(page, true);
	if (!check('d: premise - a loss can be forced', err === null, err || ''))
		return st;
	await sleep(3500);
	check('d: premise - no map could be made', await page.evaluate(() => !window.__pilot.map));
	await page.click('#style');
	await sleep(300);
	const l1 = await label(page);
	check('d: a pick while no map can be made changes the label', l1 !== l0, `"${l0}" -> "${l1}"`);
	await page.evaluate(() => window.__glBack());
	const back = await until(() => page.evaluate(() => !!window.__pilot.map), 15000, 250);
	check('d: the map comes back', back);
	check('d: no page error', st.errors.length === 0, st.errors.join(' | '));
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
		const runs = { a: () => badLatitude(browser, origin, states), b: () => loopThatThrows(browser, origin),
			c: () => pickDuringRestoreWait(browser, origin), d: () => pickWhileNoMap(browser, origin) };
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
