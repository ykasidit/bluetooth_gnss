// The stream chooser's map (batray_merge phase 4, WP-P1b; lib/stream_map.dart): a caster's streams placed by their
// sourcetable position (at most STREAM_MAP_MAX pins), the position the distances are from, a tap on a pin picks it.
// One small supervised loop per open map (the pilot's rule: callbacks only set a Flag or push the channel; the loop
// is the one writer of the map). Memory only: no stream, position or mountpoint is logged or stored here.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { Flag, select, sleep } from './sync.js';
import { placedStreams, streamBounds } from './ntrip-logic.js';
import { DEFAULT_MAP, mapFallback, mapStyle } from './sky-logic.js';

const STYLE_WAIT_MS = 10000; // a style that has not loaded this long is taken as failed (as app.js)
const RESTORE_WAIT_MS = 2000;
const PIN = '#4ec4e0', PICKED = '#e0a84e', ME = '#4ec98a';

const glOk = () => {
	try {
		const c = document.createElement('canvas');
		return !!(c.getContext('webgl2') || c.getContext('webgl'));
	} catch {
		return false;
	}
};

const PIN_TAP_PX = 24;
const fc = (features) => ({ type: 'FeatureCollection', features });
const pt = (lon, lat, props) => ({ type: 'Feature', geometry: { type: 'Point', coordinates: [lon, lat] }, properties: props });

function pinData(rows, picked) {
	return fc(placedStreams(rows).map((r) => pt(r.lon, r.lat, { mount: r.mount, picked: r.mount === picked ? 1 : 0 })));
}

function addLayers(m, rows, picked, ref) {
	m.addSource('streams', { type: 'geojson', data: pinData(rows, picked) });
	m.addLayer({ id: 'pins', type: 'circle', source: 'streams', paint: {
		'circle-radius': ['case', ['==', ['get', 'picked'], 1], 10, 8],
		'circle-color': ['case', ['==', ['get', 'picked'], 1], PICKED, PIN],
		'circle-stroke-color': '#0b1626', 'circle-stroke-width': 2,
	} });
	m.addSource('me', { type: 'geojson', data: fc(ref ? [pt(ref[1], ref[0], {})] : []) });
	m.addLayer({ id: 'me', type: 'circle', source: 'me', paint: { 'circle-radius': 7, 'circle-color': ME, 'circle-stroke-color': '#e6edf5', 'circle-stroke-width': 2 } });
}

/** The camera for the first view (lib/stream_map.dart: the position and its nearest streams, else all of them). */
function firstView(m, rows, ref) {
	const b = streamBounds(placedStreams(rows), ref);
	if (b === null)
		m.jumpTo({ center: [0, 0], zoom: 1 });
	else if (b[0] === b[2] && b[1] === b[3])
		m.jumpTo({ center: [b[1], b[0]], zoom: 9 });
	else
		m.fitBounds([[b[1], b[0]], [b[3], b[2]]], { padding: 48, maxZoom: 12, animate: false });
}

/** One map's life until its context is lost (returns) or the signal ends (throws). */
async function mapOnce(box, s, cmd, signal) {
	let styleId = DEFAULT_MAP;
	const failed = [];
	const f = { styled: new Flag(false), lost: new Flag(false), restored: new Flag(false) };
	const m = new maplibregl.Map({ container: box, style: mapStyle(styleId), center: [0, 0], zoom: 1, attributionControl: { compact: false } });
	box.__map = m; // the browser checks find the pins through it
	m.on('style.load', () => f.styled.set(true));
	m.on('error', (e) => cmd.push({ k: 'err', url: e && e.error && typeof e.error.url === 'string' ? e.error.url : null }));
	m.on('click', (e) => {
		if (!m.getLayer('pins'))
			return;
		// the pin nearest to the finger within a 48 px target
		const { x, y } = e.point;
		let best = null, bestD = PIN_TAP_PX;
		for (const ft of m.queryRenderedFeatures([[x - PIN_TAP_PX, y - PIN_TAP_PX], [x + PIN_TAP_PX, y + PIN_TAP_PX]], { layers: ['pins'] })) {
			const q = m.project(ft.geometry.coordinates);
			const d = Math.hypot(q.x - x, q.y - y);
			if (d <= bestD && ft.properties && typeof ft.properties.mount === 'string') {
				best = ft.properties.mount;
				bestD = d;
			}
		}
		if (best !== null)
			cmd.push({ k: 'pick', mount: best });
	});
	m.on('webglcontextlost', () => f.lost.set(true));
	m.on('webglcontextrestored', () => f.restored.set(true));
	let since = performance.now(), viewed = false;
	try {
		for (;;) {
			const arms = { lost: (sg) => f.lost.wait(true, { signal: sg }), c: (sg) => cmd.ready({ signal: sg }) };
			if (!f.styled.v)
				arms.styled = (sg) => f.styled.wait(true, { signal: sg });
			if (!f.styled.v && styleId !== null)
				arms.slow = (sg) => sleep(Math.max(0, STYLE_WAIT_MS - (performance.now() - since)), sg);
			const r = await select(signal, arms);
			if (r.key === 'lost')
				break;
			let c = r.key === 'c' ? cmd.take() : null;
			if (r.key === 'slow')
				c = { k: 'err', url: mapStyle(styleId) };
			if (r.key === 'styled') {
				addLayers(m, s.rows, s.picked, s.ref);
				if (!viewed)
					firstView(m, s.rows, s.ref);
				viewed = true;
				continue;
			}
			if (c.k === 'err') { // the style asked for failed to load: the raster fallback once, then no basemap
				const st = mapStyle(styleId);
				if (f.styled.v || styleId === null || (c.url !== null && c.url !== st))
					continue; // a tile or glyph error, or a style that did load
				failed.push(styleId);
				styleId = mapFallback(styleId, failed);
				if (styleId === null)
					continue;
				since = performance.now();
				m.setStyle(mapStyle(styleId), { diff: false });
				continue;
			}
			if (c.k === 'pick')
				s.picked = c.mount;
			if (c.k === 'rows')
				s.rows = c.rows;
			s.onPicked(); // the shell shows the picked stream (or none) for the rows now listed
			if (f.styled.v) {
				const src = /** @type {any} */ (m.getSource('streams'));
				if (src)
					src.setData(pinData(s.rows, s.picked));
			}
		}
		await f.restored.wait(true, { ms: RESTORE_WAIT_MS, signal });
	} finally {
		try {
			m.remove();
		} catch {
			// a lost context can throw on remove
		}
	}
}

/** The map for the chooser while signal lives. s = { rows, picked, ref, onPicked }: the loop writes s.picked / s.rows and
 *  calls onPicked after each. The shell pushes { k: 'rows', rows } into cmd when the search changes. Returns false when
 *  this WebView has no WebGL (the shell says so). @param {HTMLElement} box */
export function streamMap(box, s, cmd, signal) {
	if (typeof maplibregl === 'undefined' || !glOk())
		return false;
	void supervise(box, s, cmd, signal);
	return true;
}

/** The map loop supervised: a throw starts it again after a back-off; a lost context builds a new map. */
async function supervise(box, s, cmd, signal) {
	let backoff = 250;
	while (!signal.aborted) {
		try {
			await mapOnce(box, s, cmd, signal);
			backoff = 250;
		} catch {
			if (signal.aborted)
				return;
			backoff = Math.min(backoff * 2, 15000);
			try {
				await sleep(backoff, signal);
			} catch {
				return;
			}
		}
	}
}
