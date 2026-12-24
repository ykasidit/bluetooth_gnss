// The web screen's pages and menu (batray_merge phase 4; lib/home.dart's drawer): the main screen is the sections in
// index.html (#page-main); every other page is a module in pages/ mounted into #page when its address is opened and
// unmounted (its signal aborted) when left. Android's Back comes as {k:"back"} and is answered {k:"back_done",
// leave} (router-logic.js backAction). The page is mounted again when the language changes.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr, on, post, inApp } from './bridge.js';
import { applyLang, lang, onLang, tr } from './lang.js';
import { icon, placeIcons } from './icons.js';
import { loadPrefs, watchPrefs } from './prefs.js';
import { applyLook } from './look.js';
import { appReady, startHooks } from './app-start.js';
import { MAIN, SECTIONS, WIDE_PX, backAction, hashOf, routeOf } from './router-logic.js';
import { PAGES } from './pages/registry.js';
import { closeTopDialog, confirmDialog, el, fill, isDialogOpen, popMenu } from './ui.js';
import { Channel, isAbort, select, sleep } from './sync.js';

const $ = (id) => document.getElementById(id);
const ids = PAGES.map((p) => p.id);
let current = null; // { page, ac }
let depth = 0; // pages pushed in this run (Back goes back while > 0)
let menuOpen = false; // over the screen; the menu beside a wide screen is never "open" (Back does not close it)
let shownHash = ''; // the address of the screen shown now
const leftAt = new Map(); // address -> how far down it was when it was left (one number each, the app's own pages)
let goingBack = false; // Back opens the next screen where it was left
let scrollAc = new AbortController();
let jumpTo = ''; // the section to scroll to once the main screen is shown
const wide = window.matchMedia(`(min-width: ${WIDE_PX}px)`);

/** The menu's words run into the lower edge when it does not fit: a list that ends between two rows looks complete. */
function menuFit() {
	const m = $('menu');
	const nav = /** @type {HTMLElement|null} */ (m.querySelector('nav'));
	if (!nav || m.hidden)
		return;
	nav.style.paddingTop = '';
	if (m.scrollHeight <= m.clientHeight)
		return;
	const at = m.getBoundingClientRect();
	const mids = [...nav.querySelectorAll('a, button')].map((r) => r.getBoundingClientRect()).filter((r) => r.height > 0)
		.map((r) => at.bottom - (r.top + r.height / 2) - m.scrollTop).filter((d) => d >= 0);
	if (mids.length)
		nav.style.paddingTop = `calc(8px + ${Math.round(Math.min(...mids))}px)`;
}

function setMenu(open) {
	const was = menuOpen;
	menuOpen = open && !wide.matches;
	if (was !== menuOpen)
		sectionRows();
	for (const n of document.querySelectorAll('header, #page-main, #page'))
		/** @type {HTMLElement} */ (n).inert = menuOpen; // Tab and TalkBack stay in the menu
	$('menu').hidden = !menuOpen && !(wide.matches && started);
	$('menubtn').setAttribute('aria-expanded', String(menuOpen));
	$('scrim').hidden = !menuOpen;
	menuFit();
	if (menuOpen)
		/** @type {HTMLElement} */ ($('menu').querySelector('a,button')).focus();
	else if (was)
		$('menubtn').focus({ preventScroll: true });
}

/** A page in the menu now: its visible() says so (Septentrio only while its experimental switch is on, lib/home.dart).
 *  Opened by its address while not, the page itself says it is turned off and offers nothing (lib/septentrio_view.dart). */
const shownNow = (p) => typeof p.visible !== 'function' || p.visible() === true;
let menuKey = '';

/** Scroll the main screen to a section (Scrollable.ensureVisible in lib/home.dart). */
function scrollToSection(id) {
	$(id).scrollIntoView({ block: 'start' });
	if (id === 'page-main')
		window.scrollTo(0, 0); // the title bar too
}

function openSection(id) {
	setMenu(false);
	const fold = $(id);
	if (fold instanceof HTMLDetailsElement)
		fold.open = true;
	if (!current) {
		scrollToSection(id);
		return;
	}
	jumpTo = id;
	location.hash = hashOf(MAIN); // show() scrolls once the main screen is laid out
}

