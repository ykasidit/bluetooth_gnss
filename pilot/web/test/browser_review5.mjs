#!/usr/bin/env node
// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
//
// Review round 5: page-side findings, each a check that fails on the code as reviewed (7d87230).
//   node pilot/web/test/browser_review5.mjs        exit 0 = every check passed, 1 = a check failed
//   R5_ONLY=a|b|c                                   one scenario
// Same sandbox as browser_review4.mjs (headless Chromium, software WebGL, a fake bridge).
//
// a. R5-W1 the round-4 fix made the fallback go by the error's address, "whatever the read flag says" - but only for
//    an error that HAS an address. What a captive portal / sign-in page answers (200, not a style: R2-W3) gives an
//    error without one, and that path still asks the read flag, which the first style's late styledata sets after the
//    pick cleared it (R4-W3's race, unchanged on this path): a pick made during the restore wait gets no fallback and
//    the button names a style the map does not show.
// b. R5-W2 panStart (the frames of a pan in progress) is emptied only by the map's moveend. A pan that the context
//    loss cuts short has none (the map is removed; its events are ignored by `m === map`), and frame() goes on
//    pushing one time per frame into it with no cap (frameTimes has FRAMES_KEEP): 60 numbers a second for as long as
//    the page stays in front and nobody moves the map - a leak in a page meant to run for days.
// c. R5-W3 "the map it held is removed" (mapSupervise) and mapRun's own removal after a loss are `try { m.remove() }
//    catch {}`: when remove() throws - the case both comments name - the old map's canvas, WebGL context and controls
//    stay in #map and the next map is built beside them; nothing empties the box (noMap() does, but it is only
//    called when no map can be made). One more canvas and context per throw.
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
const ONLY = process.env.R5_ONLY || '';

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

// What a captive portal answers for every address: 200 and its sign-in page.
async function portalPickDuringRestoreWait(browser, origin) {
	const st = await open(browser, origin, async (url, route) => {
		if (!url.includes('/styles/'))
			return false;
		await sleep(400);
		await route.fulfill({ status: 200, contentType: 'text/html', body: '<html><body>Sign in to this network</body></html>' });
		return true;
	});
	const { page } = st;
	if (!await ready(page, 'a'))
		return st;
	if (!check('a: premise - the default style, answered by a sign-in page, fell back to OSM tiles (R2-W3)',
		await until(async () => await label(page) === 'Map: OSM tiles', 8000), await label(page)))
		return st;
	await until(() => page.evaluate(() => window.__pilot.map.isStyleLoaded()), 8000);
	// premise: with nothing racing, a pick of a style the portal answers falls back
	await page.click('#style');
	await sleep(2500);
	if (!check('a: premise - a pick on a settled map, answered by the sign-in page, falls back', await label(page) === 'Map: OSM tiles', await label(page)))
		return st;
	await until(() => page.evaluate(() => window.__pilot.map.isStyleLoaded()), 8000);
	const err = await lose(page, false);
	if (!check('a: premise - a loss can be forced', err === null, err || ''))
		return st;
	check('a: premise - ctxlost is posted', await until(async () => kind(await msgs(page), 'ctxlost').length === 1, 2000));
	const asked0 = st.asked.filter((u) => u.includes('/styles/')).length;
	// since R8-W2 a tap continues from the style last PICKED: Streets (default, failed) -> Light (failed above) ->
	// OSM tiles -> Streets. Two taps in the restore wait end on Streets, which the portal answers.
	await page.click('#style');
	await page.click('#style');
	const back = await until(() => page.evaluate(() => window.__pilot.counts.ctxRebuilt === 1 && !!window.__pilot.map), 8000, 100);
	check('a: premise - the map is rebuilt once', back, JSON.stringify(await page.evaluate(() => window.__pilot.counts)));
	check('a: premise - the pick was served after the rebuild (the picked style was asked for)',
		await until(() => st.asked.filter((u) => u.includes('/styles/')).length > asked0, 5000));
	await sleep(4000);
	const l = await label(page);
	const src = await sources(page);
	const shown = src.includes('osm') ? 'Map: OSM tiles' : 'another style';
	check('a: R5-W1 a pick made during the restore wait, answered by a sign-in page, falls back: the button names the style the map shows',
		l === shown, `button says "${l}", the map's sources are [${src}] (${shown})`);
	check('a: no page error', st.errors.length === 0, st.errors.join(' | '));
	return st;
}

