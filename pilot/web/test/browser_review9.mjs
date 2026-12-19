#!/usr/bin/env node
// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
//
// Review round 9: page-side findings, each a check that fails on the code as reviewed (107653e).
//   node pilot/web/test/browser_review9.mjs        exit 0 = every check passed, 1 = a check failed
//   R9_ONLY=a                                       one scenario
// Same sandbox as browser_review8.mjs (headless Chromium, software WebGL, a fake bridge; __pause(true) is a hidden
// WebView: requestAnimationFrame callbacks are held, timers go on).
//
// a. R9-W1 (FAILS on 107653e) see hiddenOsm below.
// b, c, d pass on 107653e and are kept for the fix: a vector style rebuilt while hidden is not timed out (its read
//    needs no frame); a style that answers after its deadline changes nothing; a context loss and picks during the
//    wait still end on a style the button names.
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
const ONLY = process.env.R9_ONLY || '';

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
	// timers the page arms: all of them, and those past what a browser can hold (2^31 - 1 ms fires at once)
	const st = window.setTimeout.bind(window);
	window.__timers = 0;
	window.__hugeTimers = 0;
	window.setTimeout = (fn, ms, ...rest) => {
		window.__timers++;
		if (ms > 2147483647)
			window.__hugeTimers++;
		return st(fn, ms, ...rest);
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



const label = (page) => page.evaluate(() => document.getElementById('style').textContent);
const frames = (page) => page.evaluate(() => window.__frames);

// noGl: no new WebGL context can be made until window.__glBack()
const CORS = { 'access-control-allow-origin': '*' };
const STYLE_WAIT_MS = Number(process.env.R9_STYLE_WAIT_MS) || 25000;
const one = (id, color) => JSON.stringify({ version: 8, sources: {}, layers: [{ id, type: 'background', paint: { 'background-color': color } }] });
const FIRST = one('first', '#602040');
const LIGHT = one('light', '#206040');
// what the map shows, in the button's words; 'nothing' = no style on the map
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
	const ids = (s.layers || []).map((l) => l.id);
	if (ids.includes('first'))
		return 'Map: Streets';
	if (ids.includes('light'))
		return 'Map: Light';
	return Object.keys(s.sources || {}).includes('osm') ? 'Map: OSM tiles' : 'another style';
});
const answer = (route, body) => route.fulfill({ status: 200, headers: CORS, contentType: 'application/json', body });
const gone = (route) => route.fulfill({ status: 404, headers: CORS, contentType: 'text/plain', body: 'not found' });

// streets / light: 'ok', 'gone' (404) or 'silent' (the request is taken and never answered)
async function scene(browser, origin, streets, light) {
	const held = [];
	const how = { '/styles/liberty': [streets, FIRST], '/styles/positron': [light, LIGHT] };
	const st = await open(browser, origin, async (url, route) => {
		const k = Object.keys(how).find((x) => url.endsWith(x));
		if (!k)
			return false;
		if (how[k][0] === 'ok')
			await answer(route, how[k][1]);
		else if (how[k][0] === 'gone')
			await gone(route);
		else
			held.push(route);
		return true;
	});
	st.release = async () => {
		for (const r of held)
			await r.abort().catch(() => {});
	};
	return st;
}

async function up(page, tag) {
	if (!check(tag + ': the page posts ready', await until(async () => kind(await msgs(page), 'ready')[0], 8000)))
		return false;
	return check(tag + ': premise - a map', await until(() => page.evaluate(() => !!window.__pilot.map), 8000));
}
const settled = (page, want) => until(async () => (await shown(page)) === want && (await label(page)) === want, 8000);


const lose = (page) => page.evaluate(() => {
	const c = window.__pilot.map.getCanvas();
	const g = c.getContext('webgl2') || c.getContext('webgl');
	g.getExtension('WEBGL_lose_context').loseContext();
});
const rebuilt = (page, n) => until(async () => kind(await msgs(page), 'ctxrestored').length >= n, 8000);
const timers = (page) => page.evaluate(() => ({ all: window.__timers, huge: window.__hugeTimers }));


