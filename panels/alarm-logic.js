// Alarms (batray_merge phase 4, WP-P1a; the port of lib/alarm_logic.dart): the settings sent to the service (Java
// alarm_rules reads them), the presets, and the active-alarm words from the service's alarm_status. The service decides
// every alarm in its 1 s watch loop. Texts through the caller's tr. Pure.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { feetInchesText, intOf, isFeetUnit, lenPerMetre, lenSym, lenUnitOf } from './settings-logic.js';

export const NOFIX_SECS = [0, 5, 10, 30, 60, 120];
export const RTK_NOTFIXED_SECS = [0, 30, 60, 120, 300, 600];
export const NTRIP_DOWN_SECS = [0, 10, 30, 60, 120, 300];
export const CORR_AGE_SECS = [0, 5, 10, 30, 60];
export const ACC_CMS = [0, 2, 5, 10, 30, 50, 100, 200, 500, 1000];
export const PDOPS = [0, 2, 3, 4, 6, 10];
export const SATS_MIN = [0, 4, 5, 6, 8, 10, 12];

export const ALARM_DEFAULTS = {
	alarm_link: false, alarm_nofix_s: 0, alarm_rtk_lost: false, alarm_rtk_notfixed_s: 0, alarm_ntrip_down_s: 0,
	alarm_corr_age_s: 0, alarm_acc_cm: 0, alarm_pdop: 0, alarm_sats_min: 0,
	alarm_sound: true, alarm_vibrate: true, alarm_notify: true, alarm_repeat: false,
};
export const ALARM_KEYS = Object.keys(ALARM_DEFAULTS);

const pick = (v, offered) => {
	const n = intOf(v);
	return n !== null && offered.includes(n) ? n : 0;
};
const on = (v, d) => (typeof v === 'boolean' ? v : d);

/** The args for connect and set_alarms (Java alarm_rules.from_args); anything not offered is off.
 *  @param {(k: string) => any} get */
export function alarmArgs(get) {
	const u = lenUnitOf(get('len_unit'));
	return {
		alarm_link: on(get('alarm_link'), false),
		alarm_nofix_s: pick(get('alarm_nofix_s'), NOFIX_SECS),
		alarm_rtk_lost: on(get('alarm_rtk_lost'), false),
		alarm_rtk_notfixed_s: pick(get('alarm_rtk_notfixed_s'), RTK_NOTFIXED_SECS),
		alarm_ntrip_down_s: pick(get('alarm_ntrip_down_s'), NTRIP_DOWN_SECS),
		alarm_corr_age_s: pick(get('alarm_corr_age_s'), CORR_AGE_SECS),
		alarm_acc_m: pick(get('alarm_acc_cm'), ACC_CMS) / 100,
		alarm_pdop: pick(get('alarm_pdop'), PDOPS),
		alarm_sats_min: pick(get('alarm_sats_min'), SATS_MIN),
		alarm_sound: on(get('alarm_sound'), true),
		alarm_vibrate: on(get('alarm_vibrate'), true),
		alarm_notify: on(get('alarm_notify'), true),
		alarm_repeat: on(get('alarm_repeat'), false),
		alarm_feet: isFeetUnit(u),
		alarm_len_unit: u,
	};
}

const NOT_RULES = new Set(['alarm_sound', 'alarm_vibrate', 'alarm_notify', 'alarm_repeat', 'alarm_feet', 'alarm_len_unit']);

/** How many alarms are on. */
export function alarmsOn(args) {
	let n = 0;
	for (const [k, v] of Object.entries(args))
		if (!NOT_RULES.has(k) && (v === true || typeof v === 'number' && v > 0))
			n++;
	return n;
}

/** The summary line at the top of Settings > Alarms. */
export const alarmsOnText = (tr, n) => (n === 0 ? tr('No alarm is on.') : n === 1 ? tr('{n} alarm is on.', { n }) : tr('{n} alarms are on.', { n }));

const ALL_OFF = { alarm_link: false, alarm_nofix_s: 0, alarm_rtk_lost: false, alarm_rtk_notfixed_s: 0, alarm_ntrip_down_s: 0, alarm_corr_age_s: 0, alarm_acc_cm: 0, alarm_pdop: 0, alarm_sats_min: 0 };

/** The presets with their details in the length unit (R14-A12). @returns {{ id: string, label: string, detail: string,
 *  values: Record<string, any> }[]} */
