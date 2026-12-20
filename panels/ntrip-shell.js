// Corrections profiles in the stored settings (batray_merge phase 4, WP-P1b; the shell half of lib/ntrip_settings.dart):
// first-start migration, saving the edits into the active profile, switching profiles, and the import question for an
// ntrip:// link. The decisions are ntrip-logic.js; this file stores what they decide.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { lang, tr } from './lang.js';
import { addProfile, importLines, PROFILES_MAX, ensurePlan, ntripSwitchPlan, parseNtripUrl, saveActivePlan, writePlan } from './ntrip-logic.js';
import { pref, setPref } from './prefs.js';
import { dialog, el, notice } from './ui.js';

/** The stored value or the app's default (Dart's PrefService.get). @param {string} k */
export const get = (k) => pref(k, null);

const switched = new Set();
/** Called after another profile became the active one (an import, New, Copy, Delete, Change): fields read their
 *  prefs again. @param {() => void} fn */
export function onProfileSwitch(fn) {
	switched.add(fn);
	return () => switched.delete(fn);
}

/** Store a plan's prefs in its order (flat values first, the list last). @param {Record<string, any>} plan */
export async function storePlan(plan) {
	for (const [k, v] of Object.entries(plan))
		await setPref(k, v);
}

/** The corrections switch pair, once (lib/main.dart migrateNtripSwitch; ntrip-logic ntripSwitchPlan). */
export async function migrateNtripSwitch() {
	const plan = ntripSwitchPlan(get);
	if (plan)
		await storePlan(plan);
}

/** Profiles on first start (ntrip-logic ensurePlan); once only. */
export async function ensureProfiles() {
	const plan = ensurePlan(get);
	if (plan)
		await storePlan(plan);
}

/** The edits made in Settings (flat prefs) written into the active profile; the saved list. */
export async function saveActive() {
	const { prefs, list } = saveActivePlan(get);
	await storePlan(prefs);
	return list;
}

/** Make x the active profile of list l. */
export async function activate(l, x) {
	await storePlan(writePlan(l, x));
	for (const fn of switched)
		fn();
}

/** Asks before a link becomes a profile: what it holds first (the password only as "included"). True when added.
 *  @param {string} link @param {{ signal: AbortSignal }} opts */
export async function confirmImport(link, { signal }) {
	const x = parseNtripUrl(link);
	if (x === null) {
		notice(tr('Not a corrections link (ntrip://... or tcp://...)'));
		return false;
	}
	const body = importLines(x, lang()).map((l) => el('p', { class: l === '' ? 'gap' : null }, l));
	const ok = await dialog(tr('Add this corrections profile?'), body, [[false, tr('Cancel')], [true, tr('Add'), { main: true }]], { signal });
	if (ok !== true || signal.aborted)
		return false;
	const l = await saveActive();
	const r = addProfile(l, x);
	if (r === null) {
		notice(tr('At most {profilesMax} profiles', { profilesMax: PROFILES_MAX }));
		return false;
	}
	await activate(r.list, r.profile);
	notice(tr('Profile added'));
	return true;
}
