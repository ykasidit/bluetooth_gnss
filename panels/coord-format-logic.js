// Lengths and coordinates in the units the person chose (the port of lib/coord_format.dart): one copy for every page
// (the scatter, the alarms, the recording gate, the settings labels). Pure.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

export const M_PER_FOOT = 0.3048;
export const M_PER_US_FOOT = 1200 / 3937;
export const M_PER_INCH = 0.0254;

/** @param {any} v */
export const lenUnitOf = (v) => (['feet', 'ft_in', 'us_ft'].includes(v) ? v : 'metric');
/** A feet unit (feet, feet and inches, US survey feet). @param {string} u */
export const isFeetUnit = (u) => u !== 'metric';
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

