// Building blocks of the Settings pages (batray_merge phase 4, WP-P1a): headings and titles that break between
// Japanese phrases (lib/text_fit.dart PhraseText), a row that opens a sub-page, a row with a button, a choice that
// runs a flow before it is stored, a list to pick from, and the sections that draw again when the settings they
// show change (one loop per page: the settings watcher only pushes into a Channel).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { call } from '../bridge.js';
import { phrases, tr } from '../lang.js';
import { pref, watchPrefs } from '../prefs.js';
import { Channel, isAbort, select } from '../sync.js';
import { button, dialog, el } from '../ui.js';
import { alarmArgs } from '../alarm-logic.js';
import { liveArgs } from '../mock-options-logic.js';

/** The stored value (or the app's default): the `get` the logic modules take. @param {string} k */
export const get = (k) => pref(k);

/** A title in the active language, as pieces that break between Japanese phrases (R13-A). @param {string} en
 *  @param {Record<string, any>} [args] */
export function phraseText(en, args) {
	const p = args ? null : phrases(en);
	if (!p)
		return el('span', null, tr(en, args));
	return el('span', null, ...p.map((x) => el('span', { class: 'ph' }, x)));
}

/** A row that opens a sub-page or another page. @param {Node|string} title @param {string|null} sub
 *  @param {() => void} open @param {Record<string, any>} [attrs] */
export function linkRow(title, sub, open, attrs = {}) {
	return el('button', { type: 'button', class: 'link', onclick: open, ...attrs },
		el('span', { class: 'grow' }, el('div', { class: 'rt' }, title), sub !== null && sub !== undefined ? el('div', { class: 'rs' }, sub) : null));
}

/** A row with a text and a button at its end. @param {Node|string} title @param {string|null} sub
 *  @param {string} label @param {() => any} fn @param {{ key?: string, disabled?: boolean, id?: string, signal: AbortSignal }} o */
export function actionRow(title, sub, label, fn, o) {
	const b = button(label, () => runQuiet(fn, o.signal), { disabled: o.disabled, id: o.id });
	return el('div', { class: 'row', 'data-key': o.key }, el('div', { class: 'grow' }, el('div', { class: 'rt' }, title), sub !== null && sub !== undefined ? el('div', { class: 'rs' }, sub) : null), b);
}

let uid = 0;

/** Run a row's action until it ends or the page is left (its calls and dialogs abort with it: no error).
 *  @param {() => any} fn @param {AbortSignal} signal the page's */
export async function runQuiet(fn, signal) {
	try {
		await select(signal, { run: () => fn() });
	} catch (e) {
		if (!isAbort(e))
			throw e;
	}
}

async function flowPicked(s, st, choices, pick, signal) {
	const i = Number(s.value);
	let ok;
	try {
		ok = (await select(signal, { pick: () => pick(choices[i][0]) })).value === true;
	} catch {
		return; // the page was left
	}
	if (ok)
		st.shown = i;
	else
		s.value = String(st.shown);
}

/** A choice whose change runs a flow (a confirmation, a dialog) before anything is stored; pick() answers whether the
 *  new value was taken (else the old one is shown again). @param {string} title @param {string|null} sub
 *  @param {[any, string][]} choices @param {any} current @param {(v: any) => Promise<boolean>} pick
 *  @param {{ key?: string, disabled?: boolean, signal: AbortSignal }} o the page's signal */
export function flowChoiceRow(title, sub, choices, current, pick, o) {
	const id = `fc${++uid}`;
	const s = el('select', { id, disabled: o.disabled });
	const st = { shown: 0 };
	choices.forEach(([v, label], i) => {
		const op = el('option', { value: String(i) }, label);
		if (v === current) {
			op.selected = true;
			st.shown = i;
		}
		s.append(op);
	});
	s.addEventListener('change', () => void flowPicked(s, st, choices, pick, o.signal));
	return el('div', { class: 'row col', 'data-key': o.key }, el('label', { for: id }, el('div', { class: 'rt' }, title), sub ? el('div', { class: 'rs' }, sub) : null), s);
}

/** Pick one of a list in a dialog (radio buttons, then OK). Resolves the value, or null when cancelled.
 *  @param {string} title @param {[any, string, string?][]} items @param {any} current @param {{ signal: AbortSignal }} opts */
