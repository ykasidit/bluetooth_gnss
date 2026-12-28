// Review zh round 1 (Fable): the language of a phone's or browser's tag.
// Finding 3: "the script goes before the region" (i18n-logic.js langOfTag, index.html's copy, Java ui_text.lang_of_tag,
//   the viewer page's pageLang), but a tag that names the Traditional script with the region CN ("zh-Hant-CN",
//   "yue-Hant-CN": Traditional as used in mainland China, CLDR has both) gets Simplified: 'cn' is tested together with
//   'hans', before 'hant' is looked at.
// Finding 4: the live viewer's own words follow the reader's FIRST browser language only, the app's screen inside it the
//   first of the reader's languages the app has (resolveLang): a reader with ["ms-MY", "zh-CN"] or ["fr", "zh-TW"] gets
//   an English page around a Chinese screen (More, the status, the phone tabs English; the frame Chinese).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath, pathToFileURL } from 'node:url';
import { langOfTag, resolveLang } from '../i18n-logic.js';

const WEB = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');
const VIEWER = path.resolve(WEB, '..', '..', 'clearevo_online_tools', 'public', 'btgnss');
const html = fs.readFileSync(path.join(WEB, 'index.html'), 'utf8');

/** index.html's copy of the rule (the viewer's preload): the words file of a list of browser languages. */
function htmlWords(langs) {
	const m = /var words = (langs\.map\(function \(l\) \{[\s\S]*?\}\)\.filter\(Boolean\)\[0\] \|\| 'en');/.exec(html);
	assert.ok(m, 'index.html has its copy of the rule');
	// eslint-disable-next-line no-new-func -- the page's own inline rule, run as it is written
	return new Function('langs', 'return ' + m[1])(langs.map((l) => l.toLowerCase()));
}

test('premise: the three copies agree on the everyday tags', () => {
	for (const [tag, want] of [['zh-CN', 'zh-CN'], ['zh-Hans-HK', 'zh-CN'], ['zh-TW', 'zh-TW'], ['zh-Hant', 'zh-TW'], ['zh-HK', 'zh-HK'], ['yue-Hant-HK', 'zh-HK'], ['zh-Hant-MO', 'zh-HK']]) {
		assert.equal(langOfTag(tag), want, tag);
		assert.equal(htmlWords([tag]), want.toLowerCase(), tag);
	}
});

test('finding 3: a tag that names the Traditional script is never given Simplified, whatever its region (Java: test_review_zh1)', () => {
	for (const tag of ['zh-Hant-CN', 'zh_Hant_CN', 'yue-Hant-CN', 'cmn-Hant-CN']) {
		assert.notEqual(langOfTag(tag), 'zh-CN', `i18n-logic.js langOfTag(${tag})`);
		assert.notEqual(htmlWords([tag]), 'zh-cn', `index.html (${tag})`);
	}
});

test('finding 4: the viewer page and the screen inside it choose the same language for a reader', async (t) => {
	if (!fs.existsSync(path.join(VIEWER, 'app.js'))) {
		t.skip('clearevo_online_tools is not checked out beside this repo');
		return;
	}
	const { pageLang } = await import(pathToFileURL(path.join(VIEWER, 'viewer-text-logic.js')).href);
	const app = fs.readFileSync(path.join(VIEWER, 'app.js'), 'utf8');
	const m = /^const LANG = (.+);$/m.exec(app);
	assert.ok(m, 'app.js chooses its language in one line');
	// eslint-disable-next-line no-new-func -- the page's own line, run as it is written
	const pageOf = (languages) => new Function('navigator', 'pageLang', 'return ' + m[1])({ languages, language: languages[0] }, pageLang);
	for (const languages of [['zh-TW', 'zh', 'en-US'], ['en-US', 'zh-CN'], ['ja', 'en']])
		assert.equal(pageOf(languages), resolveLang('auto', languages), 'premise: ' + languages.join());
	for (const languages of [['ms-MY', 'zh-CN', 'en'], ['fr-FR', 'zh-TW'], ['pt-MO', 'zh-HK'], ['de', 'ja']])
		assert.equal(pageOf(languages), resolveLang('auto', languages), `a reader with ${languages.join(', ')}: the page's words and the screen in it`);
});
