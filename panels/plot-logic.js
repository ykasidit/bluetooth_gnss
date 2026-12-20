// The Position scatter page (batray_merge phase 4, WP-P6; lib/plot_logic.dart, the parts the view state does not
// carry), pure: the statistics of the session's samples (mean, sd east / north / up, DRMS, CEP50 / CEP95, the 95 %
// ellipse) over a window and a fix filter, the plot's rings, the thinned time chart, the stored points (JSON, CSV),
// and the lengths and coordinates in the chosen units (lib/coord_format.dart). Samples come from Java as arrays
// (view_samples), oldest first. Nothing here logs: positions.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { LANG_EN, trIn } from './i18n-logic.js';

/** @typedef {(en: string, args?: Record<string, any>) => string} Tr */
const EN = (en, a) => trIn(LANG_EN, en, a);

export const SAMPLES_MAX = 36000;
export const EARTH_RADIUS_M = 6371008.8;
export const ELLIPSE95 = 2.4477468;
export const FIX_NAMES = Object.freeze(['No fix', 'Autonomous', 'DGNSS', 'PPS', 'RTK fixed', 'RTK float', 'Dead reckoning', 'Manual', 'Simulation']);
export const FIX_RTK_FIXED = 4;
export const FIX_RTK_FLOAT = 5;
export const STORED_MAX = 200;
export const STORED_KEY = 'stored_points';
export const CHART_MAX_POINTS = 600;
const DATE_MAX_MS = 8640000000000000;

/** Window choices: seconds back from the newest sample, 0 = all. @param {Tr} [t] @returns {[number, string][]} */
export const plotWindows = (t = EN) => [[60, '1 min'], [300, '5 min'], [900, '15 min'], [3600, '1 h'], [0, t('All')]];

/** The GGA quality as 0..8, or -1 (an int, its text, or the parser's FixType name). @param {any} q */
export function fixIndex(q) {
	if (Number.isInteger(q))
		return q >= 0 && q < FIX_NAMES.length ? q : -1;
	if (typeof q !== 'string' || q === '')
		return -1;
	if (/^[+-]?\d+$/.test(q.trim())) {
		const n = Number(q.trim());
		return n >= 0 && n < FIX_NAMES.length ? n : -1;
	}
	const byName = { invalid: 0, gps: 1, dgps: 2, pps: 3, rtk: 4, floatrtk: 5, estimated: 6, manual: 7, simulation: 8 };
	const k = q.toLowerCase();
	return Object.prototype.hasOwnProperty.call(byName, k) ? byName[k] : -1;
}

/** Metres east and north of lat0 / lon0 (local plane). */
export function enOf(lat, lon, lat0, lon0) {
	const k = EARTH_RADIUS_M * Math.PI / 180;
	let d = lon - lon0;
	if (d > 180)
		d -= 360;
	else if (d < -180)
		d += 360;
	return [d * k * Math.cos(lat0 * Math.PI / 180), (lat - lat0) * k];
}

const isLatLon = (lat, lon) => Number.isFinite(lat) && Number.isFinite(lon) && Math.abs(lat) <= 90 && Math.abs(lon) <= 180 && !(lat === 0 && lon === 0);

/** The samples Java answered, checked: {ms, lat, lon, alt (NaN = none), fix} of equal length, in time order; a row
 *  that is not a position is left out. rows: [lat, lon, alt|null, fix, ms]. @param {any[]} rows */
export function samplesOf(rows) {
	const s = { ms: [], lat: [], lon: [], alt: [], fix: [] };
	let last = -Infinity;
	for (const r of Array.isArray(rows) ? rows : []) {
		if (!Array.isArray(r) || !isLatLon(r[0], r[1]) || !Number.isFinite(r[4]) || r[4] <= last)
			continue;
		last = r[4];
		s.lat.push(r[0]);
		s.lon.push(r[1]);
		s.alt.push(Number.isFinite(r[2]) ? r[2] : NaN);
		s.fix.push(Number.isInteger(r[3]) && r[3] >= 0 && r[3] < FIX_NAMES.length ? r[3] : -1);
		s.ms.push(r[4]);
	}
	return s;
}

/** The p-th fraction of sorted values, nearest rank. @param {number[]} sorted @param {number} p */
export function rankOf(sorted, p) {
	const k = Math.min(sorted.length, Math.max(1, Math.ceil(p * sorted.length)));
	return sorted[k - 1];
}

/** Statistics of the samples within windowMs of the newest (0 = all), of fix onlyFix when >= 0; null when none.
 *  @param {{ ms: number[], lat: number[], lon: number[], alt: number[], fix: number[] }} r @param {number} [windowMs]
 *  @param {number} [onlyFix] */
