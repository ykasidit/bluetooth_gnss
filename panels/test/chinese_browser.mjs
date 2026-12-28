// Chinese (Dec 2026): on a phone set to Chinese the screen is in that Chinese by itself; Settings > Look and language
// changes it at once, tells Java, and the last choice wins while the words are still being read; no page of the menu or
// Settings keeps an English sentence. SHOTS=<dir> writes a picture of each page.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review, PREFS } from './support/review_ui2.mjs';

const PAGES = ['#/', '#/settings', '#/settings/look', '#/settings/mock', '#/settings/recording', '#/settings/alarms', '#/settings/experimental', '#/outputs', '#/settingsfile',
	'#/ntrip', '#/picker', '#/log', '#/share', '#/rxdata', '#/recorded', '#/scatter', '#/help', '#/guide'];
const CASES = [['zh-CN', '连接', '设置'], ['zh-TW', '連線', '設定'], ['zh-HK', '連線', '設定'], ['yue-Hant-HK', '連線', '設定']];
/** Sentences left in English: three or more English words in a row that are no name. */
const english = () => {
	const out = [];
	for (const e of document.querySelectorAll('body *')) {
		if (!e.checkVisibility() || e.closest('pre, [role=log], script, style, [lang=en], .maplibregl-map, a'))
			continue;
		const own = [...e.childNodes].filter((n) => n.nodeType === 3).map((n) => n.nodeValue).join(' ').trim();
		if (/(?:\b[a-z]{2,}\b[ ,]+){2,}[a-z]{2,}/.test(own) && !/[\u4e00-\u9fff]/.test(own))
			out.push(own.slice(0, 80));
	}
	return out;
};

await review(async ({ check, open }) => {
	const shots = process.env.SHOTS;
	await Promise.all(CASES.map(async ([lang, connect, settings]) => {
		const p = await open({ prefs: { ...PREFS, app_lang: 'auto', exp_on: true }, lang, viewport: { width: 360, height: 720 }, connected: lang === 'zh-CN' });
		await p.page.waitForTimeout(500);
		const want = lang === 'yue-Hant-HK' ? 'zh-HK' : lang;
		check(await p.page.evaluate(() => document.documentElement.lang) === want, `${lang}: the page is in ${want}`);
		check((await p.page.locator('body').innerText()).includes(connect), `${lang}: the main screen says ${connect}`);
		if (lang === 'zh-CN')
			check(await p.page.evaluate(() => document.getElementById('hmap').getBoundingClientRect().height) < 30, 'the title of two characters stays on one line');
		for (const h of PAGES) {
			await p.page.evaluate((x) => {
				location.hash = x;
			}, h);
			await p.page.waitForTimeout(450);
			const left = await p.page.evaluate(english);
			check(left.length === 0, `${lang} ${h}: no English sentence ${JSON.stringify(left)}`);
			if (h === '#/settings')
				check((await p.page.locator('#page h1').innerText()).includes(settings), `${lang}: ${settings}`);
			if (shots)
				await p.page.screenshot({ path: `${shots}/${want}_${h.replace(/\W+/g, '_') || 'main'}.png`, fullPage: true });
		}
		await p.close();
	}));
	// the choice: at once, told to Java, the last one wins
	const p = await open({ prefs: { ...PREFS, app_lang: 'auto' }, lang: 'en-US' });
	await p.page.evaluate(() => {
		location.hash = '#/settings/look';
	});
	const row = p.page.locator('#page select').first();
	await row.waitFor();
	check((await row.locator('option').allInnerTexts()).join().includes('简体中文,繁體中文 (台灣),繁體中文 (香港)'), 'Language is the first row, with the three Chinese ones');
	await row.selectOption({ label: '简体中文' });
	await p.page.waitForFunction(() => document.documentElement.lang === 'zh-CN');
	check((await p.page.locator('#page').innerText()).includes('翻译由机器辅助完成'), 'the page is drawn again in Chinese');
	await p.page.evaluate(() => {
		const s = document.querySelector('#page select');
		for (const v of [5, 2]) { // zh-HK, ja
			s.selectedIndex = v;
			s.dispatchEvent(new Event('change', { bubbles: true }));
		}
	});
	await p.page.waitForTimeout(800);
	check(await p.page.evaluate(() => document.documentElement.lang) === 'ja', 'zh-HK then ja at once: Japanese stays');
	await p.close();
});
