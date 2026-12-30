// The full-screen map (batray_merge phase 4, WP-P6; lib/map_screen.dart, map_base.dart, map_layers.dart,
// compass_map.dart): the receiver's puck (accuracy circle, course cone only while moving, grey when old), positions
// by system, the session track, stored points and track files, zoom / follow / north up / scale, the base maps of
// the layers sheet, heading-up by the phone's compass, a long press = a test offset after a confirmation, the hint,
// the Offline maps panel (the area to keep is the area this map shows: pan and zoom freely, no receiver needed),
// and the last view kept for the next open. The map's life is the main screen's reviewed pattern: ONE supervised
// loop (mapRun) owns the map; its callbacks only set a Flag or push into `cmd`; a lost context rebuilds it; a style
// that does not answer in 10 s falls back to OpenStreetMap tiles. Positions never reach the trace.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { icon } from '../icons.js';
import { Channel, Flag, select, sleep } from '../sync.js';
import { call, callOr, listen, post, isViewer, on as onShell } from '../bridge.js';
import { pref, setPref } from '../prefs.js';
import { tr, trFrom } from '../lang.js';
import { button, confirmDialog, dialog, el, keepFocus, notice, syncKeyed } from '../ui.js';
import { onView } from '../view-feed.js';
import { crosses180, fileText, jobShare, jobText, planOk, planText, regionOf, running } from '../offline-logic.js';
import { offlineCancel, offlineDelete, offlineGet, offlineMapStyle, offlineNow, onOfflineChange } from '../offline-maps.js';
import { sysName } from '../sky-logic.js';
import { BASE_CUSTOM, BASE_FILE, BASE_IDS, BASE_OFFLINE, BASE_OSM, BASE_SAT, CUSTOM_URL_EXAMPLE, KEY_PRESETS,
	BASE_LIBERTY, LAYERS_MAX, LAYER_COLORS, LAYER_POINTS_MAX, OFFSET_KEYS, PREF_MAP_BASE, PREF_MAP_CUSTOM_CREDIT, PREF_MAP_CUSTOM_URL,
	PREF_MAP_FILE_NAME, PREF_MAP_FILE_URI, PREF_MAP_LAST_VIEW, TRACK_COLOR, accuracyCircleNote, accuracyRadius, baseCredit, styleCredit, baseStyle,
	baseLabel, baseNeedsNetwork, baseNote, baseOf, baseStored, boundsOf, creditLink, customTemplate, customUrlError, dayText,
	DEFAULT_VIEW, demoSessionOf, freeColor, hasKeyPlaceholder, headingOf, lastViewOf, lastViewText, layerGeo, layerInfoText, layersParam, mapFileRefusalText,
	mapHint, mapOffsetQuestion, offsetNotice, offsetText, offsetsActive, pressOffset, recLayerKind, ringOf, satLatest, satStep, systemsNote,
	trackLines } from '../map-logic.js';
import { compassEventOf, compassNote, compassStep, declDue, mapBearingFor, mapTurnDue } from '../compass-logic.js';
import { storedParse } from '../plot-logic.js';
import { onLiveArgs, pushLiveArgs } from '../live-push.js';
import { mapLib } from '../map-lib.js';
import { mapKept } from '../map-kept.js';
import { localStamp, recKindLabel, recordedKind, sessionRecFilesOf } from '../recording-logic.js';
import { hashOf } from '../router-logic.js';
import { mockShiftNotices } from '../mock-options-logic.js';
import { TRACK_MAX, trackFollow, trackLoad } from '../track-copy.js';

/** A call whose answer may be lost: the fallback on any failure, a stop included (a background step of the page
 *  must not reject when the page is left; it checks signal.aborted before it paints). */
async function ask(method, args, fallback, signal) {
	try {
		return await callOr(method, args, fallback, { signal });
	} catch {
		return fallback;
	}
}

const STYLE_WAIT_MS = 10000;
const RESTORE_WAIT_MS = 2000;
const RETRY_MS = 3000;
const LONG_MS = 600; // a long press on the map
const MOVE_PX = 10; // a press that moved this far is a drag
const SHEET_RECORDINGS_MAX = 12;
const LAYER_FILE_MAX = 200 * 1024 * 1024; // as Java's import cap
const READ_CHUNK = 1024 * 1024;
const LABEL_SIDE = { GP: 'r', GL: 'l', GA: 'b', GB: 't', GQ: 'tr', GI: 'bl' };

const CSS = `
.fm { position: relative; height: 70vh; height: 70dvh; min-height: 330px; margin: 0 4px; }
.fm .fmmap { position: absolute; top: 0; right: 0; bottom: 0; left: 0; border-radius: 12px; }
.fm .fmtop { position: absolute; top: 0; left: 0; right: 64px; display: flex; flex-direction: column; gap: 4px; padding: 8px; pointer-events: none; }
.fm .fmtop > * { pointer-events: auto; }
.fm .fmhint, .fm .fmnote { background: rgba(11,22,38,.85); color: #e6edf5; padding: 4px 8px; border-radius: 4px; font-size: 13px; align-self: flex-start; overflow-wrap: anywhere; }
.fm .fmbanner { background: #5c1a1a; color: #fff; padding: 6px 8px; border-radius: 8px; font-size: 14px; }
.fm .fmbtn { position: absolute; display: flex; flex-direction: column; gap: 8px; }
.fm .fmbtn button { width: 48px; min-height: 48px; padding: 0; background: var(--bar); border-radius: 50%; box-shadow: var(--float); }
.fm .fmbtn button .ic { width: 24px; height: 24px; }
.fm .fmbtn button.on { background: var(--btn); color: var(--onbtn); }
.fm .fmlayers { top: 12px; right: 12px; }
.fm .fmzoom { bottom: 44px; right: 12px; }
.fm .fmnorth { bottom: 72px; left: 12px; }
.fm .fmcredit { position: absolute; right: 0; bottom: 0; color: #111; font-size: 11px; max-width: 80%; display: flex; align-items: flex-end; justify-content: flex-end; overflow-wrap: anywhere; }
.fm .fmcredit > span, .fm .fmcredit button > span { background: rgba(255,255,255,.85); padding: 2px 6px; }
.fm .fmcredit { pointer-events: none; } .fm .fmcredit span { pointer-events: auto; } /* above its words it is map */
.fm .fmcredit button { min-height: 48px; min-width: 0; padding: 0; align-items: flex-end; pointer-events: none; background: none; border: 0; color: #0b4f8a; text-decoration: underline; font-size: 11px; }
.fmpuck { width: 48px; height: 48px; }
.fmsys { position: relative; width: 10px; height: 10px; border: 1.5px solid #fff; }
.fmsys span { position: absolute; background: rgba(0,0,0,.55); color: #fff; font-size: 10px; padding: 0 3px; white-space: nowrap; }
.fmsys.r span { left: 16px; top: -3px; } .fmsys.l span { right: 16px; top: -3px; } .fmsys.b span { top: 14px; left: -10px; }
.fmsys.t span { bottom: 14px; left: -10px; } .fmsys.tr span { bottom: 12px; left: 12px; } .fmsys.bl span { top: 12px; right: 12px; }
.fmpt { width: 28px; height: 28px; border-radius: 50%; background: rgba(0,0,0,.87); border: 1.5px solid #fff; color: #fff; font-size: 11px; font-weight: 700; display: flex; align-items: center; justify-content: center; }
.fmoff { margin: 8px 4px; }
.fmoff h2 { font-size: 16px; margin: 4px 0; }
.fmsheet h3 { font-size: 16px; margin: 12px 0 4px; }
.fmsheet .sw { display: inline-block; width: 14px; height: 14px; border-radius: 50%; flex: 0 0 auto; }
.fmsheet .bwrap { display: flex; flex-wrap: wrap; gap: 8px; margin: 6px 0; }
.fmsheet .row input[type=radio] { width: 24px; height: 24px; flex: 0 0 auto; }
`;

function ensureCss() {
	if (!document.getElementById('fm-css'))
		document.head.append(el('style', { id: 'fm-css' }, CSS));
}

/** The page's whole state: one object, written by the loop (map, markers) and by the page's own async steps. */
function state() {
	const lv = lastViewOf(pref(PREF_MAP_LAST_VIEW));
	return {
		map: null, puck: null, sysMarks: new Map(), ptMarks: [], view: null, link: 'idle', follow: true, placed: false,
		lastView: lv, base: baseOf(pref(PREF_MAP_BASE)), satDay: mapKept.satDay === null ? satLatest(Date.now()) : Math.min(mapKept.satDay, satLatest(Date.now())), file: null, fileName: '', fileErr: null,
		fileOpening: false, fileGen: 0, offStyle: offlineMapStyle(), offPlanKey: null, styleFailed: [], styleId: null, track: [], trackN: null, trackAt: 0, trackAsked: false,
		layers: mapKept.layers.filter((l) => l.geo), stored: storedParse(pref('stored_points')), show: mapKept.show,
		compass: null, decl: null, declS: { asking: false, at: null }, sessMock: null, demo: '', fingers: new Set(), styled: false, reading: false, readFree: new Flag(true), zoomTo: 0, zoomUntil: 0, press: null, paintQueued: false,
		sheet: null, bearing: 0,
	};
}