export function plotStats(r, windowMs = 0, onlyFix = -1) {
	const len = r.ms.length;
	if (len === 0)
		return null;
	const newest = r.ms[len - 1];
	const idx = [];
	for (let j = 0; j < len; j++) {
		if (windowMs > 0 && newest - r.ms[j] > windowMs)
			continue;
		if (onlyFix >= 0 && r.fix[j] !== onlyFix)
			continue;
		idx.push(j);
	}
	const n = idx.length;
	if (n === 0)
		return null;
	const lat0 = r.lat[idx[0]], lon0 = r.lon[idx[0]];
	const e = new Float64Array(n), nn = new Float64Array(n), u = new Float64Array(n), ms = new Float64Array(n);
	const fx = new Int8Array(n);
	let se = 0, sn = 0, su = 0, nAlt = 0;
	const byFix = new Array(FIX_NAMES.length + 1).fill(0);
	for (let k = 0; k < n; k++) {
		const j = idx[k];
		const [de, dn] = enOf(r.lat[j], r.lon[j], lat0, lon0);
		e[k] = de;
		nn[k] = dn;
		se += de;
		sn += dn;
		u[k] = r.alt[j];
		if (!Number.isNaN(u[k])) {
			su += u[k];
			nAlt++;
		}
		fx[k] = r.fix[j];
		ms[k] = r.ms[j];
		byFix[r.fix[j] < 0 ? FIX_NAMES.length : r.fix[j]]++;
	}
	const me = se / n, mn = sn / n, mu = nAlt > 0 ? su / nAlt : NaN;
	let cee = 0, cnn = 0, cen = 0, cuu = 0, maxH = 0;
	const dist = new Array(n);
	for (let k = 0; k < n; k++) {
		e[k] -= me;
		nn[k] -= mn;
		cee += e[k] * e[k];
		cnn += nn[k] * nn[k];
		cen += e[k] * nn[k];
		if (!Number.isNaN(u[k])) {
			u[k] -= mu;
			cuu += u[k] * u[k];
		}
		dist[k] = Math.sqrt(e[k] * e[k] + nn[k] * nn[k]);
		if (dist[k] > maxH)
			maxH = dist[k];
	}
	dist.sort((a, b) => a - b);
	const kk = EARTH_RADIUS_M * Math.PI / 180;
	const meanLat = lat0 + mn / kk;
	let meanLon = lon0 + me / (kk * Math.cos(lat0 * Math.PI / 180));
	if (meanLon > 180)
		meanLon -= 360;
	else if (meanLon < -180)
		meanLon += 360;
	const s = { n, spanMs: Math.round(ms[n - 1] - ms[0]), meanLat, meanLon, meanAlt: nAlt > 0 ? mu : null, nAlt,
		sdE: null, sdN: null, sdU: null, drms: null, cep50: null, cep95: null, maxH, ellA: null, ellB: null, ellDeg: null,
		byFix, e, nn, u, fix: fx, ms };
	if (n >= 2) {
		const vee = cee / (n - 1), vnn = cnn / (n - 1), ven = cen / (n - 1);
		s.sdE = Math.sqrt(vee);
		s.sdN = Math.sqrt(vnn);
		s.drms = Math.sqrt(vee + vnn);
		const tr = vee + vnn, det = vee * vnn - ven * ven;
		const disc = Math.sqrt(Math.max(0, tr * tr / 4 - det));
		s.ellA = Math.sqrt(tr / 2 + disc);
		s.ellB = Math.sqrt(Math.max(0, tr / 2 - disc));
		const deg = 0.5 * Math.atan2(2 * ven, vnn - vee) * 180 / Math.PI;
		s.ellDeg = (((deg + 180) % 180) + 180) % 180;
		s.cep50 = rankOf(dist, 0.5);
		s.cep95 = rankOf(dist, 0.95);
	}
	if (nAlt >= 2)
		s.sdU = Math.sqrt(cuu / (nAlt - 1));
	return s;
}

/** Up to 1 / 2 / 5 x 10^k. @param {number} v */
export function niceUp(v) {
	const p = 10 ** Math.floor(Math.log10(v));
	for (const m of [1, 2, 5, 10])
		if (m * p >= v - 1e-12)
			return m * p;
	return 10 * p;
}

/** The plot's half-width in metres. @param {any} s */
export function plotRadiusM(s) {
	return niceUp(Math.max(Math.max(s.cep95 ?? 0, s.maxH * 0.6) * 1.25, 0.01));
}

/** At most max indexes spread evenly over 0..n-1, always the last. @param {number} n @param {number} max */
export function thin(n, max) {
	if (n <= max)
		return Array.from({ length: n }, (_, i) => i);
	const out = [];
	const step = (n - 1) / (max - 1);
	for (let i = 0; i < max; i++)
		out.push(Math.round(i * step));
	return out;
}

