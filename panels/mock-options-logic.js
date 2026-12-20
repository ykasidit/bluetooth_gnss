// Sent to Android (batray_merge phase 4, WP-P1a; the port of lib/mock_options_logic.dart and lib/datum_logic.dart):
// what goes to Android and how - the stored keys (also the arg names the service reads, mock_opts.java / datum.java),
// the live args, the banner lines and the words. Texts through the caller's tr. Pure.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { dartDouble, dartDoubleParse } from './settings-logic.js';

export const P_SEND = 'mock_send';
export const P_ALT_REF = 'mock_alt_ref';
export const P_ANTENNA = 'mock_antenna_height_m';
export const P_HOLD = 'mock_hold_kmh';
export const P_COMPASS = 'mock_compass_bearing';
export const P_SYS_TIME = 'mock_timestamp_use_system_time';
export const P_COURSE = 'mock_course_filter';
export const P_DATUM = 'mock_datum';
export const P_DATUM_CUSTOM = 'mock_datum_custom';
export const OFFSET_KEYS = ['mock_timestamp_offset_secs', 'mock_lat_offset_meters', 'mock_lon_offset_meters', 'mock_alt_offset_meters'];

export const COURSE_FILTER_CHOICES = [0, 1, 2, 3, 4, 5];
export const HOLD_KMH_CHOICES = [0, 1, 2, 3, 5];
export const ANTENNA_H_MAX = 100;
export const ALT_ELLIPSOIDAL = 'ellipsoidal';
export const ALT_MSL = 'msl';
export const ALT_GEOID_MODEL = 'geoid_model';

const numOf = (v) => (typeof v === 'number' ? v : dartDoubleParse(v === null || v === undefined ? '' : String(v)));

export function courseFilterOf(v) {
	const n = numOf(v);
	return n !== null && Number.isInteger(n) && COURSE_FILTER_CHOICES.includes(n) ? n : 0;
}
export const courseFilterLabel = (tr, n) => (n === 0 ? tr('Off') : tr('Level {n}', { n }));

export const altRefLabels = (tr) => ({
	[ALT_ELLIPSOIDAL]: tr('Ellipsoidal (WGS84)'),
	[ALT_MSL]: tr('Mean sea level, as the receiver reports'),
	[ALT_GEOID_MODEL]: tr('Height from an imported geoid model'),
});

export const mockSendOf = (v) => (typeof v === 'boolean' ? v : true);
export const altRefOf = (v) => (v === ALT_MSL || v === ALT_GEOID_MODEL ? v : ALT_ELLIPSOIDAL);

/** The stored antenna height in metres; anything unusable is 0 (none). */
export function antennaHOf(v) {
	const d = typeof v === 'number' ? v : dartDoubleParse(v === null || v === undefined ? '' : String(v).trim());
	if (d === null || !Number.isFinite(d) || d < 0 || d > ANTENNA_H_MAX)
		return 0;
	return d;
}

export function holdKmhOf(v) {
	const n = numOf(v);
	return n !== null && HOLD_KMH_CHOICES.includes(n) ? Math.trunc(n) : 0;
}

/** The typed antenna height: null = fine, else why not. */
export function antennaHError(tr, s) {
	const t = (s || '').trim();
	if (t === '')
		return null;
	const d = dartDoubleParse(t);
	if (d === null || !Number.isFinite(d))
		return tr('A number of metres, for example 1.8');
	if (d < 0 || d > ANTENNA_H_MAX)
		return tr('Between 0 and {antennaHMax} m', { antennaHMax: ANTENNA_H_MAX.toFixed(0) });
	return null;
}
/** The antenna height as it is stored ("1.8", "0.0" = none), from a checked typed text. */
export function antennaStored(typed) {
	const h = antennaHOf(typed);
	return h === 0 ? '0.0' : dartDouble(h);
}

// ---- datum (lib/datum_logic.dart) ----

export const DATUM_OFF = 'off';
export const DATUM_CUSTOM = 'custom';
export const DATUM_PRESETS = ['etrf2020', 'etrf2014', 'etrf2000', 'osgb36'];
export const DATUM_ELLIPSOIDS = { grs80: 'GRS 1980', wgs84: 'WGS 84', airy: 'Airy 1830', bessel: 'Bessel 1841', clarke1866: 'Clarke 1866', intl1924: 'International 1924', krassowsky: 'Krassowsky 1940' };
export const DATUM_MAX_T = 10000, DATUM_MAX_R = 100, DATUM_MAX_S = 1000;

