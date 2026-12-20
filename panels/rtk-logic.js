// What the corrections stream carries and why RTK is not fixed (batray_merge phase 4; the port of lib/rtk_diag.dart,
// WP14). Pure: values in, texts out. The stream summary comes from the service's ntrip_status (Java rtcm_summary); the
// receiver side from the satellites it uses, its GGA quality and age of corrections. Each hint is one cause and one
// thing to do.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { trIn } from './i18n-logic.js';
import { dartInt, distanceKm, durationText, isFeetUnit, kmText, radioSession, sessionSource } from './ntrip-logic.js';

/** Rtcm_summary.SYSTEMS order (the screen lists them so). */
export const STREAM_SYS_ORDER = Object.freeze(['GPS', 'GLONASS', 'Galileo', 'SBAS', 'QZSS', 'BeiDou', 'NavIC']);
/** GSV talker -> the system name the stream summary uses. */
export const TALKER_SYS = Object.freeze({ GP: 'GPS', GL: 'GLONASS', GA: 'Galileo', GB: 'BeiDou', GQ: 'QZSS', GI: 'NavIC' });

export const STALE_DATA_S = 10; // no stream data for this long while connected
export const RX_AGE_OLD_S = 30; // the receiver's own age of corrections
export const NOT_USED_AFTER_S = 60; // data flowing this long, the fix still autonomous
export const FLOAT_LONG_S = 300; // RTK float this long
export const FAR_BASE_KM = 30; // station farther than this

const own = (o, k) => Object.prototype.hasOwnProperty.call(o, k);
const isMap = (v) => !!v && typeof v === 'object' && !Array.isArray(v);

/** The systems in the stream, in a fixed order; anything malformed is skipped. @param {any} systems */
export function streamSystems(systems) {
	if (!isMap(systems))
		return [];
	const out = [];
	for (const name of STREAM_SYS_ORDER) {
		const e = own(systems, name) ? systems[name] : null;
		if (!isMap(e))
			continue;
		const b = e.bands, m = e.msm;
		out.push({ name, bands: Array.isArray(b) ? b.filter((x) => typeof x === 'string') : [], msm: Number.isInteger(m) ? m : 0 });
	}
	return out;
}

/** "GPS  L1, L2, L5 (MSM7)"; legacy messages are named so. */
export function streamSystemLine(s, lang) {
	const bands = s.bands.length === 0 ? '-' : s.bands.join(', ');
	return `${s.name}  ${bands} (${s.msm > 0 ? 'MSM' + s.msm : trIn(lang, 'legacy messages')})`;
}

/** The station and other messages a stream may carry, by message type: [label, value]. */
export function streamExtras(types, glonass, lang) {
	const t = new Set();
	if (isMap(types))
		for (const k of Object.keys(types)) {
			const n = dartInt(k);
			if (n !== null)
				t.add(n);
		}
	if (t.size === 0)
		return [];
	const has = (ids) => {
		const seen = ids.filter((i) => t.has(i)).map(String);
		return seen.length === 0 ? trIn(lang, 'not sent') : seen.join(', ');
	};
	const out = [[trIn(lang, 'Station position'), has([1005, 1006])], [trIn(lang, 'Antenna description'), has([1007, 1008, 1033])]];
	if (glonass)
		out.push([trIn(lang, 'GLONASS biases'), has([1230])]);
	return out;
}

/** The systems the receiver uses in its fix (satellites marked used), as stream names. @param {any} sats */
export function receiverSystemsUsed(sats) {
	const out = new Set();
	for (const s of Array.isArray(sats) ? sats : [])
		if (s && s.used === true && typeof s.sys === 'string' && own(TALKER_SYS, s.sys))
			out.add(TALKER_SYS[s.sys]);
	return out;
}

const num = (v) => typeof v === 'number';

