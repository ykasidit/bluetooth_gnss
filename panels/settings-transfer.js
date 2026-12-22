// Settings export / import as a file, from an https link and from the device manager (WP19, WP20; the shell around
// settings-file-logic.js, the port of lib/settings_transfer.dart and lib/settings_link.dart). The trace gets counts and
// setting names only, never a value, the file's name or the link.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { CallError, call, callOr } from './bridge.js';
import { langName, tr } from './lang.js';
import { pref, setPref, storedPref } from './prefs.js';
import { isAbort, select, sleep, deadline } from './sync.js';
import { dialog, el, notice } from './ui.js';
import { clearShareTmp } from './track-files.js';
import {
	ACTIVE_KEY, CHANGES_SHOWN_MAX, RISKY, RISKY_IMPORT_TEXT, SETTINGS_FETCH_MS, SETTINGS_FILE_MAX_BYTES, SETTINGS_REDIRECTS_MAX,
	expLeftOutText, fetchFailText, importCountText, managedCheck, managedLogText, ntripSwitchFix, privateChangedText,
	profileFixes, settingsChanges, settingsExport, settingsExportText, settingsFileName, settingsImport, settingsUrlError,
	settingsUrlOf, utf8Len,
} from './settings-file-logic.js';
import { settingLabel, settingValueShown } from './settings-labels-logic.js';
import { pushesFor } from './connect-args-logic.js';
import { pushAlarms, pushExperimental, pushLang, pushLiveArgs } from './live-push.js';

export { pushLiveArgs };

/** A line in the trace (Java's Log, through the scrubber); never throws, never awaited by the caller.
 *  @param {string} msg */
export function dlog(msg) {
	void callOr('dlog', { msg }, null);
}

const PICK_MS = 30 * 60 * 1000; // a picker waits for the person
const SHARE_MS = 30 * 60 * 1000; // the share sheet too

/** Store checked values, keep the corrections profile and the NTRIP switch pair in step, and tell Java what Settings
 *  tells it at each change (R13-B1): setLiveArgs, set_alarms, set_experimental, set_app_lang.
 *  @param {Record<string, any>} values */
/** Store k, keeping what it was before (stored value, or null = not stored) the first time this import writes it. */
async function putTracked(before, k, v) {
	if (!before.has(k))
		before.set(k, storedPref(k));
	await setPref(k, v);
}

export async function storeSettings(values) {
	const activeBefore = pref(ACTIVE_KEY, null);
	// all or nothing (review P46): a write Java refuses puts back every key this import already stored, then throws
	const before = new Map();
	try {
		for (const [k, v] of Object.entries(values))
			await putTracked(before, k, v);
		for (const [k, v] of Object.entries(profileFixes(values, (x) => pref(x, null), activeBefore)))
			await putTracked(before, k, v);
		for (const [k, v] of Object.entries(ntripSwitchFix(values)))
			await putTracked(before, k, v);
	} catch (e) {
		let back = 0;
		for (const [k, v] of [...before].reverse()) {
			try {
				await setPref(k, v);
				back++;
			} catch {
				// still the import's value: counted in the line below
			}
		}
		dlog(`settings: storing refused (${e && (e.code || e.name)}), ${back} of ${before.size} put back`);
		throw e;
	}
	// what is stored is told to the service whatever becomes of the page: a new language draws it again, which ends its
	// signal in the middle of this (each call has its own time limit)
	const told = new AbortController().signal;
	const p = pushesFor(Object.keys(values));
	if (p.live)
		await pushLiveArgs(told);
	if (p.exp)
		await pushExperimental(told);
	if (p.alarms)
		await pushAlarms(undefined, told);
	if (p.lang)
		await pushLang(told);
}

const shown = (k, v) => settingValueShown(k, v, (x) => pref(x, null), tr, langName);

/** A checked settings file (picked or from a link): its problems, or what would change and a confirmation; stored
 *  only after it. source goes to the trace ("file" / "link"). */
