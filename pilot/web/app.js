// BTGNSS pilot - shell: bridge, DOM updated in place, MapLibre, measurement. Contract: docs/pilot_spec.md (A1-A15).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { skyPoint, bars, skySummary, sysName, mapStyle, mapStyleName, nextMapStyle, mapFallback, DEFAULT_MAP }
	from './sky-logic.js';
import { report, RENDER_KEEP } from './measure-logic.js';
import { Flag, Channel, sleep, select, every, TIMEOUT } from './sync.js';

const SVGNS = 'http://www.w3.org/2000/svg';
const R = 100;
const CN0_MAX = 55;
const FRAMES_KEEP = 600;
const BUDGET_MS = 34;
const MEASURE_MS = 60000;
const BLANK_CHECK_MS = 1000;
const RESTORE_WAIT_MS = 2000;
const NO_WEBGL = 'Map needs WebGL - not available in this WebView';
const MAP_LOST = 'Map paused: its graphics context was lost, trying again';
const RETRY_MS = 3000;
// a style address that takes the connection and never answers (captive network, stalled link) gives no error:
// past this the style counts as failed and falls back (R8-W1)
const STYLE_WAIT_MS = 10000;

const $ = (id) => document.getElementById(id);
const t0 = performance.now();
const counts = { received: 0, rendered: 0, ctxLost: 0, ctxRebuilt: 0, blanks: 0, loopErrors: 0 };
const renderMs = [];
const frameTimes = [];
let panFrameTimes = null, panStart = null, panTest = false;
let mapIdleMs = null;
const gl = probeGl();
const satEls = new Map(); // sys+prn -> circle
const barEls = new Map(); // bar label -> row
let lastState = null, lastLabel = null;
let map = null, marker = null, lastPos = null, posDirty = false, lastView = null;
let styleId = DEFAULT_MAP; // the style asked for; written by mapCommand only
let pickedId = DEFAULT_MAP; // the style the person last picked: the Map button cycles from here, not from a fallback (R8-W2)
let measureAsked = false;
const styleFailed = [];
const mapCmd = new Channel(); // map callbacks and the Map button push here; mapRun is the one reader
const life = new AbortController(); // the page's lifetime: every loop below waits on it

// ---- bridge: the WebMessageListener object, or the JavascriptInterface fallback (window.btgnssReceive) ----
const br = window.btgnss;
function post(o) {
	if (br && typeof br.postMessage === 'function')
		br.postMessage(JSON.stringify(o));
}

function isState(o) {
	return o.v === 1 && Number.isInteger(o.seq) && (o.sats === undefined || Array.isArray(o.sats))
		&& (o.fix === undefined || (o.fix !== null && typeof o.fix === 'object' && !Array.isArray(o.fix)));
}

function onData(data) {
	let o;
	try {
		o = typeof data === 'string' ? JSON.parse(data) : data;
	} catch {
		return;
	}
	if (!o || typeof o !== 'object' || Array.isArray(o))
		return;
	if (o.k === 'measure?') {
		measureAsked = true;
		sendMeasure();
		return;
	}
	if (o.k === 'info') {
		$('info').textContent = 'WebView ' + o.webview + ' | bridge ' + o.bridge + ' | WebGL1 ' + gl.webgl1 +
			' WebGL2 ' + gl.webgl2 + (gl.renderer ? ' | ' + gl.renderer : '');
		return;
	}
	if (isState(o))
		render(o);
}
try {
	if (br)
		br.onmessage = (ev) => onData(ev && ev.data);
} catch {
	// an old WebView's JavascriptInterface object takes no property: window.btgnssReceive is the way in
}
window.btgnssReceive = onData;

function probeGl() {
	const r = { webgl1: false, webgl2: false };
	try {
		const c2 = document.createElement('canvas').getContext('webgl2');
		const c1 = document.createElement('canvas').getContext('webgl');
		r.webgl2 = !!c2;
		r.webgl1 = !!c1;
		for (const g of [c2, c1]) {
			if (!g)
				continue;
			if (r.maxTextureSize === undefined)
				r.maxTextureSize = g.getParameter(g.MAX_TEXTURE_SIZE);
			const d = g.getExtension('WEBGL_debug_renderer_info');
			if (d && r.renderer === undefined)
				r.renderer = String(g.getParameter(d.UNMASKED_RENDERER_WEBGL));
			const lose = g.getExtension('WEBGL_lose_context');
			if (lose)
				lose.loseContext(); // free the probe's contexts
		}
	} catch {
		// left as found
	}
	return r;
}