// ---- words that depend on the session

const sessOr = (S, k) => (S.sessMock && Object.prototype.hasOwnProperty.call(S.sessMock, k) ? S.sessMock[k] : pref(k));
const sessionSend = (S) => sessOr(S, 'mock_send');
const demoNow = (S) => (S.link !== 'idle' ? S.demo : demoSessionOf(pref('source'), pref('demo_mock')));
const connected = (S) => S.link === 'connected';
const marker = (S) => {
	const m = S.view && S.view.pos && Array.isArray(S.view.pos.marker) ? S.view.pos.marker : null;
	return m && Number.isFinite(m[0]) && Number.isFinite(m[1]) ? m : null;
};
const liveNow = (S) => !!(S.view && S.view.position_live === true);
const params = (S) => (S.view && S.view.params && typeof S.view.params === 'object' ? S.view.params : {});

function hintText(S) {
	return mapHint({ viewer: isViewer(), connected: connected(S), marker: marker(S) !== null, live: liveNow(S),
		notTaken: !!(S.view && S.view.send && S.view.send.state === 'notSent'), send: sessionSend(S), demo: demoNow(S) }, tr);
}

// ---- the style

function styleCtx(S) {
	return { customUrl: pref(PREF_MAP_CUSTOM_URL, ''), customCredit: pref(PREF_MAP_CUSTOM_CREDIT, ''), satDay: S.satDay, file: S.file, offline: S.offStyle };
}

/** The base drawn: with no saved map the offline base is the street map, its credit and its fallback included. */
const drawnBase = (S) => (S.base === BASE_OFFLINE && !S.offStyle ? BASE_LIBERTY : S.base);

function styleOf(S) {
	const base = drawnBase(S);
	const id = S.styleFailed.includes(base) && baseNeedsNetwork(base) ? BASE_OSM : base;
	return { id, style: baseStyleOf(S, id) };
}

function baseStyleOf(S, id) {
	return baseStyle(id, styleCtx(S));
}

function creditText(S) {
	const id = styleOf(S).id;
	if (id === BASE_CUSTOM && customTemplate(pref(PREF_MAP_CUSTOM_URL, '')) === null)
		return baseCredit(BASE_OSM, {}, tr);
	return baseCredit(id, { customCredit: pref(PREF_MAP_CUSTOM_CREDIT, ''), fileCredit: S.file && S.file.credit, offlineCredit: styleCredit(S.offStyle) }, tr);
}

// ---- the map loop (one writer of S.map and its markers)

function makeMap(S, box, cmd) {
	if (typeof maplibregl === 'undefined')
		return null;
	const st = styleOf(S);
	const f = { lost: new Flag(), restored: new Flag(), read: new Flag(typeof st.style !== 'string'), since: performance.now(), gaveUp: false };
	const v = marker(S), start = S.lastView || DEFAULT_VIEW;
	let m;
	try {
		m = new maplibregl.Map({ container: box, style: st.style, attributionControl: false,
			center: v ? [v[1], v[0]] : [start.lon, start.lat],
			zoom: v ? 18 : start.zoom });
	} catch {
		return null;
	}
	S.styleId = st.id;
	m.on('styledata', (e) => {
		if (e && e.dataType === 'style')
			f.read.set(true);
		cmd.push({ k: 'paint' });
	});
	// the style itself is in (overlays can be added), whatever its tiles do: isStyleLoaded() is false while any tile
	// is loading and nothing tells when that ends (final 9)
	S.styled = false;
	m.on('style.load', () => {
		S.styled = true;
		cmd.push({ k: 'paint' });
	});
	m.on('error', (e) => cmd.push({ k: 'err', m, url: e && e.error && typeof e.error.url === 'string' ? e.error.url : null }));
	m.on('webglcontextlost', () => f.lost.set(true));
	m.on('webglcontextrestored', () => f.restored.set(true));
	m.on('moveend', () => cmd.push({ k: 'moved', m }));
	m.on('dragstart', () => cmd.push({ k: 'gesture' }));
	for (const ev of ['zoomstart', 'rotatestart'])
		m.on(ev, (e) => {
			if (e && e.originalEvent)
				cmd.push({ k: 'gesture' });
		});
	for (const ev of ['mousedown', 'touchstart'])
		m.on(ev, (e) => cmd.push({ k: 'down', at: performance.now(), lngLat: e.lngLat, point: e.point, n: e.originalEvent && e.originalEvent.touches ? e.originalEvent.touches.length : 1 }));
	for (const ev of ['mouseup', 'touchend', 'touchcancel', 'dragstart'])
		m.on(ev, () => cmd.push({ k: 'up' }));
	for (const ev of ['mousemove', 'touchmove'])
		m.on(ev, (e) => cmd.push({ k: 'move', point: e.point }));
	m.on('contextmenu', (e) => e && e.originalEvent && e.originalEvent.preventDefault());
	try {
		m.addControl(new maplibregl.ScaleControl({ unit: pref('len_unit') === 'metric' || !pref('len_unit') ? 'metric' : 'imperial' }), 'bottom-left');
	} catch {
		// no scale: the map still draws
	}
	return { m, f };
}

function setStyle(S, cur) {
	const st = styleOf(S);
	S.styleId = st.id;
	cur.f.since = performance.now();
	cur.f.gaveUp = false;
	cur.f.read.set(typeof st.style !== 'string');
	S.styled = false;
	cur.m.setStyle(st.style, { diff: false });
}

/** The overlay sources and layers, added again after every style (a new style has none). */
function overlays(m) {
	const empty = { type: 'FeatureCollection', features: [] };
	const src = (id) => {
		if (!m.getSource(id))
			m.addSource(id, { type: 'geojson', data: empty });
	};
	for (const id of ['fm-acc', 'fm-layers', 'fm-dots', 'fm-track'])
		src(id);
	const layer = (l) => {
		if (!m.getLayer(l.id))
			m.addLayer(l);
	};
	layer({ id: 'fm-acc-fill', type: 'fill', source: 'fm-acc', paint: { 'fill-color': '#4ec4e0', 'fill-opacity': 0.15 } });
	layer({ id: 'fm-acc-line', type: 'line', source: 'fm-acc', paint: { 'line-color': '#4ec4e0', 'line-opacity': 0.6, 'line-width': 1 } });
	layer({ id: 'fm-layers-case', type: 'line', source: 'fm-layers', paint: { 'line-color': '#fff', 'line-width': 6 } });
	layer({ id: 'fm-layers-line', type: 'line', source: 'fm-layers', paint: { 'line-color': ['get', 'c'], 'line-width': 3 } });
	layer({ id: 'fm-dots', type: 'circle', source: 'fm-dots', paint: { 'circle-radius': 4, 'circle-color': ['get', 'c'], 'circle-stroke-color': '#fff', 'circle-stroke-width': 1.5 } });
	layer({ id: 'fm-track-case', type: 'line', source: 'fm-track', paint: { 'line-color': '#fff', 'line-width': 6 } });
	layer({ id: 'fm-track-line', type: 'line', source: 'fm-track', paint: { 'line-color': TRACK_COLOR, 'line-width': 3 } });
}

const fc = (features) => ({ type: 'FeatureCollection', features });
const lineFeature = (coords, props = {}) => ({ type: 'Feature', properties: props, geometry: { type: 'LineString', coordinates: coords } });

function puckEl(fill, hd) {
	const NS = 'http://www.w3.org/2000/svg';
	const svg = document.createElementNS(NS, 'svg');
	svg.setAttribute('viewBox', '-24 -24 48 48');
	svg.setAttribute('class', 'fmpuck');
	if (hd !== null) {
		const cone = document.createElementNS(NS, 'path');
		cone.setAttribute('d', 'M0,-24 L9,-4 L-9,-4 Z');
		cone.setAttribute('fill', fill);
		svg.append(cone);
	}
	for (const [r, c] of [[9, '#fff'], [6.5, fill]]) {
		const ci = document.createElementNS(NS, 'circle');
		ci.setAttribute('r', String(r));
		ci.setAttribute('fill', c);
		svg.append(ci);
	}
	return svg;
}

const ZOOM_EASE_MS = 200;

/** A jump under a finger ends the swipe before it began, and one in an ease stops the zoom half way: the next position
 *  or compass reading after them moves the map again. */
const mayJump = (S, m) => S.fingers.size === 0 && !m.isZooming() && !m.isRotating();