/** A section's row is there while the section is shown (connected); told by the sections' own hidden attribute. */
function sectionRows() {
	for (const b of /** @type {NodeListOf<HTMLButtonElement>} */ ($('menu').querySelectorAll('button[data-needs]')))
		b.hidden = $(b.dataset.needs || '').hidden;
	menuFit();
}
const sectionWatch = new MutationObserver(() => {
	if (!menuOpen) // no row moves under the finger while the menu is open
		sectionRows();
});
for (const id of new Set(SECTIONS.map((x) => x[2])))
	if (id !== null)
		sectionWatch.observe($(id), { attributes: true, attributeFilter: ['hidden'] });

/** The menu marks where the person is. */
function menuHere() {
	const at = current ? current.page.id : null;
	for (const a of $('menu').querySelectorAll('a'))
		if (at === null ? a.hasAttribute('data-main') : a.getAttribute('data-page') === at)
			a.setAttribute('aria-current', 'page');
		else
			a.removeAttribute('aria-current');
}

function buildMenu() {
	const m = $('menu');
	const rows = PAGES.filter((x) => x.menu !== null && x.menu !== undefined && shownNow(x)).sort((a, b) => a.menu - b.menu);
	menuKey = rows.map((p) => p.id).join(',');
	m.replaceChildren();
	$('menubtn').setAttribute('aria-label', tr('Menu'));
	const list = el('nav', { 'aria-label': tr('Menu') });
	list.append(el('a', { href: hashOf(MAIN), onclick: () => openSection('page-main'), 'data-main': true }, icon('bluetooth_connected'), tr('Main screen')));
	for (const [words, id, needs, ic] of SECTIONS)
		list.append(el('button', { type: 'button', class: 'sec', 'data-needs': needs, onclick: () => openSection(id) }, icon(ic), tr(words)));
	const pageRow = (p) => el('a', { href: hashOf(p.id), onclick: () => setMenu(false), 'data-page': p.id }, icon(p.icon || 'info'), tr(p.menuTitle || p.title));
	list.append(...rows.filter((p) => p.top).map(pageRow), el('div', { class: 'mh', role: 'separator' }), ...rows.filter((p) => !p.top).map(pageRow));
	m.append(list);
	sectionRows();
	menuHere();
}

// a stored change can show or hide a page (an experimental switch): the menu follows, built again only on a change
watchPrefs(() => {
	const now = PAGES.filter((x) => x.menu !== null && x.menu !== undefined && shownNow(x)).map((p) => p.id).join(',');
	if (now !== menuKey)
		buildMenu();
});

/** @returns {HTMLElement[]} the open page's controls in their order (the same in every language) */
const controls = () => Array.from($('page').querySelectorAll('select, input, button, a[href], textarea, summary'));

/** Back to where the screen was: its rows can come after it is opened, so this waits for the height, at most
 *  SCROLL_BACK_MS, and ends at the person's own touch. */
const SCROLL_BACK_MS = 2000;
async function scrollBack(y, signal, focusAt = -1) {
	for (let left = SCROLL_BACK_MS; left > 0; left -= 50) {
		window.scrollTo(0, y);
		const f = focusAt < 0 ? null : controls()[focusAt];
		if (Math.abs(window.scrollY - y) < 2 && (focusAt < 0 || f)) {
			if (f)
				f.focus({ preventScroll: true });
			return;
		}
		try {
			await sleep(50, signal);
		} catch {
			return;
		}
	}
}
for (const ev of ['pointerdown', 'wheel', 'keydown'])
	window.addEventListener(ev, () => scrollAc.abort(), { passive: true });

// the connected cards went and the main screen is short now: it starts at its top, also when another page covers it
window.addEventListener('maintop', () => {
	leftAt.set(hashOf(MAIN), 0);
	if ($('page-main').hidden)
		return;
	scrollAc.abort();
	window.scrollTo(0, 0);
});