// ---- panels, updated in place ----
function fmt(v, d) {
	return typeof v === 'number' && Number.isFinite(v) ? v.toFixed(d) : '-';
}

function renderSky(sats) {
	const g = $('satg');
	const seen = new Set();
	for (const s of sats) {
		if (!s || typeof s !== 'object')
			continue;
		const p = skyPoint(s.el, s.az, R);
		if (!p)
			continue;
		const k = s.sys + s.prn;
		seen.add(k);
		let c = satEls.get(k);
		if (!c) {
			c = document.createElementNS(SVGNS, 'circle');
			c.setAttribute('r', '5');
			c.setAttribute('data-sat', k);
			g.appendChild(c);
			satEls.set(k, c);
		}
		c.setAttribute('cx', p.x.toFixed(1));
		c.setAttribute('cy', p.y.toFixed(1));
		c.setAttribute('class', 'sat ' + (s.used === true ? 'used' : 'free'));
	}
	for (const [k, c] of satEls)
		if (!seen.has(k)) {
			c.remove();
			satEls.delete(k);
		}
	return seen.size;
}

function renderBars(sats) {
	const box = $('bars');
	const list = bars(sats);
	const seen = new Set();
	let order = true;
	let prev = null;
	for (const b of list) {
		seen.add(b.label);
		let e = barEls.get(b.label);
		if (!e) {
			e = document.createElement('div');
			e.className = 'bar';
			e.setAttribute('role', 'listitem');
			const name = document.createElement('span');
			name.className = 'nm';
			name.textContent = sysName(b.sys) + ' ' + b.prn + (b.sig === null ? '' : ' s' + b.sig);
			const meter = document.createElement('span');
			meter.className = 'm';
			const fill = document.createElement('span');
			fill.className = 'f';
			meter.appendChild(fill);
			const val = document.createElement('span');
			val.className = 'v';
			e.append(name, meter, val);
			e.__fill = fill;
			e.__val = val;
			box.appendChild(e);
			barEls.set(b.label, e);
			order = false;
		}
		const level = Math.round(b.cn0);
		const label = b.label + ', ' + level + ' dB-Hz' + (b.used ? ', used' : '');
		if (e.getAttribute('aria-label') !== label)
			e.setAttribute('aria-label', label);
		e.classList.toggle('used', b.used);
		e.__fill.style.width = Math.max(2, Math.min(100, b.cn0 * 100 / CN0_MAX)) + '%';
		if (e.__val.textContent !== String(level))
			e.__val.textContent = String(level);
		if (prev && prev.nextElementSibling !== e)
			order = false;
		prev = e;
	}
	for (const [k, e] of barEls)
		if (!seen.has(k)) {
			e.remove();
			barEls.delete(k);
		}
	if (!order) // the set changed: put rows in bars() order (rare, keeps the nodes)
		for (const b of list)
			box.appendChild(barEls.get(b.label));
}

function render(st) {
	const t = performance.now();
	counts.received++;
	const f = st.fix || {};
	$('fix').textContent = 'DEMO  ' + fmt(f.lat, 7) + ', ' + fmt(f.lon, 7) + '  ' + (typeof f.status === 'string' ? f.status : '-') +
		'  used ' + (Number.isFinite(f.used) ? f.used : '-') + '  HDOP ' + fmt(f.hdop, 1);
	const sats = Array.isArray(st.sats) ? st.sats : [];
	renderSky(sats);
	renderBars(sats);
	const label = skySummary(st);
	if (label !== lastLabel) { // at most once a second in practice; no aria-live (A10)
		$('sky').setAttribute('aria-label', label);
		lastLabel = label;
	}
	if (Number.isFinite(f.lat) && Number.isFinite(f.lon) && Math.abs(f.lat) <= 90 && Math.abs(f.lon) <= 180) { // R4-W1
		lastPos = [f.lon, f.lat];
		posDirty = true;
	}
	lastState = st;
	const g = (st.seq % 28) * 9; // 28 levels (2.8 s): longer than any gap between two captures the checker judges (R5-S1)
	$('beat').style.background = 'rgb(' + g + ',' + g + ',' + g + ')';
	const ms = performance.now() - t;
	renderMs.push(ms);
	if (renderMs.length > RENDER_KEEP)
		renderMs.shift();
	counts.rendered++;
	post({ k: 'rendered', seq: st.seq, ms });
}

