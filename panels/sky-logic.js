// Pure panel logic (no DOM, timers or network): sky plot geometry, signal bars, the TalkBack summary, map styles.
// Contract: docs/pilot_spec.md "Panels", A12, A14. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

const SYS = Object.freeze({ GP: 'GPS', GL: 'GLONASS', GA: 'Galileo', GB: 'BeiDou', GQ: 'QZSS', GI: 'NavIC' });
const SYS_ORDER = Object.freeze(['GP', 'GL', 'GA', 'GB', 'GQ', 'GI']);
export const BARS_MAX = 512;

function num(v) {
	return typeof v === 'number' && Number.isFinite(v);
}

function hasOwn(o, k) {
	return typeof k === 'string' && Object.prototype.hasOwnProperty.call(o, k);
}

export function sysName(sys) {
	if (typeof sys !== 'string')
		return '?';
	return hasOwn(SYS, sys) ? SYS[sys] : sys;
}

// Relative to the centre: north up, east right, zenith at 0, horizon at r; out of range or bad input -> null.
export function skyPoint(el, az, r) {
	if (!num(el) || !num(az) || !num(r) || el < 0 || el > 90 || az < 0 || az > 360 || r <= 0)
		return null;
	const d = r * (90 - el) / 90;
	const a = az * Math.PI / 180;
	return { x: d * Math.sin(a), y: -d * Math.cos(a) };
}

function sysCmp(a, b) {
	const ia = SYS_ORDER.indexOf(a), ib = SYS_ORDER.indexOf(b);
	if (ia >= 0 || ib >= 0)
		return (ia < 0 ? SYS_ORDER.length : ia) - (ib < 0 ? SYS_ORDER.length : ib);
	return a < b ? -1 : a > b ? 1 : 0;
}

// One bar per satellite per signal; a satellite without signal IDs is one bar (sig null); no finite C/N0 -> no bar.
export function bars(sats) {
	const out = [];
	if (!Array.isArray(sats))
		return out;
	for (const s of sats) {
		if (!s || typeof s !== 'object' || typeof s.sys !== 'string' || !num(s.prn))
			continue;
		const used = s.used === true;
		const name = sysName(s.sys) + ' ' + s.prn;
		if (Array.isArray(s.sigs) && s.sigs.length > 0) {
			for (const p of s.sigs)
				if (Array.isArray(p) && p.length >= 2 && num(p[0]) && num(p[1]))
					out.push({ sys: s.sys, prn: s.prn, sig: p[0], cn0: p[1], used, label: name + ' signal ' + p[0] });
		} else if (num(s.cn0)) {
			out.push({ sys: s.sys, prn: s.prn, sig: null, cn0: s.cn0, used, label: name });
		}
	}
	out.sort((a, b) => sysCmp(a.sys, b.sys) || a.prn - b.prn || (a.sig ?? -1) - (b.sig ?? -1));
	return out.length > BARS_MAX ? out.slice(0, BARS_MAX) : out;
}

// One sentence for TalkBack.
export function skySummary(state) {
	const st = state && typeof state === 'object' ? state : {};
	const demo = st.demo === true ? 'DEMO. ' : '';
	const sats = Array.isArray(st.sats) ? st.sats.filter((s) => s && typeof s === 'object' && typeof s.sys === 'string' && num(s.prn)) : [];
	if (sats.length === 0)
		return demo + 'No satellites.';
	const used = {};
	let n = 0;
	for (const s of sats) {
		if (s.used !== true)
			continue;
		n++;
		used[s.sys] = (used[s.sys] || 0) + 1;
	}
	const parts = Object.keys(used).sort(sysCmp).map((k) => sysName(k) + ' ' + used[k]);
	return demo + n + ' of ' + sats.length + ' satellites used' + (parts.length ? ': ' + parts.join(', ') : '') + '.';
}

const OSM_ATTR = '(c) OpenStreetMap contributors';

// Map styles in cycle order, the first is the default (owner, 2026-12-19): OpenFreeMap vector styles, crisp at
// any zoom, then the raw OpenStreetMap raster tiles. 'ofm' is the old name of Liberty.
export const MAP_STYLES = Object.freeze([
	Object.freeze({ id: 'liberty', name: 'Streets' }),
	Object.freeze({ id: 'positron', name: 'Light' }),
	Object.freeze({ id: 'osm', name: 'OSM tiles' }),
]);
export const DEFAULT_MAP = MAP_STYLES[0].id;

// 'offline' (phase 7): the maps saved on the phone, one choice after the others while there is one.
export const OFFLINE = 'offline';

// The style an id shows: the alias resolved, an unknown id is the default; 'offline' only while a map is saved.
function resolve(id, offline = false) {
	if (id === 'ofm')
		return 'liberty';
	if (id === OFFLINE)
		return offline ? OFFLINE : DEFAULT_MAP;
	return MAP_STYLES.some((m) => m.id === id) ? id : DEFAULT_MAP;
}

export function nextMapStyle(id, offline = false) {
	const ids = MAP_STYLES.map((m) => m.id).concat(offline ? [OFFLINE] : []);
	const i = ids.indexOf(resolve(id, offline));
	return ids[(i + 1) % ids.length];
}

export function mapStyleName(id, offline = false) {
	const r = resolve(id, offline);
	return r === OFFLINE ? 'Offline' : MAP_STYLES.find((m) => m.id === r).name;
}

/** The style for id; `offline` is the saved maps' style object (offline-logic.js offlineStyle) or null. */
export function mapStyle(id, offline = null) {
	const r = resolve(id, offline !== null);
	if (r === OFFLINE)
		return offline;
	if (r !== 'osm')
		return 'https://tiles.openfreemap.org/styles/' + r;
	return {
		version: 8,
		sources: {
			osm: {
				type: 'raster',
				tiles: ['https://tile.openstreetmap.org/{z}/{x}/{y}.png'],
				tileSize: 256,
				maxzoom: 19,
				attribution: OSM_ATTR,
			},
		},
		layers: [{ id: 'osm', type: 'raster', source: 'osm' }],
	};
}

// The style to try after `id` could not be read: osm the first time, then nothing (a blocked network never loops).
export function mapFallback(id, failed) {
	const f = Array.isArray(failed) ? failed : [];
	if (resolve(id) === 'osm' || f.includes('osm'))
		return null;
	return 'osm';
}
