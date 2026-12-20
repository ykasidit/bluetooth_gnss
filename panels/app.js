// Bluetooth GNSS, the new screen (batray_merge phase 4, beta): the shell of the page. It draws the
// service's view state (clearevo_engine view.rs v1, sent by web_activity.java at display rate) and
// sends the person's few commands back. Words and numbers come from view-text.js (pure); the map's
// life is the pilot's, reviewed in 12 rounds (docs/pilot_spec.md): one supervised loop, callbacks
// only set a Flag or push a Channel.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { Channel, Flag, select, sleep } from './sync.js';
import { bars, mapFallback, mapStyle, mapStyleName, nextMapStyle, skyPoint, sysName, DEFAULT_MAP, OFFLINE } from './sky-logic.js';
import { crosses180, listable, fileText, jobShare, jobText, offlineStyle, planOk, planText, regionOf, running } from './offline-logic.js';
import { fixed, glance, hemi, linkText, mockLineText, noteText, sendTitle } from './view-text.js';

const SVGNS = 'http://www.w3.org/2000/svg';
const R = 100;
const CN0_MAX = 55;
const RESTORE_WAIT_MS = 2000;
const NO_WEBGL = 'Map needs WebGL - not available in this WebView';
const MAP_LOST = 'Map paused: its graphics context was lost, trying again';
const RETRY_MS = 3000;
// a style that has not answered this long is taken as failed (R8-W1)
const STYLE_WAIT_MS = 10000;

const $ = (id) => document.getElementById(id);
const gl = probeGl();
const satEls = new Map(); // sys+prn -> circle
const barEls = new Map(); // bar label -> row
let lastLabel = null;
let map = null, marker = null, lastPos = null, posDirty = false, lastView = null;
let styleId = /** @type {string} */ (DEFAULT_MAP); // the style asked for; written by mapCommand only
let pickedId = /** @type {string} */ (DEFAULT_MAP); // the style the person last picked: the Map button cycles from here, not from a fallback (R8-W2)
const styleFailed = [];
let offStyle = null; // the saved maps' style (offline-logic.js), null while none is saved
let offFiles = [], offBroken = [], offJob = null, offPlanKey = null, offSeq = 0, offJobN = 0;
let offNote = false; // #note holds the already-running note: it stays until that download ends (R8-W1, W2)
const mapCmd = new Channel(); // map callbacks and the Map button push here; mapRun is the one reader
const life = new AbortController(); // the page's lifetime: every loop below waits on it

// ---- bridge: the WebMessageListener object, or the JavascriptInterface fallback (window.btgnssReceive) ----
const br = window.btgnss;
function post(o) {
	if (br && typeof br.postMessage === 'function')
		br.postMessage(JSON.stringify(o));
}

/** A report of the download shown now or a newer one; an older download's late report is dropped (R7-W1). A report
 *  without a number (a refusal before any download started) is always current. */
