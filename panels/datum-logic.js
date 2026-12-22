// Datum transformation and geoid model settings (WP18; the port of lib/datum_logic.dart), pure: prefs in, args and
// texts out. The service does the maths (Java datum.java, geoid_grid.java). Texts go through the `t` the shell passes.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

export const PREF_DATUM = 'mock_datum'; // also the arg names the service reads (datum.ARG, ARG_CUSTOM)
export const PREF_DATUM_CUSTOM = 'mock_datum_custom';
export const DATUM_OFF = 'off';
export const DATUM_CUSTOM = 'custom';
/** Presets (Java datum.PRESETS). */
export const DATUM_PRESETS = ['etrf2020', 'etrf2014', 'etrf2000', 'osgb36'];
export const DATUM_CHOICES = [DATUM_OFF, ...DATUM_PRESETS, DATUM_CUSTOM];

/** The ellipsoids offered for custom parameters (Java datum.ELLIPSOIDS). */
export const DATUM_ELLIPSOIDS = [
	['grs80', 'GRS 1980'],
	['wgs84', 'WGS 84'],
	['airy', 'Airy 1830'],
	['bessel', 'Bessel 1841'],
	['clarke1866', 'Clarke 1866'],
	['intl1924', 'International 1924'],
	['krassowsky', 'Krassowsky 1940'],
];
const ELLIPSOID_IDS = new Set(DATUM_ELLIPSOIDS.map(([k]) => k));

/** Bounds as Java datum.MAX_T_M / MAX_R_ARCSEC / MAX_S_PPM. */
export const DATUM_MAX_T = 10000;
export const DATUM_MAX_R = 100;
export const DATUM_MAX_S = 1000;

/** The labels of the seven parameter fields (English, through t). */
export const DATUM_PARAM_LABELS = ['X shift (m)', 'Y shift (m)', 'Z shift (m)', 'X rotation (arc seconds)', 'Y rotation (arc seconds)',
	'Z rotation (arc seconds)', 'Scale (ppm)'];

export function datumLabel(id, t) {
	if (id === 'etrf2020' || id === 'etrf2014' || id === 'etrf2000')
		return id.toUpperCase();
	if (id === 'osgb36')
		return t('OSGB36 (Great Britain, Helmert only)');
	if (id === DATUM_CUSTOM)
		return t('Custom parameters');
	return t('Off: WGS84 as received');
}

export function datumHelp(id, t) {
	if (id === 'etrf2020' || id === 'etrf2014' || id === 'etrf2000')
		return t("From ITRF2020 with the 14 parameters of EUREF Technical Note 1 at the date of each fix. The receiver's position is taken as ITRF2020: right for an autonomous fix, not for one from corrections that already give ETRS89.");
	if (id === 'osgb36')
		return t("Ordnance Survey's Helmert parameters from ETRS89. Ordnance Survey says this is good to about 3.5 m; its OSTN15 grid is the accurate one.");
	if (id === DATUM_CUSTOM)
		return t('A 7-parameter Helmert transformation from WGS84 with your own parameters.');
	return t('Android documents a location as WGS84. Most apps expect it.');
}

export const datumOf = (v) => (typeof v === 'string' && (DATUM_PRESETS.includes(v) || v === DATUM_CUSTOM) ? v : DATUM_OFF);

/** Java's String.trim(): only characters up to U+0020 (a no-break or full-width space stays, and Java's
 *  Double.parseDouble then refuses it). @param {string} s */
export function javaTrim(s) {
	let a = 0;
	let b = s.length;
	while (a < b && s.charCodeAt(a) <= 0x20)
		a++;
	while (b > a && s.charCodeAt(b - 1) <= 0x20)
		b--;
	return s.substring(a, b);
}

/** A typed number as Java's Double.parseDouble takes it after trim (ASCII digits, sign, dot, exponent; no hex, NaN or
 *  Infinity); null otherwise. @param {string} s */
export function datumNumber(s) {
	const t = javaTrim(s);
	if (!/^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(t))
		return null;
	const d = Number(t);
	return Number.isFinite(d) ? d : null;
}

/** Dart's double.toString() for the stored text: an integral value keeps ".0" (the Dart screen wrote "1.0"). */
const dartDouble = (v) => (Number.isInteger(v) && Math.abs(v) < 1e21 ? v.toFixed(1) : String(v));

/** The stored text "tx,ty,tz,rx,ry,rz,s,pv|cf,ellipsoid", as Java datum.custom reads it. */
export const datumCustomText = (c) => [...c.t, ...c.r, c.s].map(dartDouble).join(',') + `,${c.coordinateFrame ? 'cf' : 'pv'},${c.ellipsoid}`;