/** Everything drawn over the base, from S (the loop calls it; the hot path stays synchronous). */
function paint(S, ui) {
	const m = S.map;
	ui.hint.textContent = hintText(S);
	ui.hint.hidden = ui.hint.textContent === '';
	// the credit (a button when it links) is built again only when it changes: paint runs per view state (final 2 gate)
	const link = creditLink(styleOf(S).id), ctext = creditText(S);
	syncKeyed(ui.credit, ui.creditKeep, [[link ? 'link' : 'text', JSON.stringify([link, ctext]),
		() => (link ? el('button', { type: 'button', onclick: () => void openLink(link) }, el('span', null, ctext)) : el('span', null, ctext))]]);
	renderBanners(S, ui);
	if (!m)
		return;
	const v = marker(S), p = params(S), live = liveNow(S);
	// the puck
	if (!v) {
		if (S.puck)
			S.puck.remove();
		S.puck = null;
	} else {
		const hd = live ? headingOf(p.mock_location_gnss_bearing, p.speed_m_s) : null;
		const fill = live ? '#4ec4e0' : '#757575';
		const key = fill + (hd === null ? '' : 'c');
		const label = !live ? tr('Last known receiver position') : hd === null ? tr('Receiver position') : tr('Receiver position, course {hd} degrees', { hd: Math.round(hd) });
		if (!S.puck || S.puck.__key !== key) {
			if (S.puck)
				S.puck.remove();
			const e = el('div', { role: 'img', 'aria-label': label });
			e.append(puckEl(fill, hd));
			S.puck = new maplibregl.Marker({ element: e, rotationAlignment: 'map' }).setLngLat([v[1], v[0]]).addTo(m);
			S.puck.__key = key;
		}
		S.puck.setLngLat([v[1], v[0]]);
		S.puck.setRotation(hd === null ? 0 : hd);
		S.puck.getElement().setAttribute('aria-label', label);
		if (S.follow && mayJump(S, m)) {
			if (!S.placed) {
				m.jumpTo({ center: [v[1], v[0]], zoom: 18 });
				S.placed = true;
				placedFirst(S, v);
			} else {
				m.jumpTo({ center: [v[1], v[0]] });
			}
		}
	}
	// positions by system (never "GN", the combined one)
	const by = S.show.sys && S.view && S.view.pos && S.view.pos.by_sys && typeof S.view.pos.by_sys === 'object' ? S.view.pos.by_sys : {};
	const keep = new Set();
	for (const [k, q] of Object.entries(by)) {
		if (k === 'GN' || !Array.isArray(q) || !Number.isFinite(q[0]) || !Number.isFinite(q[1]))
			continue;
		keep.add(k);
		let mk = S.sysMarks.get(k);
		if (!mk) {
			const e = el('div', { class: 'fmsys ' + (LABEL_SIDE[k] || 'b'), role: 'img', 'aria-label': tr('{system} position', { system: tr(sysName(k)) }), style: `background:${sysColor(k)}` },
				el('span', null, tr(sysName(k))));
			mk = new maplibregl.Marker({ element: e }).setLngLat([q[1], q[0]]).addTo(m);
			S.sysMarks.set(k, mk);
		}
		mk.setLngLat([q[1], q[0]]);
	}
	for (const [k, mk] of S.sysMarks)
		if (!keep.has(k)) {
			mk.remove();
			S.sysMarks.delete(k);
		}
	// stored points, numbered as in their list
	const pts = S.show.stored ? S.stored : [];
	if (S.ptMarks.length !== pts.length || S.ptMarks.some((mk, i) => mk.__p !== pts[i])) {
		for (const mk of S.ptMarks)
			mk.remove();
		S.ptMarks = pts.map((q, i) => {
			const mk = new maplibregl.Marker({ element: el('div', { class: 'fmpt', role: 'img', 'aria-label': tr('Stored point {i}', { i: i + 1 }) }, String(i + 1)) }).setLngLat([q.lon, q.lat]).addTo(m);
			mk.__p = q;
			return mk;
		});
	}
	S.bearing = m.getBearing();
	ui.north.hidden = Math.round(S.bearing) % 360 === 0;
	renderButtons(S, ui);
	renderPlan(S, ui); // a no-op while the area and the levels are the same
	paintSources(S, m, v, p, live);
}

/** The GeoJSON overlays (accuracy circle, track, layers): only once the style is loaded; its style.load paints again. */
function paintSources(S, m, v, p, live) {
	try {
		if (!S.styled)
			return; // style.load paints again
		overlays(m);
	} catch {
		return; // a map being removed
	}
	const accR = v && live && S.show.acc ? accuracyRadius(p.mock_location_set_accuracy) : null;
	m.getSource('fm-acc').setData(fc(accR === null ? [] : [{ type: 'Feature', properties: {}, geometry: { type: 'Polygon', coordinates: [ringOf(v[0], v[1], accR)] } }]));
	m.getSource('fm-track').setData(fc(S.show.track ? trackLines(S.track).map((l) => lineFeature(l)) : []));
	const lf = [], df = [];
	for (const L of S.layers) {
		if (!L.geo)
			continue;
		for (const l of L.geo.lines)
			lf.push(lineFeature(l, { c: LAYER_COLORS[L.color % LAYER_COLORS.length] }));
		for (const d of L.geo.dots)
			df.push({ type: 'Feature', properties: { c: LAYER_COLORS[L.color % LAYER_COLORS.length] }, geometry: { type: 'Point', coordinates: d } });
	}
	m.getSource('fm-layers').setData(fc(lf));
	m.getSource('fm-dots').setData(fc(df));
}

const SYS_COLORS = { GP: '#1e88e5', GL: '#e53935', GA: '#43a047', GB: '#fb8c00', GQ: '#8e24aa', GI: '#00897b' };
const sysColor = (k) => SYS_COLORS[k] || '#9e9e9e';

/** The first position of a connection is the reference position, never from a DEMO replay (R3-B1). */
function placedFirst(S, v) {
	if (S.demo !== '' || !connected(S))
		return;
	void setPref('ref_lat_lon', `${v[0].toFixed(7)},${v[1].toFixed(7)}`);
}

function dropMarkers(S) {
	for (const mk of [S.puck, ...S.sysMarks.values(), ...S.ptMarks])
		if (mk)
			try {
				mk.remove();
			} catch {
				// its map went first
			}
	S.puck = null;
	S.sysMarks.clear();
	S.ptMarks = [];
}

/** A command from cmd, decided in the loop. */
function mapCommand(S, ui, c, cur) {
	switch (c.k) {
		case 'paint':
			S.paintQueued = false;
			paint(S, ui);
			return;
		case 'style':
			if (cur)
				setStyle(S, cur);
			paint(S, ui);
			return;
		case 'moved':
			if (cur && c.m === cur.m) {
				const ce = cur.m.getCenter();
				S.lastView = { lat: ce.lat, lon: ce.lng, zoom: cur.m.getZoom() };
				S.bearing = cur.m.getBearing();
				ui.north.hidden = Math.round(S.bearing) % 360 === 0;
				renderPlan(S, ui); // the area to download follows the map, a receiver or not (R10S-2)
			}
			return;
		case 'plan':
			renderPlan(S, ui);
			return;
		case 'gesture':
			S.zoomUntil = 0;
			S.press = null;
			if (S.follow) {
				S.follow = false;
				renderButtons(S, ui);
			}
			return;
		case 'down':
			S.press = c.n === 1 ? c : null;
			return;
		case 'up':
			S.press = null;
			return;
		case 'move':
			if (S.press && c.point && Math.hypot(c.point.x - S.press.point.x, c.point.y - S.press.point.y) > MOVE_PX)
				S.press = null;
			return;
		case 'zoom':
			if (cur) {
				// taps in a row count from where the last one goes; a pinch between them ends that (F2 of final 8)
				const from = performance.now() < S.zoomUntil ? S.zoomTo : cur.m.getZoom();
				S.zoomTo = Math.min(cur.m.getMaxZoom(), Math.max(cur.m.getMinZoom(), from + c.d));
				S.zoomUntil = performance.now() + ZOOM_EASE_MS;
				cur.m.easeTo({ zoom: S.zoomTo, duration: ZOOM_EASE_MS });
			}
			return;
		case 'north':
			if (cur)
				cur.m.easeTo({ bearing: 0, duration: 200 });
			ui.north.hidden = true;
			return;
		case 'follow':
			S.follow = true;
			renderButtons(S, ui);
			paint(S, ui);
			return;
		case 'fit':
			if (cur && c.b) {
				S.follow = false;
				renderButtons(S, ui);
				cur.m.fitBounds(c.b, { padding: 48, maxZoom: 18, duration: 0 });
			}
			return;
		case 'compass':
			compassReading(S, ui, c.e, cur);
			return;
		case 'err': {
			if (!cur || c.m !== cur.m)
				return;
			const st = styleOf(S);
			const styleUrl = typeof st.style === 'string' ? st.style : null;
			if (c.url !== null ? c.url !== styleUrl : cur.f.read.v)
				return; // a tile, glyph or sprite error, or an old style's
			if (!baseNeedsNetwork(drawnBase(S)) || S.styleFailed.includes(drawnBase(S)))
				return;
			S.styleFailed.push(drawnBase(S)); // the base's style could not be read: OSM tiles (sky-logic mapFallback's rule)
			setStyle(S, cur);
			paint(S, ui);
			break;
		}
		default:
	}
}

