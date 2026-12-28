// The web screen's language and page rules (phase 4): i18n-logic.js against lib/l10n.dart's behaviour, router-logic.js.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { LANGS, LANG_EN, LANG_JA, addTable, langChoiceText, langOfTag, menuIn, placeholders, resolveLang, trFromIn, trIn, phrasesIn } from '../i18n-logic.js';
import { JA_TEXT, JA_FROM_ELSEWHERE } from '../strings-ja.js';
import { TABLE as CN } from '../strings-zh-cn.js';
import { TABLE as TW } from '../strings-zh-tw.js';
import { TABLE as HK } from '../strings-zh-hk.js';
import fs from 'node:fs';
import { MAIN, backAction, hashOf, routeOf } from '../router-logic.js';

test('resolveLang: a set choice wins, else the first known phone language, else English', () => {
	assert.equal(resolveLang('ja', ['en-US']), LANG_JA);
	assert.equal(resolveLang('en', ['ja-JP']), LANG_EN);
	assert.equal(resolveLang('auto', ['de-DE', 'ja-JP', 'en']), LANG_JA);
	assert.equal(resolveLang('auto', ['ja_JP']), LANG_JA);
	assert.equal(resolveLang(null, ['fr']), LANG_EN);
	assert.equal(resolveLang('xx', []), LANG_EN);
	assert.equal(resolveLang(undefined, undefined), LANG_EN);
});

test('trIn: the table in Japanese, the English otherwise; placeholders filled, unknown ones kept', () => {
	const key = Object.keys(JA_TEXT).find((k) => placeholders(k).length === 0);
	assert.equal(trIn(LANG_JA, key), JA_TEXT[key]);
	assert.equal(trIn(LANG_EN, key), key);
	assert.equal(trIn(LANG_JA, 'Not in the table {x}', { x: 5 }), 'Not in the table 5');
	assert.equal(trIn(LANG_EN, 'a {x} b {y}', { x: 1 }), 'a 1 b {y}');
	assert.equal(trIn(LANG_EN, 'proto {constructor}', {}), 'proto {constructor}');
	assert.equal(trIn(LANG_JA, 'constructor'), 'constructor', 'an Object.prototype name is no key');
	const withPh = Object.keys(JA_TEXT).find((k) => placeholders(k).length === 1);
	const n = placeholders(withPh)[0];
	assert.ok(trIn(LANG_JA, withPh, { [n]: 'ZZ' }).includes('ZZ'));
});

test('every Japanese text uses only placeholders of its English key (a plural {s} may be left out)', () => {
	const bad = Object.keys(JA_TEXT).filter((k) => placeholders(JA_TEXT[k]).some((p) => !placeholders(k).includes(p)));
	assert.deepEqual(bad, []);
});

test('trFromIn: a text made elsewhere is matched against the patterns, one level of inner translation', () => {
	const k = JA_FROM_ELSEWHERE.find((x) => x === 'OK - location sent {s} s ago');
	assert.ok(k);
	const got = trFromIn(LANG_JA, 'OK - location sent 0.4 s ago');
	assert.equal(got, trIn(LANG_JA, k, { s: '0.4' }));
	assert.equal(trFromIn(LANG_EN, 'OK - location sent 0.4 s ago'), 'OK - location sent 0.4 s ago');
	assert.equal(trFromIn(LANG_JA, 'nothing like it'), 'nothing like it');
	assert.equal(trFromIn(LANG_JA, null), null);
});

test('phrasesIn: Japanese pieces join to the translated text', () => {
	for (const en of ['Turn with the phone\'s compass']) {
		const p = phrasesIn(LANG_JA, en);
		if (p)
			assert.equal(p.join(''), JA_TEXT[en]);
	}
	assert.equal(phrasesIn(LANG_EN, 'Settings'), null);
});

test('routeOf / hashOf: known pages only, bad parts dropped, round trip', () => {
	const pages = ['settings', 'log'];
	assert.deepEqual(routeOf('', pages), { page: MAIN, sub: [], params: {} });
	assert.deepEqual(routeOf('#/settings', pages), { page: 'settings', sub: [], params: {} });
	assert.deepEqual(routeOf('#/settings/ntrip/x?y=1&b%20=2&z=%E0%A4', pages), { page: 'settings', sub: ['ntrip', 'x'], params: { y: '1' } });
	assert.equal(routeOf('#/nope', pages).page, MAIN);
	assert.equal(routeOf('#/__proto__', pages).page, MAIN);
	assert.equal(routeOf('#/Settings', pages).page, MAIN);
	assert.equal(routeOf(null, pages).page, MAIN);
	assert.deepEqual(routeOf(hashOf('log', ['a'], { q: 'x y&z' }), pages), { page: 'log', sub: ['a'], params: { q: 'x y&z' } });
	assert.equal(hashOf(MAIN), '#/');
});

test('backAction: dialog, then menu, then the page, then leave', () => {
	assert.equal(backAction({ menuOpen: true, dialogOpen: true, page: 'log', depth: 1 }), 'close_dialog');
	assert.equal(backAction({ menuOpen: true, dialogOpen: false, page: 'log', depth: 1 }), 'close_menu');
	assert.equal(backAction({ menuOpen: false, dialogOpen: false, page: 'log', depth: 1 }), 'history_back');
	assert.equal(backAction({ menuOpen: false, dialogOpen: false, page: 'log', depth: 0 }), 'go_main');
	assert.equal(backAction({ menuOpen: false, dialogOpen: false, page: MAIN, depth: 3 }), 'leave');
});