// a. R9-W1 the 10 s style deadline (R8-W1) also times a style that has nothing to fetch. A map BUILT on OSM tiles
//    (a rebuild after a context loss while OSM tiles is the style in use: picked, or the fallback of an offline
//    start) is "read" only at MapLibre's styledata, and MapLibre loads an inline style on an animation frame
//    (Style.loadJSON -> browser.frameAsync). A hidden WebView makes no frames, so 10 s after a rebuild in the
//    background the deadline fires for a style that cannot fail:
//      - 'osm' goes into styleFailed for the life of the page: mapFallback() answers null from then on, so a
//        vector style that cannot be read later leaves a blank map under a button naming it (spec A14: "falls back
//        to osm");
//      - the "nothing left to try" branch sets since = now + 1e12 and the next pass arms sleep(~1e12 ms): past
//        2^31 - 1 ms a browser timer fires at once, so mapRun spins (hundreds of passes a second) until a frame
//        comes - for as long as the pilot stays behind another app.
async function hiddenOsm(browser, origin) {
	const st = await scene(browser, origin, 'gone', 'gone');
	const { page } = st;
	if (!await up(page, 'a') || !check('a: premise - no vector style can be read: OSM tiles', await settled(page, 'Map: OSM tiles')))
		return st;
	await page.evaluate(() => window.__pause(true)); // behind another app: no frames, timers go on
	await lose(page);
	if (!check('a: premise - the map is built again while hidden (ctxrestored)', await rebuilt(page, 1)))
		return st;
	await sleep(11500); // past the style deadline of the rebuilt map
	const t0 = await timers(page);
	await sleep(2000);
	const t1 = await timers(page);
	check('a: R9-W1 a map rebuilt on OSM tiles while hidden arms no timer past 2^31 - 1 ms (it fires at once)',
		t1.huge === 0, `${t1.huge} such timers so far`);
	check('a: R9-W1 ... and its loop does not spin while hidden: under 40 timers in 2 s',
		t1.all - t0.all < 40, `${t1.all - t0.all} timers armed in 2 s`);
	await page.evaluate(() => window.__pause(false));
	if (!check('a: premise - back in front the map shows OSM tiles', await settled(page, 'Map: OSM tiles'), `button "${await label(page)}", the map shows ${await shown(page)}`))
		return st;
	await page.click('#style'); // Light, whose address answers 404
	check('a: R9-W1 afterwards a picked style that cannot be read still falls back to OSM tiles',
		await settled(page, 'Map: OSM tiles'), `button "${await label(page)}", the map shows ${await shown(page)}: OSM tiles was recorded as failed by the deadline`);
	check('a: no page error', st.errors.length === 0, st.errors.join(' | ').slice(0, 300));
	return st;
}

async function hiddenVector(browser, origin) {
	const st = await scene(browser, origin, 'ok', 'ok');
	const { page } = st;
	if (!await up(page, 'b') || !check('b: premise - Streets is on the map', await settled(page, 'Map: Streets')))
		return st;
	await page.evaluate(() => window.__pause(true));
	await lose(page);
	if (!check('b: premise - rebuilt while hidden', await rebuilt(page, 1)))
		return st;
	await sleep(12000);
	await page.evaluate(() => window.__pause(false));
	check('b: kept - a readable vector style rebuilt while hidden for 12 s is still Streets', await settled(page, 'Map: Streets'), `button "${await label(page)}", shows ${await shown(page)}`);
	check('b: no page error', st.errors.length === 0, st.errors.join(' | '));
	return st;
}

async function lateStyle(browser, origin) {
	// the first style answers after 12 s with a good style
	const held = [];
	const st = await open(browser, origin, async (url, route) => {
		if (url.endsWith('/styles/liberty')) {
			held.push(route);
			return true;
		}
		if (url.endsWith('/styles/positron')) {
			await answer(route, LIGHT);
			return true;
		}
		return false;
	});
	const { page } = st;
	if (!await up(page, 'c'))
		return st;
	check('c: premise - a first style that does not answer falls back at 10 s', await until(async () => (await label(page)) === 'Map: OSM tiles', 13000), await label(page));
	for (const r of held)
		await answer(r, FIRST).catch((e) => console.log('# late answer: ' + e.message));
	await sleep(1500);
	check('c: kept - its answer after the deadline changes nothing: the button names what the map shows', (await label(page)) === (await shown(page)), `button "${await label(page)}", shows ${await shown(page)}`);
	await page.click('#style'); // Light ok
	check('c: kept - Light can then be picked', await settled(page, 'Map: Light'), `button "${await label(page)}", shows ${await shown(page)}`);
	check('c: no page error', st.errors.length === 0, st.errors.join(' | '));
	return st;
}

async function lossInWait(browser, origin) {
	const st = await scene(browser, origin, 'silent', 'silent');
	const { page } = st;
	if (!await up(page, 'd'))
		return st;
	await sleep(5000);
	await lose(page);
	check('d: premise - a context loss 5 s into the wait: rebuilt', await rebuilt(page, 1));
	const ok = await until(async () => (await label(page)) === 'Map: OSM tiles' && (await shown(page)) === 'Map: OSM tiles', 14000);
	check('d: kept - the rebuilt map falls back to OSM tiles', ok, `button "${await label(page)}", shows ${await shown(page)}`);
	await page.click('#style'); // positron silent
	await sleep(3000);
	await page.click('#style'); // osm
	await sleep(300);
	await page.click('#style'); // liberty silent
	const ok2 = await until(async () => (await label(page)) === 'Map: OSM tiles' && (await shown(page)) === 'Map: OSM tiles', 14000);
	check('d: kept - picks during the wait (Light silent, OSM tiles, Streets silent) end on OSM tiles', ok2, `button "${await label(page)}", shows ${await shown(page)}`);
	const t = await timers(page);
	check('d: kept - no timer past 2^31 - 1 ms', t.huge === 0, `${t.huge}`);
	check('d: no page error', st.errors.length === 0, st.errors.join(' | '));
	await st.release();
	return st;
}

async function main() {
	const { chromium } = createRequire(import.meta.url)('playwright');
	const server = await serve(WEB);
	const origin = `http://127.0.0.1:${server.address().port}`;
	const browser = await chromium.launch({ args: GL_FLAGS });
	try {
		console.log(`# Chromium ${browser.version()}, bundle ${WEB}`);
		const runs = { a: () => hiddenOsm(browser, origin), b: () => hiddenVector(browser, origin), c: () => lateStyle(browser, origin), d: () => lossInWait(browser, origin) };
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