export async function offerSettings(r, source, signal) {
	if (!r.ok) {
		dlog(`settings: ${source} refused, ${r.refused.length} problems`);
		await dialog(tr('Settings not imported'), [el('p', null, tr('Nothing was changed. The file has these problems:')),
			...r.refused.map((x) => el('p', { class: 'dim', 'data-problem': x.key }, `${x.key}: ${tr(x.why, x.args)}`))],
		[[null, tr('Close'), { main: true }]], { signal });
		return false;
	}
	const changes = settingsChanges(r, (k) => pref(k, null));
	const privateChanged = changes.filter((c) => c.priv).length;
	// the changes that ask on their own in Settings come first and are never cut (R12-B3)
	const risky = changes.filter((c) => RISKY.has(c.key)).length;
	const max = Math.max(risky, CHANGES_SHOWN_MAX);
	const body = [
		el('p', null, importCountText(Object.keys(r.values).length, r.privateCount, tr)),
		el('p', null, changes.length ? tr('These would change ({n}):', { n: changes.length }) : tr('Nothing would change: this phone has the same values.')),
		risky > 0 ? el('p', { class: 'err', id: 'import_risky' }, tr(RISKY_IMPORT_TEXT)) : null,
		...changes.slice(0, max).map((c) => el('p', { class: 'dim', 'data-change': c.key }, c.priv
			? `${settingLabel(c.key, tr)}: ${tr('(private value, not shown)')}`
			: `${settingLabel(c.key, tr)}: ${shown(c.key, pref(c.key, null))} -> ${shown(c.key, r.values[c.key])}`)),
		changes.length > max ? el('p', null, tr('... and {n} more.', { n: changes.length - max })) : null,
		r.expLeftOut.length ? el('p', { id: 'import_exp_left_out' }, expLeftOutText(r.expLeftOut.length, tr)) : null,
		privateChanged > 0 ? el('p', { class: 'err' }, privateChangedText(privateChanged, tr)) : null,
		el('p', null, tr('Settings about the connection apply from the next connection.')),
	];
	const ok = await dialog(tr('Import these settings?'), body, [[false, tr('Cancel')], [true, tr('Import'), { main: true }]], { signal });
	if (ok !== true || signal.aborted)
		return false;
	try {
		await storeSettings(r.values);
	} catch (e) {
		if (isAbort(e))
			throw e;
		notice(tr('The settings could not be stored. Nothing was changed.'), 6000);
		return false;
	}
	dlog(`settings: imported ${Object.keys(r.values).length} settings from a ${source} (${r.privateCount} private, ${changes.length} changed, ${r.expLeftOut.length} experimental switches left off)`);
	notice(tr('Settings imported.'), 6000);
	return true;
}

function b64(text) {
	const bytes = new TextEncoder().encode(text);
	let s = '';
	for (let i = 0; i < bytes.length; i += 0x8000)
		s += String.fromCharCode(...bytes.subarray(i, i + 0x8000));
	return btoa(s);
}

/** Export: asks whether to include private settings (with the warning), then shares the file. */
export async function exportSettings(signal) {
	const box = el('input', { type: 'checkbox', id: 'export_private' });
	const warn = el('p', { class: 'err', hidden: true }, tr('Anyone who gets this file can read these, the passwords included. Keep it to yourself.'));
	box.addEventListener('change', () => {
		warn.hidden = !box.checked;
	});
	const go = await dialog(tr('Export settings'), [
		el('p', null, tr("Makes a JSON file with this app's settings, to keep or to import on another phone.")),
		el('div', { class: 'row' }, box, el('label', { for: 'export_private', class: 'grow' }, el('div', { class: 'rt' }, tr('Include private settings')),
			el('div', { class: 'rs' }, tr("Caster logins and passwords, hosts, the receiver's address, typed positions, stored points and your own map address.")))),
		warn,
	], [[null, tr('Cancel')], ['go', tr('Export'), { main: true }]], { signal });
	if (go !== 'go' || signal.aborted)
		return;
	const priv = box.checked;
	const info = await callOr('app_info', null, null, { signal });
	const version = info && typeof info.version === 'string' ? info.version : '';
	const get = (k) => pref(k, null);
	const text = settingsExportText(get, { priv, appVersion: version });
	const n = Object.keys(settingsExport(get, { priv }).settings).length;
	const name = settingsFileName(new Date());
	try {
		await clearShareTmp(); // the last share's file; this one stays for the app the person picks
		await call('file_write', { dir: 'share_tmp', name, b64: b64(text), append: false }, { signal });
		dlog(`settings: exported ${n} settings (private ${priv ? 'included' : 'left out'})`);
		await call('share_file', { dir: 'share_tmp', name, mime: 'application/json', subject: 'Bluetooth GNSS settings' }, { ms: SHARE_MS, signal });
	} catch (e) {
		if (isAbort(e))
			return;
		dlog(`settings: export failed (${e && e.code || 'error'})`);
		notice(tr('Could not export the settings.'), 6000);
		void clearShareTmp(); // not handed to an app
	}
}

