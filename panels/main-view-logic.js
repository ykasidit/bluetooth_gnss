// The connected screen's At a glance, Position, Signal levels and Sky view (the port of lib/connect_screen_connected.dart
// GlanceGrid / PositionSection / SignalsSection / SkySection with lib/coord_format.dart utmOf / timeOfDayText,
// lib/gnss_view.dart headingOf / satSummary, lib/status_logic.dart rolloverCorrectedMs / accuracySourceText,
// lib/signal_names.dart, lib/a11y_text.dart signalSummary / skySummary, lib/compass_logic.dart skyTurned), pure:
// the words and numbers from the Rust view state and the Look settings; texts through the caller's tr.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { latFmt, lenText, lenUnitOf, lonFmt, positionText, coordFormatOf, lenPerMetre } from './coord-format-logic.js';
import { speedUnitOf, splitUnit } from './trip-logic.js';
import { fixQualityOf, fixQualityText, fixed } from './view-text.js';
import { headingWhole } from './compass-logic.js';
import { LANG_EN, trIn } from './i18n-logic.js';

/** @typedef {(en: string, args?: Record<string, any>) => string} Tr */
const EN = (en, a) => trIn(LANG_EN, en, a);
const num = (v) => typeof v === 'number' && Number.isFinite(v);
const int = (v) => Number.isInteger(v);

export const SYS_NAMES = Object.freeze({ GP: 'GPS', GL: 'GLONASS', GA: 'Galileo', GB: 'BeiDou', GQ: 'QZSS', GI: 'NavIC', GN: 'GNSS' });
export const SYS_ORDER = Object.freeze(['GP', 'GL', 'GA', 'GB', 'GQ', 'GI']);
/** Course only when moving, as the service sends it to Android (setMock: bearing only above 1.5 m/s). */
export const HEADING_MIN_SPEED_MS = 1.5;
/** The "Last known" line's figure (lib/channels.dart satsStaleSecs). */
export const SATS_STALE_SECS = 10;
/** One GPS week-number era (1024 weeks) in ms, as Java gnss_time.ERA_MS. */
export const GPS_ERA_MS = 1024 * 7 * 86400000;
export const CN0_MAX = 60;
export const USED_PRNS_MAX = 64;

/** @param {any} sys */
export const sysName = (sys) => (typeof sys === 'string' && Object.prototype.hasOwnProperty.call(SYS_NAMES, sys) ? SYS_NAMES[sys] : String(sys));

/** The Look settings the sections read. @param {(k: string) => any} get @param {string} country the phone's region */
export function lookOf(get, country) {
	return { lu: lenUnitOf(get('len_unit')), speed: speedUnitOf(get('speed_unit'), country), cf: coordFormatOf(get('coord_format')),
		tref: get('time_ref') === 'local' ? 'local' : 'utc' };
}

/** A length for the big tiles (coord_format.dart lenGlance): one decimal from 1 up, two below, three under 0.095.
 *  @param {any} m @param {string} lu */
export function lenGlance(m, lu) {
	if (!num(m))
		return lenText(m, lu, 1);
	const v = Math.abs(m * lenPerMetre(lu));
	return lenText(m, lu, v >= 0.995 || v === 0 ? 1 : v >= 0.095 ? 2 : 3);
}

/** The glance tiles (GlanceGrid): [label, value, unit, live]. @param {any} view @param {any} look @param {Tr} [t] */
export function glanceTiles(view, look, t = EN) {
	const p = view && view.params && typeof view.params === 'object' ? view.params : {};
	const s = view && view.send ? view.send : {};
	const live = s.values_live === true;
	const [sv, su] = splitUnit(look.speed);
	const sp = p.speed_kmh;
	const [acc, accU] = lenGlance(p.mock_location_set_accuracy, look.lu);
	const [alt, altU] = lenText(p.ANY_alt, look.lu, 1);
	return [
		[t('Fix'), t(fixQualityText(fixQualityOf(p))), '', s.fix_word_live === true],
		[t('Accuracy'), acc, acc === '-' ? '' : accU, live],
		[t('Satellites used'), int(p.n_sats) ? String(p.n_sats) : fixed(p.n_sats, 0), '', live],
		[t('Speed'), num(sp) ? (sp * sv).toFixed(1) : '-', su, live],
		[t('Altitude (sea level)'), alt, alt === '-' ? '' : altU, live],
		['HDOP', fixed(p.hdop, 2), '', live],
	];
}

