// The app's settings for the web pages (batray_merge phase 4): the same stored keys as the Flutter screen (Android's
// FlutterSharedPreferences, "flutter.pref_" + key, read and written by the Java shell: prefs_all / prefs_set). One
// cache per page load; a change goes to Java first and the cache follows its answer, so the page never shows a value
// that was not stored. Listeners get (key, value) after every stored change, also changes made by Java (settings
// channel).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { CallError, call, listen } from './bridge.js';
import { APP_DEFAULTS } from './settings-tables.js';

const cache = new Map();
const watchers = new Set();
let loaded = false;
// the settings event Java sends back for this page's own prefs_set: key -> the values stored and not yet echoed
// (watchers hear a stored change once, from setPref)
const echoes = new Map();
const valueKey = (v) => JSON.stringify(v === undefined ? null : v);

const own = (o, k) => Object.prototype.hasOwnProperty.call(o, k);

/** Read every stored setting once (the page's start); later reads are from the cache. */
export async function loadPrefs(opts) {
	const all = await call('prefs_all', null, opts);
	cache.clear();
	if (all && typeof all === 'object')
		for (const k of Object.keys(all))
			cache.set(k, all[k]);
	loaded = true;
}

export const prefsLoaded = () => loaded;

/** The stored value, else the app's default, else `fallback`. @param {string} key @param {any} [fallback] */
export function pref(key, fallback = null) {
	if (cache.has(key))
		return cache.get(key);
	if (own(APP_DEFAULTS, key))
		return APP_DEFAULTS[key];
	return fallback;
}

/** The stored value, or null when the key is not stored (the default applies): what setPref puts back. @param {string} key */
export function storedPref(key) {
	return cache.has(key) ? cache.get(key) : null;
}

/** Store a setting (null removes it: the default applies again). Throws CallError when Java refused it.
 *  @param {string} key @param {boolean|number|string|null} value */
export async function setPref(key, value) {
	if (!loaded) // a start that could not read the settings writes nothing over them (FR1-F7)
		throw new CallError('not_loaded', 'the settings were not read');
	const k = valueKey(value);
	const list = echoes.get(key) || [];
	list.push(k);
	echoes.set(key, list.slice(-8)); // bounded: Java may not echo every write
	try {
		await call('prefs_set', { key, value });
	} catch (e) {
		dropEcho(key, k);
		throw e;
	}
	if (value === null)
		cache.delete(key);
	else
		cache.set(key, value);
	for (const fn of watchers)
		fn(key, value);
}

/** @param {(key: string, value: any) => void} fn */
export function watchPrefs(fn) {
	watchers.add(fn);
	return () => watchers.delete(fn);
}

/** Forget one expected echo; true when there was one. @param {string} key @param {string} k */
function dropEcho(key, k) {
	const list = echoes.get(key);
	const i = list ? list.indexOf(k) : -1;
	if (i < 0)
		return false;
	list.splice(i, 1);
	if (list.length === 0)
		echoes.delete(key);
	return true;
}

// a change Java made (an import, managed configuration, the service): the cache follows. The echo of this page's own
// setPref is dropped: setPref tells the watchers itself
listen('settings', (d) => {
	if (!d || typeof d !== 'object' || typeof d.key !== 'string')
		return;
	if (dropEcho(d.key, valueKey(d.value)))
		return;
	if (d.value === null || d.value === undefined)
		cache.delete(d.key);
	else
		cache.set(d.key, d.value);
	for (const fn of watchers)
		fn(d.key, d.value ?? null);
});
