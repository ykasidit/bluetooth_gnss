// The web screen's language and page rules (phase 4): i18n-logic.js against lib/l10n.dart's behaviour, router-logic.js.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { LANG_EN, LANG_JA, placeholders, resolveLang, trFromIn, trIn, phrasesIn } from '../i18n-logic.js';
import { JA_TEXT, JA_FROM_ELSEWHERE } from '../strings-ja.js';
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
