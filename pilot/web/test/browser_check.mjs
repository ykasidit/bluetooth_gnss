#!/usr/bin/env node
// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
//
// The spec's "Browser check" (docs/pilot_spec.md, amendments A1-A3, A8, A10, A13): the sandbox stand-in for
// the phone. Loads pilot/web/index.html from a local static server in headless Chromium with a fake bridge and
// replays fixtures/states.ndjson (made by the Java test from the real parser) at 10 Hz.
//
//   node pilot/web/test/browser_check.mjs          exit 0 = every check passed, 1 = a check failed
//   PILOT_WEB_DIR / PILOT_FIXTURE                  another bundle directory / fixture file
//
// Chromium: Playwright's headless build (158 at the time of writing) gives WebGL 1 and 2 on SwiftShader
// (ANGLE over Vulkan) with NO flags, and WEBGL_lose_context works; a context lost through it is never
// restored by the browser itself. The flags below only pin that choice on builds that would pick another
// backend. All network outside the local server is blocked, so the default vector style cannot load: the
// check needs only the map object and its canvas.
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createRequire } from 'node:module';

const HERE = path.dirname(fileURLToPath(import.meta.url));
const WEB = path.resolve(process.env.PILOT_WEB_DIR || path.join(HERE, '..'));
const FIXTURE = path.resolve(process.env.PILOT_FIXTURE || path.join(HERE, 'fixtures', 'states.ndjson'));
const GL_FLAGS = ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'];
const NO_WEBGL_TEXT = 'Map needs WebGL - not available in this WebView';
const MIME = { '.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8',
	'.mjs': 'text/javascript; charset=utf-8', '.css': 'text/css; charset=utf-8', '.json': 'application/json',
	'.png': 'image/png', '.svg': 'image/svg+xml', '.txt': 'text/plain; charset=utf-8' };

const results = [];
function check(name, ok, why = '') {
	results.push({ name, ok: !!ok });
	console.log(`${ok ? 'ok  ' : 'FAIL'} - ${name}${ok || !why ? '' : ': ' + why}`);
	return !!ok;
}

