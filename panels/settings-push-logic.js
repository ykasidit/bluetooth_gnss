// What the screen tells Java after settings change (pure; ports of lib/connect.dart setLiveArgs's map,
// lib/mock_options_logic.dart mockOptArgs, lib/alarm_logic.dart alarmArgs and lib/experimental.dart expOnIds): the
// shells send them as setLiveArgs, set_alarms and set_experimental, with the Dart screen's keys and value types.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { datumArgs } from './datum-logic.js';

/** The experimental features shown in Settings (built, not yet tested), as lib/experimental.dart expShown. */
export const EXP_FEATURES = [
	['ble', 'Bluetooth LE receivers'],
	['usb', 'USB receivers'],
	['tcp', 'Network (TCP) receivers'],
	['ublox', 'u-blox receiver settings'],
	['racebox', 'RaceBox receivers'],
	['ubx_only', 'u-blox receivers without NMEA'],
	['usb_radio', 'Corrections from a USB serial radio'],
	['serial_port', 'Device serial ports'],
	['out_udp_bt', 'UDP and Bluetooth output'],
	['ntrip_server', 'NTRIP server and local caster'],
	['ublox_base', 'u-blox base station setup'],
	['septentrio', 'Septentrio receiver setup'],
];

/** The ids switched on (master on and the feature on): what set_experimental tells the service. */
export function expOnIds(get) {
	if (get('exp_on') !== true)
		return [];
	return EXP_FEATURES.filter(([id]) => get(`exp_${id}`) === true).map(([id]) => id);
}

const HOLD_KMH = [0, 1, 2, 3, 5];
const COURSE_FILTER = [0, 1, 2, 3, 4, 5];
const ANTENNA_H_MAX = 100;

const numOf = (v) => (typeof v === 'number' ? v : (typeof v === 'string' && v.trim() !== '' ? Number(v.trim()) : NaN));

/** The mock options of the connect and live args (mockOptArgs). */
export function mockOptArgs(get) {
	const send = get('mock_send');
	const ref = get('mock_alt_ref');
	const h = numOf(get('mock_antenna_height_m'));
	const k = numOf(get('mock_hold_kmh'));
	const cf = numOf(get('mock_course_filter'));
	const st = get('mock_timestamp_use_system_time');
	return {
		mock_send: typeof send === 'boolean' ? send : true,
		mock_alt_ref: ref === 'msl' || ref === 'geoid_model' ? ref : 'ellipsoidal',
		mock_antenna_height_m: Number.isFinite(h) && h >= 0 && h <= ANTENNA_H_MAX ? h : 0,
		mock_hold_kmh: HOLD_KMH.includes(k) ? k : 0,
		mock_compass_bearing: get('mock_compass_bearing') === true,
		mock_timestamp_use_system_time: typeof st === 'boolean' ? st : true,
		...datumArgs(get),
		mock_course_filter: Number.isInteger(cf) && COURSE_FILTER.includes(cf) ? cf : 0,
	};
}

/** setLiveArgs' map; null when a stored offset is not a number (Dart's double.parse threw, nothing was sent). */
export function liveArgs(get) {
	const out = { ...mockOptArgs(get) };
	for (const k of ['mock_timestamp_offset_secs', 'mock_lat_offset_meters', 'mock_lon_offset_meters', 'mock_alt_offset_meters']) {
		const v = get(k);
		const d = v === null || v === undefined ? 0 : numOf(v);
		if (!Number.isFinite(d))
			return null;
		out[k] = d;
	}
	return out;
}

const ALARM_OFFERED = {
	alarm_nofix_s: [0, 5, 10, 30, 60, 120],
	alarm_rtk_notfixed_s: [0, 30, 60, 120, 300, 600],
	alarm_ntrip_down_s: [0, 10, 30, 60, 120, 300],
	alarm_corr_age_s: [0, 5, 10, 30, 60],
	alarm_acc_cm: [0, 2, 5, 10, 30, 50, 100, 200, 500, 1000],
	alarm_pdop: [0, 2, 3, 4, 6, 10],
	alarm_sats_min: [0, 4, 5, 6, 8, 10, 12],
};

function pick(v, offered) {
	const n = Number.isInteger(v) ? v : (typeof v === 'string' && /^[+-]?[0-9]+$/.test(v.trim()) ? parseInt(v.trim(), 10) : null);
	return n !== null && offered.includes(n) ? n : 0;
}

const on = (v, d) => (typeof v === 'boolean' ? v : d);
const LEN_UNITS = ['metric', 'feet', 'ft_in', 'us_ft'];

/** The args of set_alarms (alarmArgs; Java alarm_rules.from_args): anything not offered is off. */
export function alarmArgs(get) {
	const u = LEN_UNITS.includes(get('len_unit')) ? get('len_unit') : 'metric';
	return {
		alarm_link: on(get('alarm_link'), false),
		alarm_nofix_s: pick(get('alarm_nofix_s'), ALARM_OFFERED.alarm_nofix_s),
		alarm_rtk_lost: on(get('alarm_rtk_lost'), false),
		alarm_rtk_notfixed_s: pick(get('alarm_rtk_notfixed_s'), ALARM_OFFERED.alarm_rtk_notfixed_s),
		alarm_ntrip_down_s: pick(get('alarm_ntrip_down_s'), ALARM_OFFERED.alarm_ntrip_down_s),
		alarm_corr_age_s: pick(get('alarm_corr_age_s'), ALARM_OFFERED.alarm_corr_age_s),
		alarm_acc_m: pick(get('alarm_acc_cm'), ALARM_OFFERED.alarm_acc_cm) / 100,
		alarm_pdop: pick(get('alarm_pdop'), ALARM_OFFERED.alarm_pdop),
		alarm_sats_min: pick(get('alarm_sats_min'), ALARM_OFFERED.alarm_sats_min),
		alarm_sound: on(get('alarm_sound'), true),
		alarm_vibrate: on(get('alarm_vibrate'), true),
		alarm_notify: on(get('alarm_notify'), true),
		alarm_repeat: on(get('alarm_repeat'), false),
		alarm_feet: u !== 'metric',
		alarm_len_unit: u,
	};
}

/** Which of Java's live pushes a set of stored keys needs (storeSettings, R13-B1): live args for mock_*, set_alarms
 *  for alarm_* or len_unit, set_experimental for exp_*, set_app_lang for app_lang. @param {string[]} keys */
export function pushesFor(keys) {
	return {
		live: keys.some((k) => k.startsWith('mock_')),
		alarms: keys.some((k) => k.startsWith('alarm_') || k === 'len_unit'),
		exp: keys.some((k) => k.startsWith('exp_')),
		lang: keys.includes('app_lang'),
	};
}