/** gnss_view.dart headingOf. @param {any} course @param {any} speedMs */
export function headingOf(course, speedMs) {
	if (!num(course) || !num(speedMs) || speedMs <= HEADING_MIN_SPEED_MS)
		return null;
	const r = course % 360;
	return r < 0 ? r + 360 : r;
}

/** UTM zone of a position, with the Norway and Svalbard exceptions. @param {number} lat @param {number} lon */
export function utmZone(lat, lon) {
	let z = Math.floor((lon + 180) / 6) + 1;
	if (z > 60)
		z = 60;
	if (lat >= 56 && lat < 64 && lon >= 3 && lon < 12)
		return 32;
	if (lat >= 72 && lat <= 84 && lon >= 0 && lon < 42)
		return lon < 9 ? 31 : lon < 21 ? 33 : lon < 33 ? 35 : 37;
	return z;
}

const BANDS = 'CDEFGHJKLMNPQRSTUVWXX';
const atanh = (x) => 0.5 * Math.log((1 + x) / (1 - x));

/** WGS84 -> UTM (Krueger series to n^4, Karney 2011), null outside 80 S .. 84 N or unknown (coord_format.dart utmOf).
 *  @param {any} lat @param {any} lon @returns {{ zone: number, band: string, easting: number, northing: number }|null} */
export function utmOf(lat, lon) {
	if (!num(lat) || !num(lon) || lat < -80 || lat > 84 || lon < -180 || lon > 180)
		return null;
	const a = 6378137.0, f = 1 / 298.257223563, k0 = 0.9996;
	const n = f / (2 - f);
	const n2 = n * n, n3 = n2 * n, n4 = n3 * n;
	const A = a / (1 + n) * (1 + n2 / 4 + n4 / 64);
	const alpha = [n / 2 - 2 / 3 * n2 + 5 / 16 * n3 + 41 / 180 * n4, 13 / 48 * n2 - 3 / 5 * n3 + 557 / 1440 * n4,
		61 / 240 * n3 - 103 / 140 * n4, 49561 / 161280 * n4];
	const zone = utmZone(lat, lon);
	const lon0 = (zone - 1) * 6 - 180 + 3;
	const phi = lat * Math.PI / 180;
	const lam = (lon - lon0) * Math.PI / 180;
	const c = 2 * Math.sqrt(n) / (1 + n);
	const sp = Math.sin(phi);
	const t = Math.sinh(atanh(sp) - c * atanh(c * sp));
	const xi = Math.atan2(t, Math.cos(lam));
	const eta = atanh(Math.sin(lam) / Math.sqrt(1 + t * t));
	let e = eta, nn = xi;
	for (let j = 1; j <= 4; j++) {
		e += alpha[j - 1] * Math.cos(2 * j * xi) * Math.sinh(2 * j * eta);
		nn += alpha[j - 1] * Math.sin(2 * j * xi) * Math.cosh(2 * j * eta);
	}
	const band = BANDS[Math.min(BANDS.length - 1, Math.max(0, Math.floor((lat + 80) / 8)))];
	return { zone, band, easting: 500000 + k0 * A * e, northing: (lat < 0 ? 10000000 : 0) + k0 * A * nn };
}

const two = (x) => String(x).padStart(2, '0');

/** The parts of a time in UTC or the phone's zone (Date with a given time: no clock read). @param {any} ms @param {string} tref */
function partsOf(ms, tref) {
	if (!int(ms) || ms <= 0)
		return null;
	const d = new Date(ms);
	if (Number.isNaN(d.getTime()))
		return null;
	return tref === 'local'
		? { y: d.getFullYear(), mo: d.getMonth() + 1, d: d.getDate(), h: d.getHours(), mi: d.getMinutes(), s: d.getSeconds(), ms: d.getMilliseconds() }
		: { y: d.getUTCFullYear(), mo: d.getUTCMonth() + 1, d: d.getUTCDate(), h: d.getUTCHours(), mi: d.getUTCMinutes(), s: d.getUTCSeconds(), ms: d.getUTCMilliseconds() };
}

/** "14:29:58.26"; "-" when unknown. @param {any} ms @param {string} tref */
export function timeOfDayText(ms, tref) {
	const p = partsOf(ms, tref);
	return p ? `${two(p.h)}:${two(p.mi)}:${two(p.s)}.${two(Math.floor(p.ms / 10))}` : '-';
}

/** "2026-12-06"; "-" when unknown. @param {any} ms @param {string} tref */
export function dateText(ms, tref) {
	const p = partsOf(ms, tref);
	return p ? `${p.y}-${two(p.mo)}-${two(p.d)}` : '-';
}

