// The words and numbers the web screen shows for a view state (clearevo_engine view.rs v1), pure:
// no DOM, clock or network. The texts are the Flutter screen's (lib/ui_logic.dart sendStateTitle,
// lib/channels.dart mockStatusFor, fixQualityText, lib/coord_format.dart lenGlance), checked against
// the Dart-recorded vectors (test/view_text.test.mjs). English only so far; the Japanese table is next.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

function num(v) {
	return typeof v === 'number' && Number.isFinite(v);
}

/** The big status headline for a send state (sendStateTitle). */
export function sendTitle(state) {
	switch (state) {
		case 'sending': return 'Sending location to your apps';
		case 'noFix': return 'Receiver has no fix - nothing is sent';
		case 'stale':
		case 'shownStale': return 'No new position from the receiver';
		case 'notSent': return 'Android did not take the position - nothing is sent';
		case 'noRmc': return 'The receiver sends no RMC sentence - nothing is sent';
		case 'demoLocal': return 'DEMO - shown here only, nothing is sent';
		case 'off': return 'Not sending to Android - turned off in Settings';
		default: return 'Waiting for data from the receiver';
	}
}

/** The "Location sent" line (mockStatusFor's text) from the view state's mock_line. */
export function mockLineText(l) {
	const k = l && typeof l === 'object' ? l.kind : '';
	switch (k) {
		case 'noFix': return 'NOT SENT - receiver has no fix';
		case 'demoLocal': return 'DEMO - shown here only, not sent';
		case 'off': return 'OFF - sending to Android is turned off in Settings';
		case 'notTaken': return 'NOT SENT - Android did not take the position';
		case 'sent': {
			if (!num(l.ago_s))
				return 'No data';
			let s = 'location sent ' + l.ago_s.toFixed(1) + ' s ago'; // toFixed rounds the exact value half up, as Dart's
			if (l.expired === true)
				s += ' (expired)';
			else if (l.held === true)
				s += ' (held while stopped)';
			return (l.expired === true ? 'NOT SENT' : 'OK') + ' - ' + s;
		}
		default: return 'No data';
	}
}

const FIX_BY_NUM = Object.freeze(['No fix', 'Autonomous', 'DGNSS', 'PPS', 'RTK fixed', 'RTK float', 'Dead reckoning', 'Manual', 'Simulation']);
const FIX_BY_NAME = Object.freeze({ invalid: 0, gps: 1, dgps: 2, pps: 3, rtk: 4, floatrtk: 5, estimated: 6, manual: 7, simulation: 8 });

/** status_logic.dart fixQualityOf: the parser's ANY_fix_quality, else a Qstarz packet's fix_quality. */
export function fixQualityOf(p) {
	const a = p ? p.ANY_fix_quality : undefined;
	if ((typeof a === 'string' && a.length > 0) || Number.isInteger(a))
		return a;
	return p ? p.fix_quality : undefined;
}

/** ui_logic.dart fixQualityText. */
export function fixQualityText(q) {
	let v = null;
	if (Number.isInteger(q))
		v = BigInt(q);
	else if (typeof q === 'string')
		v = dartIntParse(q);
	if (v !== null)
		return v >= 0n && v < BigInt(FIX_BY_NUM.length) ? FIX_BY_NUM[Number(v)] : '-';
	if (typeof q === 'string' && q.length > 0) {
		const low = q.replace(/\u0130/g, 'i').toLowerCase(); // Dart lowers U+0130 to "i" (JS adds U+0307)
		const i = Object.prototype.hasOwnProperty.call(FIX_BY_NAME, low) ? FIX_BY_NAME[low] : undefined;
		return i === undefined ? q : FIX_BY_NUM[i];
	}
	return '-';
}

const I64_MIN = -(2n ** 63n), I64_MAX = 2n ** 63n - 1n;

// Dart's blanks for String.trim / int.tryParse (U+0085 too, which JS trim lacks: R3-V1)
const DART_BLANK = '[\\t\\n\\v\\f\\r \\u0085\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000\\ufeff]';
const DART_TRIM = new RegExp('^' + DART_BLANK + '+|' + DART_BLANK + '+$', 'g');

/** Dart's int.tryParse: Dart's blanks around, a sign, decimal (within 64 bits) or 0x hex (64 unsigned bits,
 *  wrapped: 0xFFFFFFFFFFFFFFFF is -1, R3-V1b); else null. A BigInt, so a value past 2^53 is not rounded. */
export function dartIntParse(s) {
	const t = s.replace(DART_TRIM, '');
	const m = /^([+-]?)(?:0[xX]([0-9a-fA-F]+)|(\d+))$/.exec(t);
	if (!m)
		return null;
	const neg = m[1] === '-';
	if (m[2] !== undefined) {
		const mag = BigInt('0x' + m[2]);
		if (neg) // a signed hex text: within 64 bits only, no wrap (R4-V1)
			return mag > 2n ** 63n ? null : -mag;
		return mag >= 2n ** 64n ? null : BigInt.asIntN(64, mag);
	}
	const v = neg ? -BigInt(m[3]) : BigInt(m[3]);
	return v < I64_MIN || v > I64_MAX ? null : v;
}

/** A fixed number of decimals, "-" when unknown (gnss_view.dart fixed). */
export function fixed(v, d) {
	return num(v) ? v.toFixed(d) : '-';
}

/** An accuracy in metres as the glance tile writes it (coord_format.dart lenGlance, metric). */
export function lenGlance(m) {
	if (!num(m))
		return ['-', ''];
	// coord_format.dart: by the value as it reads after rounding; 0 has one decimal (R2-W2)
	const a = Math.abs(m);
	const d = a === 0 || a >= 0.995 ? 1 : a >= 0.095 ? 2 : 3;
	return [m.toFixed(d), 'm'];
}

/** "48.1173000" and N / S, as the Position section (gnss_view.dart latText / lonText). */
export function hemi(v, max, pos, neg) {
	if (!num(v) || Math.abs(v) > max)
		return ['-', ''];
	return [Math.abs(v).toFixed(7), v < 0 ? neg : pos];
}

/** The link line under the title. */
export function linkText(link) {
	switch (link) {
		case 'connected': return 'Connected';
		case 'connecting': return 'Connecting...';
		case 'reconnecting': return 'Link lost - trying again';
		default: return 'Not connected';
	}
}

/** A note from the shell (web_activity say()). */
export function noteText(k) {
	switch (k) {
		case 'no_saved_receiver': return 'No receiver chosen yet: connect once from the classic screen, then this screen can connect to it.';
		case 'connect_failed': return 'Could not start the connection.';
		default: return '';
	}
}

/** The glance tiles from a view state: [label, value, unit, live]. */
export function glance(view) {
	const p = view && view.params && typeof view.params === 'object' ? view.params : {};
	const s = view && view.send ? view.send : {};
	// this moment's values: being sent, or fixes Android did not take while they still arrive (Dart valuesLive)
	const live = s.values_live === true;
	const sp = p.speed_kmh;
	const [acc, accU] = lenGlance(p.mock_location_set_accuracy);
	return [
		['Fix', fixQualityText(fixQualityOf(p)), '', s.fix_word_live === true],
		['Accuracy', acc, accU, live],
		['Satellites used', Number.isInteger(p.n_sats) ? String(p.n_sats) : fixed(p.n_sats, 0), '', live],
		['Speed', num(sp) ? sp.toFixed(1) : '-', 'km/h', live],
		['Altitude (sea level)', fixed(p.ANY_alt, 1), num(p.ANY_alt) ? 'm' : '', live],
		['HDOP', fixed(p.hdop, 2), '', live],
	];
}
