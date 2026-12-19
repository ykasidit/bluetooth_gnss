#!/usr/bin/env node
// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
//
// Review round 2: page-side findings, each a check that fails on the code as reviewed (2c3224b).
//   node pilot/web/test/browser_review2.mjs        exit 0 = every check passed, 1 = a check failed
//   R2_ONLY=a|b|c                                   one scenario
// Same sandbox as browser_review1.mjs (headless Chromium, software WebGL, a fake bridge).
//
// a. R2-W1 (from the R1-W3 fix) a measure taken while the page is hidden has no frame numbers left: app.js
//    empties frameTimes at every visibilitychange, so the page's own 60 s measure that fires behind another app
//    (measure.sh pulls the report with the Flutter app in front) carries no fps and "jank": 0 - a number for
//    frames nobody looked at - and replaces the good measure Java asked for in onPause.
// b. R2-W2 (from the R1-W1 fix) a style the person picks with the button that cannot be read does not fall
//    back once another style is loaded: map.setStyle() keeps the old style while it fetches the new one, the
//    error handler returns on m.isStyleLoaded(), and the button names a style the map does not show.
// c. R2-W3 a style address answered with something that is not a style (a sign-in page of a Wi-Fi network,
//    200 text/html) is "a style that cannot be read" too: the error text has none of style / fetch / load /
//    network, so there is no fallback and the map stays empty under "Map: Streets".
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
const ONLY = process.env.R2_ONLY || '';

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


const label = (page) => page.evaluate(() => document.getElementById('style').textContent);
const sources = (page) => page.evaluate(() => {
	const m = window.__pilot.map;
	const s = m && m.getStyle();
	return s ? Object.keys(s.sources || {}) : [];
});

async function hiddenMeasureKeepsFrames(browser, origin, states) {
	const st = await open(browser, origin, null);
	const { page } = st;
	if (!check('a: the page posts ready', await until(async () => kind(await msgs(page), 'ready')[0], 8000)))
		return st;
	for (const s of states.slice(0, 20)) {
		await send(page, s);
		await sleep(100);
	}
	await sleep(2000);
	const m0 = await measure(page);
	if (!check('a: premise - a measure with fps while the page is shown', m0 && Number.isFinite(m0.fps) && m0.fps > 5, JSON.stringify(m0)))
		return st;
	// Another app comes in front: the WebView is hidden and makes no frames, its timers still run.
	await page.evaluate(() => window.__pause(true));
	await sleep(1500);
	const m1 = await measure(page); // the page's own 60 s timer does exactly this call
	if (!check('a: premise - the hidden page still answers with a measure', m1, 'no measure'))
		return st;
	check('a: R2-W1 a measure taken while hidden still has the fps of the frames last drawn',
		Number.isFinite(m1.fps) && m1.fps >= 0.8 * m0.fps,
		`${m0.fps.toFixed(1)} fps while shown; hidden measure: fps ${JSON.stringify(m1.fps)}, jank ${JSON.stringify(m1.jank)}`);
	check('a: R2-W1 a measure with no frame window does not say "jank": 0', Number.isFinite(m1.fps) || !('jank' in m1),
		`fps ${JSON.stringify(m1.fps)}, jank ${JSON.stringify(m1.jank)}`);
	return st;
}

// Offline phone: nothing outside the bundle answers. The default style falls back to OSM tiles (spec), then the
// person taps the style button.
async function pickedStyleThatCannotBeRead(browser, origin) {
	const st = await open(browser, origin, null);
	const { page } = st;
	if (!check('b: the page posts ready', await until(async () => kind(await msgs(page), 'ready')[0], 8000)))
		return st;
	if (!check('b: premise - the blocked default style fell back to OSM tiles',
		await until(async () => await label(page) === 'Map: OSM tiles', 8000), await label(page)))
		return st;
	await until(() => page.evaluate(() => window.__pilot.map.isStyleLoaded()), 8000);
	// since R8-W2 a tap continues from the style last PICKED (Streets failed, so the next is Light): any vector style
	const picked = (u) => /\/styles\/(liberty|positron)/.test(u);
	const asked0 = st.asked.filter(picked).length;
	await page.click('#style'); // OSM tiles -> Streets, which still cannot be read
	check('b: premise - the picked style was asked for', await until(() => st.asked.filter(picked).length > asked0, 5000));
	await sleep(4000);
	const l = await label(page);
	const src = await sources(page);
	const shown = src.includes('osm') ? 'Map: OSM tiles' : 'another style';
	check('b: R2-W2 after a picked style could not be read the button names the style the map shows',
		l === shown, `button says "${l}", the map's sources are [${src}] (${shown})`);
	return st;
}

async function styleAddressAnswersWithAPage(browser, origin) {
	const st = await open(browser, origin, async (url, route) => {
		if (url.startsWith('https://tiles.openfreemap.org/styles/')) {
			await route.fulfill({ status: 200, contentType: 'text/html', headers: { 'access-control-allow-origin': '*' },
				body: '<!DOCTYPE html><html><body>Sign in to this network</body></html>' });
			return true;
		}
		return false;
	});
	const { page } = st;
	if (!check('c: the page posts ready', await until(async () => kind(await msgs(page), 'ready')[0], 8000)))
		return st;
	check('c: premise - the style address was asked for', await until(() => st.asked.some((u) => u.includes('/styles/liberty')), 8000));
	const fell = await until(async () => await label(page) === 'Map: OSM tiles', 6000);
	check('c: R2-W3 a style address that answers with a page, not a style, falls back to OSM tiles', fell,
		`button says "${await label(page)}", the map's sources are [${await sources(page)}]`);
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
		const runs = { a: () => hiddenMeasureKeepsFrames(browser, origin, states),
			b: () => pickedStyleThatCannotBeRead(browser, origin), c: () => styleAddressAnswersWithAPage(browser, origin) };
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
