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
import { jobShare, jobText, running, savedCount } from './offline-logic.js';
import { offlineMapStyle, offlineNow, onOfflineChange } from './offline-maps.js';
import { linkText, mockLineText, noteText, sendTitle } from './view-text.js';
import { arrive, pulse } from './motion.js';
import { pref } from './prefs.js';
import { feedView } from './view-feed.js';
import { PREF_MAP_LAST_VIEW, TRACK_COLOR, accuracyRadius, ringOf, startViewOf, trackLines } from './map-logic.js';
import { mapKept } from './map-kept.js';
import { mapLib } from './map-lib.js';
import { trackFollow, trackLoad } from './track-copy.js';
import { onLang, tr, trFrom } from './lang.js';
import { setLabel } from './icons.js';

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
let pulseAt; // the receiver's time of the last position drawn
let map = null, marker = null, lastPos = null, posDirty = false, lastView = null;
// the session's track and the accuracy circle on the preview, as Dart's (final 11 F5); styled: the map's own Flag
const T = { track: /** @type {any[]} */ ([]), trackN: null, trackAt: 0 };
let styled = /** @type {Flag|null} */ (null), accM = /** @type {number|null} */ (null), overKey = '';
let mapDead = false, boxShown = false, needResize = false; // noMap's message is up; #map is on screen; it came back
// the map is made only once there is a position and its box is laid out (Dart's preview built none before: final 3 F2a)
const mapWanted = new Flag();
const laidOut = () => $('map').getClientRects().length > 0;
let styleId = /** @type {string} */ (DEFAULT_MAP); // the style asked for; written by mapCommand only
let pickedId = /** @type {string} */ (DEFAULT_MAP); // the style the person last picked: the Map button cycles from here, not from a fallback (R8-W2)
const styleFailed = [];
let offStyle = null; // the saved maps' style (offline-maps.js), null while none is saved
const mapCmd = new Channel(); // map callbacks and the Map button push here; mapRun is the one reader
const life = new AbortController(); // the page's lifetime: every loop below waits on it

// ---- bridge (bridge.js owns the WebMessageListener / JavascriptInterface; this shell takes view, note, offline) ----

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
		showNote(noteText(o.text));
		return;
	}
	if (o.k === 'view' && o.view && typeof o.view === 'object' && o.view.view_v === 1) {
		render(o.view, typeof o.link === 'string' ? o.link : 'idle');
		feedView(o.view, typeof o.link === 'string' ? o.link : 'idle'); // the pages' copy (view-feed.js)
	}
}
for (const k of ['view', 'note'])
	onShell(k, onData);
onShell('track', () => void trackLoad(T, () => undefined, life.signal)); // the live viewer got the path driven before it opened
// the saved maps (offline-maps.js owns them): the short line, and the map shows the new set or leaves Offline
onOfflineChange((what) => {
	renderOffline();
	if (what === 'list') {
		offStyle = offlineMapStyle();
		mapCmd.push({ k: 'offline' });
	}
});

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
	setLabel($(id), text);
}

