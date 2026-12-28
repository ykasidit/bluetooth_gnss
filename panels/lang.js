// The page's language (batray_merge phase 4; lib/l10n.dart's langActive): Settings > Look and language > Language ("app_lang":
// auto / en / ja / zh-CN / zh-TW / zh-HK), else the phone's languages. tr() / trFrom() in the active language; pages re-render on change.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { addTable, hasTable, LANG_EN, langChoiceText, menuIn, menuKnownIn, phrasesIn, resolveLang, trFromIn, trIn } from './i18n-logic.js';
import { pref, watchPrefs } from './prefs.js';
import { select, sleep } from './sync.js';

let active = LANG_EN;
const watchers = new Set();

const phoneLangs = () => (Array.isArray(navigator.languages) && navigator.languages.length ? navigator.languages : [navigator.language || 'en']);

// a Chinese table is read when it is first used
const LOADERS = { 'zh-CN': () => import('./strings-zh-cn.js'), 'zh-TW': () => import('./strings-zh-tw.js'), 'zh-HK': () => import('./strings-zh-hk.js') };
const { signal } = new AbortController(); // the page's
const LATE_MS = 15000, AGAIN_MS = 5000;
let wanted = LANG_EN;
/** @type {Map<string, Promise<void>>} */
const loading = new Map();

function show(l) {
	if (l !== wanted || l === active)
		return;
	active = l;
	document.documentElement.lang = l;
	for (const fn of watchers)
		fn(l);
}

/** Reads a Chinese table and shows it, however late it comes; a read that fails is tried again while that language is
 *  still the wanted one. One at a time per language. @param {string} l */
async function load(l) {
	for (;;) {
		try {
			const words = LOADERS[l]();
			let r = null;
			while (r === null || r.key !== 'words')
				r = await select(signal, { words: () => words, late: (s) => sleep(LATE_MS, s) });
			addTable(l, r.value.TABLE);
			break;
		} catch {
			await sleep(AGAIN_MS, signal);
			if (l !== wanted)
				break; // asked for again: a new read
		}
	}
	loading.delete(l);
	if (hasTable(l))
		show(l);
}

/** Work out the language again (after the settings loaded, or a change). At once, except the first time a Chinese one
 *  is used: its words are read first (the start waits for them at most LATE_MS), and the last choice wins. */
export async function applyLang() {
	const l = resolveLang(pref('app_lang', 'auto'), phoneLangs());
	wanted = l;
	if (hasTable(l)) {
		show(l);
		return;
	}
	const words = loading.get(l) ?? load(l);
	loading.set(l, words);
	await select(signal, { words: () => words, late: (s) => sleep(LATE_MS, s) });
}

export const lang = () => active;
/** @param {string} en @param {Record<string, any>} [args] */
export const tr = (en, args) => trIn(active, en, args);
/** @param {string} text */
export const trFrom = (text) => trFromIn(active, text);
/** @param {string} en */
export const menu = (en) => menuIn(active, en);
/** @param {string} en */
export const menuKnown = (en) => menuKnownIn(active, en);
/** @param {string} en */
export const phrases = (en) => phrasesIn(active, en);
/** @param {string} id */
export const langName = (id) => langChoiceText(active, id);

/** @param {(lang: string) => void} fn */
export function onLang(fn) {
	watchers.add(fn);
	return () => watchers.delete(fn);
}

watchPrefs((key) => {
	if (key === 'app_lang')
		void applyLang();
});
