// Shared building blocks of the web pages (batray_merge phase 4): elements made with el() (text only, never
// innerHTML from data), settings rows bound to a stored key, a dialog that answers once, and a short notice. Words go
// through tr() by the caller; the rows store through prefs.js. 48 px touch targets, colours from the CSS variables.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { Flag, isAbort, sleep } from './sync.js';
import { pref, setPref } from './prefs.js';
import { tr } from './lang.js';
import { icon } from './icons.js';

/** An element: attrs (class, id, aria-*, data-*, type, ...; on<event>: a handler), then children (strings become text
 *  nodes, null / false are skipped). @param {string} tag @param {Record<string, any>|null} [attrs] @param {...any} kids */
export function el(tag, attrs, ...kids) {
	const e = document.createElement(tag);
	if (attrs)
		for (const [k, v] of Object.entries(attrs)) {
			if (v === null || v === undefined || v === false)
				continue;
			if (k.startsWith('on') && typeof v === 'function')
				e.addEventListener(k.slice(2), v);
			else if (k === 'class')
				e.className = String(v);
			else if (k === 'text')
				e.textContent = String(v);
			else if (k === 'hidden')
				e.hidden = !!v;
			else
				e.setAttribute(k, v === true ? '' : String(v));
		}
	for (const c of kids.flat()) {
		if (c === null || c === undefined || c === false)
			continue;
		e.append(c instanceof Node ? c : document.createTextNode(String(c)));
	}
	return e;
}

/** node.replaceChildren with the kids el() would take: null / undefined / false are left out (replaceChildren writes
 *  them as the text "null"). @param {Element} node @param {...any} kids */
export function fill(node, ...kids) {
	node.replaceChildren(...kids.flat().filter((c) => c !== null && c !== undefined && c !== false));
}

let uid = 0;
const nextId = (p) => `${p}${++uid}`;

/** Make node's children exactly kids, in order, moving or touching only those out of place: a child that stays where
 *  it was is never taken out of the document, so a tap on it that spans a redraw still clicks (Chrome sends no click
 *  when the pressed element was replaced). Pages that redraw on data use it, never replaceChildren on the page.
 *  @param {Node} node @param {Node[]} kids */
export function syncChildren(node, kids) {
	// the children no longer wanted go first: a stale node at a place would make every later, unchanged child be
	// taken out and put back (its click and focus lost: review final 3 F1)
	const want = new Set(kids);
	for (const c of [...node.childNodes])
		if (!want.has(c))
			node.removeChild(c);
	for (let i = 0; i < kids.length; i++) {
		const at = node.childNodes[i];
		if (at !== kids[i])
			node.insertBefore(kids[i], at || null);
	}
	while (node.childNodes.length > kids.length)
		node.removeChild(/** @type {Node} */ (node.lastChild));
}

/** A few words on screen, the whole text behind the info button. @param {string} short @param {string} full English */
export const brief = (short, full) => ({ short: tr(short), more: tr(full) });

/** The nodes of a redrawn list, one per key: a node is built again only when its signature (everything its content
 *  depends on, the language included) changed; a key no longer listed is forgotten. Give the result to syncChildren:
 *  a row that did not change keeps its node, so a press on its button, an opened <details> and TalkBack's focus stay
 *  (review final 2 F1, P46-F1). @param {Map<string, { sig: string, node: Node }>} cache
 *  @param {[string, string, () => Node][]} items [key, signature, build] */
export function keyedNodes(cache, items) {
	const seen = new Set();
	const out = [];
	for (const [key, sig, build] of items) {
		seen.add(key);
		let c = cache.get(key);
		if (!c || c.sig !== sig) {
			c = { sig, node: build() };
			cache.set(key, c);
		}
		out.push(c.node);
	}
	for (const k of [...cache.keys()])
		if (!seen.has(k))
			cache.delete(k);
	return out;
}

/** syncChildren(node, keyedNodes(cache, items)). @param {Node} node @param {Map<string, { sig: string, node: Node }>} cache
 *  @param {[string, string, () => Node][]} items */
export function syncKeyed(node, cache, items) {
	syncChildren(node, keyedNodes(cache, items));
}

function setTextOf(n, text) {
	if (n.textContent !== text)
		n.textContent = text;
}

/** Label / value rows (`.prow`: a label, a value) kept one node per key: only a changed text or class is written
 *  (the Dart rows kept their elements, review final 2 FR2-O3). @param {Element} box
 *  @param {{ key: string, label: string, value: string, cls?: string }[]} rows */
