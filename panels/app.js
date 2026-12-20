// Bluetooth GNSS, the app's screen (batray_merge phases 4 and 8): the shell of the page. It draws the
// service's view state (clearevo_engine view.rs v1, sent by MainActivity.java at display rate) and
// sends the person's few commands back. Words and numbers come from view-text.js (pure); the map's
// life is the pilot's, reviewed in 12 rounds (docs/pilot_spec.md): one supervised loop, callbacks
// only set a Flag or push a Channel.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { Channel, Flag, select, sleep } from './sync.js';
import { on as onShell, post } from './bridge.js';
import './nav.js';
import { mapFallback, mapStyle, mapStyleName, nextMapStyle, DEFAULT_MAP, OFFLINE } from './sky-logic.js';
import { crosses180, listable, fileText, jobShare, jobText, offlineStyle, planOk, planText, regionOf, running } from './offline-logic.js';
import { linkText, mockLineText, noteText, sendTitle } from './view-text.js';
import { feedView } from './view-feed.js';
import { onLang, tr, trFrom } from './lang.js';
import { syncKeyed } from './ui.js';

const RESTORE_WAIT_MS = 2000;
const NO_WEBGL = 'Map needs WebGL - not available in this WebView';
const MAP_LOST = 'Map paused: its graphics context was lost, trying again';
const RETRY_MS = 3000;
// a style that has not answered this long is taken as failed (R8-W1)
const STYLE_WAIT_MS = 10000;
// the main screen's map is lib/map_screen.dart MapPreviewSection: shown once there is a position, not interactive,
// centred on the receiver at this zoom; a tap opens the full-screen map (final 2 F6)
const PREVIEW_ZOOM = 16;

const $ = (id) => document.getElementById(id);
const gl = probeGl();
let linkNow = 'idle'; // the link the last view state said (the line under the title is drawn again on a language change)
let map = null, marker = null, lastPos = null, posDirty = false, lastView = null;
let mapDead = false, boxShown = false, needResize = false; // noMap's message is up; #map is on screen; it came back
let styleId = /** @type {string} */ (DEFAULT_MAP); // the style asked for; written by mapCommand only
let pickedId = /** @type {string} */ (DEFAULT_MAP); // the style the person last picked: the Map button cycles from here, not from a fallback (R8-W2)
const styleFailed = [];
let offStyle = null; // the saved maps' style (offline-logic.js), null while none is saved
let offFiles = [], offBroken = [], offJob = null, offPlanKey = null, offSeq = 0, offJobN = 0;
let offNote = false; // #note holds the already-running note: it stays until that download ends (R8-W1, W2)
const mapCmd = new Channel(); // map callbacks and the Map button push here; mapRun is the one reader
const offKeep = new Map(); // the saved maps' rows, one node each
const life = new AbortController(); // the page's lifetime: every loop below waits on it

// ---- bridge (bridge.js owns the WebMessageListener / JavascriptInterface; this shell takes view, note, offline) ----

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
		showNote(tr('A download is already running.')); // the running one keeps its bar and Cancel (R7S-4)
		offNote = true;
		return;
	}
	if (o.k === 'offline_job' && o.job && typeof o.job === 'object' && jobIsCurrent(o.job)) {
		offJob = o.job;
		renderOffline();
		return;
	}
	if (o.k === 'view' && o.view && typeof o.view === 'object' && o.view.view_v === 1) {
		render(o.view, typeof o.link === 'string' ? o.link : 'idle');
		feedView(o.view, typeof o.link === 'string' ? o.link : 'idle'); // the pages' copy (view-feed.js)
	}
}
for (const k of ['view', 'note', 'offline', 'offline_job'])
	onShell(k, onData);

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

function render(view, link) {
	const s = view.send || {};
	linkNow = link;
	setText('link', trFrom(linkText(link)));
	if (link === 'connected' && !offNote)
		showNote(''); // an earlier "could not start" is over (never the download's own note: R8-W2)
	setText('headline', trFrom(sendTitle(s.state)));
	$('status').classList.toggle('ok', s.live === true);
	setText('mockline', trFrom(mockLineText(view.mock_line)));
	const m = view.pos && Array.isArray(view.pos.marker) ? view.pos.marker : null;
	if (m && Number.isFinite(m[0]) && Number.isFinite(m[1]) && Math.abs(m[0]) <= 90 && Math.abs(m[1]) <= 180) {
		lastPos = [m[1], m[0]];
		posDirty = true;
	} else if (m === null && lastPos !== null) { // no marker in the view (a reset, a new session): none on the map (R2-W1)
		lastPos = null;
		posDirty = true;
	}
	mapBox();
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
			if (needResize) {
				needResize = false;
				map.resize(); // built or kept while hidden: take the box's size now
			}
			map.jumpTo({ center: lastPos, zoom: PREVIEW_ZOOM }); // follows the receiver, at most once a frame (final 2 F6)
		} catch {
			// a map being removed after a lost context; the next frame tries again
		}
	}
}
requestAnimationFrame(frame);

