#!/usr/bin/env node
// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
//
// Review round 8: page-side findings, each a check that fails on the code as reviewed (973e405).
//   node pilot/web/test/browser_review8.mjs        exit 0 = every check passed, 1 = a check failed
//   R8_ONLY=a                                       one scenario
//   R8_STYLE_WAIT_MS=25000                          how long a style may stay unanswered before the page must act
// Same sandbox as browser_review7.mjs (headless Chromium, software WebGL, a fake bridge).
//
// a. R8-W1 a style address that takes the connection and never answers (a captive network, a stalled mobile link: no
//    error event ever comes). The wait for a style has no timeout - the one wait of mapRun that is not bounded
//    (CLAUDE.md "every wait has a timeout") - so nothing falls back. Since 973e405 every style goes in with
//    diff: false, which removes the style on the map AT THE TAP (MapLibre 5.24.2 Map._updateStyle: style._remove,
//    then a new Style that loads the address): a Map tap on a loaded, working map now leaves a blank map for as
//    long as the picked address does not answer, with the button naming a style that is not there (before, the
//    shown style stayed until the new one was read). The first style: the same blank map, OSM tiles never tried.
// b. R8-W2 "Light" cannot be picked while "Streets" cannot be read. A fallback sets styleId to osm, and the Map
//    button asks nextMapStyle(osm) = liberty: every tap asks Streets again, falls back again, and positron - which
//    answers - is never asked. (Its own address gone or damaged is enough: one style of two.)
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
const ONLY = process.env.R8_ONLY || '';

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



const label = (page) => page.evaluate(() => document.getElementById('style').textContent);
const frames = (page) => page.evaluate(() => window.__frames);

// noGl: no new WebGL context can be made until window.__glBack()
const CORS = { 'access-control-allow-origin': '*' };
const STYLE_WAIT_MS = Number(process.env.R8_STYLE_WAIT_MS) || 25000;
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

async function silentStyle(browser, origin) {
	// premise: the same tap with an address that answers 404 falls back at once
	const p = await scene(browser, origin, 'ok', 'gone');
	if (await up(p.page, 'a premise') && check('a: premise - Streets is on the map', await settled(p.page, 'Map: Streets'))) {
		await p.page.click('#style');
		check('a: premise - a picked style that answers 404 falls back to OSM tiles', await settled(p.page, 'Map: OSM tiles'), `button "${await label(p.page)}", the map shows ${await shown(p.page)}`);
	}
	await p.ctx.close();

	const st = await scene(browser, origin, 'ok', 'silent');
	const { page } = st;
	if (!await up(page, 'a') || !check('a: premise - Streets is on the map', await settled(page, 'Map: Streets')))
		return st;
	await page.click('#style'); // Streets -> Light, whose address never answers
	check('a: premise - the picked style was asked for', await until(() => st.asked.some((u) => u.endsWith('/styles/positron')), 5000));
	const back = await until(async () => (await shown(page)) !== 'nothing', STYLE_WAIT_MS, 250);
	const l = await label(page), s = await shown(page);
	check(`a: R8-W1 a Map tap on a loaded map whose picked style never answers: ${STYLE_WAIT_MS / 1000} s later the map shows a style`,
		back, `the map shows ${s} (blank since the tap: diff: false removed the style that was shown), the button says "${l}"; no wait bounds the style, nothing falls back`);
	check('a: R8-W1 ... and the button names the style the map shows', l === s, `button "${l}", the map shows ${s}`);
	check('a: no page error', st.errors.length === 0, st.errors.join(' | '));
	await st.release();
	await st.ctx.close();

	const f = await scene(browser, origin, 'silent', 'ok');
	if (!await up(f.page, 'a first'))
		return f;
	const back1 = await until(async () => (await shown(f.page)) !== 'nothing', STYLE_WAIT_MS, 250);
	const l1 = await label(f.page), s1 = await shown(f.page);
	check(`a: R8-W1 the FIRST style never answers: ${STYLE_WAIT_MS / 1000} s later the map shows a style (OSM tiles, as for a style that fails)`,
		back1 && l1 === s1, `the map shows ${s1}, the button says "${l1}"`);
	await f.release();
	return f;
}

async function lightBehindStreets(browser, origin) {
	const st = await scene(browser, origin, 'gone', 'ok');
	const { page } = st;
	if (!await up(page, 'b'))
		return st;
	if (!check('b: premise - Streets cannot be read: OSM tiles', await settled(page, 'Map: OSM tiles'), `button "${await label(page)}", the map shows ${await shown(page)}`))
		return st;
	const seen = [];
	for (let i = 0; i < 4; i++) { // the cycle has three styles: four taps pass every one
		await page.click('#style');
		await until(async () => (await shown(page)) !== 'nothing' && (await label(page)) === (await shown(page)), 5000);
		await sleep(700);
		seen.push(await shown(page));
		if (seen[i] === 'Map: Light')
			break;
	}
	check('b: R8-W2 with Streets unreadable and Light readable, the Map button reaches Light',
		seen.includes('Map: Light'), `four taps showed ${seen.join(', ')}; Light was asked for ${st.asked.filter((u) => u.endsWith('/styles/positron')).length} times, Streets ${st.asked.filter((u) => u.endsWith('/styles/liberty')).length} times`);
	check('b: no page error', st.errors.length === 0, st.errors.join(' | '));
	return st;
}

async function main() {
	const { chromium } = createRequire(import.meta.url)('playwright');
	const server = await serve(WEB);
	const origin = `http://127.0.0.1:${server.address().port}`;
	const browser = await chromium.launch({ args: GL_FLAGS });
	try {
		console.log(`# Chromium ${browser.version()}, bundle ${WEB}`);
		const runs = { a: () => silentStyle(browser, origin), b: () => lightBehindStreets(browser, origin) };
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