export function datumLabel(tr, id) {
	switch (id) {
	case 'etrf2020': return 'ETRF2020';
	case 'etrf2014': return 'ETRF2014';
	case 'etrf2000': return 'ETRF2000';
	case 'osgb36': return tr('OSGB36 (Great Britain, Helmert only)');
	case DATUM_CUSTOM: return tr('Custom parameters');
	default: return tr('Off: WGS84 as received');
	}
}
export function datumHelp(tr, id) {
	switch (id) {
	case 'etrf2020': case 'etrf2014': case 'etrf2000':
		return tr('From ITRF2020 with the 14 parameters of EUREF Technical Note 1 at the date of each fix. The receiver\'s position is taken as ITRF2020: right for an autonomous fix, not for one from corrections that already give ETRS89.');
	case 'osgb36':
		return tr('Ordnance Survey\'s Helmert parameters from ETRS89. Ordnance Survey says this is good to about 3.5 m; its OSTN15 grid is the accurate one.');
	case DATUM_CUSTOM:
		return tr('A 7-parameter Helmert transformation from WGS84 with your own parameters.');
	default:
		return tr('Android documents a location as WGS84. Most apps expect it.');
	}
}
export const datumOf = (v) => (typeof v === 'string' && (DATUM_PRESETS.includes(v) || v === DATUM_CUSTOM) ? v : DATUM_OFF);

/** Java's String.trim(): only characters up to U+0020. @param {string} s */
export function javaTrim(s) {
	let a = 0, b = s.length;
	while (a < b && s.charCodeAt(a) <= 0x20)
		a++;
	while (b > a && s.charCodeAt(b - 1) <= 0x20)
		b--;
	return s.slice(a, b);
}

/** A typed number as Java's Double.parseDouble takes it after trim; null otherwise. @param {string} s */
export function datumNumber(s) {
	const t = javaTrim(s);
	if (!/^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(t))
		return null;
	const d = Number(t);
	return Number.isFinite(d) ? d : null;
}

/** "tx,ty,tz,rx,ry,rz,s,pv|cf,ellipsoid" as Java datum.custom reads it. @param {{ t: number[], r: number[], s: number,
 *  cf: boolean, ellipsoid: string }} c */
export const datumCustomText = (c) => [...c.t, ...c.r, c.s].map(dartDouble).join(',') + `,${c.cf ? 'cf' : 'pv'},${c.ellipsoid}`;

/** Parsed with Java's rules; null when Java would refuse it. */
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
	if ((conv !== 'pv' && conv !== 'cf') || !Object.prototype.hasOwnProperty.call(DATUM_ELLIPSOIDS, e))
		return null;
	return { t: n.slice(0, 3), r: n.slice(3, 6), s: n[6], cf: conv === 'cf', ellipsoid: e };
}

/** The datum args: a custom choice Java would refuse is sent as off. */
export function datumArgs(get) {
	let id = datumOf(get(P_DATUM));
	const c = get(P_DATUM_CUSTOM);
	if (id === DATUM_CUSTOM && datumCustomOf(c) === null)
		id = DATUM_OFF;
	return { [P_DATUM]: id, [P_DATUM_CUSTOM]: typeof c === 'string' ? c : '' };
}

/** The banner's line while a transformation is on; null when off. */
/** @param {any} tr @param {(k: string) => any} get @param {{ send: boolean, demo?: string, id0?: any }} o */
export function datumNotice(tr, get, { send, demo = '', id0 }) {
	const id = typeof id0 === 'string' ? datumOf(id0) : datumArgs(get)[P_DATUM];
	if (id === DATUM_OFF)
		return null;
	const a = { datum: datumLabel(tr, id) };
	if (demo === 'local')
		return tr('Datum transformation to {datum} is set. A DEMO replay shown here only is not transformed', a);
	return send
		? tr('The position sent to other apps is transformed to {datum}: it is not WGS84. This app shows and records WGS84', a)
		: tr('Datum transformation to {datum} is set. Nothing is sent: Send positions to Android is off', a);
}

const GTX_REFUSALS = ['size does not match the header', 'not a GTX header', 'shorter than a GTX header', 'grid outside the Earth'];
export function geoidErrorText(tr, why) {
	if (why === 'larger than 1 GB')
		return tr('The file is larger than 1 GB.');
	if (GTX_REFUSALS.includes(why))
		return tr('This is not a GTX geoid grid (its header or size does not fit).');
	return tr('The file could not be read.');
}

/** The model's extent in words, from geoid_info. */
export function geoidInfoText(tr, info) {
	if (!info || typeof info !== 'object' || Array.isArray(info))
		return tr('No geoid model imported.');
	const { rows, cols, dlat, dlon } = info;
	if (!Number.isInteger(rows) || !Number.isInteger(cols) || typeof dlat !== 'number' || typeof dlon !== 'number')
		return tr('No geoid model imported.');
	const m = (d) => `${(d * 60).toFixed(d * 60 < 1 ? 2 : 1)}'`;
	return tr('{rows} x {cols} points, {dlat} x {dlon} spacing{global}', { rows, cols, dlat: m(dlat), dlon: m(dlon), global: info.global === true ? tr(', whole Earth') : '' });
}

// ---- args and words ----