async function show() {
	const r = routeOf(location.hash, ids);
	const from = shownHash;
	const here = location.hash === '' ? hashOf(MAIN) : location.hash;
	leftAt.set(from, window.scrollY);
	shownHash = here;
	const again = from === here; // the same page drawn again (another language): it stays where it is, focus too
	const focusAt = again ? controls().indexOf(/** @type {HTMLElement} */ (document.activeElement)) : -1;
	document.documentElement.classList.toggle('back', goingBack);
	document.documentElement.classList.toggle('moved', started && !again); // the first screen of a run just stands there
	const back = goingBack || again ? leftAt.get(shownHash) || 0 : 0;
	goingBack = false;
	scrollAc.abort();
	scrollAc = new AbortController();
	if (current) {
		current.ac.abort();
		current = null;
	}
	const main = r.page === MAIN;
	document.documentElement.classList.toggle('onpage', !main); // the page's own bar is the one bar (index.html)
	$('page-main').hidden = !main;
	const host = $('page');
	host.hidden = main;
	host.replaceChildren();
	window.dispatchEvent(new Event('pageshown')); // the main screen is covered or back: its holders re-check (main-view.js)
	menuHere();
	if (main) {
		document.title = 'Bluetooth GNSS';
		if (jumpTo !== '')
			scrollToSection(jumpTo);
		else if (from !== shownHash)
			void scrollBack(back, scrollAc.signal);
		jumpTo = '';
		return;
	}
	jumpTo = '';
	const p = PAGES.find((x) => x.id === r.page);
	const ac = new AbortController();
	current = { page: p, ac };
	menuHere();
	document.title = tr(p.title) + ' - Bluetooth GNSS';
	const root = el('main', { class: 'page', 'data-page': r.page, 'aria-label': tr(p.title) });
	host.append(el('div', { class: 'pagebar' }, el('button', { type: 'button', class: 'back iconbtn', 'aria-label': tr('Back'), title: tr('Back'), onclick: () => goBack() }, icon('arrow_back')), el('h1', null, tr(p.title))), root);
	window.scrollTo(0, 0);
	if (back > 0 || focusAt >= 0)
		void scrollBack(back, scrollAc.signal, focusAt);
	try {
		await p.mount(root, { signal: ac.signal, sub: r.sub, params: r.params, go, back: () => void goBack(),
			title: (t) => { // a sub-page names itself in the bar
				fill(/** @type {Element} */ (host.querySelector('.pagebar h1')), t);
				document.title = (t instanceof Node ? t.textContent : t) + ' - Bluetooth GNSS';
			} });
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
		goingBack = true;
		history.back();
	} else if (a === 'go_main') {
		goingBack = true;
		location.hash = hashOf(MAIN);
	}
	return a === 'leave';
}

history.scrollRestoration = 'manual'; // show() does it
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

/** The menu beside the screen from WIDE_PX on (a tablet), over it below. */
function menuPlace() {
	document.documentElement.classList.toggle('wide', wide.matches);
	setMenu(false);
}
wide.addEventListener('change', menuPlace);
window.addEventListener('resize', menuFit);

placeIcons();
$('menubtn').addEventListener('click', () => setMenu(!menuOpen));

/** The bar's three dots (owner, 2026-12-23: Exit app stood there in the app before). */
async function onMore() {
	const b = $('morebtn');
	b.setAttribute('aria-expanded', 'true');
	const session = !$('disconnect').hidden && getComputedStyle($('disconnect')).display === 'none';
	const v = await popMenu([...(session ? [['off', tr('Disconnect'), 'link_off']] : []), ['settings', tr('Settings'), 'settings'], ['help', tr('Help'), 'help'], ['log', tr('Report a problem'), 'bug_report'], ['exit', tr('Exit app'), 'close']]);
	b.setAttribute('aria-expanded', 'false');
	if (v === 'off')
		/** @type {HTMLElement} */ ($('disconnect')).click(); // the bar's own button (main-connect.js), hidden for want of room
	else if (v === 'exit')
		await callOr('exit_app', null, null);
	else if (v)
		go(v);
}
$('morebtn').addEventListener('click', () => void onMore());
$('scrim').addEventListener('click', () => setMenu(false));
document.addEventListener('keydown', (e) => {
	if (e.key === 'Escape' && menuOpen)
		setMenu(false);
});

