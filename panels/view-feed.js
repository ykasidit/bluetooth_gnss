// The view state for the pages (batray_merge phase 4): app.js hands every view message it draws to feedView(); a page
// (the full-screen map, the scatter) subscribes with onView() and gets the newest at once. The saved offline maps are
// offline-maps.js's.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
let last = null; // { view, link }
const subs = new Set();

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