// ---- lengths and coordinates (lib/coord_format.dart)

export const M_PER_FOOT = 0.3048;
export const M_PER_US_FOOT = 1200 / 3937;
export const M_PER_INCH = 0.0254;

/** @param {any} v */
export const lenUnitOf = (v) => (['feet', 'ft_in', 'us_ft'].includes(v) ? v : 'metric');
/** @param {string} u */
export const lenPerMetre = (u) => (u === 'metric' ? 1 : u === 'us_ft' ? 1 / M_PER_US_FOOT : 1 / M_PER_FOOT);
/** @param {string} u */
export const lenSym = (u) => (u === 'metric' ? 'm' : u === 'us_ft' ? 'ftUS' : 'ft');

/** Feet and inches, rounded as a whole. @param {number} metres @param {number} digits */
export function feetInchesText(metres, digits) {
	const d = digits <= 1 ? 0 : Math.min(3, Math.max(0, digits - 1));
	const scale = 10 ** d;
	const total = Math.round(Math.abs(metres) / M_PER_INCH * scale);
	const perFoot = 12 * scale;
	const ft = Math.floor(total / perFoot);
	const inch = (total % perFoot) / scale;
	return `${metres < 0 && total > 0 ? '-' : ''}${ft}' ${inch.toFixed(d)}"`;
}

/** [value, unit] of a length in metres; ["-", unit] when unknown. @param {any} m @param {string} u @param {number} digits */
export function lenText(m, u, digits) {
	const unit = u === 'ft_in' ? '' : lenSym(u);
	if (typeof m !== 'number' || !Number.isFinite(m))
		return ['-', unit];
	if (u === 'ft_in')
		return [feetInchesText(m, digits), unit];
	return [(m * lenPerMetre(u)).toFixed(digits), unit];
}

/** Enough decimals for centimetres. @param {any} m @param {string} u */
export function lenFine(m, u) {
	if (typeof m !== 'number' || !Number.isFinite(m))
		return lenText(null, u, 3);
	return lenText(m, u, Math.abs(m) < 10000 ? 3 : 2);
}

/** A ring's radius: "0.05 m", "2 ft". @param {number} m @param {string} u */
export function ringLabel(m, u) {
	const t = (m * lenPerMetre(u)).toFixed(3).replace(/\.?0+$/, '');
	return `${t} ${lenSym(u)}`;
}

/** @param {any} v */
export const coordFormatOf = (v) => (v === 'dm' || v === 'dms' ? v : 'dd');
const two = (x) => String(x).padStart(2, '0');

function angle(v, max, pos, neg, f) {
	if (typeof v !== 'number' || !Number.isFinite(v) || Math.abs(v) > max)
		return ['-', ''];
	const a = Math.abs(v);
	const hemi = v < 0 ? neg : pos;
	if (f === 'dm') {
		const un = Math.round(a * 60 * 100000);
		const d = Math.floor(un / 6000000), m = un % 6000000;
		return [`${d}\u00b0 ${two(Math.floor(m / 100000))}.${String(m % 100000).padStart(5, '0')}'`, hemi];
	}
	if (f === 'dms') {
		const un = Math.round(a * 3600 * 1000);
		const d = Math.floor(un / 3600000), r = un % 3600000, m = Math.floor(r / 60000), s = r % 60000;
		return [`${d}\u00b0 ${two(m)}' ${two(Math.floor(s / 1000))}.${String(s % 1000).padStart(3, '0')}"`, hemi];
	}
	return [a.toFixed(7), hemi];
}
/** @param {any} v @param {string} f */
export const latFmt = (v, f) => angle(v, 90, 'N', 'S', f);
/** @param {any} v @param {string} f */
export const lonFmt = (v, f) => angle(v, 180, 'E', 'W', f);

/** Copy text of a position: "48.1173000,11.5166667", else "48 07.03800' N, ...". @param {any} lat @param {any} lon @param {string} f */
export function positionText(lat, lon, f) {
	const [la, ns] = latFmt(lat, f), [lo, ew] = lonFmt(lon, f);
	if (la === '-' || lo === '-')
		return '';
	return f === 'dd' ? `${lat.toFixed(7)},${lon.toFixed(7)}` : `${la} ${ns}, ${lo} ${ew}`;
}

/** "2026-12-06 14:29:58" in UTC or local (offsetMin = the shell's timezone offset east, minutes). @param {any} ms
 *  @param {number} offsetMin */
export function stampText(ms, offsetMin) {
	if (!Number.isInteger(ms) || ms <= 0)
		return '-';
	const t = new Date(ms + offsetMin * 60000);
	return `${t.getUTCFullYear()}-${two(t.getUTCMonth() + 1)}-${two(t.getUTCDate())} ${two(t.getUTCHours())}:${two(t.getUTCMinutes())}:${two(t.getUTCSeconds())}`;
}

