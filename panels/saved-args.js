// The saved connect settings follow Settings (batray_merge phase 4, WP-P1a; the port of lib/saved_args.dart, R15-B1).
// A Tasker CONNECT, the tile, the widget, a boot start and the web screen's Connect start with what was saved: a
// setting changed since must reach them too. One loop: every stored change pushes into a Channel, the loop gives
// Java the settings' connect args (settings_args) when they differ from the last ones given. No value is logged.
// Other settings pages add their part of the args (the NTRIP profile, the outputs) with addArgsPart().
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr } from './bridge.js';
import { pref, watchPrefs } from './prefs.js';
import { settingsConnectArgsCore } from './settings-logic.js';
import { expAllowed } from './experimental-logic.js';
import { Channel, isAbort } from './sync.js';

/** @type {((get: (k: string) => any) => Record<string, any>)[]} */
const parts = [];
let logDir = null;

/** A part of the connect args another page owns (lib/saved_args.dart: ntripArgs, outputArgs): a pure function of the
 *  stored settings. @param {(get: (k: string) => any) => Record<string, any>} fn */
export function addArgsPart(fn) {
	parts.push(fn);
}

/** The connect args from Settings alone, as Connect sends them (lib/saved_args.dart settingsConnectArgs). */
export function settingsConnectArgs(get, dir) {
	const a = settingsConnectArgsCore(get, dir, expAllowed('usb_radio', get));
	for (const p of parts)
		Object.assign(a, p(get));
	delete a.open_app;
	return a;
}

const changes = new Channel();
let started = false;

async function follow(signal) {
	let sent = null; // the args last given, as JSON (compared only)
	for (;;) {
		await changes.ready({ signal });
		changes.clear(); // several settings stored in one go (a preset, an import) are one push
		if (logDir === null)
			logDir = String(await callOr('get_log_dir', null, '', { signal }) || '');
		const args = settingsConnectArgs(pref, logDir);
		const text = JSON.stringify(args);
		if (text === sent)
			continue;
		const r = await callOr('settings_args', args, null, { signal, ms: 30000 });
		if (r !== null)
			sent = text;
	}
}

async function run(signal) {
	try {
		await follow(signal);
	} catch (e) {
		if (!isAbort(e))
			started = false; // a later change starts it again
	}
}

/** Push once now (settings changed while the app was closed) and after every stored change. Once per page load. */
export function followSettings() {
	if (started)
		return;
	started = true;
	changes.push(1);
	void run(new AbortController().signal);
}

watchPrefs(() => changes.push(1));