/** @param {any} v */
export const rolloverEras = (v) => (int(v) && v >= 1 && v <= 2 ? v : 0);

/** The receiver's time with the service's week-rollover correction; null without one. @param {any} ms @param {any} eras */
export function rolloverCorrectedMs(ms, eras) {
	const n = rolloverEras(eras);
	return n > 0 && int(ms) && ms > 0 ? ms + n * GPS_ERA_MS : null;
}

/** Where the accuracy came from (status_logic.dart accuracySourceText). @param {any} h @param {any} v */
export function accuracySourceText(h, v) {
	const hs = typeof h === 'string' && h !== '' ? h : null;
	const vs = typeof v === 'string' && v !== '' ? v : null;
	if (hs === null && vs === null)
		return '-';
	if (hs !== null && vs !== null) {
		if (hs === vs || (hs.endsWith('DOP x CEP') && vs.endsWith('DOP x CEP')))
			return hs === vs ? hs : 'DOP x CEP';
		return `H: ${hs}, V: ${vs}`;
	}
	return hs !== null ? `H: ${hs}` : `V: ${vs}`;
}

/** The Position section (PositionSection + AccuracyRows): { last, rows: [id, label, value, unit], note, live }.
 *  @param {any} view @param {any} look @param {Tr} [t] */
export function positionModel(view, look, t = EN) {
	const p = view && view.params && typeof view.params === 'object' ? view.params : {};
	const s = view && view.send ? view.send : {};
	const live = s.values_live === true;
	const [la, ns] = latFmt(p.lat, look.cf);
	const [lo, ew] = lonFmt(p.lon, look.cf);
	const utm = utmOf(p.lat, p.lon);
	const len = (k) => lenText(p[k], look.lu, 2);
	const [sv, su] = splitUnit(look.speed);
	const hd = headingOf(p.mock_location_gnss_bearing, p.speed_m_s);
	const local = look.tref === 'local';
	const rows = [
		['lat', t('Latitude'), la, ns],
		['lon', t('Longitude'), lo, ew],
		['utm_zone', t('UTM zone'), utm ? `${utm.zone}${utm.band}` : '-', ''],
		['utm_e', t('UTM easting'), utm ? utm.easting.toFixed(2) : '-', 'm'],
		['utm_n', t('UTM northing'), utm ? utm.northing.toFixed(2) : '-', 'm'],
		['alt', t('Altitude (MSL)'), ...len('ANY_alt')],
		['ell', t('Ellipsoidal height'), ...len('ANY_ellipsoidal_height')],
		['geoid', t('Geoid separation'), ...len('ANY_geoidal_height')],
		['speed', t('Speed'), num(p.speed_kmh) ? (p.speed_kmh * sv).toFixed(2) : '-', su],
		['course', t('Course'), hd === null ? '-' : hd.toFixed(1), 'deg'],
		['time', local ? t('Local time') : t('UTC time'), timeOfDayText(p.ANY_rmc_ts, look.tref), ''],
		['date', local ? t('Local date') : t('UTC date'), dateText(p.ANY_rmc_ts, look.tref), ''],
	];
	let note = null;
	const fixedMs = rolloverCorrectedMs(p.ANY_rmc_ts, p.gnss_week_rollover);
	if (fixedMs !== null) {
		rows.push(['date_used', t('Date used'), dateText(fixedMs, look.tref), '']);
		note = t('The receiver gives a date {weeks} weeks back (GPS week rollover). The corrected date is used in the receiver\'s time sent to Android and in the CSV, GPX, GeoJSON and KML recordings. The receiver\'s own sentences keep its date: NMEA output, raw and NMEA recordings.',
			{ weeks: 1024 * rolloverEras(p.gnss_week_rollover) });
	}
	const acc = (k) => lenText(p[k], look.lu, 2);
	rows.push(['pdop', 'PDOP', fixed(p.ANY_pdop, 2), ''], ['hdop', 'HDOP', fixed(p.hdop, 2), ''], ['vdop', 'VDOP', fixed(p.vdop, 2), ''],
		['acc_h', t('Accuracy H'), ...acc('accuracy_h_m')], ['acc_v', t('Accuracy V'), ...acc('accuracy_v_m')],
		['acc_3d', t('Accuracy 3D'), ...acc('accuracy_3d_m')],
		['acc_src', t('Accuracy from'), accuracySourceText(p.accuracy_h_src, p.accuracy_v_src), '']);
	// nothing known yet (no latitude in this session): no "Last known" over a column of "-"
	return { last: !live && la !== '-', rows: rows.map(([id, l, v, u]) => [id, l, v, v === '-' ? '' : u]), note, live };
}