export async function pickDialog(title, items, current, opts, note = null) {
	const name = `pk${++uid}`;
	const radios = [];
	const list = el('div', { role: 'radiogroup' });
	items.forEach(([v, label, sub], i) => {
		const id = `${name}_${i}`;
		const r = el('input', { type: 'radio', name, id, value: String(i) });
		r.checked = v === current;
		radios.push(r);
		list.append(el('div', { class: 'row' }, r, el('label', { for: id, class: 'grow' }, el('div', { class: 'rt' }, label), sub ? el('div', { class: 'rs' }, sub) : null)));
	});
	const r = await dialog(title, [note ? el('p', null, note) : null, list].filter((x) => x !== null), [[null, tr('Cancel')], ['ok', 'OK', { main: true }]], opts);
	if (r !== 'ok')
		return null;
	const i = radios.findIndex((x) => x.checked);
	return i < 0 ? null : items[i][0];
}

/** A section draws again (build), or updates what it shows in place (update: text fields keep what is typed).
 *  @typedef {{ keys: string[]|((k: string) => boolean), build?: () => any[], update?: () => void, node?: HTMLElement }} Section */

/** A part of a page that draws again when one of its settings changes; drawn once now.
 *  @param {string[]|((k: string) => boolean)} keys @param {() => any[]} build @returns {Section} */
export function section(keys, build) {
	const s = { keys, build, node: el('div', { class: 'sect' }) };
	renderSection(s);
	return s;
}

/** Draw a section again, keeping the focus on the setting that had it. @param {Section} s */
export function renderSection(s) {
	const a = document.activeElement;
	const row = a && s.node.contains(a) ? a.closest('[data-key]') : null;
	const key = row ? row.getAttribute('data-key') : null;
	const open = [...s.node.querySelectorAll('details[open][data-key]')].map((d) => d.getAttribute('data-key'));
	s.node.replaceChildren(...s.build().filter((x) => x !== null && x !== undefined && x !== false));
	for (const k of open) {
		const d = s.node.querySelector(`details[data-key="${CSS.escape(k)}"]`);
		if (d)
			/** @type {HTMLDetailsElement} */ (d).open = true; // a folded group the person opened stays open
	}
	if (key) {
		const again = s.node.querySelector(`[data-key="${CSS.escape(key)}"] input, [data-key="${CSS.escape(key)}"] select, [data-key="${CSS.escape(key)}"] button`);
		if (again)
			/** @type {HTMLElement} */ (again).focus();
	}
}

const wants = (s, k) => (typeof s.keys === 'function' ? s.keys(k) : s.keys.includes(k));

/** The page's one loop: a stored change redraws the sections that show it, until the page is left.
 *  @param {Section[]} sections @param {AbortSignal} signal */
export async function followSections(sections, signal) {
	const ch = new Channel();
	const stop = watchPrefs((k) => ch.push(k));
	try {
		for (;;) {
			await ch.ready({ signal });
			const keys = new Set();
			while (ch.size)
				keys.add(ch.take());
			for (const s of sections)
				if ([...keys].some((k) => wants(s, k))) {
					if (s.update)
						s.update();
					else
						renderSection(s);
				}
		}
	} finally {
		stop();
	}
}

/** "Sent to Android" changed: to the service now (lib/mock_options.dart mockOptionsChanged -> setLiveArgs). A failure
 *  is not shown: the next change or Connect sends them again. @param {AbortSignal} [signal] */
export async function mockOptionsChanged(signal) {
	let args;
	try {
		args = liveArgs(get);
	} catch {
		return; // an offset text Dart's double.parse refuses: as Dart, nothing goes
	}
	try {
		await call('setLiveArgs', args, { signal });
	} catch {
		// logged by the shell; the session gets them at the next change
	}
}

/** The alarm settings to the running service and the saved connect args (lib/alarm_view.dart pushAlarms). lenUnit: a
 *  unit just chosen. @param {any} [lenUnit] */
export async function pushAlarms(lenUnit) {
	try {
		await call('set_alarms', alarmArgs((k) => (k === 'len_unit' && lenUnit !== undefined ? lenUnit : pref(k))));
	} catch {
		// the next change sends them again
	}
}