// ---- stored points

/** The fix type most samples had. @param {number[]} byFix */
export function mainFix(byFix) {
	let best = -1, bestN = 0;
	for (let i = 0; i < byFix.length; i++)
		if (byFix[i] > bestN) {
			bestN = byFix[i];
			best = i;
		}
	return best < 0 || best >= FIX_NAMES.length ? '-' : FIX_NAMES[best];
}

/** @param {any} s @param {number} nowMs @param {string} heightRef */
export const storedFrom = (s, nowMs, heightRef) => ({
	lat: s.meanLat, lon: s.meanLon, alt: s.meanAlt, heightRef: s.meanAlt === null ? '' : heightRef, n: s.n,
	spanS: Math.round(s.spanMs / 1000), sdE: s.sdE, sdN: s.sdN, sdU: s.sdU, cep95: s.cep95, fix: mainFix(s.byFix), atMs: nowMs,
});

/** @param {any} p */
export const storedToJson = (p) => ({ lat: p.lat, lon: p.lon, alt: p.alt, height_ref: p.heightRef, n: p.n, span_s: p.spanS,
	sd_e: p.sdE, sd_n: p.sdN, sd_u: p.sdU, cep95: p.cep95, fix: p.fix, at_ms: p.atMs });

const optD = (v) => (typeof v === 'number' && Number.isFinite(v) ? v : null);
// Dart's int: a JSON number without a fraction
const isInt = (v) => Number.isInteger(v);

/** A stored point read back; null for anything that is not one. @param {any} o */
export function storedFromJson(o) {
	if (!o || typeof o !== 'object' || Array.isArray(o))
		return null;
	const lat = optD(o.lat), lon = optD(o.lon);
	const n = o.n, at = o.at_ms;
	if (lat === null || lon === null || !isLatLon(lat, lon) || !isInt(n) || n < 1 || !isInt(at) || at < -DATE_MAX_MS || at > DATE_MAX_MS)
		return null;
	const ref = o.height_ref;
	return { lat, lon, alt: optD(o.alt), heightRef: ref === 'ellipsoidal' || ref === 'orthometric' ? ref : '', n,
		spanS: isInt(o.span_s) && o.span_s >= 0 ? o.span_s : 0, sdE: optD(o.sd_e), sdN: optD(o.sd_n), sdU: optD(o.sd_u),
		cep95: optD(o.cep95), fix: typeof o.fix === 'string' && o.fix.length <= 40 ? o.fix : '-', atMs: at };
}

/** The stored list (a JSON text); damaged entries left out, at most STORED_MAX. @param {any} raw */
export function storedParse(raw) {
	if (typeof raw !== 'string' || raw === '')
		return [];
	let l;
	try {
		l = JSON.parse(raw);
	} catch {
		return [];
	}
	return Array.isArray(l) ? l.slice(0, STORED_MAX).map(storedFromJson).filter((x) => x !== null) : [];
}

/** @param {any[]} list */
export const storedText = (list) => JSON.stringify(list.map(storedToJson));

const f = (v, d) => (v === null ? '' : v.toFixed(d));
/** CSV of stored points (decimal degrees, metres). @param {any[]} pts */
export function storedCsv(pts) {
	let b = 'time_utc,lat,lon,height_m,height_ref,samples,span_s,sd_east_m,sd_north_m,sd_up_m,cep95_m,fix\n';
	for (const p of pts)
		b += `${new Date(p.atMs).toISOString()},${p.lat.toFixed(9)},${p.lon.toFixed(9)},${f(p.alt, 3)},${p.heightRef},${p.n},${p.spanS},`
			+ `${f(p.sdE, 4)},${f(p.sdN, 4)},${f(p.sdU, 4)},${f(p.cep95, 4)},${p.fix}\n`;
	return b;
}

/** The Copy text of a point. @param {any} p @param {string} cf @param {Tr} [t] */
export function storedCopyText(p, cf, t = EN) {
	const h = p.alt === null ? '' : '\n' + t('height {h}', { h: `${p.alt.toFixed(3)} m${p.heightRef === '' ? '' : ` (${p.heightRef})`}` });
	return positionText(p.lat, p.lon, cf) + h;
}

/** Sample counts per fix type as legend lines [fix index (-1 unknown), percent text]. @param {any} s */
export function fixShares(s) {
	const out = [];
	for (let i = 0; i <= FIX_NAMES.length; i++)
		if (s.byFix[i] > 0)
			out.push(/** @type {[number, string]} */ ([i === FIX_NAMES.length ? -1 : i, (100 * s.byFix[i] / s.n).toFixed(0)]));
	return out;
}
