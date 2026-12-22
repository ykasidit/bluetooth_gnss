// Texts in the person's language (batray_merge phase 4; the port of lib/l10n.dart): keyed by the English text with
// {name} placeholders, the Japanese from strings-ja.js. Pure: the shell passes the language.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { JA_FROM_ELSEWHERE, JA_MENU, JA_PHRASES, JA_TEXT } from './strings-ja.js';

export const LANG_AUTO = 'auto';
export const LANG_EN = 'en';
export const LANG_JA = 'ja';
export const LANGS = [LANG_AUTO, LANG_EN, LANG_JA];

const PH = /\{([a-zA-Z0-9_]+)\}/g;
const own = (o, k) => Object.prototype.hasOwnProperty.call(o, k);

/** The language used for a setting and the phone's languages (lib/l10n.dart resolveLang): a set choice wins, else
 *  the first of the phone's languages the app has, else English. @param {string|null|undefined} pref
 *  @param {readonly string[]} phoneLangs */
export function resolveLang(pref, phoneLangs) {
	if (pref === LANG_EN || pref === LANG_JA)
		return pref;
	for (const l of phoneLangs || []) {
		const s = String(l).toLowerCase().split(/[-_]/)[0];
		if (s === LANG_JA)
			return LANG_JA;
		if (s === LANG_EN)
			return LANG_EN;
	}
	return LANG_EN;
}

/** @param {string} s @param {Record<string, any>} [args] */
function fill(s, args) {
	if (!args)
		return s;
	return s.replace(PH, (m, k) => (own(args, k) ? String(args[k]) : m));
}

/** tr(): the text in `lang`. @param {string} lang @param {string} en @param {Record<string, any>} [args] */
export function trIn(lang, en, args) {
	// "Recording|state": one English word with two Japanese ones; the mark is never shown
	const s = lang === LANG_JA && own(JA_TEXT, en) ? JA_TEXT[en] : en.replace(/\|state$/, '');
	return fill(s, args);
}

/** Android's own menu names (AOSP), used only in the AOSP-based guides. @param {string} lang @param {string} en */
export function menuIn(lang, en) {
	return lang === LANG_JA && own(JA_MENU, en) ? JA_MENU[en] : en;
}

const escapeRe = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
const PATTERNS = JA_FROM_ELSEWHERE.map((k) => {
	const names = [...k.matchAll(PH)].map((m) => m[1]);
	const re = new RegExp('^' + k.split(/\{[a-zA-Z0-9_]+\}/).map(escapeRe).join('(.+?)') + '$', 's');
	return { k, re, names };
});

/** trFrom(): a text made elsewhere (the Java service's words, kept English in state and logs): a key of the table, or
 *  a key whose placeholders match it; else the text as it came. @param {string} lang @param {string} text */
export function trFromIn(lang, text) {
	if (lang !== LANG_JA || typeof text !== 'string')
		return text;
	if (own(JA_TEXT, text))
		return JA_TEXT[text];
	for (const p of PATTERNS) {
		const m = p.re.exec(text);
		if (!m)
			continue;
		const args = {};
		p.names.forEach((n, i) => {
			const a = m[i + 1];
			args[n] = own(JA_TEXT, a) ? JA_TEXT[a] : a; // one level, as Dart
		});
		return trIn(lang, p.k, args);
	}
	return text;
}

/** The pieces a Japanese heading may break between (lib/text_fit.dart jaPhrases), or null.
 *  @param {string} lang @param {string} en */
export function phrasesIn(lang, en) {
	if (lang !== LANG_JA || !own(JA_PHRASES, en))
		return null;
	return JA_PHRASES[en];
}

/** The name of each language choice in its own language. @param {string} lang @param {string} id */
export function langChoiceText(lang, id) {
	if (id === LANG_EN)
		return 'English';
	if (id === LANG_JA)
		return '日本語';
	return trIn(lang, 'Automatic (phone language)');
}

/** The placeholder names of a text, sorted. @param {string} s */
export function placeholders(s) {
	return [...new Set([...s.matchAll(PH)].map((m) => m[1]))].sort();
}
