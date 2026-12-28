// Review zh round 1 (Fable), finding 1: lang.js gives a Chinese table 15 s (LOAD_MS). When the words arrive later than
// that (the live viewer over a slow link; 200 KB) the wait is over and nothing uses them: the person chose 简体中文,
// Settings shows it as chosen, Java was told zh-CN (its notifications are Chinese), and the screen stays English until
// the person picks another language. Expected: the chosen language is shown once its words are here.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import fs from 'node:fs';
import path from 'node:path';
import { harness, WEB } from './support/page_harness.mjs';
import { ANSWERS, PREFS } from './support/review_ui2.mjs';

const LATE_MS = 16500; // after lang.js LOAD_MS (15 s)
let asked = 0;
const h = await harness({ route: (url, res) => {
	if (!/\/strings-zh-cn\.js$/.test(url))
		return false;
	asked++;
	setTimeout(() => {
		res.writeHead(200, { 'content-type': 'text/javascript' });
		res.end(fs.readFileSync(path.join(WEB, 'strings-zh-cn.js')));
	}, LATE_MS);
	return true;
} });
let bad = 0;
const check = (c, m) => {
	console.log((c ? 'ok: ' : 'FAIL: ') + m);
	if (!c)
		bad++;
};
try {
	const p = await h.open({ prefs: { ...PREFS, app_lang: 'en' }, answers: ANSWERS, viewport: { width: 360, height: 720 }, lang: 'en-US', hash: '#/settings/look' });
	const row = p.page.locator('#page select').first();
	await row.waitFor();
	await row.selectOption({ label: '简体中文' });
	await p.page.waitForTimeout(1000);
	check(asked === 1, 'premise: the words were asked for');
	check((await p.calls('set_app_lang')).some((c) => c.args.lang === 'zh-CN'), 'premise: Java was told zh-CN (its notifications are Chinese from now)');
	check((await p.prefs()).app_lang === 'zh-CN', 'premise: the choice is stored');
	await p.page.waitForTimeout(LATE_MS + 3000); // the words have arrived, 1.5 s after the wait gave up
	const lang = await p.page.evaluate(() => document.documentElement.lang);
	check(lang === 'zh-CN', `the words came after ${LATE_MS / 1000} s: the screen is in the chosen language (it is "${lang}")`);
	check((await p.page.locator('#page').innerText()).includes('翻译由机器辅助完成'), 'the page is drawn in Chinese');
	await p.close();
} catch (e) {
	check(false, 'the check itself threw: ' + (e && e.stack || e));
}
await h.close();
process.exit(bad ? 1 : 0);