/** Km between the stream's station and the receiver, or null when either is unknown. */
export function baseDistanceKm(status, lat, lon) {
	const bl = status && status.base_lat, bo = status && status.base_lon;
	if (!num(bl) || !num(bo) || !num(lat) || !num(lon))
		return null;
	if (!Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180)
		return null;
	return distanceKm(bl, bo, lat, lon);
}

/** Since when the fix has been RTK float (ms), carried by the shell from one call to the next. */
export const floatSinceStep = (since, fix, nowMs) => (fix === 5 ? (since ?? nowMs) : null);
/** Seconds, rounded down, for the float clock; null before it started. */
export const floatSeconds = (since, nowMs) => (since === null || since === undefined ? null : Math.max(0, Math.trunc((nowMs - since) / 1000)));

const FIX_NAMES = 9; // lib/plot_logic.dart fixNames
const FIX_BY_NAME = { invalid: 0, gps: 1, dgps: 2, pps: 3, rtk: 4, floatrtk: 5, estimated: 6, manual: 7, simulation: 8 };
/** The GGA quality 0..8 of a parser value (number, digits or the FixType name), -1 unknown (plot_logic fixIndex). */
export function fixIndex(q) {
	if (Number.isInteger(q))
		return q >= 0 && q < FIX_NAMES ? q : -1;
	if (typeof q !== 'string' || q === '')
		return -1;
	const n = dartInt(q);
	if (n !== null)
		return n >= 0 && n < FIX_NAMES ? n : -1;
	return own(FIX_BY_NAME, q.toLowerCase()) ? FIX_BY_NAME[q.toLowerCase()] : -1;
}
/** status_logic fixQualityOf: ANY_fix_quality, else fix_quality. @param {Record<string, any>} v */
export function fixQualityOf(v) {
	const a = v.ANY_fix_quality;
	if ((typeof a === 'string' && a !== '') || Number.isInteger(a))
		return a;
	return v.fix_quality;
}

/** The hints that apply now, most basic first; empty when nothing is wrong or nothing is known.
 *  @param {{ on: boolean, radio?: boolean, miles?: boolean, connected: boolean, upS?: number|null, lastDataS?: number|null,
 *  stream?: any[], rxUsed?: Set<string>, fix?: number, floatS?: number|null, baseKm?: number|null, rxAgeS?: number|null }} i
 *  @param {string} lang */