export function alarmPresetsFor(tr, u = 'metric') {
	return [
		{ id: 'nav', label: tr('Navigation'), detail: tr('Receiver link lost only'), values: { ...ALL_OFF, alarm_link: true } },
		{ id: 'submetre', label: tr('Sub-metre'), detail: tr('Link lost, no position for 10 s, accuracy worse than {acc}, PDOP above 4, fewer than 6 satellites', { acc: accLabel(tr, 100, u) }),
			values: { ...ALL_OFF, alarm_link: true, alarm_nofix_s: 10, alarm_acc_cm: 100, alarm_pdop: 4, alarm_sats_min: 6 } },
		{ id: 'rtk', label: 'RTK', detail: tr('Link lost, no position for 10 s, RTK fixed lost, corrections down for 30 s or older than 10 s, accuracy worse than {acc}', { acc: accLabel(tr, 5, u) }),
			values: { ...ALL_OFF, alarm_link: true, alarm_nofix_s: 10, alarm_rtk_lost: true, alarm_ntrip_down_s: 30, alarm_corr_age_s: 10, alarm_acc_cm: 5 } },
		{ id: 'off', label: tr('All off'), detail: tr('No alarms'), values: ALL_OFF },
	];
}

const id = (s) => s;
/** The preset the settings match now, or null (changed by hand). */
export function presetMatching(get) {
	const a = alarmArgs(get);
	for (const p of alarmPresetsFor(id)) {
		const b = alarmArgs((k) => (Object.prototype.hasOwnProperty.call(p.values, k) ? p.values[k] : get(k)));
		if (Object.keys(a).every((k) => NOT_RULES.has(k) || a[k] === b[k]))
			return p.id;
	}
	return null;
}

export const secsLabel = (tr, s) => (s === 0 ? tr('Off') : (s >= 60 && s % 60 === 0 ? `${s / 60} min` : `${s} s`));

/** A centimetre threshold in the length unit ("5 cm", "1 m", "0.16 ft"). */
export function accLabel(tr, cm, u = 'metric') {
	if (cm === 0)
		return tr('Off');
	if (u === 'ft_in')
		return feetInchesText(cm / 100, 2);
	if (isFeetUnit(u)) {
		const ft = cm / 100 * lenPerMetre(u);
		return `${ft < 1 ? ft.toFixed(2) : ft.toFixed(1)} ${lenSym(u)}`;
	}
	return cm < 100 ? `${cm} cm` : `${cm / 100} m`;
}

export const countLabel = (tr, n) => (n === 0 ? tr('Off') : `${n}`);

/** alarm_status's answer; anything malformed is skipped, never thrown. */
export function parseAlarmStatus(m) {
	if (!m || typeof m !== 'object' || Array.isArray(m))
		return { active: [], silenced: false };
	const out = [];
	if (Array.isArray(m.active))
		for (const e of m.active.slice(0, 16)) {
			if (!e || typeof e !== 'object')
				continue;
			if (typeof e.id !== 'string' || typeof e.text !== 'string' || !Number.isInteger(e.since_ms))
				continue;
			out.push({ id: e.id, text: e.text, sinceMs: e.since_ms, flaps: Number.isInteger(e.flaps) ? e.flaps : 0, flapping: e.flapping === true });
		}
	return { active: out, silenced: m.silenced === true && out.length > 0 };
}

/** "since 14:03:10 (2 min 5 s)" in the time reference ("utc" / "local"). */
export function sinceText(tr, sinceMs, nowMs, r) {
	const t = new Date(sinceMs);
	const utc = r !== 'local';
	const two = (x) => String(x).padStart(2, '0');
	const s = Math.max(0, Math.round((nowMs - sinceMs) / 1000));
	const dur = s < 60 ? `${s} s` : s < 3600 ? tr('{s} min {s2} s', { s: Math.floor(s / 60), s2: s % 60 }) : `${Math.floor(s / 3600)} h ${Math.floor(s % 3600 / 60)} min`;
	return tr('since {hour}:{minute}:{second}{UTC} ({dur})', {
		hour: two(utc ? t.getUTCHours() : t.getHours()), minute: two(utc ? t.getUTCMinutes() : t.getMinutes()),
		second: two(utc ? t.getUTCSeconds() : t.getSeconds()), UTC: utc ? ' UTC' : '', dur,
	});
}

export function alarmDetail(tr, a, nowMs, r) {
	const since = sinceText(tr, a.sinceMs, nowMs, r);
	return a.flapping ? tr('{since}, comes and goes ({flaps} times)', { since, flaps: a.flaps }) : since;
}