/** The Copy text in the chosen format; '' without a position. @param {any} view @param {string} cf */
export function copyPositionText(view, cf) {
	const p = view && view.params ? view.params : {};
	return positionText(p.lat, p.lon, cf);
}

/** The Share text: a map link (decimal degrees), after the position in the chosen format when that is not decimal;
 *  '' without a position. @param {any} view @param {string} cf */
export function sharePositionText(view, cf) {
	const p = view && view.params ? view.params : {};
	if (!num(p.lat) || !num(p.lon) || Math.abs(p.lat) > 90 || Math.abs(p.lon) > 180)
		return '';
	const link = `https://www.google.com/maps/search/?api=1&query=${p.lat.toFixed(7)},${p.lon.toFixed(7)}`;
	return cf === 'dd' ? link : `${positionText(p.lat, p.lon, cf)}\n${link}`;
}

// ---- satellites

const BAND_NAMES = Object.freeze({
	GP: { 1: 'L1', 2: 'L1', 3: 'L1', 4: 'L2', 5: 'L2', 6: 'L2', 7: 'L5', 8: 'L5' },
	GL: { 1: 'G1', 2: 'G1', 3: 'G2', 4: 'G2' },
	GA: { 1: 'E5a', 2: 'E5b', 3: 'E5', 4: 'E6', 5: 'E6', 6: 'E1', 7: 'E1' },
	GB: { 1: 'B1I', 2: 'B1Q', 3: 'B1C', 4: 'B1A', 5: 'B2a', 6: 'B2b', 7: 'B2', 8: 'B3I', 9: 'B3Q', 10: 'B3A', 11: 'B2I', 12: 'B2Q' },
	GQ: { 1: 'L1', 2: 'L1C', 3: 'L1C', 4: 'L1S', 5: 'L2', 6: 'L2', 7: 'L5', 8: 'L5', 9: 'L6', 10: 'L6' },
	GI: { 1: 'L5', 2: 'S', 3: 'L5', 4: 'S', 5: 'L1' },
});

/** "L1", "E5b"... for a system and NMEA 4.10 / 4.11 signal ID; "S<hex>" for one the tables lack (signal_names.dart).
 *  @param {string} sys @param {number} id */
export function signalName(sys, id) {
	const t = Object.prototype.hasOwnProperty.call(BAND_NAMES, sys) ? BAND_NAMES[sys] : null;
	return t && Object.prototype.hasOwnProperty.call(t, id) ? t[id] : 'S' + Math.trunc(id).toString(16).toUpperCase();
}

/** One level per band of a satellite, first seen first, the stronger of two signals of one band. @param {string} sys
 *  @param {Array<[number, number]>} sigs */
export function bandLevels(sys, sigs) {
	const out = [];
	for (const [id, cn0] of sigs) {
		const n = signalName(sys, id);
		const i = out.findIndex((e) => e[0] === n);
		if (i < 0)
			out.push([n, cn0]);
		else if (cn0 > out[i][1])
			out[i] = [n, cn0];
	}
	return out;
}

/** The view state's satellite list, checked: {sys, prn, el, az, cn0, used, sigs}. @param {any} list */
export function satsOf(list) {
	if (!Array.isArray(list))
		return [];
	const out = [];
	for (const s of list) {
		if (!s || typeof s !== 'object' || typeof s.sys !== 'string' || !int(s.prn))
			continue;
		const sigs = Array.isArray(s.sigs) ? s.sigs.filter((g) => Array.isArray(g) && g.length >= 2 && int(g[0]) && num(g[1])).map((g) => [g[0], g[1]]) : [];
		out.push({ sys: s.sys, prn: s.prn, el: num(s.el) ? s.el : null, az: num(s.az) ? s.az : null, cn0: num(s.cn0) ? s.cn0 : null, used: s.used === true, sigs });
	}
	return out;
}

/** The used satellites the receiver's GSA name, per system ([sys, prns] sorted; R40-3). @param {any} v */
export function usedPrnsOf(v) {
	if (!Array.isArray(v))
		return [];
	const out = [];
	for (const e of v) {
		if (!Array.isArray(e) || typeof e[0] !== 'string' || !Array.isArray(e[1]))
			continue;
		const prns = [...new Set(e[1].filter((p) => int(p) && p > 0 && p <= 999))].slice(0, USED_PRNS_MAX).sort((a, b) => a - b);
		if (prns.length)
			out.push([e[0], prns]);
	}
	return out;
}