export function rtkHints(i, lang) {
	const t = (en, a) => trIn(lang, en, a);
	const stream = i.stream || [], rxUsed = i.rxUsed || new Set(), fix = i.fix ?? -1;
	const lastDataS = i.lastDataS ?? null, rxAgeS = i.rxAgeS ?? null, baseKm = i.baseKm ?? null;
	if (!i.on)
		return [];
	if (!i.connected)
		return [{ id: 'none', cause: t('No corrections are arriving'),
			action: i.radio ? t('Check that the radio is plugged in and allowed, and that it receives the base.')
				: t('Check the caster, stream and login in Settings, and that the phone has internet.') }];
	const out = [];
	const flowing = lastDataS !== null && lastDataS < STALE_DATA_S;
	if (lastDataS !== null && lastDataS >= STALE_DATA_S)
		out.push(i.radio
			? { id: 'stale', cause: t('The radio sends nothing for {dur}', { dur: durationText(lastDataS) }),
				action: t("The radio is open but receives nothing: check the base, its range and the radio's channel and speed.") }
			: { id: 'stale', cause: t('The caster sends nothing for {dur}', { dur: durationText(lastDataS) }),
				action: t('The stream is connected but empty: its base may be offline. Try again later or choose another stream.') });
	const rtk = fix === 4;
	if (flowing && rxAgeS !== null && rxAgeS > RX_AGE_OLD_S)
		out.push({ id: 'rx_old', cause: t("The receiver's corrections are {s} s old", { s: Math.round(rxAgeS) }),
			action: t('Data arrives here but the receiver does not apply it: check that it takes RTCM 3 on the port this app writes to.') });
	const streamSys = new Set(stream.map((s) => s.name));
	const rxSys = new Set([...rxUsed].filter((s) => s !== 'SBAS'));
	if (streamSys.size && rxSys.size) {
		const common = [...rxSys].filter((s) => streamSys.has(s));
		const missing = STREAM_SYS_ORDER.filter((s) => rxSys.has(s) && !streamSys.has(s));
		if (common.length === 0)
			out.push({ id: 'no_common', cause: t('The stream has no data for the systems the receiver uses ({sys})', { sys: missing.join(', ') }),
				action: t('Choose a stream that carries them, or turn on in the receiver a system the stream carries.') });
		else if (missing.length && !rtk)
			out.push({ id: 'missing', cause: t('The stream has no data for {sys}', { sys: missing.join(', ') }),
				action: t('Those satellites do not count for RTK. A stream that carries them adds them.') });
	}
	if (flowing && (i.upS ?? 0) >= NOT_USED_AFTER_S && fix === 1 && rxAgeS === null)
		out.push({ id: 'not_used', cause: t("Corrections arrive but the receiver's fix is still autonomous"),
			action: t("Check that the receiver takes RTCM 3 input on the port this app writes to and that its RTK mode is on. Some receivers need this set with the maker's tool.") });
	if (fix === 5 && (i.floatS ?? 0) >= FLOAT_LONG_S)
		out.push({ id: 'float', cause: t('RTK float for {dur}', { dur: durationText(i.floatS) }),
			action: t('A fixed solution needs a clear view of the sky and a nearby base. Move away from buildings and trees, and check the base distance.') });
	if (!rtk && baseKm !== null && baseKm > FAR_BASE_KM)
		out.push({ id: 'far', cause: t('The base station is {km} away', { km: kmText(baseKm, !!i.miles) }),
			action: t('The farther the base, the slower and less likely an RTK fix. A nearer stream or a network (VRS) stream helps.') });
	return out;
}

/** The RTK check's inputs as lib/corrections_view.dart RtkHints reads them: the session's switch when the service says
 *  it, the receiver's values only while they are this moment's (live). @param {(k: string) => any} get
 *  @param {Record<string, any>} s ntrip_status @param {{ connected: boolean, params: Record<string, any>, sats: any[],
 *  live: boolean, floatS: number|null, fix: number }} o */
export function rtkInputsOf(get, s, { connected, params, sats, live, floatS, fix }) {
	const sess = sessionSource(s);
	const radio = radioSession(s);
	const on = radio || (sess !== null ? sess.on : (get('use_ntrip') === true && get('disable_ntrip') !== true));
	const age = params.diff_age_s;
	return {
		on, radio, miles: isFeetUnit(get('len_unit')), connected,
		upS: typeof s.up_s === 'number' && Number.isFinite(s.up_s) ? Math.round(s.up_s) : null,
		lastDataS: typeof s.last_data_s === 'number' && Number.isFinite(s.last_data_s) ? Math.floor(s.last_data_s) : null,
		stream: streamSystems(s.systems),
		rxUsed: receiverSystemsUsed(sats),
		fix,
		floatS,
		baseKm: live ? baseDistanceKm(s, params.lat, params.lon) : null,
		rxAgeS: typeof age === 'number' && live ? age : null,
	};
}

/** The receiver's own corrections rows: [label, value, unit]. */
export function receiverCorrRows(params, lang) {
	const age = params.diff_age_s, st = params.diff_station;
	return [
		[trIn(lang, 'Age of corrections (receiver)'), typeof age === 'number' && Number.isFinite(age) ? age.toFixed(1) : '-', typeof age === 'number' && Number.isFinite(age) ? 's' : ''],
		[trIn(lang, 'Reference station (receiver)'), st === null || st === undefined || String(st) === '' ? '-' : String(st), ''],
	];
}