async function panCutByContextLoss(browser, origin, states) {
	const st = await open(browser, origin, null);
	const { page } = st;
	if (!await ready(page, 'b'))
		return st;
	await send(page, states[0]);
	await until(() => page.evaluate(() => window.__pilot.map.isStyleLoaded()), 8000);
	await sleep(500);
	check('b: premise - no pan in progress', await page.evaluate(() => window.__pilot.panLen()) === -1,
		String(await page.evaluate(() => window.__pilot.panLen())));
	// premise: a whole drag ends its own record
	const box = await page.locator('#map').boundingBox();
	const cx = box.x + box.width / 2, cy = box.y + box.height / 2;
	await page.mouse.move(cx, cy);
	await page.mouse.down();
	await page.mouse.move(cx + 30, cy + 10, { steps: 5 });
	await page.mouse.up();
	check('b: premise - after a whole drag the record of the pan is closed',
		await until(() => page.evaluate(() => window.__pilot.panLen() === -1), 5000), String(await page.evaluate(() => window.__pilot.panLen())));
	// the finger is on the map, moving, when the context is lost
	await page.mouse.move(cx, cy);
	await page.mouse.down();
	await page.mouse.move(cx + 40, cy + 20, { steps: 8 });
	if (!check('b: premise - a drag in progress is being recorded', await until(() => page.evaluate(() => window.__pilot.panLen() >= 0), 2000)))
		return st;
	const err = await lose(page, false);
	if (!check('b: premise - a loss can be forced', err === null, err || ''))
		return st;
	const back = await until(() => page.evaluate(() => window.__pilot.counts.ctxRebuilt === 1 && !!window.__pilot.map), 8000, 100);
	check('b: premise - the map is rebuilt', back);
	await page.mouse.up();
	await sleep(500);
	const n0 = await page.evaluate(() => window.__pilot.panLen());
	await sleep(3000);
	const n1 = await page.evaluate(() => window.__pilot.panLen());
	check('b: R5-W2 a pan cut short by a context loss stops being recorded (nothing grows with every frame)',
		n1 === -1 || n1 === n0, `the pan record held ${n0} frame times 0.5 s after the rebuild and ${n1} three seconds later (frameTimes is capped at 600; this has no cap)`);
	return st;
}

// removeThrows: the map's remove() fails too - the case both catch blocks in app.js name ("a map that threw may
// throw again on remove", "a lost context can throw on remove").
const throwOnPick = (page, removeThrows) => page.evaluate((rm) => {
	const m = window.__pilot.map;
	const real = m.setStyle;
	m.setStyle = function () {
		m.setStyle = real;
		throw new Error('review 5: setStyle failed once');
	};
	if (rm)
		m.remove = function () {
			throw new Error('review 5: remove failed');
		};
}, removeThrows);
const canvases = (page) => page.evaluate(() => document.querySelectorAll('#map canvas').length);

async function oneMapAfterAThrow(browser, origin) {
	const st = await open(browser, origin, null);
	const { page } = st;
	if (!await ready(page, 'c'))
		return st;
	await until(() => page.evaluate(() => window.__pilot.map.isStyleLoaded()), 8000);
	await throwOnPick(page, false);
	await page.click('#style');
	await until(() => page.evaluate(() => window.__pilot.counts.loopErrors === 1 && !!window.__pilot.map), 8000, 100);
	check('c: premise - after a throw inside mapRun the supervisor leaves one map and one canvas', await canvases(page) === 1, String(await canvases(page)));
	for (let k = 2; k <= 4; k++) {
		await throwOnPick(page, true);
		await page.click('#style');
		if (!check(`c: premise - throw ${k} is counted and a map is made again`,
			await until(() => page.evaluate((n) => window.__pilot.counts.loopErrors === n && !!window.__pilot.map, k), 20000, 100),
			JSON.stringify(await page.evaluate(() => window.__pilot.counts))))
			return st;
	}
	check('c: R5-W3 a map whose remove() throws is not left under the next one (one canvas, one WebGL context, in the map box)',
		await canvases(page) === 1, `${await canvases(page)} canvases in #map after three such throws: each old map's canvas and context stay`);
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
		const runs = { a: () => portalPickDuringRestoreWait(browser, origin), b: () => panCutByContextLoss(browser, origin, states),
			c: () => oneMapAfterAThrow(browser, origin) };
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
