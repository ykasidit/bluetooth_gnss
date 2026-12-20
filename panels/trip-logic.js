// The Trip section of the connected screen (lib/trip_view.dart, lib/trip_logic.dart tripDistanceText /
// tripDurationText, lib/ui_logic.dart speedUnitOf): the words and numbers of the figures the Rust view state carries
// (view.trip: distance, session and moving time, average and maximum speed, ascent, descent). Pure: texts through the
// caller's tr. Memory only, never logged.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { isFeetUnit, lenPerMetre, lenSym, lenText, lenUnitOf } from './coord-format-logic.js';

const MPH_COUNTRIES = new Set(['US', 'GB', 'LR', 'MM', 'PR', 'VI', 'GU', 'AS', 'MP', 'BS', 'BZ', 'AG', 'DM', 'GD', 'KN', 'LC', 'VC', 'VG', 'KY', 'FK', 'SH', 'WS']);

/** The speed unit: the setting, else by the phone's region ("Automatic"). @param {any} pref @param {any} country */
export function speedUnitOf(pref, country) {
	if (pref === 'kmh' || pref === 'mph' || pref === 'knots')
		return pref;
	return MPH_COUNTRIES.has(String(country || '').toUpperCase()) ? 'mph' : 'kmh';
}

/** [factor from km/h, symbol] (connect_screen_connected.dart splitUnit). @param {string} u */
export const splitUnit = (u) => (u === 'mph' ? [1 / 1.609344, 'mph'] : u === 'knots' ? [1 / 1.852, 'kn'] : [1, 'km/h']);

/** [value, unit] of a distance (tripDistanceText). @param {any} m @param {boolean} feet @param {number} [foot] @param {string} [footSym] */
export function tripDistanceText(m, feet, foot = 0.3048, footSym = 'ft') {
	if (typeof m !== 'number' || !Number.isFinite(m))
		return ['-', feet ? 'mi' : 'km'];
	if (feet) {
		const ft = m / foot;
		return ft < 1000 ? [ft.toFixed(0), footSym] : [(m / 1609.344).toFixed(2), 'mi'];
	}
	return m < 1000 ? [m.toFixed(0), 'm'] : [(m / 1000).toFixed(2), 'km'];
}

/** "1:02:03" or "02:03" from milliseconds (tripDurationText). @param {any} ms */
export function tripDurationText(ms) {
	const s = typeof ms === 'number' && Number.isFinite(ms) && ms > 0 ? Math.trunc(ms / 1000) : 0;
	const two = (x) => String(x).padStart(2, '0');
	const h = Math.trunc(s / 3600), m = Math.trunc((s % 3600) / 60), sec = s % 60;
	return h > 0 ? `${h}:${two(m)}:${two(sec)}` : `${two(m)}:${two(sec)}`;
}

const num = (v) => typeof v === 'number' && Number.isFinite(v);

/** The section's rows [label, value, unit] from view.trip and the settings (TripSection).
 *  @param {any} trip @param {{ speedUnit: any, lenUnit: any, country: any }} o @param {(en: string, a?: any) => string} t */
export function tripRows(trip, o, t) {
	const f = trip && typeof trip === 'object' ? trip : {};
	const [speedV, speedU] = splitUnit(speedUnitOf(o.speedUnit, o.country));
	const lu = lenUnitOf(o.lenUnit);
	const [dist, distU] = tripDistanceText(num(f.distance_m) ? f.distance_m : 0, isFeetUnit(lu), 1 / lenPerMetre(lu), lenSym(lu));
	const speed = (ms) => (num(ms) ? (ms * 3.6 * speedV).toFixed(1) : '-');
	const moving = num(f.moving_ms) ? f.moving_ms : 0;
	const max = num(f.max_speed) ? f.max_speed : 0;
	const [up, upU] = lenText(num(f.ascent_m) ? f.ascent_m : 0, lu, 0);
	const [down, downU] = lenText(num(f.descent_m) ? f.descent_m : 0, lu, 0);
	return [
		[t('Distance'), dist, distU],
		[t('Session time'), tripDurationText(f.session_ms), ''],
		[t('Moving time'), tripDurationText(moving), ''],
		[t('Average speed (moving)'), speed(f.avg_moving_speed), speedU],
		[t('Maximum speed'), moving > 0 || max > 0 ? speed(max) : '-', speedU],
		[t('Ascent'), up, upU],
		[t('Descent'), down, downU],
	];
}

export const TRIP_NOTE = "From this session's positions, kept in memory only. Movement within the accuracy and gaps over 5 s (over two fix intervals of a slower receiver) are not counted.";
