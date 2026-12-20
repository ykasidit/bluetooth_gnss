// Bluetooth GNSS web screen - offline maps (batray_merge phase 7): the one owner of the download state. The app
// downloads and serves; this module keeps what it said (the saved maps, the download shown, the refusal of a second
// one) for both maps: the main screen shows a short line and its saved maps as a base, the full-screen map chooses
// the area and shows the whole panel. Decisions are offline-logic.js offlineStep; this shell only listens and posts.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { on, post } from './bridge.js';
import { offlineState, offlineStep, offlineStyle } from './offline-logic.js';

const st = offlineState();
let style = null; // the saved maps' MapLibre style, null while none can be drawn
const subs = new Set();

function onMsg(o) {
	const what = offlineStep(st, o);
	if (what === null)
		return;
	if (what === 'list')
		style = offlineStyle(st.files, location.origin); // the WebView's asset loader serves /offline/ on this origin
	for (const fn of subs)
		fn(what);
}
on('offline', onMsg);
on('offline_job', onMsg);

/** The state as the app last said it (read only). */
export const offlineNow = () => st;

/** The saved maps' style, or null. */
export const offlineMapStyle = () => style;

/** Every change from now on ('list', 'job', 'already'). Returns the remover. @param {(what: string) => void} fn */
export function onOfflineChange(fn) {
	subs.add(fn);
	return () => subs.delete(fn);
}

/** @param {string} url @param {object} region */
export const offlineGet = (url, region) => post({ k: 'offline_get', url, region });
export const offlineCancel = () => post({ k: 'offline_cancel' });
/** @param {number} id */
export const offlineDelete = (id) => post({ k: 'offline_delete', id });