// The house rule (BatRay, owner 2026-10-01): a lifecycle is ONE async loop, the line it is on is its state; callbacks
// only set a Flag or push into a Channel. The loops: mapRun (the map's life), blankRun and measureRun (periodic).

// Page-side blank check (A6): the sky has no size, or no circle while the state has placed satellites.
function blankCheck() {
	if (!lastState || document.hidden)
		return;
	const box = $('sky').getBoundingClientRect();
	const want = (Array.isArray(lastState.sats) ? lastState.sats : []).some((s) => s && skyPoint(s.el, s.az, R));
	if (box.width === 0 || box.height === 0 || (want && satEls.size === 0)) {
		counts.blanks++;
		post({ k: 'blank', seq: lastState.seq });
	}
}

// ---- frames: the rAF tick (a platform frame callback, the hot path stays synchronous); frame pacing all the time
// (A11); the marker moves at most once a frame ----
function frame(t) {
	requestAnimationFrame(frame); // first: nothing below can stop the frame loop (R4-W1)
	frameTimes.push(t);
	if (frameTimes.length > FRAMES_KEEP)
		frameTimes.shift();
	if (panStart !== null)
		panStart.push(t);
	if (posDirty && map && lastPos) {
		posDirty = false;
		try {
			if (!marker)
				marker = new maplibregl.Marker({ color: '#c77d10' }).setLngLat(lastPos).addTo(map);
			else
				marker.setLngLat(lastPos);
			if (!lastView)
				map.jumpTo({ center: lastPos, zoom: 15 });
		} catch {
			// a map being removed after a lost context; the next frame tries again
		}
	}
}
requestAnimationFrame(frame);
// cleared when the page comes back, so a measure taken while hidden keeps the frames last drawn (R2-W1)
document.addEventListener('visibilitychange', () => {
	if (document.hidden)
		return;
	frameTimes.length = 0;
	panStart = null;
});

// ---- map ----
function noMap(text) {
	const msg = $('mapmsg');
	msg.textContent = text;
	msg.hidden = false;
	$('map').hidden = true;
	$('map').replaceChildren(); // no dead canvas left behind
}

function setStyleLabel() {
	$('style').textContent = 'Map: ' + mapStyleName(styleId);
}

/** One map and its boundary: callbacks set its own Flags (so a removed map's late events touch nothing: A2) or push
 *  into mapCmd. Null when no map can be made. */
function makeMap() {
	if (typeof maplibregl === 'undefined' || (!gl.webgl1 && !gl.webgl2))
		return null;
	$('map').hidden = false;
	// read: the style asked for arrived and was valid (styledata, after validation; askStyle sets it at once for the
	// inline OSM style). picked: a setStyle was asked; byData: this request's read comes by styledata.
	// an inline style (OSM tiles) has nothing to fetch: read at once and never timed (MapLibre loads it on a frame,
	// which a hidden page does not draw: R9-W1)
	const f = { lost: new Flag(), restored: new Flag(), read: new Flag(typeof mapStyle(styleId) !== 'string'), picked: false,
		byData: false, since: performance.now(), gaveUp: false };
	let m;
	try {
		const tb = performance.now();
		m = new maplibregl.Map({ container: 'map', style: mapStyle(styleId),
			center: lastView ? lastView.center : lastPos || [100.5018, 13.7563], zoom: lastView ? lastView.zoom : 15,
			attributionControl: { compact: false } });
		m.once('idle', () => {
			if (mapIdleMs === null)
				mapIdleMs = performance.now() - tb;
		});
	} catch {
		return null;
	}
	m.on('styledata', (e) => {
		if ((!f.picked || f.byData) && e && e.dataType === 'style')
			f.read.set(true);
	});
	m.on('error', (e) => {
		mapCmd.push({ k: 'err', m, url: e && e.error && typeof e.error.url === 'string' ? e.error.url : null });
	});
	m.on('moveend', () => {
		if (m === map)
			lastView = { center: m.getCenter().toArray(), zoom: m.getZoom() };
	});
	m.on('movestart', () => {
		if (m === map && !panTest)
			panStart = [];
	});
	m.on('moveend', () => {
		if (m === map && panStart && !panTest) {
			panFrameTimes = panStart;
			panStart = null;
		}
	});
	m.on('webglcontextlost', () => f.lost.set(true));
	m.on('webglcontextrestored', () => f.restored.set(true));
	return { m, f };
}

