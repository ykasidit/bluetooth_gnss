// Texts in the person's language (batray_merge phase 4; the port of lib/l10n.dart): keyed by the English text with
// {name} placeholders. The Japanese table is always here (strings-ja.js); a Chinese one is added when that language is
// used (lang.js addTable: 200 KB each, nobody else waits for them). Pure: the shell passes the language.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { FROM_ELSEWHERE } from './texts-elsewhere-logic.js';
import { JA_MENU, JA_PHRASES, JA_TEXT } from './strings-ja.js';

export const LANG_AUTO = 'auto';
export const LANG_EN = 'en';
export const LANG_JA = 'ja';
export const LANG_CN = 'zh-CN'; // Simplified
export const LANG_TW = 'zh-TW'; // Traditional, Taiwan
export const LANG_HK = 'zh-HK'; // Traditional, Hong Kong
export const LANGS = [LANG_AUTO, LANG_EN, LANG_JA, LANG_CN, LANG_TW, LANG_HK];

/** @typedef {{ text: Record<string, string>, menu: Record<string, string>, phrases?: Record<string, string[]> }} Table */
/** @type {Map<string, Table>} */
const tables = new Map([[LANG_JA, { text: JA_TEXT, menu: JA_MENU, phrases: JA_PHRASES }]]);

/** @param {string} lang @param {Table} table */
export function addTable(lang, table) {
	tables.set(lang, table);
}

/** The words of a language are here (English needs none). @param {string} lang */
export const hasTable = (lang) => lang === LANG_EN || tables.has(lang);

const PH = /\{([a-zA-Z0-9_]+)\}/g;
const own = (o, k) => Object.prototype.hasOwnProperty.call(o, k);

/** The app's language for one of the phone's ("zh-Hant-TW", "yue_HK"), or null. Android has its own words for the same
 *  three kinds of Chinese; Cantonese gets Hong Kong's, as Android lists it. The script goes before the region.
 *  The same rule is in index.html (the viewer's preload) and in Java (ui_text.lang_of_tag). @param {string} tag */
export function langOfTag(tag) {
	const p = tag.toLowerCase().split(/[-_]/);
	if (p[0] === LANG_JA || p[0] === LANG_EN)
		return p[0];
	if (p[0] !== 'zh' && p[0] !== 'yue' && p[0] !== 'cmn')
		return null;
	if (p.includes('hans') || p.includes('cn') && !p.includes('hant'))
		return LANG_CN;
	if (p.includes('hk') || p.includes('mo') || p[0] === 'yue')
		return LANG_HK;
	return p.includes('tw') || p.includes('hant') ? LANG_TW : LANG_CN;
}

/** The language used for a setting and the phone's languages (lib/l10n.dart resolveLang): a set choice wins, else
 *  the first of the phone's languages the app has, else English. @param {string|null|undefined} pref
 *  @param {readonly string[]} phoneLangs */
export function resolveLang(pref, phoneLangs) {
	if (typeof pref === 'string' && pref !== LANG_AUTO && LANGS.includes(pref))
		return pref;
	for (const l of phoneLangs || []) {
		const found = langOfTag(String(l));
		if (found !== null)
			return found;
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
	const t = tables.get(lang);
	const s = t && own(t.text, en) ? t.text[en] : en.replace(/\|state$/, '');
	return fill(s, args);
}

/** Android's own menu names (AOSP), used only in the AOSP-based guides. @param {string} lang @param {string} en */
export function menuIn(lang, en) {
	return menuKnownIn(lang, en) ? tables.get(lang).menu[en] : en;
}

/** Android's own word for this menu name is in the table. @param {string} lang @param {string} en */
export function menuKnownIn(lang, en) {
	const t = tables.get(lang);
	return t !== undefined && own(t.menu, en);
}

const escapeRe = (s) => s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
const PATTERNS = FROM_ELSEWHERE.map((k) => {
	const names = [...k.matchAll(PH)].map((m) => m[1]);
	const re = new RegExp('^' + k.split(/\{[a-zA-Z0-9_]+\}/).map(escapeRe).join('(.+?)') + '$', 's');
	return { k, re, names };
});

/** trFrom(): a text made elsewhere (the Java service's words, kept English in state and logs): a key of the table, or
 *  a key whose placeholders match it; else the text as it came. @param {string} lang @param {string} text */
export function trFromIn(lang, text) {
	const t = tables.get(lang);
	if (!t || typeof text !== 'string')
		return text;
	if (own(t.text, text))
		return t.text[text];
	for (const p of PATTERNS) {
		const m = p.re.exec(text);
		if (!m)
			continue;
		const args = {};
		p.names.forEach((n, i) => {
			const a = m[i + 1];
			args[n] = own(t.text, a) ? t.text[a] : a; // one level, as Dart
		});
		return trIn(lang, p.k, args);
	}
	return text;
}

/** The pieces a heading (Japanese only) may break between (lib/text_fit.dart jaPhrases), or null.
 *  @param {string} lang @param {string} en */
export function phrasesIn(lang, en) {
	const t = tables.get(lang);
	return t && t.phrases && own(t.phrases, en) ? t.phrases[en] : null;
}

/** The name of each language choice in its own language. @param {string} lang @param {string} id */
export function langChoiceText(lang, id) {
	if (id === LANG_EN)
		return 'English';
	if (id === LANG_JA)
		return '日本語';
	if (id === LANG_CN)
		return '简体中文';
	if (id === LANG_TW)
		return '繁體中文 (台灣)';
	if (id === LANG_HK)
		return '繁體中文 (香港)';
	return trIn(lang, 'Automatic (phone language)');
}

/** The placeholder names of a text, sorted. @param {string} s */
export function placeholders(s) {
	return [...new Set([...s.matchAll(PH)].map((m) => m[1]))].sort();
}