export function syncRows(box, rows) {
	const have = new Map();
	for (const c of box.children)
		if (c instanceof HTMLElement && c.dataset.key !== undefined)
			have.set(c.dataset.key, c);
	const used = new Set();
	const kids = rows.map((r) => {
		let n = used.has(r.key) ? undefined : have.get(r.key); // a key listed twice gets a node of its own
		used.add(r.key);
		if (!n || n.children.length !== 2) {
			n = el('div', { class: 'prow', 'data-key': r.key }, el('span'), el('span', { class: 'pv' }));
		}
		setTextOf(n.children[0], r.label);
		setTextOf(n.children[1], r.value);
		const cls = r.cls ? 'pv ' + r.cls : 'pv';
		if (n.children[1].className !== cls)
			n.children[1].className = cls;
		return n;
	});
	syncChildren(box, kids);
}

/** @returns {HTMLElement[]} */
const controlsOf = (box) => Array.from(box.querySelectorAll('input, select, button, textarea, a[href], summary'));

/** Runs draw() (it builds box's content again) and puts the focus back on the control it was on: the same node when it
 *  is still there (a text being typed goes on), else the one with its id, its data-key, or its place.
 *  @param {Element} box @param {() => void} draw */
export function keepFocus(box, draw) {
	const at = document.activeElement instanceof HTMLElement && box.contains(document.activeElement) ? document.activeElement : null;
	const key = at && at.closest('[data-key]')?.getAttribute('data-key');
	const nth = at ? controlsOf(box).indexOf(at) : -1;
	const sel = at instanceof HTMLInputElement && at.type === 'text' ? [at.selectionStart, at.selectionEnd] : null;
	draw();
	if (!at || document.activeElement === at)
		return;
	const all = controlsOf(box);
	const to = all.find((x) => x === at) || (at.id && all.find((x) => x.id === at.id))
		|| (key && all.find((x) => x.closest('[data-key]')?.getAttribute('data-key') === key)) || all[nth];
	if (!to)
		return;
	to.focus({ preventScroll: true });
	if (sel && to === at)
		/** @type {HTMLInputElement} */ (at).setSelectionRange(sel[0], sel[1]);
}

/** The words that stand at once and the rest behind one tap: a text longer than SHORT_MAX is cut after its first
 *  sentence (a row says in a line what it does; nothing is left out). @param {string} text */