const ZH = { 'zh-CN': CN, 'zh-TW': TW, 'zh-HK': HK };

test('langOfTag: Android\'s three kinds of Chinese and Cantonese; the script goes before the region', () => {
	const want = { zh: 'zh-CN', 'zh-CN': 'zh-CN', 'zh-SG': 'zh-CN', 'zh-Hans-HK': 'zh-CN', 'yue-Hans-CN': 'zh-CN', 'cmn-Hans-CN': 'zh-CN', 'zh-TW': 'zh-TW', 'zh-Hant': 'zh-TW', zh_Hant_TW: 'zh-TW',
		'zh-HK': 'zh-HK', 'zh-MO': 'zh-HK', 'zh-Hant-HK': 'zh-HK', yue: 'zh-HK', 'yue-Hant-HK': 'zh-HK', 'ja-JP': 'ja', 'en-US': 'en', zha: null, de: null, '': null };
	for (const [t, l] of Object.entries(want))
		assert.equal(langOfTag(t), l, t);
	assert.equal(resolveLang('auto', ['de', 'zh-Hant-HK', 'en']), 'zh-HK');
	assert.equal(resolveLang('zh-TW', ['ja']), 'zh-TW');
	assert.equal(resolveLang('zh', ['ja']), 'ja', 'an unknown choice is automatic');
	assert.equal(new Set(LANGS.map((l) => langChoiceText('en', l))).size, LANGS.length);
});

test('Chinese: every text of the Japanese table in all three, placeholders and lines kept, the right characters', () => {
	const cjk = /[\u3400-\u9fff]/;
	for (const [l, t] of Object.entries(ZH)) {
		assert.deepEqual(Object.keys(t.text).filter((k) => !(k in JA_TEXT)), [], `${l}: not in the Japanese table`);
		assert.deepEqual(Object.keys(JA_TEXT).filter((k) => !(k in t.text)), [], `${l}: missing`);
		for (const [k, v] of Object.entries(t.text)) {
			assert.ok(typeof v === 'string' && v.trim() !== '', `${l}: ${k}`);
			// {s} / {s2} after a word is the English plural's s: Chinese has none (nor has the Japanese)
			const named = placeholders(k).filter((p) => !(/^s2?$/.test(p) && new RegExp(`[a-z]\\{${p}\\}`).test(k)));
			assert.deepEqual(placeholders(v), named, `${l}: ${k}`);
			assert.equal(v.split('\n').length, k.split('\n').length, `${l} lines: ${k}`);
			assert.ok(!/\|state/.test(v), `${l}: ${k}`);
			assert.ok(!/[\u4e00-\u9fff][,;:?!](\s|$)/.test(v), `${l}: half-width punctuation: ${v}`);
		}
		assert.ok(Object.values(t.text).filter((v) => cjk.test(v)).length > 1700, l);
	}
	for (const v of Object.values(CN.text))
		assert.ok(!/[們這為發設讓號對時話網頁應連圖記開選擇縮顯標軌體裝衛]/.test(v), `Simplified: ${v}`);
	for (const v of [...Object.values(TW.text), ...Object.values(HK.text)])
		assert.ok(!/[们这为发设让对时话网页应连图关开选择缩显标轨体装卫]/.test(v), `Traditional: ${v}`);
});

test('Chinese: texts made in Java are found, and menu names are Android\'s', () => {
	for (const [l, t] of Object.entries(ZH)) {
		addTable(l, t);
		assert.equal(trFromIn(l, 'No position sent for 12 s'), t.text['No position sent for {s} s'].replace('{s}', '12'));
		assert.deepEqual(Object.keys(t.menu).sort(), ['About phone', 'About tablet', 'Build number', 'Debugging', 'Developer options', 'Location', 'Select mock location app', 'Settings', 'System'].sort());
	}
	assert.equal(menuIn('zh-CN', 'Select mock location app'), '选择模拟位置信息应用');
	assert.equal(menuIn('zh-TW', 'Select mock location app'), '選取模擬位置應用程式');
	assert.equal(menuIn('zh-HK', 'Select mock location app'), '選擇模擬位置應用程式');
});

test('the notifications (Java) say the same words as the screen, in Japanese and Chinese', () => {
	const dir = new URL('../../android/app/src/main/java/com/clearevo/libbluetooth_gnss_service/', import.meta.url);
	const rows = (f, n) => [...fs.readFileSync(new URL(f, dir), 'utf8').matchAll(new RegExp('^\\s+\\{' + Array(n).fill('("(?:[^"\\\\]|\\\\.)*")').join(', ') + '\\},?', 'gm'))].map((m) => m.slice(1).map((x) => JSON.parse(x)));
	const ja = rows('ui_text_ja.java', 2), zh = rows('ui_text_zh.java', 4);
	assert.ok(ja.length > 120);
	assert.deepEqual(zh.map((r) => r[0]), ja.map((r) => r[0]), 'the same texts in the same order');
	for (const r of zh)
		if (r[0] in CN.text)
			assert.deepEqual(r.slice(1), [CN.text[r[0]], TW.text[r[0]], HK.text[r[0]]], r[0]);
});
