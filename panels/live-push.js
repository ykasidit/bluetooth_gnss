// What the screen tells the running service after a setting changed (lib/connect.dart setLiveArgs,
// lib/mock_options.dart mockOptionsChanged, lib/alarm_view.dart pushAlarms, lib/experimental.dart tellServiceExperimental,
// lib/lang_settings.dart tellServiceLang): one place for every page. The args are connect-args-logic.js's. A failure
// is logged by kind only; the next change or Connect sends them again. No value reaches the trace.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { call, callOr } from './bridge.js';
import { pref, prefsLoaded } from './prefs.js';
import { isAbort } from './sync.js';
import { langPrefOf } from './settings-logic.js';
import { alarmArgs, experimentalArgs, liveArgs } from './connect-args-logic.js';

const get = (k) => pref(k, null);
// what is pushed is the person's settings: never the defaults of a page that could not read them (FR1-F7)
const unread = (what) => {
	if (prefsLoaded())
		return false;
	dlog(`${what}: not sent, the settings were not read`);
	return true;
};
const dlog = (msg) => void callOr('dlog', { msg }, null);
/** @type {Set<() => void>} */
const pushed = new Set();

/** fn runs after setLiveArgs went out (the main screen: the session now runs as the settings say). */
export function onLiveArgs(fn) {
	pushed.add(fn);
	return () => pushed.delete(fn);
}

/** setLiveArgs: "Sent to Android" and the test offsets to the running session. An offset Dart's double.parse refuses
 *  sends nothing, as there. @param {AbortSignal} [signal] */
export async function pushLiveArgs(signal) {
	if (unread('setLiveArgs'))
		return;
	let a;
	try {
		a = liveArgs(get);
	} catch {
		dlog('mock options: setLiveArgs failed: FormatException');
		return;
	}
	try {
		await call('setLiveArgs', a, { signal });
	} catch (e) {
		if (isAbort(e))
			throw e;
		dlog(`mock options: setLiveArgs failed: ${e && e.code}`);
		return;
	}
	for (const fn of pushed)
		fn();
	dlog('live settings sent to the service');
}

/** set_alarms; lenUnit: a unit just chosen, before it is stored. @param {any} [lenUnit] @param {AbortSignal} [signal] */
export async function pushAlarms(lenUnit, signal) {
	if (unread('set_alarms'))
		return;
	try {
		await call('set_alarms', alarmArgs((k) => (k === 'len_unit' && lenUnit !== undefined && lenUnit !== null ? lenUnit : get(k))), { signal });
	} catch (e) {
		if (isAbort(e))
			throw e;
		dlog(`set_alarms failed: ${e && e.code}`);
	}
}

/** set_experimental (kept by the service for starts with the app closed). @param {AbortSignal} [signal] */
export async function pushExperimental(signal) {
	if (unread('set_experimental'))
		return;
	try {
		await call('set_experimental', experimentalArgs(get), { signal });
	} catch (e) {
		if (isAbort(e))
			throw e;
		dlog(`set_experimental failed: ${e && e.code}`);
	}
}

/** set_app_lang (the service's notifications follow the language). @param {AbortSignal} [signal] */
export async function pushLang(signal) {
	if (unread('set_app_lang'))
		return;
	const v = get('app_lang');
	await callOr('set_app_lang', { lang: langPrefOf(v) }, null, { signal });
}
