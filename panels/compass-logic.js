// The phone's compass for the web screen (batray_merge phase 4, WP-P6; lib/compass_logic.dart + compassNote of
// lib/compass.dart), pure: Java (compass_ui_shell, the 'compass' channel) sends the magnetic azimuth of the screen's
// top; this adds the declination, smooths, turns the map. Both options are off by default.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { LANG_EN, trIn } from './i18n-logic.js';

/** @typedef {(en: string, args?: Record<string, any>) => string} Tr */
const EN = (en, a) => trIn(LANG_EN, en, a);

export const ACC_UNRELIABLE = 0;
export const ACC_LOW = 1;
export const SMOOTHING = 0.35;
export const MAP_TURN_STEP_DEG = 1;
export const DECL_EVERY_MS = 600000; // the declination is asked again after 10 min

/** [a] in 0 <= a < 360. @param {number} a */
export function norm360(a) {
	const r = a % 360;
	return r < 0 ? r + 360 : r;
}

/** The smallest signed turn from `from` to `to`, -180 < t <= 180. @param {number} from @param {number} to */
export function turnDeg(from, to) {
	const t = norm360(to - from);
	return t > 180 ? t - 360 : t;
}

/** A compass event from Java, or null for anything malformed (never a made-up heading). @param {any} e
 *  @returns {{ azMag: number, acc: number, none: boolean }|null} */
export function compassEventOf(e) {
	if (!e || typeof e !== 'object' || Array.isArray(e))
		return null;
	if (e.none === true)
		return { azMag: NaN, acc: ACC_UNRELIABLE, none: true };
	const a = e.az_mag, acc = e.acc;
	if (typeof a !== 'number' || !Number.isFinite(a) || a < -360 || a > 720)
		return null;
	return { azMag: norm360(a), acc: Number.isInteger(acc) && acc >= 0 && acc <= 3 ? acc : ACC_UNRELIABLE, none: false };
}

/** True azimuth from a magnetic one plus the declination (east positive); unknown stays magnetic.
 *  @param {number} azMag @param {any} decl */
export function trueAzimuth(azMag, decl) {
	if (typeof decl !== 'number' || !Number.isFinite(decl) || Math.abs(decl) > 180)
		return { az: norm360(azMag), trueNorth: false };
	return { az: norm360(azMag + decl), trueNorth: true };
}

/** The shown heading after a new reading: the shorter turn, SMOOTHING of the way. @param {any} shown @param {number} next */
export function compassSmooth(shown, next) {
	if (typeof shown !== 'number' || !Number.isFinite(shown))
		return norm360(next);
	return norm360(shown + SMOOTHING * turnDeg(shown, next));
}

/** One reading into the shown state {heading, trueNorth, low, none} (null = nothing yet). @param {any} shown
 *  @param {{ azMag: number, acc: number, none: boolean }} r @param {any} decl */
export function compassStep(shown, r, decl) {
	if (r.none)
		return { heading: 0, trueNorth: false, low: false, none: true };
	const t = trueAzimuth(r.azMag, decl);
	const h = compassSmooth(shown && !shown.none ? shown.heading : null, t.az);
	return { heading: h, trueNorth: t.trueNorth, low: r.acc <= ACC_LOW, none: false };
}

/** MapLibre's bearing for heading-up: the map's top is the phone's heading (MapLibre's bearing turns the map so that
 *  direction is up, the opposite sign of flutter_map's rotation). @param {number} heading */
export const mapBearingFor = (heading) => {
	const b = norm360(heading);
	return b > 180 ? b - 360 : b;
};

/** Turn the map only for a change of at least a degree. @param {number} current @param {number} wanted */
export const mapTurnDue = (current, wanted) => Math.abs(turnDeg(current, wanted)) >= MAP_TURN_STEP_DEG;

/** Whole degrees for a label, 0..359. @param {number} h */
export const headingWhole = (h) => Math.round(norm360(h)) % 360;

/** Ask Java for the declination now: not while asking, not again within DECL_EVERY_MS, never without a position.
 *  @param {{ asking: boolean, at: number|null }} s @param {any} lat @param {any} lon @param {number} now */
export function declDue(s, lat, lon, now) {
	if (s.asking || (s.at !== null && now - s.at < DECL_EVERY_MS))
		return false;
	return typeof lat === 'number' && Number.isFinite(lat) && typeof lon === 'number' && Number.isFinite(lon);
}

/** The note under a view that turns with the phone. @param {any} c @param {Tr} [t] */
export function compassNote(c, t = EN) {
	if (!c)
		return t('Compass: waiting for the phone\'s sensor.');
	if (c.none)
		return t('This phone has no compass sensor: shown north up.');
	const h = headingWhole(c.heading);
	const s = c.trueNorth
		? t('Turned with the phone: top of the screen {h} degrees from true north.', { h })
		: t('Turned with the phone: top of the screen {h} degrees from magnetic north (true north needs a position).', { h });
	return c.low ? `${s} ${t('The phone reports its compass as inaccurate.')}` : s;
}
