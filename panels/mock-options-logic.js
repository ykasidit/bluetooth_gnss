// Sent to Android (batray_merge phase 4, WP-P1a; the port of lib/mock_options_logic.dart; the datum is datum-logic.js):
// what goes to Android and how - the stored keys (also the arg names the service reads, mock_opts.java / datum.java),
// the banner lines and the words (the args: connect-args-logic.js). Texts through the caller's tr. Pure.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { dartDouble, dartDoubleParse } from './settings-logic.js';
import { datumNotice } from './datum-logic.js';

export const P_SEND = 'mock_send';
export const P_ALT_REF = 'mock_alt_ref';
export const P_ANTENNA = 'mock_antenna_height_m';
export const P_HOLD = 'mock_hold_kmh';
export const P_COMPASS = 'mock_compass_bearing';
export const P_SYS_TIME = 'mock_timestamp_use_system_time';
export const P_COURSE = 'mock_course_filter';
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

// ---- args and words ----

/** Banner lines for options that move or freeze the position other apps get; empty = no banner. datumId: the datum
 *  the session runs with (else the setting's). @param {any} tr @param {(k: string) => any} get
 *  @param {{ demo?: string, datumId?: string }} [o] */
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
	const d = datumNotice(get, { send, demo, id0: datumId }, tr);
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
