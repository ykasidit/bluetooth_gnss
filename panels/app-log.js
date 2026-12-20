// The web screen's own trace lines (lib/app_log.dart, batray_merge phase 4): dlog() sends a line to Java's Log
// ("dlog", tag btgnss_ui, scrubbed there too), and once at load the page's uncaught errors and unhandled rejections
// (masked, a repeat counted), pages opened, the screen hidden / shown and settings changed (personal ones masked) go
// to it. Nothing per event; nothing personal (CLAUDE.md section 5).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr, inApp } from './bridge.js';
import { watchPrefs } from './prefs.js';
import { APP_DEFAULTS } from './settings-tables.js';
import { OTHER_SETTINGS, errorLogText, errorState, settingLogText, webErrorText } from './app-log-logic.js';

const errS = errorState();
const KNOWN = new Set([...Object.keys(APP_DEFAULTS), ...OTHER_SETTINGS]);

/** A line for the trace. Never fails: with no Java side it is dropped. @param {string} msg */
export function dlog(msg) {
	if (inApp())
		void callOr('dlog', { msg }, null);
}

/** A failure on a path that can repeat: in full once, then counted. @param {string} text */
export function logError(text) {
	const t = errorLogText(errS, text);
	if (t !== null)
		dlog(t);
}

// the page's own files: their address is no personal data, the file name and line are what a bug report needs
const own = location.href.replace(/[#?].*$/, '').replace(/[^/]*$/, '');

window.addEventListener('error', (e) => {
	const err = e.error;
	const msg = err && typeof err.message === 'string' ? `${err.name || 'Error'}: ${err.message}` : String(e.message || 'error');
	const where = e.filename ? ` (${e.filename}:${e.lineno}:${e.colno})` : '';
	logError(webErrorText('WEB ERROR', msg + where, err && err.stack, own));
});
window.addEventListener('unhandledrejection', (e) => {
	const r = e.reason;
	const msg = r && typeof r === 'object' && typeof r.message === 'string' ? `${r.name || 'Error'}: ${r.message}` : String(r);
	logError(webErrorText('WEB UNCAUGHT', msg, r && typeof r === 'object' ? r.stack : null, own));
});

const pageOf = (h) => {
	const m = /^#\/([a-z][a-z0-9_]{0,31})/.exec(h);
	return m ? m[1] : 'main';
};
let shown = pageOf(location.hash);
window.addEventListener('hashchange', () => {
	const p = pageOf(location.hash);
	if (p === shown)
		return;
	dlog(`page: web ${shown} -> ${p}`);
	shown = p;
});
document.addEventListener('visibilitychange', () => dlog(`app: web screen ${document.visibilityState}`));
watchPrefs((key, value) => {
	if (KNOWN.has(key) || /^exp_|^ask_gsv_/.test(key))
		dlog(settingLogText(key, value));
});
