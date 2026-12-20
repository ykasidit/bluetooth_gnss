// The view state for the pages (batray_merge phase 4): app.js hands every view message it draws to feedView(); a page
// (the full-screen map, the scatter) subscribes with onView() and gets the newest at once. The saved offline maps'
// list is kept too (the shell sends it at start and on each change, before a page may be open).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { on } from './bridge.js';

let last = null; // { view, link }
let offline = null; // the shell's last {k:"offline"} message
const subs = new Set();
const offSubs = new Set();

/** app.js: the view it just drew. @param {any} view @param {string} link */
export function feedView(view, link) {
	last = { view, link };
	for (const fn of subs)
		fn(view, link);
}

/** Every view state from now on, the newest one at once. Returns the remover. @param {(view: any, link: string) => void} fn */
export function onView(fn) {
	subs.add(fn);
	if (last)
		fn(last.view, last.link);
	return () => subs.delete(fn);
}

export const lastView = () => last;

/** The saved offline maps' messages, the newest at once. @param {(o: any) => void} fn */
export function onOffline(fn) {
	offSubs.add(fn);
	if (offline)
		fn(offline);
	return () => offSubs.delete(fn);
}

on('offline', (o) => {
	if (typeof o.seq === 'number' && offline && typeof offline.seq === 'number' && o.seq < offline.seq)
		return; // an older list that finished late
	offline = o;
	for (const fn of offSubs)
		fn(o);
});