/** Ask the map for the current styleId; its read Flag then means "THIS request's style arrived and was valid".
 *  Every style goes in whole (diff: false): the replaced style's events are detached, so its late styledata cannot
 *  mark this one (R5-W1), there is no hold until the replaced style loads (R6-W1), and styledata fires only after
 *  MapLibre validated the new style - transformStyle ran before validation, so an answer that was JSON but no style
 *  had been taken as read (R7-W1). An inline style (OSM tiles) has nothing to fetch and is read at once. */
function askStyle(cur) {
	cur.f.picked = true;
	const st = mapStyle(styleId);
	const inline = typeof st !== 'string';
	cur.f.byData = !inline;
	cur.f.since = performance.now();
	cur.f.gaveUp = false;
	cur.f.read.set(inline);
	cur.m.setStyle(st, { diff: false });
}

/** A map whose remove() threw: release its context and give #map a fresh element, so the old map's resize observer
 *  and frames have nothing left to draw into (R5-W3, R6-W2). */
function dropDead(m) {
	try {
		const c = m.getCanvas();
		const g = c && (c.getContext('webgl2') || c.getContext('webgl'));
		const lose = g && g.getExtension('WEBGL_lose_context');
		if (lose)
			lose.loseContext();
	} catch {
		// nothing more can be released
	}
	const box = $('map');
	box.replaceWith(box.cloneNode(false));
}

/** A command from mapCmd, decided in the loop (the one writer of styleId and of the map's style). */
function mapCommand(c, cur) {
	if (c.k === 'pick') {
		pickedId = nextMapStyle(pickedId);
		styleId = pickedId;
		setStyleLabel();
		if (cur)
			askStyle(cur);
		return;
	}
	// k 'err': only the style asked for falls back. An error with an address falls back when the address IS that
	// style's (its fetch failed), whatever the read flag says: a style's styledata can come late and mark a newer
	// one read (R4-W3). A sprite, glyph or tile error has its own address (R1-W1, R2-W2). An error without an address
	// (what came was no style: a sign-in page, R2-W3) falls back only while nothing was read.
	if (!cur || c.m !== cur.m)
		return;
	if (c.url !== null ? c.url !== mapStyle(styleId) : cur.f.read.v)
		return;
	if (!styleFailed.includes(styleId))
		styleFailed.push(styleId);
	const next = mapFallback(styleId, styleFailed);
	if (next === null)
		return;
	styleId = next; // a rebuild after a context loss starts from here (A14)
	setStyleLabel();
	askStyle(cur);
}

/** The map's whole life: build, serve commands until the context is lost, wait for a restore (or RESTORE_WAIT_MS),
 *  remove, build again; a build that fails after a loss is retried every RETRY_MS (R1-W2). */
