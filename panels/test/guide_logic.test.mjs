// The mock location guide's rules (guide-logic.js), with the Flutter tests' own tables read from their files:
// test/ux_logic_test.dart's phone families and test/review_ux2_test.dart's link research (UX2-3, UX2-4 and the "ok"
// link rules), so the web page and the Dart page are checked against the same truth.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import * as G from '../guide-logic.js';
import { trIn, menuIn, LANG_EN, LANG_JA } from '../i18n-logic.js';
import { JA_MENU } from '../strings-ja.js';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..');
const dart = (f) => fs.readFileSync(path.join(ROOT, 'test', f), 'utf8');

test('phone families: every case of test/ux_logic_test.dart', () => {
	const src = dart('ux_logic_test.dart');
	const cases = [...src.matchAll(/^\s*f\((.*)\): "(\w+)",$/gm)];
	assert.ok(cases.length >= 25, 'cases found: ' + cases.length);
	for (const [, args, id] of cases) {
		const [mk, br = '', props = {}, model = ''] = JSON.parse('[' + args + ']');
		assert.equal(G.detectFamilyId({ manufacturer: mk, brand: br, props, model, release: '', sdk: 0 }), id, args);
	}
});

test('every detected id has its guide; Settings first, one 7-tap row, ends at Developer options', () => {
	const ids = G.OEM_GUIDES.map((g) => g.id);
	assert.equal(new Set(ids).size, ids.length);
	for (const id of ['samsung', 'google', 'xiaomi', 'xiaomi_miui', 'oppo', 'vivo', 'iqoo', 'motorola', 'amazon', 'sony', 'sharp', 'honor_huawei', 'lenovo', 'kyocera', 'fcnt', 'nothing', 'transsion', 'hmd', 'generic'])
		assert.equal(G.guideById(id).id, id);
	assert.equal(G.guideById('nope').id, 'generic');
	for (const g of G.OEM_GUIDES) {
		assert.equal(g.unlock[0].label, 'Settings', g.id);
		assert.equal(g.unlock[g.unlock.length - 1].taps, 7, g.id);
		assert.equal(g.unlock.filter((t) => t.taps > 1).length, 1, g.id);
		assert.equal(g.devopts[g.devopts.length - 1].label.toLowerCase(), 'developer options', g.id);
	}
});

test('device facts, the name shown, the search', () => {
	const d = G.deviceFacts({ manufacturer: 'samsung', brand: 'samsung', model: 'SM-S921B', release: '15', sdk: 35, props: { 'ro.build.version.oneui': '70000', x: 6 } });
	assert.deepEqual(d.props, { 'ro.build.version.oneui': '70000' });
	assert.equal(G.displayName(d), 'Samsung SM-S921B');
	assert.equal(G.displayName(G.deviceFacts({ manufacturer: 'Google', model: 'Pixel 8' })), 'Google Pixel 8');
	assert.equal(G.displayName(G.deviceFacts({ manufacturer: 'OnePlus', model: 'OnePlus 12' })), 'OnePlus 12');
	const junk = G.deviceFacts({ manufacturer: 1, sdk: '35', props: 'x' });
	assert.deepEqual([junk.manufacturer, junk.sdk, junk.props], ['', 0, {}]);
	assert.equal(G.displayName(G.deviceFacts(null)), '');
	const u = new URL(G.searchUrl(G.deviceFacts({ manufacturer: 'vivo', model: 'V2250', release: '14' })));
	assert.equal(u.host, 'www.google.com');
	assert.match(u.searchParams.get('q'), /vivo V2250/);
	assert.match(u.searchParams.get('q'), /mock location/);
});

test('the mock row hint follows the Android version', () => {
	assert.match(G.mockWhere(34), /Location section/);
	assert.match(G.mockWhere(31), /Location section/);
	assert.match(G.mockWhere(30), /Debugging section/);
	assert.match(G.mockWhere(29), /Debugging section/);
	assert.doesNotMatch(G.mockWhere(28), /section/);
	assert.ok(G.mockWhere(0).includes(G.MOCK_LABEL));
	for (const sdk of [0, 29, 31])
		assert.notEqual(trIn(LANG_JA, 'x') && G.mockWhere(sdk), '');
});

test('UX2-3 / ok: every link is https, in the research, with its own title and publisher, on its step', () => {
	const src = dart('review_ux2_test.dart');
	const research = {};
	for (const m of src.matchAll(/^\s*"(https:[^"]+)": \(\s*"((?:[^"\\]|\\.)*)",\s*"((?:[^"\\]|\\.)*)",?\s*\),/gm))
		research[m[1]] = [JSON.parse('"' + m[2] + '"'), JSON.parse('"' + m[3] + '"')];
	assert.ok(Object.keys(research).length >= 20, String(Object.keys(research).length));
	const norm = (s) => s.toLowerCase().replace(/[^a-z0-9]+/g, ' ').trim();
	for (const g of G.OEM_GUIDES) {
		assert.deepEqual(g.shots, [], 'no licensed screenshot ships');
		for (const l of g.links) {
			assert.ok(l.url.startsWith('https://'), l.url);
			const r = research[l.url];
			assert.ok(r, `${g.id}: ${l.url} is not in the research`);
			assert.ok(norm(r[0]).startsWith(norm(l.title.split(' (')[0])), `${g.id}: "${l.title}" - the page says "${r[0]}"`);
			assert.equal(l.by, l.kind === 'video' ? 'YouTube: ' + r[1] : r[1], g.id);
			assert.equal(l.kind === 'video', l.url.includes('youtube.com/watch'));
			assert.ok([0, 1, 2].includes(l.step));
			if (l.kind === 'video')
				assert.equal(l.step, 1);
			assert.doesNotMatch(`${l.title} ${l.url}`.toLowerCase(), /fake|spoof|pokemon|joystick/);
		}
	}
	for (const id of ['google', 'generic'])
		for (const l of G.linksFor(G.guideById(id), 2))
			if (l.url === 'https://developer.android.com/studio/debug/dev-options')
				assert.ok(G.mockWhere(36).includes('Debugging') || G.mockWhere(36).includes(l.by));
});

test('paths: AOSP names in Japanese only on near-stock phones; a maker skin keeps its English labels', () => {
	const known = (l) => Object.prototype.hasOwnProperty.call(JA_MENU, l);
	const T = (en, a) => trIn(LANG_JA, en, a);
	const menu = (l) => menuIn(LANG_JA, l);
	const gen = G.guideById('generic');
	const p = G.pathText(gen, gen.unlock, T, menu, known);
	assert.ok(!p.includes('Settings'), p);
	const sam = G.guideById('samsung');
	assert.ok(G.pathText(sam, sam.unlock, T, menu, known).includes('Software information'));
	assert.equal(G.someLabelsEnglish(sam, known), true);
	const en = G.pathText(gen, gen.unlock, (e, a) => trIn(LANG_EN, e, a), (l) => menuIn(LANG_EN, l), known);
	assert.equal(en, 'Settings > About phone > tap Build number 7 times');
	assert.match(G.sourceNote(gen, (e) => e), /Google's Android pages/);
	assert.match(G.sourceNote(G.guideById('sony'), (e) => e), /could not be confirmed/);
});
