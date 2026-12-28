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
const LOAD_MS = 15000;
let wanted = LANG_EN;

/** Work out the language again (after the settings loaded, or a change). At once, except the first time a Chinese one
 *  is used: its words are read first, and the last choice wins. */
export async function applyLang() {
	const l = resolveLang(pref('app_lang', 'auto'), phoneLangs());
	wanted = l;
	if (!hasTable(l)) {
		let r;
		try {
			r = await select(signal, { words: () => LOADERS[l](), late: (s) => sleep(LOAD_MS, s) });
		} catch {
			return; // the words could not be read: the screen stays as it is, the next change tries again
		}
		if (r.key !== 'words')
			return;
		addTable(l, r.value.TABLE);
	}
	if (l !== wanted || l === active)
		return;
	active = l;
	document.documentElement.lang = l;
	for (const fn of watchers)
		fn(l);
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