/** What the connect and live args carry (the service reads the same names). @param {(k: string) => any} get */
export function mockOptArgs(get) {
	const st = get(P_SYS_TIME);
	return {
		[P_SEND]: mockSendOf(get(P_SEND)),
		[P_ALT_REF]: altRefOf(get(P_ALT_REF)),
		[P_ANTENNA]: antennaHOf(get(P_ANTENNA)),
		[P_HOLD]: holdKmhOf(get(P_HOLD)),
		[P_COMPASS]: get(P_COMPASS) === true,
		[P_SYS_TIME]: typeof st === 'boolean' ? st : true,
		...datumArgs(get),
		[P_COURSE]: courseFilterOf(get(P_COURSE)),
	};
}

/** setLiveArgs's args (lib/connect.dart setLiveArgs): the options and the four test offsets, each parsed as Dart's
 *  double.parse does (a text it cannot parse throws, as there). */
export function liveArgs(get) {
	const a = mockOptArgs(get);
	for (const k of OFFSET_KEYS) {
		const v = get(k);
		const d = dartDoubleParse(v === null || v === undefined ? '0.0' : String(v));
		if (d === null)
			throw new Error('bad offset ' + k);
		a[k] = d;
	}
	return a;
}

/** Banner lines for options that move or freeze the position other apps get; empty = no banner. */
export function mockShiftNotices(tr, get, { demo = '', datumId } = {}) {
	const out = [];
	const send = mockSendOf(get(P_SEND));
	const h = antennaHOf(get(P_ANTENNA));
	if (h > 0) {
		const a = { h: h.toFixed(2) };
		out.push(demo === 'local'
			? tr('Antenna height {h} m is set. It is not subtracted in a DEMO replay shown here only', a)
			: send ? tr('Antenna height {h} m is subtracted from the altitude sent to other apps', a)
				: tr('Antenna height {h} m is subtracted from the altitude shown and recorded here', a));
	}
	const k = holdKmhOf(get(P_HOLD));
	if (k > 0)
		out.push(demo === 'local'
			? tr('Hold below {k} km/h is set. A DEMO replay shown here only is not held', { k })
			: send ? tr('The position sent to other apps is held while slower than {k} km/h', { k })
				: tr('The position shown and recorded here is held while slower than {k} km/h', { k }));
	const d = datumNotice(tr, get, { send, demo, id0: datumId });
	if (d !== null)
		out.push(d);
	return out;
}

/** The setting's subtitle: what Android apps expect and what they get. */
export function altRefHelp(tr, ref) {
	if (ref === ALT_GEOID_MODEL)
		return tr('The receiver\'s ellipsoidal height minus the geoid height from the model you imported (below). Where the model has no value, or without the receiver\'s geoid separation, the receiver\'s mean-sea-level height is sent and Sent to Android says so.');
	if (ref === ALT_MSL)
		return tr('Apps get the receiver\'s mean-sea-level height. Android documents Location altitude as WGS84 ellipsoidal, so apps that convert it themselves will be off by the geoid separation.');
	return tr('Android\'s convention. Sent when the receiver reports its geoid separation (NMEA GGA); otherwise the mean-sea-level height is sent and Sent to Android says so.');
}

/** Which altitude apps get, in words, from the service's alt_type and the setting. */
export function altSentText(tr, altType, ref, src) {
	if (altType === 'ellipsoidal')
		return tr('Ellipsoidal (WGS84)');
	if (altType !== 'orthometric')
		return '-';
	if (altRefOf(ref) === ALT_GEOID_MODEL)
		return src === 'geoid_model' ? tr('From the imported geoid model') : tr('Mean sea level (no geoid model for this place, or no geoid separation from the receiver)');
	return altRefOf(ref) === ALT_ELLIPSOIDAL ? tr('Mean sea level (the receiver sent no geoid separation)') : tr('Mean sea level');
}

export function bearingSrcText(tr, src) {
	if (src === 'course')
		return tr('Receiver\'s course (moving)');
	if (src === 'compass')
		return tr('Phone compass (stopped)');
	return '-';
}

/** The status block's line while a position is held. */
export function heldText(tr, kmh, send) {
	const k = holdKmhOf(kmh);
	const h = k > 0 ? tr(' (below {k} km/h)', { k }) : '';
	return mockSendOf(send)
		? tr('Held while stopped{h}: other apps get the stop position, not the live one.', { h })
		: tr('Held while stopped{h}: the stop position is shown and recorded, not the live one.', { h });
}

/** Settings > Test offsets: what an offset moves (R14-A11). */
export const testOffsetsHint = (tr, send) => (send === false
	? tr('Move the position shown and recorded here, for testing only. A banner shows while any is set.')
	: tr('Move the position sent to other apps, for testing only. A banner shows while any is set.'));

/** The test-offset banner's text. */
export const offsetNotice = (tr, send, demo = '') => (demo === 'local'
	? tr('A test offset is set. It does not move a DEMO replay shown here only')
	: mockSendOf(send) ? tr('A test offset moves the position sent to other apps') : tr('A test offset moves the position shown and recorded here'));
