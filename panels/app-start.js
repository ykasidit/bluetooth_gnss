// What the app does once at start, before the first page is drawn (lib/main.dart main()): the corrections switch
// pair, the corrections profiles, the device manager's settings (stored whole or not at all), then the saved connect
// settings follow Settings and the service is told the language and the experimental switches. Each step that fails
// is one trace line and the start goes on. appReady is set when they are done (the main screen's first check waits
// for it). The page error logger is app-log.js, loaded first by index.html.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr } from './bridge.js';
import { ensureProfiles, migrateNtripSwitch } from './ntrip-shell.js';
import { applyManagedConfig } from './settings-transfer.js';
import { followSettings } from './saved-args.js';
import { pushExperimental, pushLang } from './live-push.js';
import { Flag, isAbort } from './sync.js';
import { prefsLoaded } from './prefs.js';
import { clearShareTmp } from './track-files.js';

/** Set once the start steps ran (with the app's settings loaded). */
export const appReady = new Flag(false);

const dlog = (msg) => void callOr('dlog', { msg }, null);

/** A step that failed: one line, the start goes on (a stop is passed up). */
function failed(name, e) {
	if (isAbort(e))
		throw e;
	dlog(`start: ${name} failed: ${e && (e.code || e.name)}`);
}

/** The start steps, in lib/main.dart's order. @param {AbortSignal} signal */
export async function startHooks(signal) {
	if (!prefsLoaded()) { // every step writes or pushes what the settings say: never from defaults (FR1-F7)
		dlog('start: the settings were not read, the start steps did not run');
		return;
	}
	try {
		await migrateNtripSwitch();
	} catch (e) {
		failed('ntrip switch', e);
	}
	try {
		await ensureProfiles();
	} catch (e) {
		failed('ntrip profiles', e);
	}
	try {
		await applyManagedConfig(signal);
	} catch (e) {
		failed('managed configuration', e);
	}
	void clearShareTmp(); // what the last run shared (kept for the app the person picked; never throws)
	followSettings(); // Tasker / tile / widget / boot starts use the settings as they are now (R15-B1)
	void pushLang(signal); // callOr: a failure answers null
	void pushExperimental(signal); // kept by the service for starts with the app closed; logs its own failure
	appReady.set(true);
}
