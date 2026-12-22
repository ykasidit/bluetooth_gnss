// Pages of the web screen (batray_merge phase 4; the Flutter drawer of lib/home.dart): which page an address names,
// the menu's rows, and what Back does. Pure.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

/** The main screen's sections in the menu (lib/home.dart _sections): [words, the element a tap scrolls to, the section
 *  that must be shown for the row to work; null = always, its icon]. */
export const SECTIONS = Object.freeze([['Status', 'page-main', null, 'speed'], ['Position', 'position', 'position', 'pin_drop'], ['Signal levels', 'hbars', 'sats', 'signal_cellular_alt'],
	['Sky view', 'sats', 'sats', 'radar'], ['Trip', 'tripsec', 'tripsec', 'route'], ['Map', 'mapsec', 'mapsec', 'map'], ['Corrections (NTRIP)', 'corrections', 'corrections', 'cell_tower']]);
/** From this width the menu stands beside the screen (lib/home.dart wideLayoutWidth). */
export const WIDE_PX = 900;
export const MAIN = 'main';

const ID = /^[a-z][a-z0-9_]{0,31}$/;

/** The page and its parameters in an address hash ("#/settings/ntrip?x=1"). Unknown or bad = the main screen.
 *  @param {string} hash @param {readonly string[]} pages the page ids that exist */
export function routeOf(hash, pages) {
	const h = typeof hash === 'string' ? hash : '';
	const m = /^#\/([^?]*)(?:\?(.*))?$/.exec(h);
	if (!m)
		return { page: MAIN, sub: [], params: {} };
	const parts = m[1].split('/').filter((p) => p !== '');
	const page = parts.length && ID.test(parts[0]) && pages.includes(parts[0]) ? parts[0] : MAIN;
	const sub = page === MAIN ? [] : parts.slice(1).filter((p) => ID.test(p));
	const params = {};
	if (m[2])
		for (const kv of m[2].split('&')) {
			const i = kv.indexOf('=');
			const k = i < 0 ? kv : kv.slice(0, i);
			if (!ID.test(k))
				continue;
			let v = i < 0 ? '' : kv.slice(i + 1);
			try {
				v = decodeURIComponent(v.replace(/\+/g, ' '));
			} catch {
				continue; // not UTF-8: left out
			}
			params[k] = v;
		}
	return { page, sub, params };
}

/** The address of a page. @param {string} page @param {readonly string[]} [sub] @param {Record<string,string>} [params] */
export function hashOf(page, sub = [], params = {}) {
	if (page === MAIN)
		return '#/';
	let h = '#/' + [page, ...sub].join('/');
	const q = Object.keys(params).filter((k) => ID.test(k)).map((k) => k + '=' + encodeURIComponent(params[k]));
	if (q.length)
		h += '?' + q.join('&');
	return h;
}

/** Android's Back (the shell asks before it closes the app): close the open menu or dialog first, then a pushed page
 *  goes back, the main screen lets the app close. @param {{ menuOpen: boolean, dialogOpen: boolean, page: string,
 *  depth: number }} s depth = pages pushed in this run */
export function backAction(s) {
	if (s.dialogOpen)
		return 'close_dialog';
	if (s.menuOpen)
		return 'close_menu';
	if (s.page !== MAIN)
		return s.depth > 0 ? 'history_back' : 'go_main';
	return 'leave';
}