export function shortText(text) {
	const max = /[\u3040-\u30ff\u4e00-\u9fff]/.test(text) ? 45 : 90;
	if (text.length <= max || text.includes('\n'))
		return { short: text, more: '' };
	const m = /^.{12,}?(?:[.!?](?=\s+[A-Z"(])|\u3002(?=.))/s.exec(text);
	return m ? { short: m[0], more: text.slice(m[0].length).trim() } : { short: text, more: '' };
}

/** A text with its rest behind an info button: [the short words, the button, the rest]; the last two null when there is
 *  nothing more. sub: a string (cut by shortText) or { short, more }; a warning is given whole, warn: true (never behind
 *  a tap). @param {string|{ short: string, more: string, warn?: boolean }|null|undefined} sub
 *  @param {string} about what it is about (the button's name) */
export function moreParts(sub, about) {
	if (sub === null || sub === undefined || sub === '')
		return { sub: null, info: null, more: null };
	const t = typeof sub === 'string' ? { ...shortText(sub), warn: false } : sub;
	const line = t.short === '' ? null : el('div', { class: t.warn ? 'rs warnline' : 'rs' }, t.short); // no short words: the title says it
	if (t.more === '')
		return { sub: line, info: null, more: null };
	const more = el('div', { class: 'moretext', id: nextId('more'), hidden: true }, t.more);
	const info = el('button', { type: 'button', class: 'iconbtn info', 'aria-expanded': 'false', 'aria-controls': more.id, 'aria-label': tr('More about: {title}', { title: about }) }, icon('info'));
	info.addEventListener('click', () => {
		more.hidden = !more.hidden;
		info.setAttribute('aria-expanded', String(!more.hidden));
	});
	return { sub: line, info, more };
}

/** A page's opening line, the rest behind the info button. @param {string|{ short: string, more: string }} text @param {string} about */
export function lead(text, about) {
	const p = moreParts(text, about);
	return el('div', { class: 'lead' }, el('div', { class: 'grow' }, p.sub), p.info, p.more);
}

/** The arrow of a folded group. */
export const chev = () => {
	const c = icon('keyboard_arrow_down');
	c.classList.add('chev');
	return c;
};

/** A card with a heading. @param {string|Node} title already translated @param {...any} kids */
export function card(title, ...kids) {
	return el('section', { class: 'card' }, title ? el('h2', null, title) : null, ...kids);
}

/** A card whose heading has an icon. @param {string} ic @param {string|Node} title @param {...any} kids */
export function iconCard(ic, title, ...kids) {
	return el('section', { class: 'card' }, el('div', { class: 'hic' }, icon(ic), el('h2', null, title)), ...kids);
}


async function switchChanged(box, key, o) {
	const v = box.checked;
	if (o.confirm && !(await o.confirm(v))) {
		box.checked = !v;
		return;
	}
	try {
		await setPref(key, v);
		if (o.onChange)
			await o.onChange(v);
	} catch {
		box.checked = !!pref(key, false); // not stored: show what is
		notice(tr('The setting could not be saved.'));
	}
}

const textOf = (t) => (t instanceof Node ? t.textContent || '' : String(t));

/** A switch for a stored boolean. onChange runs after the value is stored. @param {string} key
 *  @param {string} title @param {string|{ short: string, more: string, warn?: boolean }} [sub] @param {{ onChange?: (v: boolean) => any, disabled?: boolean, confirm?: (v: boolean) => Promise<boolean> }} [o] */
export function switchRow(key, title, sub, o = {}) {
	const id = nextId('sw');
	const box = el('input', { type: 'checkbox', id, role: 'switch', disabled: o.disabled });
	box.checked = !!pref(key, false);
	box.addEventListener('change', () => void switchChanged(box, key, o));
	const p = moreParts(sub, textOf(title));
	return el('div', { class: 'row', 'data-key': key }, el('label', { for: id, class: 'grow' }, el('div', { class: 'rt' }, title), p.sub), p.info, box, p.more);
}

/** What stands over a field: its label, one line, the rest behind the info button. @param {string} id @param {string|Node} title @param {any} sub */
export function fieldHead(id, title, sub) {
	const p = moreParts(sub, textOf(title));
	const label = el('label', { for: id, class: 'grow' }, el('div', { class: 'rt' }, title), p.sub);
	return p.info ? [el('div', { class: 'fhead' }, label, p.info), p.more] : [label];
}

async function choiceChanged(s, key, choices, o) {
	const v = choices[Number(s.value)][0];
	try {
		await setPref(key, v);
		if (o.onChange)
			await o.onChange(v);
	} catch (ex) {
		if (!isAbort(ex)) // the page was left: the value is stored
			notice(tr('The setting could not be saved.'));
	}
}

/** A choice for a stored value. choices: [value, label][] (labels translated). Numbers are stored as numbers.
 *  @param {string} key @param {string} title @param {[any, string][]} choices @param {{ sub?: string, onChange?: (v: any) => any, disabled?: boolean }} [o] */
export function choiceRow(key, title, choices, o = {}) {
	const id = nextId('ch');
	const s = el('select', { id, disabled: o.disabled });
	const cur = pref(key, choices.length ? choices[0][0] : '');
	choices.forEach(([v, label], i) => {
		const op = el('option', { value: String(i) }, label);
		if (v === cur)
			op.selected = true;
		s.append(op);
	});
	s.addEventListener('change', () => void choiceChanged(s, key, choices, o));
	return el('div', { class: 'row col', 'data-key': key }, ...fieldHead(id, title, o.sub), s);
}

async function textChanged(inp, err, key, o) {
	const t = inp.value;
	const e = o.check ? o.check(t) : null;
	err.hidden = !e;
	err.textContent = e || '';
	if (e)
		return;
	const v = o.store ? o.store(t) : t;
	try {
		await setPref(key, v);
		if (o.onChange)
			await o.onChange(v);
	} catch (ex) {
		if (!isAbort(ex)) // the page was left: the value is stored
			notice(tr('The setting could not be saved.'));
	}
}

/** A text field for a stored string. check(text) returns an error text (translated) or null; the value is stored on
 *  change (leaving the field / Enter) only when it passes. @param {string} key @param {string} title
 *  @param {{ sub?: string, check?: (t: string) => string|null, inputmode?: string, type?: string, secret?: boolean,
 *  placeholder?: string, store?: (t: string) => any, onChange?: (v: any) => any }} [o] */
export function textRow(key, title, o = {}) {
	const id = nextId('tx');
	const err = el('div', { class: 'err', role: 'alert', hidden: true });
	const cur = pref(key, '');
	const inp = el('input', { id, type: o.secret ? 'password' : (o.type || 'text'), inputmode: o.inputmode, autocomplete: 'off', spellcheck: 'false', placeholder: o.placeholder });
	inp.value = cur === null || cur === undefined ? '' : String(cur);
	inp.addEventListener('change', () => void textChanged(inp, err, key, o));
	// the label stands above the field (R13-A: a long label never sits inside the field)
	return el('div', { class: 'row col', 'data-key': key }, ...fieldHead(id, title, o.sub), inp, err);
}

/** Run a tap's action. An AbortError that ends it after its page was left (the node is no longer in the document:
 *  nav.js empties the page's host when it aborts the page's signal) is the page's stop, not a failure: it ends
 *  quietly instead of reaching the trace as WEB UNCAUGHT. Any other error, and an abort while the node is shown, is
 *  passed on. @param {Node} node the tapped element @param {() => any} fn */
export async function tapAction(node, fn) {
	try {
		await fn();
	} catch (e) {
		if (!(isAbort(e) && !node.isConnected))
			throw e;
	}
}

async function pressed(b, state, fn) {
	if (state.busy)
		return; // single flight, as onTap in BatRay
	state.busy = true;
	try {
		await tapAction(b, fn);
	} finally {
		state.busy = false;
	}
}

/** A button. icon: a symbol before its words; only: the icon alone is drawn (the words are its name and tooltip).
 *  @param {string} label @param {() => any} fn @param {{ main?: boolean, disabled?: boolean, id?: string, icon?: string, only?: boolean, danger?: boolean }} [o] */
export function button(label, fn, o = {}) {
	const cls = [o.main ? 'main' : '', o.only ? 'iconbtn' : '', o.danger ? 'danger' : ''].filter((x) => x !== '').join(' ');
	const b = el('button', { type: 'button', class: cls || null, disabled: o.disabled, id: o.id, title: o.only ? label : null },
		o.icon ? [icon(o.icon), el('span', { class: 'bl' }, label)] : label);
	const state = { busy: false };
	b.addEventListener('click', () => void pressed(b, state, fn));
	return b;
}

let noticeEl = null;
/** @type {HTMLDialogElement[]} */
const openDialogs = [];
let noticeAc = null;

/** Where a notice is seen: a modal dialog is above the whole page, so the notice goes into the top one. */
function noticePlace() {
	const at = openDialogs[openDialogs.length - 1] || document.body;
	if (noticeEl && noticeEl.parentNode !== at)
		at.append(noticeEl);
}

async function hideNotice(ms, signal) {
	try {
		await sleep(ms, signal);
	} catch {
		return; // a newer notice took the line
	}
	if (noticeEl)
		noticeEl.hidden = true;
}
/** A short notice at the bottom (a result the person just asked for; not a status). @param {string} text */
export function notice(text, ms = 4000) {
	if (!noticeEl) {
		noticeEl = el('div', { id: 'notice', role: 'status', 'aria-live': 'polite' });
	}
	noticePlace();
	noticeEl.textContent = text;
	noticeEl.hidden = false;
	if (noticeAc)
		noticeAc.abort(); // a newer notice owns the line
	noticeAc = new AbortController();
	void hideNotice(ms, noticeAc.signal);
}

let dialogOpen = 0;
export const isDialogOpen = () => dialogOpen > 0;
const closers = [];
/** Close the top dialog (Android Back). */
export function closeTopDialog() {
	const c = closers[closers.length - 1];
	if (c)
		c();
}

/** A modal dialog: title, body nodes, buttons [value, label, {main}]. Resolves the value of the button pressed, or
 *  null when dismissed (Back, Escape) or when its page is left (signal: the page's). @param {string} title
 *  @param {any[]} body @param {[any, string, any?][]} buttons @param {{ signal: AbortSignal }} opts */
export async function dialog(title, body, buttons, { signal } = {}) {
	const done = new Flag(false);
	let value = null;
	const d = /** @type {HTMLDialogElement} */ (el('dialog', { 'aria-labelledby': nextId('dlg') }));
	const h = el('h2', { id: d.getAttribute('aria-labelledby') }, title);
	const row = el('div', { class: 'brow' });
	const close = (v) => {
		value = v;
		done.set(true);
	};
	for (const [v, label, o] of buttons)
		row.append(el('button', { type: 'button', class: o && o.main ? 'main' : null, onclick: () => close(v) }, label));
	d.append(h, el('div', { class: 'dbody' }, ...body), row);
	d.addEventListener('cancel', (e) => {
		e.preventDefault();
		close(null);
	});
	document.body.append(d);
	dialogOpen++;
	const closer = () => close(null);
	closers.push(closer);
	d.showModal();
	if (!(document.activeElement instanceof HTMLInputElement))
		/** @type {HTMLElement} */ (d.querySelector('.dbody')).scrollTop = d.scrollTop = 0; // the focus goes to the first control: in a long text that is the button below it (final 13 F1)
	openDialogs.push(d);
	noticePlace();
	try {
		await done.wait(true, { signal });
	} catch {
		value = null; // the page was left
	} finally {
		dialogOpen--;
		closers.splice(closers.indexOf(closer), 1);
		openDialogs.splice(openDialogs.indexOf(d), 1);
		noticePlace();
		d.close();
		d.remove();
	}
	return value;
}

/** A small list under the bar's three dots; resolves the value picked, or null (a tap beside it, Back, Escape).
 *  @param {[any, string, string][]} items [value, label, icon] @param {{ signal?: AbortSignal }} [opts] */
export async function popMenu(items, { signal } = {}) {
	const done = new Flag(false);
	let value = null;
	const close = (v) => {
		value = v;
		done.set(true);
	};
	const d = /** @type {HTMLDialogElement} */ (el('dialog', { class: 'pop', role: 'menu' }, ...items.map(([v, label, ic]) =>
		el('button', { type: 'button', role: 'menuitem', onclick: () => close(v) }, icon(ic), label))));
	d.addEventListener('cancel', (e) => {
		e.preventDefault();
		close(null);
	});
	d.addEventListener('click', (e) => {
		if (e.target === d) // the backdrop
			close(null);
	});
	document.body.append(d);
	dialogOpen++;
	const closer = () => close(null);
	closers.push(closer);
	d.showModal();
	openDialogs.push(d);
	try {
		await done.wait(true, { signal });
	} catch {
		value = null; // the page was left
	} finally {
		dialogOpen--;
		closers.splice(closers.indexOf(closer), 1);
		openDialogs.splice(openDialogs.indexOf(d), 1);
		noticePlace();
		d.close();
		d.remove();
	}
	return value;
}

/** Yes / no question. @param {string} title @param {string} text @param {string} yes @param {string|null} no
 *  @param {{ signal: AbortSignal }} opts */
export async function confirmDialog(title, text, yes, no, opts) {
	return (await dialog(title, [el('p', null, text)], [[false, no || tr('Cancel')], [true, yes, { main: true }]], opts)) === true;
}

/** A full-screen page over the current one (the Flutter Dialog.fullscreen: stream chooser, share): a bar with a close
 *  button and the title, then the nodes build(close) returns; extra: more bar buttons. Resolves the value build's
 *  close(v) was called with, or null when closed (the bar's button, Back, Escape) or its page is left.
 *  @param {string} title @param {(close: (v: any) => void) => any[]} build @param {{ signal: AbortSignal,
 *  closeLabel?: string, extra?: (close: (v: any) => void) => any[] }} opts */
export async function fullDialog(title, build, { signal, closeLabel, extra } = /** @type {any} */ ({})) {
	const done = new Flag(false);
	let value = null;
	const close = (v) => {
		if (done.v)
			return;
		value = v;
		done.set(true);
	};
	const hid = nextId('fdl');
	const d = /** @type {HTMLDialogElement} */ (el('dialog', { class: 'full', 'aria-labelledby': hid }));
	const bar = el('div', { class: 'pagebar' }, el('button', { type: 'button', class: 'back iconbtn', 'aria-label': closeLabel || tr('Close'), onclick: () => close(null) }, icon('close')),
		el('h1', { id: hid }, title), ...(extra ? extra(close) : []));
	d.append(bar, el('div', { class: 'fbody' }, ...build(close)));
	d.addEventListener('cancel', (e) => {
		e.preventDefault();
		close(null);
	});
	document.body.append(d);
	dialogOpen++;
	const closer = () => close(null);
	closers.push(closer);
	d.showModal();
	openDialogs.push(d);
	noticePlace();
	try {
		await done.wait(true, { signal });
	} catch {
		value = null; // the page was left
	} finally {
		dialogOpen--;
		closers.splice(closers.indexOf(closer), 1);
		openDialogs.splice(openDialogs.indexOf(d), 1);
		noticePlace();
		d.close();
		d.remove();
	}
	return value;
}