// ---- map ----
let mapMsgEn = ''; // the English of the map's message (drawn again on a language change)
function noMap(en) {
	const msg = $('mapmsg');
	mapMsgEn = en;
	msg.textContent = trFrom(en);
	msg.hidden = false;
	mapDead = true;
	mapBox();
	$('map').replaceChildren(); // no dead canvas left behind
}

/** The map box: "Waiting for the receiver's position" until there is one (Dart's preview), then the map. */
function mapBox() {
	const shown = !mapDead && lastPos !== null;
	if (shown && !boxShown)
		needResize = true;
	boxShown = shown;
	$('map').hidden = !shown;
	$('mapwait').hidden = lastPos !== null || mapDead;
}

function setStyleLabel() {
	$('style').textContent = tr('Map: {name}', { name: tr(mapStyleName(styleId, offStyle !== null)) });
}

/** One map and its boundary: callbacks set its own Flags (so a removed map's late events touch nothing: A2) or push
 *  into mapCmd. Null when no map can be made. */
function makeMap() {
	if (typeof maplibregl === 'undefined' || (!gl.webgl1 && !gl.webgl2))
		return null;
	mapDead = false;
	mapBox();
	// read: the style asked for arrived and was valid (styledata, after validation; askStyle sets it at once for the
	// inline OSM style). picked: a setStyle was asked; byData: this request's read comes by styledata.
	// an inline style (OSM tiles) has nothing to fetch: read at once and never timed (MapLibre loads it on a frame,
	// which a hidden page does not draw: R9-W1)
	const f = { lost: new Flag(), restored: new Flag(), read: new Flag(typeof mapStyle(styleId, offStyle) !== 'string'), picked: false,
		byData: false, since: performance.now(), gaveUp: false };
	let m;
	try {
		m = new maplibregl.Map({ container: 'map', style: mapStyle(styleId, offStyle),
			center: lastPos || (lastView ? lastView.center : [100.5018, 13.7563]), zoom: PREVIEW_ZOOM,
			interactive: false, attributionControl: { compact: false } }); // no drag, zoom or rotate: a finger scrolls the page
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
	$('offplan').textContent = trFrom(r === null ? planText(null, areaWhy()) : planText(r));
	$('offget').disabled = running(offJob) || !planOk(r);
}

function renderOffline() {
	const busy = running(offJob);
	if (offNote && !busy) { // the download the note spoke of has ended
		offNote = false;
		showNote('');
	}
	$('offjob').textContent = trFrom(jobText(offJob));
	const share = jobShare(offJob);
	$('offprog').hidden = !busy;
	if (share === null)
		$('offprog').removeAttribute('value'); // a bar with no value moves: the app is reading the index
	else
		$('offprog').value = share;
	$('offcancel').hidden = !busy;
	offPlanKey = null; // the button's state follows the job too
	renderPlan();
	// one row per saved map, kept while it reads the same (every download report redraws: a Delete pressed across
	// one still clicks; final 2 gate)
	const rows = offFiles.concat(offBroken.map((f) => ({ ...f, broken: true }))).map((f) => {
		const text = trFrom(fileText(f)) + ' ';
		const label = tr('Delete');
		return /** @type {[string, string, () => Node]} */ ([String(f.id) + (f.broken ? 'b' : ''), JSON.stringify([text, label]), () => {
			const li = document.createElement('li');
			const t = document.createElement('span');
			t.textContent = text;
			const del = document.createElement('button');
			del.type = 'button';
			del.textContent = label;
			del.setAttribute('aria-label', tr('Delete map {id}', { id: f.id }));
			del.addEventListener('click', () => post({ k: 'offline_delete', id: f.id }));
			li.append(t, del);
			return li;
		}]);
	});
	syncKeyed($('offlist'), offKeep, rows);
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
// a tap on the map (its element is replaced after a lost context: listen on the section) or Open map: the full map
$('mapsec').addEventListener('click', (e) => {
	const t = /** @type {Element} */ (e.target);
	if (t.closest('#map') && !t.closest('a, button'))
		location.hash = '#/fullmap';
});
$('mapopen').addEventListener('click', () => {
	location.hash = '#/fullmap';
});

/** The page's own words in the person's language (index.html carries the English); again on a change. */
function staticWords() {
	setText('link', trFrom(linkText(linkNow)));
	setStyleLabel();
	setText('offurll', tr('Address of a PMTiles map file (https)'));
	setText('offzooml', tr('Zoom levels to add below the map\'s'));
	setText('offget', tr('Download the area on the map'));
	setText('offcancel', tr('Cancel'));
	setText('mapopen', tr('Open map'));
	setText('mapwait', tr('Waiting for the receiver\'s position'));
	setText('offnote', tr('Only the parts of the file for this area are downloaded. The app downloads from the address you type and from nowhere else: check that the map\'s licence allows keeping it offline.'));
	if (mapMsgEn !== '')
		$('mapmsg').textContent = trFrom(mapMsgEn);
	renderOffline();
}
onLang(() => staticWords());
staticWords();

void mapSupervise(life.signal);
post({ k: 'ready' });