function jobIsCurrent(job) {
	if (!Number.isInteger(job.n))
		return true;
	if (job.n < offJobN)
		return false;
	offJobN = job.n;
	return true;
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
	if (o.k === 'note') {
		offNote = false; // #note is the shell's note now, not the download's (R9-W1)
		showNote(noteText(o.text));
		return;
	}
	if (o.k === 'offline') {
		if (typeof o.seq === 'number' && o.seq < offSeq) { // an older list that finished late: its job still counts
			if (o.job && typeof o.job === 'object' && !running(o.job) && jobIsCurrent(o.job)) {
				offJob = o.job; // a download's end (R6S-3)
				renderOffline();
			}
			return;
		}
		if (typeof o.seq === 'number')
			offSeq = o.seq;
		offFiles = listable(o.files);
		offBroken = listable(o.broken);
		offStyle = offlineStyle(offFiles, location.origin); // only the drawable ones
		if (o.job && typeof o.job === 'object' && jobIsCurrent(o.job))
			offJob = o.job;
		else if (o.running === true && !running(offJob))
			offJob = { phase: 'index' }; // a download runs that this page did not see start (R3-W1)
		else if (o.running !== true && running(offJob))
			offJob = null;
		renderOffline();
		mapCmd.push({ k: 'offline' }); // the loop shows the new set (or leaves Offline when none is left)
		return;
	}
	if (o.k === 'offline_job' && o.job && typeof o.job === 'object' && o.job.error === 'already_running' && running(offJob)) {
		showNote('A download is already running.'); // the running one keeps its bar and Cancel (R7S-4)
		offNote = true;
		return;
	}
	if (o.k === 'offline_job' && o.job && typeof o.job === 'object' && jobIsCurrent(o.job)) {
		offJob = o.job;
		renderOffline();
		return;
	}
	if (o.k === 'view' && o.view && typeof o.view === 'object' && o.view.view_v === 1)
		render(o.view, typeof o.link === 'string' ? o.link : 'idle');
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
function showNote(text) {
	const n = $('note');
	n.textContent = text;
	n.hidden = text === '';
}

function setText(id, text) {
	const e = $(id);
	if (e.textContent !== text)
		e.textContent = text;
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

function renderGlance(view) {
	const box = $('glance');
	const tiles = glance(view);
	if (box.children.length !== tiles.length) {
		box.replaceChildren();
		for (let i = 0; i < tiles.length; i++) {
			const t = document.createElement('div');
			t.className = 'tile';
			const l = document.createElement('div');
			l.className = 'tl';
			const v = document.createElement('div');
			v.className = 'tv';
			t.append(l, v);
			box.appendChild(t);
		}
	}
	tiles.forEach(([label, value, unit, live], i) => {
		const t = box.children[i];
		if (t.children[0].textContent !== label)
			t.children[0].textContent = label;
		const text = value + (unit ? ' ' + unit : '');
		if (t.children[1].textContent !== text)
			t.children[1].textContent = text;
		t.classList.toggle('old', !live);
	});
}

function render(view, link) {
	const s = view.send || {};
	setText('link', linkText(link));
	if (link === 'connected' && !offNote)
		showNote(''); // an earlier "could not start" is over (never the download's own note: R8-W2)
	const on = link !== 'idle';
	$('connect').hidden = on;
	$('disconnect').hidden = !on;
	setText('headline', sendTitle(s.state));
	$('status').classList.toggle('ok', s.live === true);
	setText('mockline', mockLineText(view.mock_line));
	renderGlance(view);
	const p = view.params && typeof view.params === 'object' ? view.params : {};
	const [la, lh] = hemi(p.lat, 90, 'N', 'S');
	const [lo, oh] = hemi(p.lon, 180, 'E', 'W');
	setText('lat', la + ' ' + lh);
	setText('lon', lo + ' ' + oh);
	$('position').classList.toggle('old', s.values_live !== true);
	setText('trip', 'Trip ' + fixed(view.trip && view.trip.distance_m, 0) + ' m');
	const sats = view.sats && Array.isArray(view.sats.list) ? view.sats.list : [];
	renderSky(sats);
	renderBars(sats);
	$('sats').classList.toggle('old', view.sats && view.sats.stale === true);
	const used = sats.filter((x) => x && x.used === true).length;
	const label = sats.length === 0 ? 'No satellites.' : used + ' of ' + sats.length + ' satellites used.';
	if (label !== lastLabel) { // changes about once a second; no aria-live
		$('sky').setAttribute('aria-label', label);
		lastLabel = label;
	}
	const m = view.pos && Array.isArray(view.pos.marker) ? view.pos.marker : null;
	if (m && Number.isFinite(m[0]) && Number.isFinite(m[1]) && Math.abs(m[0]) <= 90 && Math.abs(m[1]) <= 180) {
		lastPos = [m[1], m[0]];
		posDirty = true;
	} else if (m === null && lastPos !== null) { // no marker in the view (a reset, a new session): none on the map (R2-W1)
		lastPos = null;
		posDirty = true;
	}
	renderPlan();
	const live = view.position_live === true;
	if (marker)
		try {
			marker.getElement().style.opacity = live ? '1' : '0.45';
		} catch {
			// a map being removed: the next state tries again
		}
}

// ---- frames: the rAF tick (the hot path stays synchronous); the marker moves at most once a frame ----
function frame() {
	requestAnimationFrame(frame); // first: nothing below can stop the frame loop (R4-W1)
	renderPlan(); // the map moves without a view message (no receiver): the plan follows it; a no-op when unchanged (R10S-2)
	if (posDirty && map && !lastPos) {
		posDirty = false;
		try {
			if (marker)
				marker.getElement().hidden = true; // shown again with the next position
		} catch {
			// a map being removed: its markers go with it
		}
	}
	if (posDirty && map && lastPos) {
		posDirty = false;
		try {
			if (!marker)
				marker = new maplibregl.Marker({ color: '#c77d10' }).setLngLat(lastPos).addTo(map);
			else {
				marker.setLngLat(lastPos);
				marker.getElement().hidden = false;
			}
			if (!lastView)
				map.jumpTo({ center: lastPos, zoom: 15 });
		} catch {
			// a map being removed after a lost context; the next frame tries again
		}
	}
}
requestAnimationFrame(frame);

// ---- map ----
function noMap(text) {
	const msg = $('mapmsg');
	msg.textContent = text;
	msg.hidden = false;
	$('map').hidden = true;
	$('map').replaceChildren(); // no dead canvas left behind
}

function setStyleLabel() {
	$('style').textContent = 'Map: ' + mapStyleName(styleId, offStyle !== null);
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
	const f = { lost: new Flag(), restored: new Flag(), read: new Flag(typeof mapStyle(styleId, offStyle) !== 'string'), picked: false,
		byData: false, since: performance.now(), gaveUp: false };
	let m;
	try {
		m = new maplibregl.Map({ container: 'map', style: mapStyle(styleId, offStyle),
			center: lastView ? lastView.center : lastPos || [100.5018, 13.7563], zoom: lastView ? lastView.zoom : 15,
			attributionControl: { compact: false } });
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
	const st = mapStyle(styleId, offStyle);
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
	if (c.k === 'offline') { // the saved maps changed: redraw them, or leave Offline when none is left
		if (styleId !== OFFLINE)
			return;
		if (offStyle === null) {
			styleId = DEFAULT_MAP;
			pickedId = DEFAULT_MAP;
		}
		setStyleLabel();
		if (cur)
			askStyle(cur);
		return;
	}
	if (c.k === 'pick') {
		pickedId = nextMapStyle(pickedId, offStyle !== null);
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
	if (c.url !== null ? c.url !== mapStyle(styleId, offStyle) : cur.f.read.v)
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
		for (;;) {
			const arms = { lost: (s) => cur.f.lost.wait(true, { signal: s }), c: (s) => mapCmd.ready({ signal: s }) };
			if (!cur.f.read.v && !cur.f.gaveUp) // a style is on its way: it has until STYLE_WAIT_MS after it was asked for (R8-W1)
				arms.slow = (s) => sleep(Math.max(0, STYLE_WAIT_MS - (performance.now() - cur.f.since)), s);
			const r = await select(signal, arms);
			if (r.key === 'lost')
				break;
			if (r.key === 'slow') {
				if (!cur.f.read.v) // never answered: the same as its own fetch failing
					mapCommand({ k: 'err', m: cur.m, url: typeof mapStyle(styleId, offStyle) === 'string' ? mapStyle(styleId, offStyle) : null }, cur);
				if (!cur.f.read.v)
					cur.f.gaveUp = true; // nothing left to try: stop timing (never a sleep past 2^31 - 1 ms: R9-W1)
				continue;
			}
			mapCommand(mapCmd.take(), cur);
		}
		afterLoss = true;
		await cur.f.restored.wait(true, { ms: RESTORE_WAIT_MS, signal }); // TIMEOUT: the browser never restores it
		signal.throwIfAborted(); // the page is going: paint nothing
		map = null;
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
			post({ k: 'loop_error', loop: 'map', error: String(e && e.message || e).slice(0, 120) });
			const old = map;
			map = null;
			marker = null;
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

// ---- offline maps (phase 7): the app downloads and serves; the page asks and shows ----
/** Why the map gives no area: the 180 degree line, or nothing to read yet (R9-W2). */
function areaWhy() {
	const m = map;
	if (!m)
		return 'bad_area';
	try {
		const b = m.getBounds();
		return crosses180({ w: b.getWest(), e: b.getEast() }) ? 'crosses_180' : 'bad_area';
	} catch {
		return 'bad_area'; // a map being removed
	}
}

function areaNow() {
	const m = map;
	if (!m)
		return null;
	try {
		const b = m.getBounds();
		return regionOf({ w: b.getWest(), s: b.getSouth(), e: b.getEast(), n: b.getNorth() }, m.getZoom(), Number($('offzoom').value));
	} catch {
		return null; // a map being removed
	}
}

/** The "at most N tiles" line, written only when the area or the levels changed. */
function renderPlan() {
	const r = areaNow();
	const key = r === null ? '' : [r.min_lon, r.min_lat, r.max_lon, r.max_lat, r.min_zoom, r.max_zoom].map((v) => v.toFixed(4)).join(',');
	if (key === offPlanKey)
		return;
	offPlanKey = key;
	$('offplan').textContent = r === null ? planText(null, areaWhy()) : planText(r);
	$('offget').disabled = running(offJob) || !planOk(r);
}

function renderOffline() {
	const busy = running(offJob);
	if (offNote && !busy) { // the download the note spoke of has ended
		offNote = false;
		showNote('');
	}
	$('offjob').textContent = jobText(offJob);
	const share = jobShare(offJob);
	$('offprog').hidden = !busy;
	if (share === null)
		$('offprog').removeAttribute('value'); // a bar with no value moves: the app is reading the index
	else
		$('offprog').value = share;
	$('offcancel').hidden = !busy;
	offPlanKey = null; // the button's state follows the job too
	renderPlan();
	const list = $('offlist');
	list.replaceChildren(...offFiles.concat(offBroken.map((f) => ({ ...f, broken: true }))).map((f) => {
		const li = document.createElement('li');
		const t = document.createElement('span');
		t.textContent = fileText(f) + ' ';
		const del = document.createElement('button');
		del.type = 'button';
		del.textContent = 'Delete';
		del.setAttribute('aria-label', 'Delete map ' + f.id);
		del.addEventListener('click', () => post({ k: 'offline_delete', id: f.id }));
		li.append(t, del);
		return li;
	}));
}

$('offget').addEventListener('click', () => {
	const r = areaNow();
	if (!planOk(r))
		return;
	post({ k: 'offline_get', url: $('offurl').value.trim(), region: r });
});
$('offcancel').addEventListener('click', () => post({ k: 'offline_cancel' }));
$('offzoom').addEventListener('change', () => renderPlan());

$('style').addEventListener('click', () => mapCmd.push({ k: 'pick' }));

$('connect').addEventListener('click', () => post({ k: 'connect' }));
$('disconnect').addEventListener('click', () => post({ k: 'disconnect' }));
$('classic').addEventListener('click', () => post({ k: 'classic' }));
void mapSupervise(life.signal);
post({ k: 'ready' });