/** Import: the person picks a file; it is checked whole, shown, and stored after a confirmation. */
export async function importSettings(signal) {
	const r = await callOr('pick_settings_file', null, null, { ms: PICK_MS, signal });
	if (signal.aborted || !r || typeof r !== 'object')
		return; // cancelled
	if (typeof r.text !== 'string') {
		dlog(`settings: import file not read (${typeof r.error === 'string' ? r.error : '?'})`);
		notice(r.error === 'too_big' ? tr('Not imported: the file is larger than 1 MB.') : tr('Not imported: the file could not be read.'), 6000);
		return;
	}
	await offerSettings(settingsImport(r.text), 'file', signal);
}

// ---- the file from a link

/** The page's own fetch (the WebView's network): https only, the final address checked (the browser follows
 *  redirects itself and refuses https -> http as mixed content), status 200, at most 1 MB, strict UTF-8, within the
 *  deadline. Returns { text } or { fail, code }. */
async function pageFetch(url, signal, dl) {
	const ac = new AbortController();
	const stop = () => ac.abort();
	signal.addEventListener('abort', stop, { once: true });
	try {
		const got = await select(signal, {
			r: () => fetch(url, { signal: ac.signal, redirect: 'follow', credentials: 'omit', cache: 'no-store', headers: { accept: 'application/json, text/plain, */*' } }),
			t: (s) => sleep(dl.left(), s),
		});
		if (got.key === 't')
			return { fail: 'timeout' };
		const resp = /** @type {Response} */ (got.value);
		if (resp.redirected && settingsUrlError(resp.url) !== null)
			return { fail: 'redirect to non-https' };
		if (resp.status !== 200)
			return { fail: 'http', code: resp.status };
		const len = Number(resp.headers.get('content-length'));
		if (Number.isFinite(len) && len > SETTINGS_FILE_MAX_BYTES)
			return { fail: 'too big' };
		if (!resp.body)
			return { fail: 'network' };
		const reader = resp.body.getReader();
		const parts = [];
		let total = 0;
		for (;;) {
			const c = await select(signal, { r: () => reader.read(), t: (s) => sleep(dl.left(), s) });
			if (c.key === 't')
				return { fail: 'timeout' };
			const { done, value } = /** @type {ReadableStreamReadResult<Uint8Array>} */ (c.value);
			if (done)
				break;
			total += value.length;
			if (total > SETTINGS_FILE_MAX_BYTES)
				return { fail: 'too big' };
			parts.push(value);
		}
		const all = new Uint8Array(total);
		let o = 0;
		for (const p of parts) {
			all.set(p, o);
			o += p.length;
		}
		try {
			return { text: new TextDecoder('utf-8', { fatal: true }).decode(all) };
		} catch {
			return { fail: 'not utf-8' };
		}
	} catch (e) {
		if (isAbort(e) && signal.aborted)
			throw e;
		return { fail: 'network', detail: e && e.name };
	} finally {
		signal.removeEventListener('abort', stop);
		ac.abort();
	}
}

/** GET the link: Java's settings_fetch when the shell has it (no CORS limit, every redirect hop checked), else the
 *  page's own fetch. Returns { text } or { fail, code }. */
export async function fetchSettingsText(url, signal) {
	const dl = deadline(SETTINGS_FETCH_MS);
	try {
		const r = await call('settings_fetch', { url, max_bytes: SETTINGS_FILE_MAX_BYTES, timeout_ms: SETTINGS_FETCH_MS, redirects_max: SETTINGS_REDIRECTS_MAX },
			{ ms: SETTINGS_FETCH_MS + 5000, signal });
		if (r && typeof r.text === 'string')
			return { text: r.text };
		return { fail: r && typeof r.error === 'string' ? r.error : 'network', code: r && r.code };
	} catch (e) {
		if (isAbort(e))
			throw e;
		if (!(e instanceof CallError) || (e.code !== 'not_implemented' && e.code !== 'no_bridge'))
			return { fail: e instanceof CallError && e.code === 'timeout' ? 'timeout' : 'network' };
	}
	return pageFetch(url, signal, dl);
}