function render(view, link) {
	const s = view.send || {};
	linkNow = link;
	setText('link', trFrom(linkText(link)));
	if (link === 'connected')
		showNote(''); // an earlier "could not start" is over (the download's own note is on the full map: R8-W2, R9-W1)
	setText('headline', trFrom(sendTitle(s.state)));
	const good = s.live === true;
	if (good !== $('status').classList.contains('ok')) {
		$('status').classList.toggle('ok', good);
		arrive($('sticon'));
	}
	const at = view.params ? view.params.ANY_rmc_ts : undefined;
	if (good && at !== pulseAt && at !== undefined)
		pulse($('sticon'));
	pulseAt = at;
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
	const live = view.position_live === true;
	trackFollow(T, view, () => undefined, life.signal);
	accM = live && view.params ? accuracyRadius(view.params.mock_location_set_accuracy) : null;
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
	if (!mapWanted.v && lastPos && laidOut())
		mapWanted.set(true);
	if (posDirty && map && !lastPos) {
		posDirty = false;
		try {
			if (marker)
				marker.getElement().hidden = true; // shown again with the next position
		} catch {
			// a map being removed: its markers go with it
		}
	}
	// covered by another page (or hidden): no marker move and no jump, so no tiles nobody sees; posDirty stays and the
	// map catches up when it is shown again (final 3 F2b)
	if (posDirty && map && lastPos && laidOut()) {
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
	if (map && laidOut())
		drawOver();
}
requestAnimationFrame(frame);

const geo = (type, coordinates) => ({ type: 'Feature', properties: {}, geometry: { type, coordinates } });
const fc = (features) => ({ type: 'FeatureCollection', features });

/** The track and the accuracy circle, only when they changed; a new style has none (askStyle and a new map clear overKey). */
function drawOver() {
	if (!map || !styled || !styled.v)
		return;
	const last = T.track[T.track.length - 1];
	const acc = accM !== null && lastPos && mapKept.show.acc ? [lastPos[0], lastPos[1], accM] : null;
	const key = JSON.stringify([mapKept.show.track, T.track.length, last ? last[2] : 0, acc]);
	if (key === overKey)
		return;
	try {
		const line = (c, w) => ({ 'line-color': c, 'line-width': w });
		if (!map.getSource('acc')) {
			map.addSource('acc', { type: 'geojson', data: fc([]) });
			map.addSource('track', { type: 'geojson', data: fc([]) });
			map.addLayer({ id: 'acc', type: 'fill', source: 'acc', paint: { 'fill-color': '#4ec4e0', 'fill-opacity': 0.15 } });
			map.addLayer({ id: 'track-case', type: 'line', source: 'track', paint: line('#fff', 6) });
			map.addLayer({ id: 'track', type: 'line', source: 'track', paint: line(TRACK_COLOR, 3) });
		}
		map.getSource('acc').setData(fc(acc ? [geo('Polygon', [ringOf(acc[1], acc[0], acc[2])])] : []));
		map.getSource('track').setData(fc(mapKept.show.track ? trackLines(T.track).map((l) => geo('LineString', l)) : []));
		overKey = key;
	} catch {
		// a map being removed; the next one draws them again
	}
}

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
	setText('style', tr('Map: {name}', { name: tr(mapStyleName(styleId, offStyle !== null)) }));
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
	const f = { lost: new Flag(), restored: new Flag(), styled: new Flag(), read: new Flag(typeof mapStyle(styleId, offStyle) !== 'string'), picked: false,
		byData: false, since: performance.now(), gaveUp: false };
	const start = startViewOf(pref(PREF_MAP_LAST_VIEW));
	let m;
	try {
		m = new maplibregl.Map({ container: 'map', style: mapStyle(styleId, offStyle),
			center: lastPos || (lastView ? lastView.center : [start.lon, start.lat]), zoom: PREVIEW_ZOOM,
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
	m.on('style.load', () => f.styled.set(true));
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
	cur.f.styled.set(false); // the overlays go with the old style
	overKey = '';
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
	while (!mapWanted.v) { // no map before a position on a shown box; the Map button's picks are kept meanwhile
		const r = await select(signal, { w: (s) => mapWanted.wait(true, { ms: 60000, signal: s }), c: (s) => mapCmd.ready({ signal: s }) });
		if (r.key === 'c')
			mapCommand(mapCmd.take(), null);
	}
	await mapLib(signal);
	signal.throwIfAborted();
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
		styled = cur.f.styled;
		overKey = '';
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

// ---- offline maps (phase 7): the area is chosen on the full-screen map; here a short line and its way there ----
function renderOffline() {
	const st = offlineNow();
	const busy = running(st.job);
	setText('offsum', tr('Saved offline maps: {n}', { n: savedCount(st) }));
	setText('offmainjob', trFrom(jobText(st.job)));
	const share = jobShare(st.job);
	$('offmainprog').hidden = !busy;
	if (share === null)
		$('offmainprog').removeAttribute('value'); // a bar with no value moves: the app is reading the index
	else
		/** @type {HTMLProgressElement} */ ($('offmainprog')).value = share;
}
$('offopen').addEventListener('click', () => {
	location.hash = '#/fullmap?offline=1'; // the full map with its Offline maps panel open
});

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
	setText('offopen', tr('Choose area'));
	setText('mapopen', tr('Open map'));
	setText('mapwait', tr('Waiting for the receiver\'s position'));
	if (mapMsgEn !== '')
		$('mapmsg').textContent = trFrom(mapMsgEn);
	renderOffline();
}
onLang(() => staticWords());
staticWords();

void trackLoad(T, () => undefined, life.signal); // the path driven before this page was made
void mapSupervise(life.signal);
post({ k: 'ready' });