async function mapRun(signal) {
	let afterLoss = false; // the build below follows a context loss (set again by every loss before it is read)
	for (;;) {
		const cur = makeMap();
		if (cur === null) {
			if (!afterLoss) { // never had WebGL here: say so, the panels go on
				noMap(NO_WEBGL);
				$('style').disabled = true; // nobody reads mapCmd any more
				return;
			}
			noMap(MAP_LOST);
			const r = await select(signal, { t: (s) => sleep(RETRY_MS, s), c: (s) => mapCmd.ready({ signal: s }) });
			if (r.key === 'c')
				mapCommand(mapCmd.take(), null);
			continue;
		}
		signal.throwIfAborted(); // the page is going: paint nothing
		map = cur.m;
		marker = null;
		posDirty = true;
		$('mapmsg').hidden = true;
		if (afterLoss) { // a map made again: that is the rebuild, counted once
			counts.ctxRebuilt++;
			post({ k: 'ctxrestored' });
		}
		for (;;) {
			const arms = { lost: (s) => cur.f.lost.wait(true, { signal: s }), c: (s) => mapCmd.ready({ signal: s }) };
			if (!cur.f.read.v && !cur.f.gaveUp) // a style is on its way: it has until STYLE_WAIT_MS after it was asked for (R8-W1)
				arms.slow = (s) => sleep(Math.max(0, STYLE_WAIT_MS - (performance.now() - cur.f.since)), s);
			const r = await select(signal, arms);
			if (r.key === 'lost')
				break;
			if (r.key === 'slow') {
				if (!cur.f.read.v) // never answered: the same as its own fetch failing
					mapCommand({ k: 'err', m: cur.m, url: typeof mapStyle(styleId) === 'string' ? mapStyle(styleId) : null }, cur);
				if (!cur.f.read.v)
					cur.f.gaveUp = true; // nothing left to try: stop timing (never a sleep past 2^31 - 1 ms: R9-W1)
				continue;
			}
			mapCommand(mapCmd.take(), cur);
		}
		counts.ctxLost++;
		afterLoss = true;
		post({ k: 'ctxlost' });
		await cur.f.restored.wait(true, { ms: RESTORE_WAIT_MS, signal }); // TIMEOUT: the browser never restores it
		signal.throwIfAborted(); // the page is going: paint nothing
		map = null;
		panStart = null; // a removed map sends no moveend (R5-W2)
		try {
			cur.m.remove(); // its own loss event lands on its own Flag, read by nobody now (A2)
		} catch {
			dropDead(cur.m); // a lost context can throw on remove
		}
	}
}
/** mapRun supervised (CLAUDE.md "Supervised loops"): a throw is counted and posted, the map it held is removed,
 *  and the loop starts again after a back-off (250 ms after a first throw, doubled per throw in a row up to 15 s, 125 ms after a run that
 *  lasted a minute); only the page's end stops it (R4-W2). */
async function mapSupervise(signal) {
	let backoff = 250;
	for (;;) {
		const started = performance.now();
		try {
			await mapRun(signal);
			return; // no WebGL here at all: nothing to supervise
		} catch (e) {
			if (signal.aborted)
				return;
			counts.loopErrors++;
			post({ k: 'loop_error', loop: 'map', error: String(e && e.message || e).slice(0, 120) });
			const old = map;
			map = null;
			marker = null;
			panStart = null; // a removed map sends no moveend (R5-W2)
			try {
				if (old)
					old.remove();
			} catch {
				if (old)
					dropDead(old); // a map that threw may throw again on remove
			}
			backoff = performance.now() - started > 60000 ? 250 : Math.min(backoff * 2, 30000);
			await sleep(backoff / 2, signal); // 250 ms after a first throw (125 after a run of a minute), at most 15 s
		}
	}
}
void mapSupervise(life.signal);

$('style').addEventListener('click', () => mapCmd.push({ k: 'pick' }));

// Pan test: 3 s of panning as one loop; the frames drawn meanwhile are pan_fps / pan_jank.
async function panRun(signal) {
	if (panTest || !map)
		return;
	panTest = true;
	panStart = null;
	const ts = performance.now();
	try {
		while (performance.now() - ts < 3000 && map) {
			map.panBy([6, 3], { animate: false });
			if (await sleep(16, signal) !== TIMEOUT)
				break;
		}
	} finally {
		panTest = false;
	}
	signal.throwIfAborted();
	panFrameTimes = frameTimes.filter((x) => x >= ts);
	const r = report({ panFrameTimes, budgetMs: BUDGET_MS });
	$('pan').textContent = 'Pan test: ' + fmt(r.pan_fps, 0) + ' fps';
}
$('pan').addEventListener('click', () => void panRun(life.signal));

$('share').addEventListener('click', () => {
	measureAsked = true;
	sendMeasure();
	post({ k: 'share' });
});

function sendMeasure() {
	if (document.hidden && !measureAsked)
		return; // the page's own timer behind another app: keep the measure Java asked for in onPause (R2-W1)
	measureAsked = false;
	const r = report({ gl, renderMs, frameTimes, panFrameTimes: panFrameTimes || undefined, budgetMs: BUDGET_MS,
		counts, mapIdleMs: mapIdleMs === null ? undefined : mapIdleMs, uptimeMs: performance.now() - t0 });
	post(Object.assign({ k: 'measure' }, r));
}

void every(BLANK_CHECK_MS, blankCheck, { signal: life.signal });
void every(MEASURE_MS, sendMeasure, { signal: life.signal });

window.__pilot = { counts, get map() { return map; } };
post({ k: 'ready' });