/** The link dialog: asks again with the reason until the link is one to load, or the person cancels. */
async function askLink(signal) {
	let text = '';
	let why = null;
	for (;;) {
		const inp = el('input', { id: 'settings_link_field', type: 'url', inputmode: 'url', autocomplete: 'off', spellcheck: 'false', placeholder: 'https://' });
		inp.value = text;
		const body = [el('p', null, tr('A settings file exported by this app, at an https link (for example from your organisation). It is checked whole and shown before anything changes.')),
			inp, why ? el('div', { class: 'err', role: 'alert', id: 'settings_link_error' }, tr(why)) : null];
		const v = await dialog(tr('Load settings from a link'), body, [[null, tr('Cancel')], ['go', tr('Load'), { main: true }]], { signal });
		if (v !== 'go' || signal.aborted)
			return null;
		text = inp.value;
		why = settingsUrlError(text);
		if (!why)
			return settingsUrlOf(text);
	}
}

/** Settings > Settings file > "Load from a link": the link, the fetch (Cancel), then the file's check and the
 *  confirmation that names what changes. fetcher is for tests. */
export async function loadSettingsFromLink(signal, fetcher = fetchSettingsText) {
	const url = await askLink(signal);
	if (!url || signal.aborted)
		return;
	const r = await select(signal, {
		d: (s) => dialog(tr('Loading settings'), [el('progress', { id: 'settings_link_progress' }), el('p', null, tr('Nothing changes until you have seen what the file holds.'))],
			[[null, tr('Cancel')]], { signal: s }),
		f: (s) => fetcher(url, s),
	});
	if (r.key === 'd') {
		void callOr('settings_fetch_cancel', null, null);
		dlog('settings: link not loaded (cancelled)');
		return;
	}
	if (signal.aborted)
		return;
	const got = r.value;
	if (typeof got.text !== 'string') {
		dlog(`settings: link not loaded (${got.fail === 'http' ? `http ${got.code}` : got.fail})`);
		const [why, args] = fetchFailText(got.fail, got.code);
		notice(tr(why, args), 10000);
		return;
	}
	dlog(`settings: link loaded (${utf8Len(got.text)} bytes)`);
	await offerSettings(settingsImport(got.text), 'link', signal);
}

// ---- the device manager

/** Settings the device manager set at this start (names), once applyManagedConfig ran in this page load. */
export const managedSet = [];
let managedApplied = false;

/** At start (the Flutter screen's applyManagedConfig): the device manager's configuration, stored whole or not at
 *  all. For the shell's start, once per process; a Settings page only reads it (managedNames). */
export async function applyManagedConfig(signal) {
	let r;
	try {
		r = await call('managed_config', null, { signal });
	} catch (e) {
		if (isAbort(e))
			throw e;
		dlog(`settings: device manager configuration not read (${e && e.code})`);
		return null;
	}
	managedApplied = true;
	if (!r || typeof r !== 'object' || !Object.keys(r).length)
		return null;
	const read = managedCheck(r);
	dlog(managedLogText(read));
	if (!read.ok)
		return read;
	await storeSettings(read.values);
	managedSet.splice(0, managedSet.length, ...Object.keys(read.values).sort());
	return read;
}

/** What the device manager sets (names, sorted): from this load's applyManagedConfig, else read and checked again
 *  (Flutter's start applied it), never stored here. */
export async function managedNames(signal) {
	if (managedApplied)
		return [...managedSet];
	const r = await callOr('managed_config', null, null, { signal });
	if (!r || typeof r !== 'object')
		return [];
	const read = managedCheck(r);
	return read.ok ? Object.keys(read.values).sort() : [];
}

/** The Settings page's line about it ("" when none). @param {string[]} names */
export const managedText = (names) => (names.length
	? tr("Your organisation's device manager set {n} settings at this start: {keys}. A change made here lasts until the app starts again.", { n: names.length, keys: names.map((k) => settingLabel(k, tr)).join(', ') })
	: '');

