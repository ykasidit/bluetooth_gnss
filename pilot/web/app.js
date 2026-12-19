// BTGNSS pilot - shell: bridge, DOM updated in place, MapLibre, measurement. Contract: docs/pilot_spec.md (A1-A15).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { skyPoint, bars, skySummary, sysName, mapStyle, mapStyleName, nextMapStyle, mapFallback, DEFAULT_MAP }
	from './sky-logic.js';
import { report, RENDER_KEEP } from './measure-logic.js';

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

const $ = (id) => document.getElementById(id);
const t0 = performance.now();
const counts = { received: 0, rendered: 0, ctxLost: 0, ctxRebuilt: 0, blanks: 0 };
const renderMs = [];
const frameTimes = [];
let panFrameTimes = null, panStart = null, panTest = false;
let mapIdleMs = null;
const gl = probeGl();
const satEls = new Map(); // sys+prn -> circle
const barEls = new Map(); // bar label -> row
let lastState = null, lastLabel = null;
let map = null, mapGen = 0, marker = null, lastPos = null, posDirty = false, lastView = null;
let styleId = DEFAULT_MAP;
let styleRead = false; // the style JSON of the current style arrived (R1-W1)
let measureAsked = false;
let retryTimer = null; // a map lost and not made again yet (R1-W2)
const styleFailed = [];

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
	if (Number.isFinite(f.lat) && Number.isFinite(f.lon)) {
		lastPos = [f.lon, f.lat];
		posDirty = true;
	}
	lastState = st;
	const g = (st.seq % 8) * 32;
	$('beat').style.background = 'rgb(' + g + ',' + g + ',' + g + ')';
	const ms = performance.now() - t;
	renderMs.push(ms);
	if (renderMs.length > RENDER_KEEP)
		renderMs.shift();
	counts.rendered++;
	post({ k: 'rendered', seq: st.seq, ms });
}

// Page-side blank check, once a second (A6): the sky has no size, or no circle while the state has placed satellites.
setInterval(() => {
	if (!lastState || document.hidden)
		return;
	const box = $('sky').getBoundingClientRect();
	const want = (Array.isArray(lastState.sats) ? lastState.sats : []).some((s) => s && skyPoint(s.el, s.az, R));
	if (box.width === 0 || box.height === 0 || (want && satEls.size === 0)) {
		counts.blanks++;
		post({ k: 'blank', seq: lastState.seq });
	}
}, BLANK_CHECK_MS);

// ---- frames: one rAF loop; frame pacing all the time (A11); the marker moves at most once a frame ----
function frame(t) {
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
			// a map being rebuilt
		}
	}
	requestAnimationFrame(frame);
}
requestAnimationFrame(frame);
// a hidden page draws no frames: its pause is no frame gap (R1-W3)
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

function buildMap() {
	if (typeof maplibregl === 'undefined' || (!gl.webgl1 && !gl.webgl2)) {
		noMap(NO_WEBGL);
		return false;
	}
	const gen = ++mapGen;
	$('map').hidden = false;
	styleRead = false;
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
		map = null;
		noMap(NO_WEBGL);
		return false;
	}
	map = m;
	marker = null;
	posDirty = true;
	$('mapmsg').hidden = true;
	m.on('styledata', (e) => {
		if (e && e.dataType === 'style')
			styleRead = true;
	});
	m.on('error', (e) => {
		// Only the style asked for, never read, falls back: its own fetch failed, or what came was no style (a
		// Wi-Fi sign-in page: an error without an address, R2-W3). A sprite, glyph or tile error carries its own
		// address, also one of the old style while a picked one loads (R1-W1, R2-W2).
		if (gen !== mapGen || styleRead)
			return;
		const want = mapStyle(styleId);
		const url = e && e.error && typeof e.error.url === 'string' ? e.error.url : null;
		if (url !== null && url !== want)
			return;
		if (!styleFailed.includes(styleId))
			styleFailed.push(styleId);
		const next = mapFallback(styleId, styleFailed);
		if (next === null)
			return;
		styleId = next; // the rebuilds after a context loss start from here (A14)
		$('style').textContent = 'Map: ' + mapStyleName(styleId);
		styleRead = false;
		m.setStyle(mapStyle(styleId));
	});
	m.on('moveend', () => {
		if (gen === mapGen)
			lastView = { center: m.getCenter().toArray(), zoom: m.getZoom() };
	});
	m.on('movestart', () => {
		if (gen === mapGen && !panTest)
			panStart = [];
	});
	m.on('moveend', () => {
		if (gen === mapGen && panStart && !panTest) {
			panFrameTimes = panStart;
			panStart = null;
		}
	});
	m.on('webglcontextlost', () => {
		if (gen !== mapGen)
			return; // our own remove() loses its context (A2)
		counts.ctxLost++;
		post({ k: 'ctxlost' });
		let done = false;
		const rebuild = () => {
			if (done || gen !== mapGen)
				return;
			done = true;
			mapGen++; // from here on this map's events are an old map's
			try {
				m.remove();
			} catch {
				// a lost context can throw on remove
			}
			map = null;
			rebuilt();
		};
		m.once('webglcontextrestored', rebuild);
		setTimeout(rebuild, RESTORE_WAIT_MS);
	});
	return true;
}

// After a loss: a map that could be made again is the rebuild; else try every RETRY_MS (the GPU may come back).
function rebuilt() {
	if (buildMap()) {
		counts.ctxRebuilt++;
		post({ k: 'ctxrestored' });
		return;
	}
	noMap(MAP_LOST);
	clearTimeout(retryTimer);
	retryTimer = setTimeout(() => {
		retryTimer = null;
		if (map === null)
			rebuilt();
	}, RETRY_MS);
}
buildMap();

$('style').addEventListener('click', () => {
	styleId = nextMapStyle(styleId);
	$('style').textContent = 'Map: ' + mapStyleName(styleId);
	if (map) {
		styleRead = false;
		map.setStyle(mapStyle(styleId));
	}
});

// Pan test: 3 s of panning; the frames between movestart and moveend are pan_fps / pan_jank.
$('pan').addEventListener('click', () => {
	if (!map)
		return;
	if (panTest)
		return;
	panTest = true;
	panStart = null;
	const ts = performance.now();
	const step = () => {
		if (!map) {
			panTest = false;
			return;
		}
		if (performance.now() - ts > 3000) {
			panTest = false;
			panFrameTimes = frameTimes.filter((x) => x >= ts);
			const r = report({ panFrameTimes, budgetMs: BUDGET_MS });
			$('pan').textContent = 'Pan test: ' + fmt(r.pan_fps, 0) + ' fps';
			return;
		}
		map.panBy([6, 3], { animate: false });
		requestAnimationFrame(step);
	};
	requestAnimationFrame(step);
});

$('share').addEventListener('click', () => {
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
setInterval(sendMeasure, MEASURE_MS);

window.__pilot = { counts, get map() { return map; } };
post({ k: 'ready' });