function die(msg) {
	console.log(`FAIL - ${msg}`);
	process.exit(1);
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

// The injected object's shape (WebViewCompat.addWebMessageListener): postMessage(string), onmessage({data}).
function fakeBridge(noWebgl) {
	window.__out = [];
	window.btgnss = {
		postMessage(s) {
			window.__out.push({ at: performance.now(), s: String(s), handler: typeof window.btgnss.onmessage });
		},
		onmessage: null,
	};
	if (noWebgl) {
		const real = HTMLCanvasElement.prototype.getContext;
		HTMLCanvasElement.prototype.getContext = function (kind, ...rest) {
			if (/webgl/i.test(String(kind)))
				return null;
			return real.call(this, kind, ...rest);
		};
	}
}

async function open(browser, origin, { noWebgl = false } = {}) {
	const ctx = await browser.newContext({ viewport: { width: 412, height: 915 } });
	const page = await ctx.newPage();
	const st = { page, ctx, errors: [], outside: [] };
	page.on('pageerror', (e) => st.errors.push(String(e && e.stack || e)));
	await page.route('**/*', (route) => {
		const url = route.request().url();
		if (url.startsWith(origin + '/'))
			return route.continue();
		st.outside.push(url);
		return route.abort();
	});
	await page.addInitScript(fakeBridge, noWebgl);
	await page.goto(origin + '/index.html', { waitUntil: 'load' });
	return st;
}

// Messages the page posted, parsed; a message that is not a JSON object with a string "k" is {bad: text}.
function msgs(page) {
	return page.evaluate(() => window.__out.map((m) => {
		try {
			const o = JSON.parse(m.s);
			if (o && typeof o === 'object' && typeof o.k === 'string')
				return { ...o, _at: m.at, _handler: m.handler };
		} catch { /* reported as bad below */ }
		return { bad: m.s, _at: m.at };
	}));
}

const kind = (list, k) => list.filter((m) => m.k === k);

function send(page, text) {
	return page.evaluate((s) => window.btgnss.onmessage({ data: s }), text);
}

// 10 Hz from inside the page (a timer in the page, like the frame tick of the shell), n states then stop.
function feed(page, states) {
	return page.evaluate((lines) => new Promise((resolve) => {
		let i = 0;
		const id = setInterval(() => {
			if (i >= lines.length) {
				clearInterval(id);
				resolve();
				return;
			}
			window.btgnss.onmessage({ data: lines[i++] });
		}, 100);
	}), states);
}

function domCounts(page) {
	return page.evaluate(() => {
		const map = document.getElementById('map');
		const all = document.querySelectorAll('*').length;
		const inMap = map ? map.querySelectorAll('*').length : 0;
		return { panels: all - inMap, map: inMap };
	});
}

function panels(page, stateText) {
	return page.evaluate(async (text) => {
		const logic = await import('/sky-logic.js');
		const state = JSON.parse(text);
		const sky = document.getElementById('sky');
		const circles = sky ? [...sky.querySelectorAll('circle.sat')] : [];
		const bars = [...document.querySelectorAll('#bars .bar')];
		const want = (state.sats || []).filter((s) => logic.skyPoint(s.el, s.az, 100) !== null);
		const box = sky ? sky.getBoundingClientRect() : { width: 0, height: 0 };
		return {
			skyTag: sky ? sky.tagName.toLowerCase() : null,
			role: sky ? sky.getAttribute('role') : null,
			label: sky ? sky.getAttribute('aria-label') : null,
			live: sky ? sky.getAttribute('aria-live') : null,
			summary: logic.skySummary(state),
			box: [box.width, box.height],
			circles: circles.length,
			wantCircles: want.length,
			wantIds: want.map((s) => s.sys + s.prn).sort(),
			ids: circles.map((c) => c.getAttribute('data-sat')).sort(),
			placed: circles.filter((c) => Number.isFinite(parseFloat(c.getAttribute('cx')))
				&& Number.isFinite(parseFloat(c.getAttribute('cy')))).length,
			places: new Set(circles.map((c) => c.getAttribute('cx') + ',' + c.getAttribute('cy'))).size,
			bars: bars.length,
			wantBars: logic.bars(state.sats).length,
			barsRole: document.getElementById('bars') ? document.getElementById('bars').getAttribute('role') : null,
			barsNamed: bars.filter((b) => b.getAttribute('role') === 'listitem'
				&& (b.getAttribute('aria-label') || '').trim() !== '').length,
			barsWide: bars.filter((b) => b.getBoundingClientRect().width > 0).length,
			demo: document.body.innerText.includes('DEMO'),
		};
	}, stateText);
}

function mapInfo(page) {
	return page.evaluate(() => {
		const c = document.querySelector('#map canvas.maplibregl-canvas');
		const msg = document.getElementById('mapmsg');
		const shown = (el) => !!el && !el.hidden && getComputedStyle(el).display !== 'none'
			&& getComputedStyle(el).visibility !== 'hidden' && el.getBoundingClientRect().height > 0;
		const out = { canvas: !!c, old: !!(c && c.__old), msgShown: shown(msg), msgText: msg ? msg.textContent.trim() : null,
			canvases: document.querySelectorAll('#map canvas').length };
		if (c) {
			const gl = c.getContext('webgl2') || c.getContext('webgl');
			out.gl = !!gl;
			out.lost = gl ? gl.isContextLost() : null;
			out.size = [c.width, c.height];
		}
		return out;
	});
}

// Loses the map's context the way a GPU reset does; restoreMs null = never restored (Chromium's own behaviour).
function loseContext(page, restoreMs) {
	return page.evaluate((ms) => {
		const c = document.querySelector('#map canvas.maplibregl-canvas');
		if (!c)
			return 'no map canvas';
		const gl = c.getContext('webgl2') || c.getContext('webgl');
		const ext = gl && gl.getExtension('WEBGL_lose_context');
		if (!ext)
			return 'no WEBGL_lose_context';
		c.__old = true;
		ext.loseContext();
		if (ms !== null)
			setTimeout(() => {
				try {
					ext.restoreContext();
				} catch { /* the page already removed the map: also a valid order */ }
			}, ms);
		return null;
	}, restoreMs);
}

function p95(values) {
	const s = [...values].sort((a, b) => a - b);
	return s[Math.ceil(0.95 * s.length) - 1];
}

async function withWebgl(browser, origin, states) {
	const st = await open(browser, origin);
	const { page } = st;

	const ready = await until(async () => kind(await msgs(page), 'ready')[0], 5000);
	if (!check('the page posts ready', ready))
		return st;
	check('onmessage is set before ready is posted', ready._handler === 'function', `it was ${ready._handler}`);

	const hasMap = await until(async () => (await mapInfo(page)).canvas, 10000);
	check('the map is created: a MapLibre canvas in #map', hasMap);
	let mi = await mapInfo(page);
	check('the map canvas has a live WebGL context', mi.gl && mi.lost === false, JSON.stringify(mi));
	check('no "needs WebGL" message while the map runs', !mi.msgShown, mi.msgText || '');

	// 10 s at 10 Hz
	const feeding = feed(page, states);
	await sleep(1000);
	const at1 = await domCounts(page);
	const sameNode = await page.evaluate(() => {
		const c = document.querySelector('#sky circle.sat');
		const b = document.querySelector('#bars .bar');
		if (c)
			c.__kept = true;
		if (b)
			b.__kept = true;
		return { circle: c ? c.getAttribute('data-sat') : null, bar: !!b };
	});
	await feeding;
	await sleep(300);
	const at10 = await domCounts(page);
	const all = await msgs(page);
	const bad = all.filter((m) => 'bad' in m);
	check('every message from the page is JSON {"k": ...}', bad.length === 0, bad.length ? bad[0].bad.slice(0, 80) : '');
	const rendered = kind(all, 'rendered');
	const seqs = rendered.map((m) => m.seq);
	check(`10 s at 10 Hz gives >= 95 rendered messages (got ${rendered.length})`, new Set(seqs).size >= 95);
	check('rendered carries the seq of a state that was sent, in order',
		seqs.every((s, i) => Number.isInteger(s) && s >= 1 && s <= states.length && (i === 0 || s > seqs[i - 1])),
		seqs.slice(0, 12).join(','));
	const times = rendered.map((m) => m.ms);
	check('rendered carries a render time in ms', times.length > 0 && times.every((v) => Number.isFinite(v) && v >= 0));
	if (times.length > 0)
		check(`render of a state < 16 ms at p95 (got ${p95(times).toFixed(2)} ms)`, p95(times) < 16);
	check(`panel DOM does not grow: ${at1.panels} nodes after 1 s, ${at10.panels} after 10 s`, at1.panels === at10.panels);
	check(`map DOM does not grow: ${at1.map} nodes after 1 s, ${at10.map} after 10 s`, at10.map <= at1.map + 5);
	const kept = await page.evaluate((id) => {
		const c = id ? document.querySelector(`#sky circle.sat[data-sat="${id}"]`) : null;
		const b = document.querySelector('#bars .bar');
		return { circle: !!(c && c.__kept), bar: !!(b && b.__kept) };
	}, sameNode.circle);
	check('satellite circles are updated in place, not rebuilt', kept.circle);
	check('bar rows are updated in place, not rebuilt', kept.bar);

	const last = states[states.length - 1];
	const p = await panels(page, last);
	check('a visible DEMO label', p.demo);
	check('the sky view is an SVG with a size', p.skyTag === 'svg' && p.box[0] > 0 && p.box[1] > 0, JSON.stringify(p.box));
	check(`one circle per satellite with a position (${p.circles} of ${p.wantCircles})`,
		p.wantCircles > 0 && p.circles === p.wantCircles && JSON.stringify(p.ids) === JSON.stringify(p.wantIds));
	check('every circle has a numeric cx and cy', p.circles > 0 && p.placed === p.circles);
	check(`the circles are spread over the sky (${p.places} places)`, p.places >= Math.min(20, p.wantCircles));
	check(`bar count = bars() length (${p.bars} of ${p.wantBars})`, p.wantBars > 0 && p.bars === p.wantBars);
	check('the bars have a width', p.barsWide === p.bars && p.bars > 0);
	check('the sky SVG is role="img" and its aria-label is the TalkBack summary', p.role === 'img' && p.label === p.summary,
		`role=${p.role} label=${JSON.stringify(p.label)} want=${JSON.stringify(p.summary)}`);
	check('the summary is not a live region (no speech at 10 Hz)', p.live === null || p.live === 'off');
	check('bars are a list of named items for TalkBack', p.barsRole === 'list' && p.barsNamed === p.bars && p.bars > 0,
		`role=${p.barsRole} named=${p.barsNamed}/${p.bars}`);

	// measure on request (Java asks in onPause)
	const before = kind(await msgs(page), 'measure').length;
	await send(page, JSON.stringify({ k: 'measure?' }));
	const measure = await until(async () => kind(await msgs(page), 'measure')[before], 2000);
	if (check('measure? is answered with a measure message', measure)) {
		check('measure is the v 1 report with the WebGL facts', measure.v === 1 && measure.webgl2 === true
			&& typeof measure.webgl1 === 'boolean' && Number.isFinite(measure.max_texture_size), JSON.stringify(measure).slice(0, 200));
		check('measure counts the states received and rendered', measure.states
			&& measure.states.received === states.length && measure.states.rendered === new Set(seqs).size,
			JSON.stringify(measure.states));
		check('measure has render times and frame pacing', measure.render_ms && Number.isFinite(measure.render_ms.p95)
			&& Number.isFinite(measure.fps) && Number.isFinite(measure.jank), JSON.stringify(measure).slice(0, 300));
		check('measure has no null', !JSON.stringify(measure).includes('null'));
	}

	// garbage from the Java side must not stop the panels
	const n0 = kind(await msgs(page), 'rendered').length;
	for (const junk of ['not json', '{"k":"nope"}', '{}', '[]', 'null', '', '{"v":1,"seq":"x"}', '{"v":1,"seq":100000,"sats":"x","fix":7}'])
		await send(page, junk).catch((e) => st.errors.push('onmessage threw for ' + JSON.stringify(junk) + ': ' + e));
	const again = JSON.parse(last);
	again.seq = 200000;
	await send(page, JSON.stringify(again));
	check('after garbage messages the next state is still rendered',
		await until(async () => kind(await msgs(page), 'rendered').some((m) => m.seq === 200000), 2000));
	check('garbage did not empty the sky', (await panels(page, last)).circles === p.wantCircles);
	void n0;

	// a blocked vector style is tried, falls back, and is not asked for again and again
	const styleAsks = () => st.outside.filter((u) => u.includes('tiles.openfreemap.org/styles/')).length;
	const asks0 = styleAsks();
	check(`a blocked style is not fetched in a loop (${asks0} requests in ~13 s)`, asks0 <= 2);

	// context loss, never restored: the page rebuilds after 2 s
	const lost0 = kind(await msgs(page), 'ctxlost').length, back0 = kind(await msgs(page), 'ctxrestored').length;
	check('no context loss was reported before one happened (map.remove() loses its own context: A2)', lost0 === 0 && back0 === 0,
		`ctxlost=${lost0} ctxrestored=${back0}`);
	let err = await loseContext(page, null);
	if (check('WEBGL_lose_context is there to force a loss', err === null, err || '')) {
		check('ctxlost is posted', await until(async () => kind(await msgs(page), 'ctxlost').length === lost0 + 1, 2000));
		check('ctxrestored is posted after a loss the browser never restores (2 s rule)',
			await until(async () => kind(await msgs(page), 'ctxrestored').length === back0 + 1, 6000));
		mi = await mapInfo(page);
		check('the rebuilt map has a new canvas with a live context', mi.canvas && !mi.old && mi.lost === false && mi.canvases === 1,
			JSON.stringify(mi));
		await sleep(3000);
		let m = await msgs(page);
		check('one loss is counted once: the rebuild does not report its own remove() as a loss',
			kind(m, 'ctxlost').length === lost0 + 1 && kind(m, 'ctxrestored').length === back0 + 1,
			`ctxlost=${kind(m, 'ctxlost').length} ctxrestored=${kind(m, 'ctxrestored').length}`);

		// context loss, restored by the browser within the 2 s
		err = await loseContext(page, 300);
		check('a second loss can be forced on the rebuilt map', err === null, err || '');
		check('ctxrestored is posted after a loss that is restored',
			await until(async () => kind(await msgs(page), 'ctxrestored').length === back0 + 2, 6000));
		await sleep(3000);
		m = await msgs(page);
		check('the restored loss is counted once too', kind(m, 'ctxlost').length === lost0 + 2
			&& kind(m, 'ctxrestored').length === back0 + 2,
			`ctxlost=${kind(m, 'ctxlost').length} ctxrestored=${kind(m, 'ctxrestored').length}`);
		mi = await mapInfo(page);
		check('after both losses there is one map canvas with a live context', mi.canvas && !mi.old && mi.lost === false
			&& mi.canvases === 1, JSON.stringify(mi));
		check('rebuilding does not fetch the blocked style again', styleAsks() === asks0, `${asks0} -> ${styleAsks()}`);
		again.seq = 200001;
		await send(page, JSON.stringify(again));
		check('the panels still render after the rebuilds',
			await until(async () => kind(await msgs(page), 'rendered').some((x) => x.seq === 200001), 2000));
		const mm = kind(await msgs(page), 'measure').length;
		await send(page, JSON.stringify({ k: 'measure?' }));
		const m2 = await until(async () => kind(await msgs(page), 'measure')[mm], 2000);
		check('measure reports the two losses and rebuilds', m2 && m2.ctx_lost === 2 && m2.ctx_rebuilt === 2,
			m2 ? `ctx_lost=${m2.ctx_lost} ctx_rebuilt=${m2.ctx_rebuilt}` : 'no measure');
	}
	check('no uncaught error in the page', st.errors.length === 0, st.errors.slice(0, 2).join(' | ').slice(0, 400));
	return st;
}

async function withoutWebgl(browser, origin, states) {
	const st = await open(browser, origin, { noWebgl: true });
	const { page } = st;
	const ready = await until(async () => kind(await msgs(page), 'ready')[0], 5000);
	if (!check('no WebGL: the page still posts ready', ready))
		return st;
	const some = states.slice(0, 20);
	await feed(page, some);
	await sleep(300);
	const mi = await mapInfo(page);
	check('no WebGL: the plain message is shown', mi.msgShown && mi.msgText === NO_WEBGL_TEXT, JSON.stringify(mi.msgText));
	check('no WebGL: no map canvas is left behind', !mi.canvas);
	const rendered = kind(await msgs(page), 'rendered');
	check(`no WebGL: the panels still render (${rendered.length} of ${some.length})`, rendered.length >= some.length - 2);
	const p = await panels(page, some[some.length - 1]);
	check('no WebGL: circles and bars are there', p.wantCircles > 0 && p.circles === p.wantCircles && p.bars === p.wantBars);
	const n = kind(await msgs(page), 'measure').length;
	await send(page, JSON.stringify({ k: 'measure?' }));
	const m = await until(async () => kind(await msgs(page), 'measure')[n], 2000);
	check('no WebGL: measure says webgl1 false, webgl2 false', m && m.webgl1 === false && m.webgl2 === false,
		m ? JSON.stringify(m).slice(0, 200) : 'no measure');
	check('no WebGL: no context loss is reported', kind(await msgs(page), 'ctxlost').length === 0);
	check('no WebGL: no uncaught error in the page', st.errors.length === 0, st.errors.slice(0, 2).join(' | ').slice(0, 400));
	return st;
}

async function main() {
	const need = ['index.html', 'app.js', 'sky-logic.js', 'measure-logic.js', 'vendor/maplibre-gl.js', 'vendor/maplibre-gl.css'];
	const missing = need.filter((f) => !fs.existsSync(path.join(WEB, f)));
	if (missing.length)
		die(`the bundle is not there: ${missing.join(', ')} missing in ${WEB}`);
	if (!fs.existsSync(FIXTURE))
		die(`${FIXTURE} is missing: the Java test test_fixture_golden writes it with GOLDEN_WRITE=1`);
	const states = fs.readFileSync(FIXTURE, 'utf8').split('\n').filter((l) => l !== '');
	if (states.length !== 100)
		die(`the fixture has ${states.length} states, 100 expected (10 s at 10 Hz)`);
	states.forEach((l, i) => {
		const o = JSON.parse(l);
		if (o.v !== 1 || o.seq !== i + 1)
			die(`fixture line ${i + 1} is not view state ${i + 1}`);
	});

	let chromium;
	try {
		({ chromium } = createRequire(import.meta.url)('playwright'));
	} catch {
		die('playwright not found (preinstalled in the sandbox; set NODE_PATH to its node_modules)');
	}
	const server = await serve(WEB);
	const origin = `http://127.0.0.1:${server.address().port}`;
	const browser = await chromium.launch({ args: GL_FLAGS });
	try {
		const gl = await (async () => {
			const page = await browser.newPage();
			const r = await page.evaluate(() => ({
				webgl1: !!document.createElement('canvas').getContext('webgl'),
				webgl2: !!document.createElement('canvas').getContext('webgl2'),
			}));
			await page.close();
			return r;
		})();
		if (!gl.webgl1 || !gl.webgl2)
			die(`this Chromium has no software WebGL (webgl1=${gl.webgl1} webgl2=${gl.webgl2}): the check cannot run here`);
		console.log(`# Chromium ${browser.version()}, WebGL 1 and 2 available, bundle ${WEB}`);
		const a = await withWebgl(browser, origin, states);
		await a.ctx.close();
		const b = await withoutWebgl(browser, origin, states);
		await b.ctx.close();
	} finally {
		await browser.close();
		server.close();
	}
	const failed = results.filter((r) => !r.ok);
	console.log(`# ${results.length} checks, ${failed.length} failed`);
	process.exit(failed.length ? 1 : 0);
}

main().catch((e) => {
	console.log(`FAIL - browser_check itself: ${e && e.stack || e}`);
	process.exit(1);
});