/** Per system: [sys, used, in view], in display order. @param {ReturnType<typeof satsOf>} sats */
export function satSummary(sats) {
	const out = [];
	for (const s of SYS_ORDER) {
		const of = sats.filter((x) => x.sys === s);
		if (of.length)
			out.push([s, of.filter((x) => x.used).length, of.length]);
	}
	return out;
}

/** A sky plot position: unit-circle x (east), y (north); null without both angles (gnss_view.dart skyXY). @param {any} s */
export function skyXY(s) {
	if (s.el === null || s.az === null || s.el < 0)
		return null;
	const r = (90 - Math.min(90, s.el)) / 90;
	const a = s.az * Math.PI / 180;
	return [r * Math.sin(a), r * Math.cos(a)];
}

/** A position as drawn with `heading` at the top (compass_logic.dart skyTurned). @param {number[]} xy @param {number} heading */
export function skyTurned(xy, heading) {
	const h = heading * Math.PI / 180;
	const c = Math.cos(h), s = Math.sin(h);
	return [xy[0] * c - xy[1] * s, xy[0] * s + xy[1] * c];
}

/** What TalkBack says for the bars (a11y_text.dart signalSummary). @param {ReturnType<typeof satsOf>} sats @param {Tr} [t] */
export function signalSummary(sats, t = EN) {
	if (sats.length === 0)
		return t('Signal levels: no satellites yet.');
	const used = sats.filter((s) => s.used).length;
	const cn = [];
	for (const s of sats) {
		if (s.cn0 !== null)
			cn.push(s.cn0);
		for (const g of s.sigs)
			cn.push(g[1]);
	}
	if (cn.length === 0)
		return t('Signal levels: {used} of {n} satellites used in the fix, no signal measured.', { used, n: sats.length });
	const best = Math.round(Math.max(...cn));
	const s = t('Signal levels: {used} of {n} satellites used in the fix, strongest {cn0} dB-Hz.', { used, n: sats.length, cn0: best });
	const bands = [];
	for (const x of sats)
		for (const g of x.sigs) {
			const n = signalName(x.sys, g[0]);
			if (!bands.includes(n))
				bands.push(n);
		}
	return bands.length === 0 ? s : `${s} ${t('Signal levels: bands {bands}.', { bands: bands.join(', ') })}`;
}

/** What TalkBack says for the sky plot (a11y_text.dart skySummary). @param {ReturnType<typeof satsOf>} sats
 *  @param {number|null} heading @param {Tr} [t] */
export function skySummary(sats, heading, t = EN) {
	const placed = sats.filter((s) => skyXY(s) !== null);
	if (placed.length === 0)
		return t('Sky view: no satellite positions yet.');
	const used = placed.filter((s) => s.used).length;
	if (heading !== null)
		return t('Sky view, turned with the phone, top {h} degrees: {n} satellites placed, {used} used in the fix.', { h: headingWhole(heading), n: placed.length, used });
	return t('Sky view, north up: {n} satellites placed, {used} used in the fix.', { n: placed.length, used });
}

/** What the two satellite sections show: 'nogsv' (positions, no GSV: R40-2), 'waiting' (no list yet) or 'list'.
 *  @param {any} view */
export function satsModel(view) {
	const v = view && view.sats && typeof view.sats === 'object' ? view.sats : {};
	const sats = satsOf(v.list);
	const mode = sats.length === 0 ? (v.no_gsv === true ? 'nogsv' : 'waiting') : 'list';
	return { mode, sats, stale: mode === 'list' && v.stale === true, used: usedPrnsOf(v.used_prns), banded: sats.some((s) => s.sigs.length > 0) };
}

/** The columns of the signal bars (SignalBars): per satellite its bands, else its own level. @param {ReturnType<typeof satsOf>} sats */
export function barColumns(sats) {
	return sats.map((s) => ({ key: s.sys + s.prn, sys: s.sys, prn: s.prn, used: s.used,
		bands: s.sigs.length ? bandLevels(s.sys, s.sigs).map(([name, cn0]) => ({ name, cn0 })) : [{ name: '', cn0: s.cn0 }] }));
}

/** A bar's height in percent of the range. @param {number|null} cn0 */
export const barPct = (cn0) => (cn0 === null ? 0 : Math.max(0, Math.min(CN0_MAX, cn0)) * 100 / CN0_MAX);
