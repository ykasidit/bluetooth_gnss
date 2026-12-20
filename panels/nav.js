// The web screen's pages and menu (batray_merge phase 4; lib/home.dart's drawer): the main screen is the sections in
// index.html (#page-main); every other page is a module in pages/ mounted into #page when its address is opened and
// unmounted (its signal aborted) when left. Android's Back comes as {k:"back"} and is answered {k:"back_done",
// leave} (router-logic.js backAction). The page is mounted again when the language changes.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { on, post, inApp } from './bridge.js';
import { applyLang, onLang, tr } from './lang.js';
import { loadPrefs, watchPrefs } from './prefs.js';
import { applyLook } from './look.js';
import { appReady, startHooks } from './app-start.js';
import { MAIN, backAction, hashOf, routeOf } from './router-logic.js';
import { PAGES } from './pages/registry.js';
import { closeTopDialog, el, isDialogOpen } from './ui.js';

const $ = (id) => document.getElementById(id);
const ids = PAGES.map((p) => p.id);
let current = null; // { page, ac }
let depth = 0; // pages pushed in this run (Back goes back while > 0)
let menuOpen = false;

function setMenu(open) {
	menuOpen = open;
	$('menu').hidden = !open;
	$('menubtn').setAttribute('aria-expanded', String(open));
	if (open)
		/** @type {HTMLElement} */ ($('menu').querySelector('a,button')).focus();
}

/** A page in the menu now: its visible() says so (Septentrio only while its experimental switch is on, lib/home.dart).
 *  Opened by its address while not, the page itself says it is turned off and offers nothing (lib/septentrio_view.dart). */
const shownNow = (p) => typeof p.visible !== 'function' || p.visible() === true;
let menuKey = '';

function buildMenu() {
	const m = $('menu');
	const rows = PAGES.filter((x) => x.menu !== null && x.menu !== undefined && shownNow(x)).sort((a, b) => a.menu - b.menu);
	menuKey = rows.map((p) => p.id).join(',');
	m.replaceChildren();
	const list = el('nav', { 'aria-label': tr('Menu') });
	list.append(el('a', { href: hashOf(MAIN), onclick: () => setMenu(false) }, tr('Main screen')));
	for (const p of rows)
		list.append(el('a', { href: hashOf(p.id), onclick: () => setMenu(false), 'data-page': p.id }, tr(p.title)));
	m.append(list);
}

// a stored change can show or hide a page (an experimental switch): the menu follows, built again only on a change
watchPrefs(() => {
	const now = PAGES.filter((x) => x.menu !== null && x.menu !== undefined && shownNow(x)).map((p) => p.id).join(',');
	if (now !== menuKey)
		buildMenu();
});

async function show() {
	const r = routeOf(location.hash, ids);
	if (current) {
		current.ac.abort();
		current = null;
	}
	const main = r.page === MAIN;
	$('page-main').hidden = !main;
	const host = $('page');
	host.hidden = main;
	host.replaceChildren();
	if (main) {
		document.title = 'Bluetooth GNSS';
		return;
	}
	const p = PAGES.find((x) => x.id === r.page);
	const ac = new AbortController();
	current = { page: p, ac };
	document.title = tr(p.title) + ' - Bluetooth GNSS';
	const root = el('main', { class: 'page', 'aria-label': tr(p.title) });
	host.append(el('div', { class: 'pagebar' }, el('button', { type: 'button', class: 'back', 'aria-label': tr('Back'), onclick: () => goBack() }, '<'), el('h1', null, tr(p.title))), root);
	window.scrollTo(0, 0);
	try {
		await p.mount(root, { signal: ac.signal, sub: r.sub, params: r.params, go });
	} catch (e) {
		if (!ac.signal.aborted) // a page that failed to open says so instead of staying blank
			root.append(el('p', { class: 'err' }, tr('This page could not be opened.')), el('p', { class: 'dim' }, String(e && e.message || e).slice(0, 200)));
	}
}

/** Open a page (pushes it on the browser history, so Back returns). @param {string} page @param {string[]} [sub]
 *  @param {Record<string,string>} [params] */
export function go(page, sub, params) {
	if (page !== MAIN && !ids.includes(page)) {
		console.error(`go: no page "${page}"`); // a link to a page that does not exist (test/page_links.test.mjs reads them)
		return;
	}
	const h = hashOf(page, sub, params);
	if (h === location.hash)
		return;
	depth++;
	location.hash = h;
}

function goBack() {
	const a = backAction({ menuOpen, dialogOpen: isDialogOpen(), page: current ? current.page.id : MAIN, depth });
	if (a === 'close_dialog')
		closeTopDialog();
	else if (a === 'close_menu')
		setMenu(false);
	else if (a === 'history_back') {
		depth--;
		history.back();
	} else if (a === 'go_main')
		location.hash = hashOf(MAIN);
	return a === 'leave';
}

let started = false; // until start() shows the first page, an address change is shown by it (one mount, not two)
window.addEventListener('hashchange', () => {
	if (started)
		void show();
});
on('back', () => post({ k: 'back_done', leave: goBack() }));
onLang(() => {
	buildMenu();
	if (started)
		void show();
});

$('menubtn').addEventListener('click', () => setMenu(!menuOpen));
document.addEventListener('keydown', (e) => {
	if (e.key === 'Escape' && menuOpen)
		setMenu(false);
});

async function start() {
	if (inApp()) {
		try {
			await loadPrefs();
		} catch {
			// no settings yet (an old shell without prefs_all): the defaults apply
		}
		await startHooks(new AbortController().signal); // lib/main.dart's start: switch pair, profiles, managed config
	} else
		appReady.set(true);
	// eslint-disable-next-line house/ui-after-await -- start() runs once at load: nothing else owns the page yet
	applyLang();
	applyLook();
	buildMenu();
	started = true;
	document.documentElement.dataset.navStarted = '1'; // the start steps ran (test/support/page_harness.mjs waits for it)
	await show();
}
void start();
