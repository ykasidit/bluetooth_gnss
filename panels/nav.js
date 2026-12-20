// The web screen's pages and menu (batray_merge phase 4; lib/home.dart's drawer): the main screen is the sections in
// index.html (#page-main); every other page is a module in pages/ mounted into #page when its address is opened and
// unmounted (its signal aborted) when left. Android's Back comes as {k:"back"} and is answered {k:"back_done",
// leave} (router-logic.js backAction). The page is mounted again when the language changes.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { on, post, inApp } from './bridge.js';
import { applyLang, onLang, tr } from './lang.js';
import { loadPrefs } from './prefs.js';
import { applyLook } from './look.js';
import { followSettings } from './saved-args.js';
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

function buildMenu() {
	const m = $('menu');
	m.replaceChildren();
	const list = el('nav', { 'aria-label': tr('Menu') });
	list.append(el('a', { href: hashOf(MAIN), onclick: () => setMenu(false) }, tr('Main screen')));
	for (const p of PAGES.filter((x) => x.menu !== null && x.menu !== undefined).sort((a, b) => a.menu - b.menu))
		list.append(el('a', { href: hashOf(p.id), onclick: () => setMenu(false) }, tr(p.title)));
	m.append(list);
}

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

window.addEventListener('hashchange', () => void show());
on('back', () => post({ k: 'back_done', leave: goBack() }));
onLang(() => {
	buildMenu();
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
	}
	// eslint-disable-next-line house/ui-after-await -- start() runs once at load: nothing else owns the page yet
	applyLang();
	applyLook();
	if (inApp())
		followSettings(); // the saved connect settings follow Settings (lib/saved_args.dart, R15-B1)
	buildMenu();
	await show();
}
void start();