function compassReading(S, ui, e, cur) {
	const r = compassEventOf(e);
	if (r === null || pref('map_compass') !== true)
		return;
	S.compass = compassStep(S.compass, r, S.decl);
	ui.compass.textContent = compassNote(S.compass, tr);
	const p = params(S);
	if (declDue(S.declS, p.lat, p.lon, Date.now()))
		void askDecl(S, p.lat, p.lon, p.alt);
	if (!cur || S.compass.none)
		return;
	const want = mapBearingFor(S.compass.heading);
	if (mayJump(S, cur.m) && mapTurnDue(cur.m.getBearing(), want)) {
		cur.m.setBearing(want);
		ui.north.hidden = Math.round(want) % 360 === 0;
	}
}

async function askDecl(S, lat, lon, alt) {
	S.declS.asking = true;
	S.declS.at = Date.now();
	try {
		const d = await call('compass_declination', { lat, lon, alt: Number.isFinite(alt) ? alt : 0 });
		S.decl = typeof d === 'number' && Number.isFinite(d) ? d : null;
	} catch {
		// magnetic north, and the note says so
	} finally {
		S.declS.asking = false;
	}
}

/** The map's whole life: build, serve commands until the context is lost, wait for a restore, rebuild. */
async function mapRun(S, ui, cmd, signal) {
	let afterLoss = false;
	await mapLib(signal);
	signal.throwIfAborted();
	for (;;) {
		const cur = makeMap(S, ui.box, cmd);
		if (cur === null) {
			if (!afterLoss) {
				ui.hint.textContent = tr('Map needs WebGL - not available in this WebView');
				return;
			}
			await select(signal, { t: (s) => sleep(RETRY_MS, s) });
			continue;
		}
		signal.throwIfAborted();
		S.map = cur.m;
		paint(S, ui);
		for (;;) {
			const arms = { lost: (s) => cur.f.lost.wait(true, { signal: s }), c: (s) => cmd.ready({ signal: s }) };
			if (!cur.f.read.v && !cur.f.gaveUp)
				arms.slow = (s) => sleep(Math.max(0, STYLE_WAIT_MS - (performance.now() - cur.f.since)), s);
			if (S.press)
				arms.press = (s) => sleep(Math.max(0, LONG_MS - (performance.now() - S.press.at)), s);
			const r = await select(signal, arms);
			if (r.key === 'lost')
				break;
			if (r.key === 'slow') {
				const st = styleOf(S);
				if (!cur.f.read.v)
					mapCommand(S, ui, { k: 'err', m: cur.m, url: typeof st.style === 'string' ? st.style : null }, cur);
				if (!cur.f.read.v)
					cur.f.gaveUp = true;
				continue;
			}
			if (r.key === 'press') {
				const at = S.press.lngLat;
				S.press = null;
				void longPress(S, ui, [at.lat, at.lng], signal);
				continue;
			}
			mapCommand(S, ui, cmd.take(), cur);
		}
		afterLoss = true;
		await cur.f.restored.wait(true, { ms: RESTORE_WAIT_MS, signal });
		signal.throwIfAborted();
		S.map = null;
		dropMarkers(S);
		try {
			cur.m.remove();
		} catch {
			// a lost context can throw on remove
		}
	}
}

/** mapRun supervised: a throw is posted and the loop starts again after a back-off; only the page's end stops it. */
async function mapSupervise(S, ui, cmd, signal) {
	let backoff = 250;
	for (;;) {
		const started = performance.now();
		try {
			await mapRun(S, ui, cmd, signal);
			return;
		} catch (e) {
			if (!signal.aborted)
				post({ k: 'loop_error', loop: 'fullmap', error: String(e && e.message || e).slice(0, 120) });
			const old = S.map; // also when the page was left: a map that is not removed stays, WebGL context and all
			S.map = null;
			dropMarkers(S);
			try {
				if (old)
					old.remove();
			} catch {
				// a map that threw may throw again on remove
			}
			if (signal.aborted)
				return;
			backoff = performance.now() - started > 60000 ? 250 : Math.min(backoff * 2, 30000);
			await sleep(backoff / 2, signal);
		}
	}
}

// ---- the long press: a test offset (lib/map_screen.dart _longPress)

async function longPress(S, ui, at, signal) {
	if (!connected(S) || isViewer())
		return; // the marker is the last session's: an offset from it would shift the next one
	const ori = S.view && S.view.pos && Array.isArray(S.view.pos.antenna) ? S.view.pos.antenna : null;
	const o = pressOffset(ori, at);
	if (o === null)
		return;
	const q = mapOffsetQuestion(sessionSend(S), offsetText(o.latM, o.lonM, tr), demoNow(S), tr);
	if (q === null)
		return;
	const ok = await confirmDialog(tr('Move the position for testing?'), q, tr('Move it'), tr('Cancel'), { signal });
	if (!ok || !connected(S))
		return;
	try {
		await setPref('mock_lat_offset_meters', String(o.latM));
		await setPref('mock_lon_offset_meters', String(o.lonM));
		await pushLiveArgs(signal);
	} catch {
		notice(tr('The setting could not be saved.'));
	}
	if (!signal.aborted)
		renderBanners(S, ui);
}

const OFFSETS_OFF = OFFSET_KEYS.map((k) => [k, '0.0']);
const MOCK_OFF = [['mock_antenna_height_m', '0.0'], ['mock_hold_kmh', 0], ['mock_datum', 'off']]; // as the main screen's

/** A banner's button: its options off, the running session told. */
async function prefsOff(S, ui, kvs, signal) {
	try {
		for (const [k, v] of kvs)
			await setPref(k, v);
		await pushLiveArgs(signal);
	} catch {
		notice(tr('The setting could not be saved.'));
	}
	if (!signal.aborted)
		renderBanners(S, ui);
}

function renderBanners(S, ui) {
	// kept while they read the same: paint runs per view state, Remove offset must take a press across it (final 2)
	const kids = [];
	if (offsetsActive((k) => sessOr(S, k))) { // the session's own (Tasker's config) first
		const t = offsetNotice(sessionSend(S), demoNow(S), tr);
		kids.push(['offset', JSON.stringify([t, tr('Remove offset')]), () => el('div', { class: 'fmbanner', role: 'status' }, el('div', null, t),
			button(tr('Remove offset'), () => prefsOff(S, ui, OFFSETS_OFF, ui.signal)))]);
	}
	const datum = sessOr(S, 'mock_datum');
	const lines = mockShiftNotices(tr, (k) => sessOr(S, k), { demo: demoNow(S), datumId: typeof datum === 'string' ? datum : 'off' });
	if (lines.length) {
		const t = lines.join('\n');
		kids.push(['mock', JSON.stringify([t, tr('Turn off')]), () => el('div', { class: 'fmbanner', role: 'status' }, el('div', { class: 'pre' }, t),
			button(tr('Turn off'), () => prefsOff(S, ui, MOCK_OFF, ui.signal)))]);
	}
	const d = demoNow(S);
	if (d !== '' && S.link !== 'idle') {
		const t = d === 'sent' && sessionSend(S) === false ? tr('DEMO - positions from a recorded file')
			: d === 'sent' ? tr('DEMO - positions from a recorded file, SENT to other apps') : tr('DEMO - positions from a recorded file, shown here only');
		kids.push(['demo', t, () => el('div', { class: 'fmbanner' }, t)]);
	}
	syncKeyed(ui.banners, ui.bannerKeep, /** @type {[string, string, () => Node][]} */ (kids));
}

function renderButtons(S, ui) {
	const t = S.follow ? tr('Following the receiver') : tr('Follow the receiver');
	ui.follow.setAttribute('aria-label', t);
	ui.follow.title = t;
	ui.follow.classList.toggle('on', S.follow);
	ui.follow.setAttribute('aria-pressed', String(S.follow));
}

async function openLink(url) {
	await callOr('open_url', { url }, false);
}

// ---- the base map file (Java serves its tiles: map_file_open)