/** Parsed with Java's rules (decimal numbers only, bounded); null when Java would refuse it. */
export function datumCustomOf(v) {
	if (typeof v !== 'string')
		return null;
	const f = v.split(',');
	if (f.length !== 9)
		return null;
	const n = [];
	for (const s of f.slice(0, 7)) {
		const d = datumNumber(s);
		if (d === null)
			return null;
		n.push(d);
	}
	for (let i = 0; i < 3; i++)
		if (Math.abs(n[i]) > DATUM_MAX_T || Math.abs(n[3 + i]) > DATUM_MAX_R)
			return null;
	if (Math.abs(n[6]) > DATUM_MAX_S)
		return null;
	const conv = javaTrim(f[7]);
	const e = javaTrim(f[8]);
	if ((conv !== 'pv' && conv !== 'cf') || !ELLIPSOID_IDS.has(e))
		return null;
	return { t: n.slice(0, 3), r: n.slice(3, 6), s: n[6], coordinateFrame: conv === 'cf', ellipsoid: e };
}

/** The dialog's fields (texts, empty = 0) checked as the Dart dialog does: { text } or { error } (translated).
 *  @param {string[]} fields @param {boolean} cf @param {string} ellipsoid */
export function datumCustomFromFields(fields, cf, ellipsoid, t) {
	const v = [];
	for (let i = 0; i < 7; i++) {
		const s = String(fields[i] ?? '').trim();
		const d = s === '' ? 0 : datumNumber(s);
		if (d === null)
			return { error: t('{field}: a number, for example -446.448', { field: t(DATUM_PARAM_LABELS[i]) }) };
		v.push(d);
	}
	const text = datumCustomText({ t: v.slice(0, 3), r: v.slice(3, 6), s: v[6], coordinateFrame: cf, ellipsoid });
	if (datumCustomOf(text) === null)
		return { error: t('Shifts up to {t} m, rotations up to {r} arc seconds, scale up to {s} ppm.', { t: DATUM_MAX_T.toFixed(0), r: DATUM_MAX_R.toFixed(0), s: DATUM_MAX_S.toFixed(0) }) };
	return { text };
}

/** The dialog's starting field texts (empty for 0). */
export function datumFieldTexts(c) {
	const v = c ? [...c.t, ...c.r, c.s] : [0, 0, 0, 0, 0, 0, 0];
	return v.map((x) => (x === 0 ? '' : dartDouble(x)));
}

/** What the connect and live args carry: a custom choice Java would refuse is sent as off. */
export function datumArgs(get) {
	let id = datumOf(get(PREF_DATUM));
	const c = get(PREF_DATUM_CUSTOM);
	if (id === DATUM_CUSTOM && datumCustomOf(c) === null)
		id = DATUM_OFF;
	return { [PREF_DATUM]: id, [PREF_DATUM_CUSTOM]: typeof c === 'string' ? c : '' };
}

/** The banner's line while a transformation is on; null when off. */
export function datumNotice(get, { send, demo = '', id0 }, t) {
	const id = typeof id0 === 'string' ? datumOf(id0) : datumArgs(get)[PREF_DATUM];
	if (id === DATUM_OFF)
		return null;
	const a = { datum: datumLabel(id, t) };
	if (demo === 'local')
		return t('Datum transformation to {datum} is set. A DEMO replay shown here only is not transformed', a);
	return send ? t('The position sent to other apps is transformed to {datum}: it is not WGS84. This app shows and records WGS84', a)
		: t('Datum transformation to {datum} is set. Nothing is sent: Send positions to Android is off', a);
}

const GTX_REFUSALS = new Set(['size does not match the header', 'not a GTX header', 'shorter than a GTX header', 'grid outside the Earth']);

/** A geoid model import refusal from Java (codes, never shown). */
export function geoidErrorText(why, t) {
	if (why === 'no_space')
		return t('Not enough free space on this device.');
	if (why === 'larger than 1 GB')
		return t('The file is larger than 1 GB.');
	if (GTX_REFUSALS.has(why))
		return t('This is not a GTX geoid grid (its header or size does not fit).');
	return t('The file could not be read.');
}

/** The model's extent in words, from geoid_info. */
export function geoidInfoText(info, t) {
	if (!info || typeof info !== 'object' || Array.isArray(info))
		return t('No geoid model imported.');
	const { rows, cols, dlat, dlon } = info;
	if (!Number.isInteger(rows) || !Number.isInteger(cols) || typeof dlat !== 'number' || typeof dlon !== 'number' || !Number.isFinite(dlat) || !Number.isFinite(dlon))
		return t('No geoid model imported.');
	const m = (d) => `${(d * 60).toFixed(d * 60 < 1 ? 2 : 1)}'`;
	return t('{rows} x {cols} points, {dlat} x {dlon} spacing{global}', { rows, cols, dlat: m(dlat), dlon: m(dlon), global: info.global === true ? t(', whole Earth') : '' });
}

/** A geoid_info answer that names a model. */
export const geoidHas = (info) => !!info && typeof info === 'object' && !Array.isArray(info) && !('error' in info);