// Reading the stored settings at the start (FR1-F7): a start that could not read them stores and pushes nothing (the
// start steps would write defaults over them: NTRIP profiles, the saved connect settings, the experimental switches).
// Three tries, the first with the bridge's whole time; then the page says so and tries again on a tap or after
// PREFS_AGAIN_MS.
const PREFS_TRIES_MS = [20000, 8000, 8000];
const PREFS_GAP_MS = 1000;
const PREFS_AGAIN_MS = 30000;
const prefsRetry = new Channel(); // the Try again button pushes here

/** @param {AbortSignal} signal @returns {Promise<boolean>} whether the settings were read */
async function readPrefs(signal) {
	for (let i = 0; i < PREFS_TRIES_MS.length; i++) {
		if (i > 0)
			await sleep(PREFS_GAP_MS, signal);
		try {
			await loadPrefs({ ms: PREFS_TRIES_MS[i], signal });
			return true;
		} catch (e) {
			if (isAbort(e))
				throw e;
		}
	}
	return false;
}

/** The "could not read the settings" state over the page (nothing else is shown or started while it stands). */
function prefsFailed(failed) {
	const box = $('prefsfail');
	box.hidden = !failed;
	$('page-main').hidden = failed;
	if (failed) {
		box.replaceChildren(el('h2', null, tr('The settings could not be read')),
			el('p', null, tr('The app could not read its stored settings, so nothing is shown or changed until they are read: your settings are kept as they are.')),
			el('button', { type: 'button', class: 'main', id: 'prefsretry', onclick: () => prefsRetry.push(1) }, tr('Try again')));
		document.documentElement.dataset.prefsFailed = '1';
	} else
		delete document.documentElement.dataset.prefsFailed;
}

/** @param {AbortSignal} signal */
async function loadSettings(signal) {
	for (;;) {
		if (await readPrefs(signal))
			return;
		signal.throwIfAborted();
		dlog('start: the settings could not be read');
		applyLang(); // the phone's language (Settings > Look > Language is one of the settings not read)
		prefsFailed(true);
		document.documentElement.dataset.navStarted = '1'; // the start has come to its end state (test/support/page_harness.mjs)
		const r = await select(signal, { tap: (s) => prefsRetry.ready({ signal: s }), again: (s) => sleep(PREFS_AGAIN_MS, s) });
		signal.throwIfAborted();
		if (r.key === 'tap')
			prefsRetry.take();
		prefsRetry.clear();
		/** @type {HTMLButtonElement} */ ($('prefsretry')).disabled = true;
	}
}

const dlog = (msg) => void callOr('dlog', { msg }, null);

/** The app crashed or froze last time: ask once whether to report it (owner, 2026-12-23: nobody goes to look for it). */
async function askCrash() {
	const c = await callOr('crash_last', null, null);
	if (!c || typeof c.ms !== 'number')
		return;
	const when = new Intl.DateTimeFormat(lang(), { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(c.ms));
	const yes = await confirmDialog(c.froze ? tr('The app stopped responding last time') : tr('The app crashed last time'),
		tr('{when}. Send a report so it can be fixed? You see it before it is sent.', { when }), tr('Send report'), tr('Not now'), {});
	await callOr('crash_told', null, null);
	dlog(`crash report: ${yes ? 'opened' : 'not now'}`);
	if (yes)
		go('log', [], { crash: '1' });
}

async function start() {
	const signal = new AbortController().signal; // the page's life
	if (inApp()) {
		await loadSettings(signal);
		prefsFailed(false);
		await startHooks(signal); // lib/main.dart's start: switch pair, profiles, managed config
	} else
		appReady.set(true);
	// eslint-disable-next-line house/ui-after-await -- start() runs once at load: nothing else owns the page yet
	applyLang();
	applyLook();
	buildMenu();
	started = true;
	menuPlace();
	document.documentElement.dataset.navStarted = '1'; // the start steps ran (test/support/page_harness.mjs waits for it)
	await show();
	await askCrash();
}
void start();
