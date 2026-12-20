// The page's language (batray_merge phase 4; lib/l10n.dart's langActive): Settings > Look > Language ("app_lang":
// auto / en / ja), else the phone's languages. tr() / trFrom() in the active language; pages re-render on change.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { LANG_EN, langChoiceText, menuIn, phrasesIn, resolveLang, trFromIn, trIn } from './i18n-logic.js';
import { pref, watchPrefs } from './prefs.js';

let active = LANG_EN;
const watchers = new Set();

const phoneLangs = () => (Array.isArray(navigator.languages) && navigator.languages.length ? navigator.languages : [navigator.language || 'en']);

/** Work out the language again (after the settings loaded, or a change). */
export function applyLang() {
	const l = resolveLang(pref('app_lang', 'auto'), phoneLangs());
	if (l === active)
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
		applyLang();
});