async function openFile(S, cmd, uri, name, signal) {
	const gen = ++S.fileGen;
	S.fileOpening = true;
	S.fileErr = null;
	S.fileName = name;
	S.file = null;
	void ask('close_map_file', null, null, signal);
	let r;
	try {
		r = await call('map_file_open', { uri }, { ms: 1800000, signal });
	} catch {
		r = null;
	}
	if (gen !== S.fileGen || signal.aborted)
		return; // another file was chosen meanwhile, or the page was left
	S.fileOpening = false;
	if (r && typeof r === 'object' && typeof r.url === 'string' && /^https:\/\/appassets\.androidplatform\.net\//.test(r.url))
		S.file = { url: r.url, minZoom: r.min_zoom, maxZoom: r.max_zoom, credit: r.attribution, kind: typeof r.kind === 'string' ? r.kind : '' };
	else
		S.fileErr = r && typeof r === 'object' && typeof r.refused === 'string' ? mapFileRefusalText(r.refused, tr) : tr('The file could not be opened. Choose it again.');
	cmd.push({ k: 'style' });
	renderSheet(S, cmd, signal);
}

async function pickFile(S, cmd, signal) {
	let r;
	try {
		r = await call('pick_map_file', null, { ms: 600000, signal });
	} catch {
		r = null;
	}
	if (!r || typeof r !== 'object' || typeof r.uri !== 'string' || signal.aborted)
		return; // nothing chosen
	const name = typeof r.name === 'string' ? r.name : '';
	await setPref(PREF_MAP_FILE_URI, r.uri);
	await setPref(PREF_MAP_FILE_NAME, name);
	await setBase(S, cmd, BASE_FILE, signal, false);
	await openFile(S, cmd, r.uri, name, signal);
	if (S.fileErr !== null && !signal.aborted)
		notice(S.fileErr);
}

/** open: the stored map file is opened when its base is chosen (not when a newly picked one follows). */
async function setBase(S, cmd, id, signal, open = true) {
	if (S.base === id)
		return;
	if (S.base === BASE_FILE) { // the app's copy of an MBTiles file goes with the choice
		S.fileGen++;
		S.fileOpening = false;
		S.file = null;
		void ask('close_map_file', { forget: true }, null, signal);
	}
	S.base = id;
	try {
		await setPref(PREF_MAP_BASE, baseStored(id));
	} catch {
		notice(tr('The setting could not be saved.'));
	}
	if (signal.aborted)
		return;
	cmd.push({ k: 'style' });
	renderSheet(S, cmd, signal);
	if (open)
		openStored(S, cmd, signal);
}

/** The map file chosen earlier, while its base is the chosen one. */
function openStored(S, cmd, signal) {
	const uri = pref(PREF_MAP_FILE_URI);
	if (S.base === BASE_FILE && typeof uri === 'string' && uri !== '')
		void openFile(S, cmd, uri, String(pref(PREF_MAP_FILE_NAME, '') || ''), signal);
}

/** The person's own tile address and credit, stored only when the address is accepted. */
async function editCustom(S, cmd, signal) {
	let url = String(pref(PREF_MAP_CUSTOM_URL, '') || ''), credit = String(pref(PREF_MAP_CUSTOM_CREDIT, '') || ''), err = null;
	for (;;) {
		const u = el('input', { type: 'url', inputmode: 'url', autocomplete: 'off', spellcheck: 'false', placeholder: CUSTOM_URL_EXAMPLE, id: 'fmurl', 'aria-label': tr('Tile address') });
		u.value = url;
		const c = el('input', { type: 'text', id: 'fmcredit', autocomplete: 'off', 'aria-label': tr('Credit shown on the map (the source\'s required attribution)') });
		c.value = credit;
		const e = el('div', { class: 'err', role: 'alert', hidden: err === null }, err || '');
		const presets = el('div', { class: 'bwrap' }, ...KEY_PRESETS.map(([name, pu, pc]) => el('button', { type: 'button', onclick: () => {
			u.value = pu;
			c.value = pc;
			e.hidden = true;
		} }, name)));
		const v = await dialog(tr('My own tile source'), [
			el('p', null, tr('Use only a source whose terms allow you to use it in this way. The address may hold your own key: it stays on this phone and is never written to the log or put in an exported settings file unless you include private settings.')),
			el('p', { class: 'dim' }, tr('Have a key? Fill in an address, then replace YOUR_KEY (or YOUR_TOKEN, YOUR_INSTANCE_ID) with yours:')),
			presets,
			el('div', { class: 'row col' }, el('label', { for: 'fmurl' }, el('div', { class: 'rt' }, tr('Tile address'))), u, e),
			el('div', { class: 'row col' }, el('label', { for: 'fmcredit' }, el('div', { class: 'rs' }, tr('Credit shown on the map (the source\'s required attribution)'))), c),
		], [[false, tr('Cancel')], [true, tr('Use it'), { main: true }]], { signal });
		url = u.value;
		credit = c.value;
		if (v !== true)
			return;
		err = hasKeyPlaceholder(url) ? tr('Replace YOUR_KEY (or YOUR_TOKEN, YOUR_INSTANCE_ID) with your own key.') : customUrlError(url, tr);
		if (err === null)
			break;
	}
	await setPref(PREF_MAP_CUSTOM_URL, url.trim());
	await setPref(PREF_MAP_CUSTOM_CREDIT, credit.trim());
	if (S.base === BASE_CUSTOM)
		cmd.push({ k: 'style' });
	await setBase(S, cmd, BASE_CUSTOM, signal);
	if (!signal.aborted)
		renderSheet(S, cmd, signal);
}

// ---- track files (lib/map_layers.dart): read through file_read, parsed by track-layers-logic.js

const b64bytes = (b64) => Uint8Array.from(atob(b64), (ch) => ch.charCodeAt(0));

async function readWhole(dir, name, signal) {
	const parts = [];
	let off = 0, total = Infinity;
	while (off < total) {
		const r = await call('file_read', { dir, name, offset: off, len: READ_CHUNK }, { signal });
		if (!r || typeof r.b64 !== 'string' || !Number.isFinite(r.total))
			throw new Error('unreadable');
		total = r.total;
		if (total > LAYER_FILE_MAX)
			throw new Error('too_big');
		const b = b64bytes(r.b64);
		if (b.length === 0)
			break;
		parts.push(b);
		off += b.length;
	}
	const out = new Uint8Array(off);
	let at = 0;
	for (const p of parts) {
		out.set(p, at);
		at += p.length;
	}
	return out;
}

/** The pure readers of track files (track-layers-logic.js); loaded on the first layer. */
async function readersModule(signal) {
	const r = await select(signal, { m: () => import('../track-layers-logic.js'), t: (s) => sleep(10000, s) });
	return r.key === 'm' ? r.value : null;
}

/** Reads one file with the readers (layerFormatOf, then layerReader / layerFeed / layerEnd): {data, format} or {why}. */
async function parseLayer(bytes, name, signal) {
	const mod = await readersModule(signal);
	if (!mod)
		return { why: 'unreadable' };
	const fmt = mod.layerFormatOf(name, bytes.subarray(0, 4096));
	if (fmt === null || fmt === undefined)
		return { why: 'notTrack' };
	const r = mod.layerReader(fmt, LAYER_POINTS_MAX);
	mod.layerFeed(r, bytes);
	return { data: mod.layerEnd(r), format: fmt };
}

const layerRefusalText = (why) => (why === 'notTrack' ? tr('Not a track file this app reads (GPX, KML, GeoJSON, NMEA or its own CSV).') : why === 'too_big' ? tr('The file is larger than 200 MB.') : tr('Could not read the file.'));

/** Adds a file as a layer: the text to show when it was not added, else null. */
async function addLayer(S, cmd, dir, name, label, recorded, signal) {
	const key = dir + '/' + name;
	if (S.layers.some((l) => l.key === key))
		return null;
	if (S.layers.length >= LAYERS_MAX)
		return tr('At most {n} layers on the map. Remove one first.', { n: LAYERS_MAX });
	const L = { key, dir, name, label, recorded, color: freeColor(S.layers.map((l) => l.color)), data: null, geo: null, fmt: '' };
	S.layers.push(L);
	renderSheet(S, cmd, signal);
	let res;
	try {
		// one file at a time: the shell answers a fifth read at once with "busy" (main_work.LIVE_MAX)
		while (S.reading)
			await S.readFree.wait(true, { signal });
		if (!S.layers.includes(L))
			return null; // removed while it waited
		S.reading = true;
		S.readFree.set(false);
		try {
			const bytes = await readWhole(dir, name, signal);
			res = await parseLayer(bytes, name, signal);
		} finally {
			S.reading = false;
			S.readFree.set(true);
		}
	} catch (e) {
		if (signal.aborted)
			return null;
		res = { why: e && e.message === 'too_big' ? 'too_big' : 'unreadable' };
	}
	if (!S.layers.includes(L))
		return null; // removed while it was read
	if (!res || !res.data) {
		S.layers = S.layers.filter((l) => l !== L);
		renderSheet(S, cmd, signal);
		return layerRefusalText(res && res.why);
	}
	L.data = res.data;
	L.fmt = recorded ? '' : String(res.format || '').toUpperCase();
	L.geo = layerGeo(res.data);
	const b = boundsOf(L.geo.lines.flat().concat(L.geo.dots));
	cmd.push({ k: 'paint' });
	if (b)
		cmd.push({ k: 'fit', b });
	renderSheet(S, cmd, signal);
	return res.data.points === 0 ? tr('No positions in this file.') : null;
}

function removeLayer(S, cmd, key, signal) {
	S.layers = S.layers.filter((l) => l.key !== key);
	cmd.push({ k: 'paint' });
	renderSheet(S, cmd, signal);
}

async function openTrackFile(S, cmd, signal) {
	let r;
	try {
		r = await call('pick_track_file', null, { ms: 600000, signal });
	} catch {
		r = null;
	}
	await addPicked(S, cmd, r, signal);
}

/** A file the activity copied for us ({path, name} or {error}); the layer is read from the track_layers folder. */
async function addPicked(S, cmd, r, signal) {
	if (!r || typeof r !== 'object' || signal.aborted)
		return;
	let msg;
	if (r.error === 'no_space')
		msg = tr('Not enough free space on this device.');
	else if (r.error === 'too_big')
		msg = tr('The file is larger than 200 MB.');
	else if (typeof r.path !== 'string')
		msg = tr('Could not read the file.');
	else {
		const base = r.path.split('/').pop();
		const name = typeof r.name === 'string' && r.name !== '' ? r.name : tr('A file you chose');
		msg = await addLayer(S, cmd, 'track_layers', base, name, false, signal);
	}
	if (msg !== null && !signal.aborted)
		notice(msg);
}

async function listRecordings(signal) {
	const l = await ask('files_list', { dir: 'log' }, null, signal);
	if (!Array.isArray(l))
		return [];
	return l.filter((f) => f && typeof f.name === 'string' && recLayerKind(f.name) !== null)
		.sort((a, b) => (b.mtime_ms || 0) - (a.mtime_ms || 0));
}

// ---- the layers sheet (lib/map_screen.dart _layers, BaseMapSection, LayerFilesSection, mapCompassTile)

function toggle(title, sub, on, fn, key) {
	const id = 'fmt' + key;
	const box = el('input', { type: 'checkbox', role: 'switch', id });
	box.checked = on;
	box.addEventListener('change', () => fn(box.checked));
	return el('div', { class: 'row', 'data-key': key }, el('label', { for: id, class: 'grow' }, el('div', { class: 'rt' }, title), sub ? el('div', { class: 'rs' }, sub) : null), box);
}

function baseSection(S, cmd, signal) {
	const out = [el('h3', null, tr('Base map'))];
	for (const id of isViewer() ? BASE_IDS.filter((b) => b !== BASE_FILE && b !== BASE_OFFLINE) : BASE_IDS) { // the files are on the phone
		const rid = 'fmb_' + id;
		const radio = el('input', { type: 'radio', name: 'fmbase', id: rid, value: id });
		radio.checked = S.base === id;
		radio.addEventListener('change', () => void setBase(S, cmd, id, signal));
		out.push(el('div', { class: 'row', 'data-base': id }, radio, el('label', { for: rid, class: 'grow' }, el('div', { class: 'rt' }, baseLabel(id, tr)), el('div', { class: 'rs' }, baseNote(id, tr)))));
		if (S.base !== id)
			continue;
		if (id === BASE_SAT) {
			const latest = satLatest(Date.now());
			out.push(el('div', { class: 'bwrap' },
				el('button', { type: 'button', id: 'fmsatprev', 'aria-label': tr('Day before'), onclick: () => satMove(S, cmd, -1, signal) }, '<'),
				el('span', { class: 'rt' }, tr('Images of {date} (UTC)', { date: dayText(S.satDay) })),
				el('button', { type: 'button', id: 'fmsatnext', 'aria-label': tr('Day after'), disabled: S.satDay >= latest, onclick: () => satMove(S, cmd, 1, signal) }, '>'),
				S.satDay < latest ? el('button', { type: 'button', id: 'fmsatnew', onclick: () => satMove(S, cmd, 0, signal) }, tr('Newest')) : null));
		} else if (id === BASE_CUSTOM) {
			const set = customTemplate(pref(PREF_MAP_CUSTOM_URL, '')) !== null;
			out.push(el('div', { class: 'bwrap' }, !set ? el('span', { class: 'rs' }, tr('Not set up: the street map is shown.')) : null,
				button(set ? tr('Change the address') : tr('Enter the address'), () => editCustom(S, cmd, signal), { id: 'fmcustomedit', icon: 'edit' })));
		} else if (id === BASE_FILE) {
			const f = S.file;
			out.push(el('div', null,
				S.fileOpening ? el('div', { class: 'rs' }, tr('Opening...'), el('div', { class: 'rs' }, tr('A large MBTiles file takes a while the first time.'))) : null,
				f ? el('div', { class: 'rs' }, tr('{name}: {kind}, zoom {min} to {max}', { name: S.fileName === '' ? tr('A file you chose') : S.fileName, kind: f.kind, min: f.minZoom, max: f.maxZoom })) : null,
				S.fileErr !== null ? el('div', { class: 'err' }, S.fileErr) : null,
				el('div', { class: 'bwrap' }, button(f ? tr('Choose another file') : tr('Choose a map file'), () => pickFile(S, cmd, signal), { id: 'fmfilepick', icon: 'folder_open' }))));
		} else if (id === BASE_OFFLINE && S.offStyle === null) {
			out.push(el('div', { class: 'rs' }, tr('No offline map is saved yet: the street map is shown.')));
		}
	}
	return out;
}

function satMove(S, cmd, step, signal) {
	const latest = satLatest(Date.now());
	S.satDay = step === 0 ? latest : satStep(S.satDay, step, latest);
	cmd.push({ k: 'style' });
	renderSheet(S, cmd, signal);
}

function filesSection(S, cmd, signal) {
	const out = [el('h3', null, tr('Recorded tracks'))];
	const recs = S.sheet ? S.sheet.recs : null;
	const swatch = (L) => (L ? el('span', { class: 'sw', style: `background:${LAYER_COLORS[L.color % LAYER_COLORS.length]}` }) : null);
	const layerOf = (key) => S.layers.find((l) => l.key === key) || null;
	if (recs === null)
		out.push(el('div', { class: 'rs' }, tr('Reading...')));
	else if (recs.length === 0)
		out.push(el('div', { class: 'rs' }, tr('No recordings yet. Switch recording on and choose its files in Settings > Recording.')));
	const listed = new Set();
	for (const f of (recs || []).slice(0, SHEET_RECORDINGS_MAX)) {
		const key = 'log/' + f.name;
		listed.add(key);
		const L = layerOf(key);
		const kind = recordedKind(f.name); // null: a track file not named by this version
		const sub = [...(kind === null ? [] : [tr(recKindLabel(kind))]), localStamp(f.mtime_ms) + (S.sheet && S.sheet.open.has(f.name) ? tr(', recording now') : ''),
			...(L ? [layerInfoText(L.data, '', tr)] : [])].join(' - ');
		const row = toggle(f.name, sub, !!L, (on) => {
			if (on)
				void addLayerShown(S, cmd, 'log', f.name, f.name, true, signal);
			else
				removeLayer(S, cmd, key, signal);
		}, 'layer_' + f.name);
		if (L)
			row.prepend(swatch(L));
		out.push(row);
	}
	for (const L of S.layers.filter((l) => l.recorded && !listed.has(l.key)))
		out.push(toggle(L.label, layerInfoText(L.data, '', tr), true, () => removeLayer(S, cmd, L.key, signal), 'layer_' + L.key));
	if (recs && recs.length > SHEET_RECORDINGS_MAX)
		out.push(el('div', { class: 'rs' }, tr('{n} older recordings: use Show on map on the Recorded files page.', { n: recs.length - SHEET_RECORDINGS_MAX })));
	out.push(el('h3', null, tr('Files from other apps')));
	for (const L of S.layers.filter((l) => !l.recorded)) {
		const row = toggle(L.label, layerInfoText(L.data, L.fmt, tr), true, () => removeLayer(S, cmd, L.key, signal), 'layer_' + L.key);
		row.prepend(swatch(L));
		out.push(row);
	}
	out.push(el('div', { class: 'bwrap' }, button(tr('Open a file'), () => openTrackFile(S, cmd, signal), { id: 'fmopenfile', icon: 'folder_open' }),
		S.layers.length ? button(tr('Remove all'), () => {
			S.layers = [];
			cmd.push({ k: 'paint' });
			renderSheet(S, cmd, signal);
		}) : null));
	out.push(el('div', { class: 'rs' }, tr('GPX, KML, GeoJSON, NMEA or this app\'s CSV; up to {layers} layers, {points} points each (longer tracks are thinned evenly). Kept in memory only.', { layers: LAYERS_MAX, points: LAYER_POINTS_MAX })));
	return out;
}

/** addLayer, its refusal shown as a notice. */
async function addLayerShown(S, cmd, dir, name, label, recorded, signal) {
	const m = await addLayer(S, cmd, dir, name, label, recorded, signal);
	if (m !== null && !signal.aborted)
		notice(m);
}

/** The sheet's lines that follow the session. */
function sheetSubs(S) {
	const v = S.view;
	const by = v && v.pos && v.pos.by_sys && typeof v.pos.by_sys === 'object' ? Object.keys(v.pos.by_sys).filter((k) => k !== 'GN') : [];
	return {
		acc: accuracyCircleNote(sessionSend(S), demoNow(S), tr),
		sys: by.length === 0
			? tr('This receiver sends one combined position. Some receivers also send GPS-only, GLONASS-only, ... positions; they appear here when it does.')
			: systemsNote(by.map((k) => tr(sysName(k))).join(', '), sessionSend(S), demoNow(S), tr),
		track: tr('This session\'s path: up to {trackMax} points, at most one a second; {pts} now. Kept in memory only.', { trackMax: TRACK_MAX, pts: S.track.length }),
	};
}

/** The open sheet follows the session in place: a tap or a scroll across a view state goes on (final 11 F2). */
function liveSheet(S) {
	if (!S.sheet)
		return;
	for (const [k, t] of Object.entries(sheetSubs(S))) {
		const n = S.sheet.box.querySelector(`[data-key="${k}"] .rs`);
		if (n && n.textContent !== t)
			n.textContent = t;
	}
	const clear = /** @type {HTMLButtonElement|null} */ (S.sheet.box.querySelector('#fmcleartrack'));
	if (clear && clear.disabled !== (S.track.length === 0))
		clear.disabled = S.track.length === 0;
}

function sheetBody(S, cmd, signal) {
	const subs = sheetSubs(S);
	const set = (k, on) => {
		S.show[k] = on;
		cmd.push({ k: 'paint' });
		renderSheet(S, cmd, signal);
	};
	const n = S.track.length;
	if (isViewer()) // what this viewer's map shows; the phone's files, points and compass are not here
		return [toggle(tr('Accuracy circle'), subs.acc, S.show.acc, (on) => set('acc', on), 'acc'), toggle(tr('Positions by system'), subs.sys, S.show.sys, (on) => set('sys', on), 'sys'),
			toggle(tr('Track'), subs.track, S.show.track, (on) => set('track', on), 'track'), ...baseSection(S, cmd, signal)];
	return [
		toggle(tr('Accuracy circle'), subs.acc, S.show.acc, (on) => set('acc', on), 'acc'),
		toggle(tr('Positions by system'), subs.sys, S.show.sys, (on) => set('sys', on), 'sys'),
		toggle(tr('Track'), subs.track, S.show.track, (on) => set('track', on), 'track'),
		el('div', { class: 'bwrap' },
			button(tr('Clear track'), () => clearTrack(S, cmd, signal), { disabled: n === 0, id: 'fmcleartrack', icon: 'delete' }),
			button(tr('Position scatter'), () => {
				S.sheet && S.sheet.close();
				S.go('scatter');
			}, { id: 'fmscatter' })),
		toggle(tr('Stored points'), S.stored.length === 0 ? tr('None yet. Store the averaged position from the Position scatter page.')
			: tr('{storedPoints} stored, numbered as in their list.', { storedPoints: S.stored.length }), S.show.stored, (on) => set('stored', on), 'stored'),
		toggle(tr('Turn with the phone\'s compass'), tr('The direction the phone points is up. Off: north up.'), pref('map_compass') === true, (on) => void compassSet(S, cmd, on, signal), 'map_compass'),
		...baseSection(S, cmd, signal),
		...filesSection(S, cmd, signal),
	];
}

function renderSheet(S, cmd, signal) {
	if (!S.sheet || signal.aborted)
		return;
	const box = S.sheet.box;
	keepFocus(box, () => box.replaceChildren(...sheetBody(S, cmd, signal)));
}

async function openSheet(S, cmd, signal) {
	if (S.sheet)
		return;
	const box = el('div', { class: 'fmsheet' });
	const ac = new AbortController();
	const stop = () => ac.abort();
	signal.addEventListener('abort', stop, { once: true });
	S.sheet = { box, recs: null, open: new Set(), close: stop };
	renderSheet(S, cmd, signal);
	void loadRecs(S, cmd, signal);
	try {
		await dialog(tr('Map layers'), [box], [[null, tr('Close'), { main: true }]], { signal: ac.signal });
	} finally {
		signal.removeEventListener('abort', stop);
		S.sheet = null;
	}
}

async function loadRecs(S, cmd, signal) {
	const l = await listRecordings(signal);
	const info = await ask('session_info', null, null, signal);
	if (S.sheet && !signal.aborted) {
		S.sheet.open = sessionRecFilesOf(info);
		S.sheet.recs = l;
		renderSheet(S, cmd, signal);
	}
}

async function clearTrack(S, cmd, signal) {
	await ask('view_clear_track', null, null, signal);
	S.track = [];
	if (signal.aborted)
		return;
	cmd.push({ k: 'paint' });
	renderSheet(S, cmd, signal);
}

// ---- compass (lib/compass.dart: held only while the option is on and the page is shown)

let compassOff = null;

function compassHold(S, cmd, on) {
	if (on && !compassOff)
		compassOff = listen('compass', (e) => cmd.push({ k: 'compass', e }));
	if (!on && compassOff) {
		compassOff();
		compassOff = null;
		S.compass = null;
	}
}

async function compassSet(S, cmd, on, signal) {
	await setPref('map_compass', on);
	if (signal.aborted)
		return;
	compassHold(S, cmd, on);
	S.ui.compass.hidden = !on;
	S.ui.compass.textContent = compassNote(S.compass, tr);
	if (!on)
		cmd.push({ k: 'north' }); // back to north up when the option goes off
}

async function sessionLoad(S, cmd, signal) {
	const info = await ask('session_info', null, null, signal);
	const demo = await ask('demo_session', null, null, signal);
	if (signal.aborted)
		return;
	S.sessMock = info && typeof info === 'object' && info.mock && typeof info.mock === 'object' ? info.mock : null;
	S.demo = typeof demo === 'string' ? demo : demoSessionOf(pref('source'), pref('demo_mock'));
	cmd.push({ k: 'paint' });
}

// ---- offline maps (phase 7): the area to keep is what this map shows; the state is offline-maps.js's

/** Why the map gives no area: the 180 degree line, or nothing to read yet (R9-W2). */
function areaWhy(S) {
	const m = S.map;
	if (!m)
		return 'bad_area';
	try {
		const b = m.getBounds();
		return crosses180({ w: b.getWest(), e: b.getEast() }) ? 'crosses_180' : 'bad_area';
	} catch {
		return 'bad_area'; // a map being removed
	}
}

function areaNow(S, ui) {
	const m = S.map;
	if (!m)
		return null;
	try {
		const b = m.getBounds();
		return regionOf({ w: b.getWest(), s: b.getSouth(), e: b.getEast(), n: b.getNorth() }, m.getZoom(), Number(ui.off.zoom.value));
	} catch {
		return null; // a map being removed
	}
}

/** The "at most N tiles" line and the Download button, written only when the area, the levels or the job changed. */
function renderPlan(S, ui) {
	const r = areaNow(S, ui);
	const key = r === null ? areaWhy(S) : [r.min_lon, r.min_lat, r.max_lon, r.max_lat, r.min_zoom, r.max_zoom].map((v) => v.toFixed(4)).join(',');
	if (key === S.offPlanKey)
		return;
	S.offPlanKey = key;
	ui.off.plan.textContent = trFrom(r === null ? planText(null, areaWhy(S)) : planText(r));
	ui.off.get.disabled = running(offlineNow().job) || !planOk(r);
}

/** The panel from the download state, in place: a Delete pressed across a report still clicks (final 2 gate). */
function renderOffline(S, ui) {
	const st = offlineNow(), o = ui.off;
	const busy = running(st.job);
	o.job.textContent = trFrom(jobText(st.job));
	const share = jobShare(st.job), begins = busy && o.prog.hidden;
	o.prog.hidden = !busy;
	if (share === null)
		o.prog.removeAttribute('value'); // a bar with no value moves: the app is reading the index
	else
		o.prog.value = share;
	o.cancel.hidden = !busy;
	o.already.hidden = !st.already; // until the download it spoke of ends (R7S-4, R8-W1, R8-W2)
	o.already.textContent = tr('A download is already running.');
	if (begins)
		o.job.scrollIntoView({ block: 'nearest' }); // how far it is and Cancel, under the button on a small phone
	S.offPlanKey = null; // the button's state follows the job too: the loop writes it again
	ui.cmd.push({ k: 'plan' });
	const rows = st.files.concat(st.broken.map((f) => ({ ...f, broken: true }))).map((f) => {
		const text = trFrom(fileText(f)) + ' ';
		const label = tr('Delete');
		return /** @type {[string, string, () => Node]} */ ([String(f.id) + (f.broken ? 'b' : ''), JSON.stringify([text, label]), () => el('li', null,
			el('span', null, text), el('button', { type: 'button', 'aria-label': tr('Delete map {id}', { id: f.id }), onclick: () => offlineDelete(f.id) }, label))]);
	});
	syncKeyed(o.list, o.keep, rows);
}

/** The panel's nodes, made once at the mount. */
function offlinePanel(S, ui) {
	const url = el('input', { id: 'offurl', type: 'url', inputmode: 'url', autocomplete: 'off', spellcheck: 'false', placeholder: 'https://example.org/map.pmtiles' });
	const zoom = el('select', { id: 'offzoom' }, ...[2, 3, 4, 5, 6].map((n) => el('option', { value: String(n) }, String(n))));
	zoom.value = '3';
	zoom.addEventListener('change', () => ui.cmd.push({ k: 'plan' }));
	const get = el('button', { type: 'button', id: 'offget', onclick: () => {
		const r = areaNow(S, ui);
		if (planOk(r))
			offlineGet(url.value.trim(), r);
	} }, tr('Download the area on the map'));
	const cancel = el('button', { type: 'button', id: 'offcancel', hidden: true, onclick: () => offlineCancel() }, tr('Cancel'));
	const o = { url, zoom, get, cancel, plan: el('div', { id: 'offplan' }), prog: el('progress', { id: 'offprog', max: '1', hidden: true }),
		job: el('div', { id: 'offjob', role: 'status' }), already: el('div', { id: 'offalready', class: 'err', role: 'status', hidden: true }),
		list: el('ul', { id: 'offlist' }), keep: new Map() };
	o.box = el('section', { id: 'fmoff', class: 'fmoff offpanel', 'aria-labelledby': 'fmoffh', hidden: true },
		el('h2', { id: 'fmoffh' }, tr('Offline maps')),
		el('label', { for: 'offurl' }, tr('Address of a PMTiles map file (https)')), url,
		el('label', { for: 'offzoom' }, tr('Zoom levels to add below the map\'s')), zoom,
		o.plan, el('div', { class: 'row' }, get, cancel), o.prog, o.job, o.already, o.list,
		el('div', { class: 'dim' }, tr('Only the parts of the file for this area are downloaded. The app downloads from the address you type and from nowhere else: check that the map\'s licence allows keeping it offline.')));
	return o;
}

function offlineShow(ui, open) {
	ui.off.box.hidden = !open;
	ui.offBtn.classList.toggle('on', open);
	ui.offBtn.setAttribute('aria-pressed', String(open));
	ui.fit();
	if (open && !ui.off.prog.hidden)
		ui.off.job.scrollIntoView({ block: 'nearest' }); // a download runs already: its progress and Cancel first
}

export const page = {
	id: 'fullmap',
	title: 'Map',
	menu: 10,
	icon: 'map',
	async mount(root, ctx) {
		const { signal } = ctx;
		ensureCss();
		const S = state();
		S.go = ctx.go;
		const cmd = new Channel();
		const box = el('div', { class: 'fmmap', role: 'region', 'aria-label': tr('Map') });
		const hint = el('div', { class: 'fmhint', role: 'status' });
		const compass = el('div', { class: 'fmnote', hidden: pref('map_compass') !== true }, compassNote(null, tr));
		const banners = el('div');
		const follow = el('button', { type: 'button', id: 'fmfollow', onclick: () => cmd.push({ k: 'follow' }) }, icon('my_location'));
		const north = el('button', { type: 'button', id: 'fmnorth', 'aria-label': tr('North up'), title: tr('North up'), onclick: () => {
			void compassSet(S, cmd, false, signal);
			cmd.push({ k: 'north' });
		} }, icon('navigation'));
		const ui = { box, hint, compass, banners, follow, north: el('div', { class: 'fmbtn fmnorth', hidden: true }, north), credit: el('div', { class: 'fmcredit' }), signal, creditKeep: new Map(), bannerKeep: new Map(),
			cmd, off: null, offBtn: null, fit: () => {} };
		S.ui = ui;
		ui.off = offlinePanel(S, ui);
		ui.offBtn = el('button', { type: 'button', id: 'fmoffbtn', 'aria-label': tr('Offline maps'), title: tr('Offline maps'), 'aria-pressed': 'false',
			onclick: () => offlineShow(ui, ui.off.box.hidden) }, icon('download'));
		const fm = el('div', { class: 'fm' });
		root.append(fm, ui.off.box);
		fm.append(box,
			el('div', { class: 'fmtop' }, banners, compass, hint),
			el('div', { class: 'fmbtn fmlayers' }, el('button', { type: 'button', id: 'fmlayersbtn', 'aria-label': tr('Map layers'), title: tr('Map layers'), onclick: () => void openSheet(S, cmd, signal) }, icon('layers')), ui.offBtn),
			ui.north,
			el('div', { class: 'fmbtn fmzoom' },
				el('button', { type: 'button', id: 'fmzin', 'aria-label': tr('Zoom in'), title: tr('Zoom in'), onclick: () => cmd.push({ k: 'zoom', d: 1 }) }, icon('add')),
				el('button', { type: 'button', id: 'fmzout', 'aria-label': tr('Zoom out'), title: tr('Zoom out'), onclick: () => cmd.push({ k: 'zoom', d: -1 }) }, icon('remove')),
				follow),
			ui.credit);
		renderButtons(S, ui);
		// the map fills the window below the bars above it (the main screen's header stays on top)
		// (with the Offline maps panel open, the map leaves it room below; MapLibre follows its box's size)
		const fit = () => {
			const panel = ui.off.box.hidden ? 0 : ui.off.box.getBoundingClientRect().height + 16;
			fm.style.height = Math.max(panel ? 240 : 320, window.innerHeight - fm.getBoundingClientRect().top - window.scrollY - 8 - panel) + 'px';
		};
		ui.fit = fit;
		renderOffline(S, ui);
		offlineShow(ui, ctx.params.offline === '1'); // the main screen's "Choose the area on the full map"
		fit();
		window.addEventListener('resize', fit, { signal });
		const bar = new ResizeObserver(fit); // the bar above it can change its lines
		bar.observe(/** @type {HTMLElement} */ (document.querySelector('#page > .pagebar')));
		signal.addEventListener('abort', () => bar.disconnect(), { once: true });
		// which fingers are down on the map: an up is heard anywhere (it can leave the map)
		box.addEventListener('pointerdown', (e) => S.fingers.add(e.pointerId), { signal, capture: true });
		for (const ev of ['pointerup', 'pointercancel'])
			window.addEventListener(ev, (e) => S.fingers.delete(/** @type {PointerEvent} */ (e).pointerId), { signal, capture: true });
		window.addEventListener('blur', () => S.fingers.clear(), { signal });
		const repaint = () => cmd.push({ k: 'paint' });
		const offs = [];
		offs.push(onLiveArgs(() => {
			S.sessMock = null; // the session now runs as the settings say
			cmd.push({ k: 'paint' });
		}));
		offs.push(onView((v, link) => {
			const was = S.link;
			S.view = v;
			S.link = link;
			trackFollow(S, v, repaint, signal);
			liveSheet(S);
			if (was !== link)
				void sessionLoad(S, cmd, signal);
			if (!S.paintQueued) {
				S.paintQueued = true; // at most one paint queued: a 20 Hz view state never floods the loop
				cmd.push({ k: 'paint' });
			}
		}));
		offs.push(onShell('track', () => void trackLoad(S, repaint, signal))); // the live viewer got the earlier path
		offs.push(onOfflineChange((what) => {
			renderOffline(S, ui);
			fit(); // the list grew or shrank
			if (what !== 'list')
				return;
			S.offStyle = offlineMapStyle();
			if (S.base === BASE_OFFLINE)
				cmd.push({ k: 'style' });
		}));
		compassHold(S, cmd, pref('map_compass') === true);
		signal.addEventListener('abort', () => {
			for (const f of offs)
				f();
			mapKept.layers = S.layers;
			mapKept.satDay = S.satDay === satLatest(Date.now()) ? null : S.satDay; // the newest day goes on being the newest
			compassHold(S, cmd, false);
			if (S.lastView) // where the map was left: the next open without a receiver position starts there
				void setPref(PREF_MAP_LAST_VIEW, lastViewText(S.lastView.lat, S.lastView.lon, S.lastView.zoom));
			if (S.base === BASE_FILE)
				void callOr('close_map_file', null, null);
		}, { once: true });
		openStored(S, cmd, signal);
		void trackLoad(S, repaint, signal);
		void sessionLoad(S, cmd, signal);
		const asked = layersParam(ctx.params, LAYERS_MAX); // Recorded files "Show on map", a track file opened with the app
		if (asked.length) {
			S.follow = false;
			// asked once: Back to this map or another language must not bring back what the person took off (final 12 F2)
			const rest = Object.fromEntries(Object.entries(ctx.params).filter(([k]) => k !== 'layers'));
			history.replaceState(history.state, '', hashOf('fullmap', [], rest));
		}
		for (const L of asked)
			void addLayerShown(S, cmd, L.dir, L.name, L.label, L.dir === 'log', signal);
		const imp = await ask('take_track_import', null, null, signal); // a file opened with or shared to this app
		if (imp && typeof imp === 'object')
			void addPicked(S, cmd, imp, signal);
		if (!signal.aborted)
			void mapSupervise(S, ui, cmd, signal);
	},
};
