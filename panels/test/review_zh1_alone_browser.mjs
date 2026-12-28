// Review zh round 1 (Fable), finding 2: a Chinese row title or heading that wraps leaves its last character alone on a
// line (R13-A / R16-A's rule for Japanese: a heading never breaks before one last character; Japanese has its phrase
// table, the Chinese tables have none and no CSS keeps two characters together). Seen at 360 px: Traditional at the
// default text size on Settings ("將 DEMO 位置傳送給其他應用程" / "式"), Simplified at text size 1.5 on Settings,
// Recording, Output and the receiver picker.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review, PREFS } from './support/review_ui2.mjs';
import { textZoom } from './support/text_zoom.mjs';

const PAGES = ['#/', '#/settings', '#/settings/look', '#/settings/mock', '#/settings/recording', '#/settings/alarms', '#/settings/experimental', '#/outputs',
	'#/settingsfile', '#/ntrip', '#/picker', '#/share', '#/help', '#/guide'];
/** Titles whose last line holds one character. */
const alone = () => {
	const out = [];
	for (const e of document.querySelectorAll('h1, h2, h3, .rt, button:not(.iconbtn), summary')) {
		if (!e.checkVisibility())
			continue;
		for (const n of e.childNodes) {
			if (n.nodeType !== 3 || !/[\u4e00-\u9fff]/.test(n.nodeValue))
				continue;
			const tops = [], r = document.createRange();
			for (let i = 0; i < n.nodeValue.length; i++) {
				if (/\s/.test(n.nodeValue[i]))
					continue;
				r.setStart(n, i);
				r.setEnd(n, i + 1);
				const b = r.getBoundingClientRect();
				if (b.width > 0)
					tops.push(b.top);
			}
			if (tops.length < 3)
				continue;
			const last = tops[tops.length - 1];
			if (Math.abs(tops[0] - last) > 4 && tops.filter((t) => Math.abs(t - last) < 4).length === 1)
				out.push(n.nodeValue.trim().slice(0, 40));
		}
	}
	return out;
};

await review(async ({ check, open }) => {
	for (const [lang, zoom] of [['zh-TW', 1], ['zh-HK', 1], ['zh-CN', 1], ['zh-CN', 1.5]]) {
		const p = await open({ prefs: { ...PREFS, app_lang: 'auto', exp_on: true }, lang, viewport: { width: 360, height: 720 } });
		check(await p.page.evaluate(() => document.documentElement.lang) === lang, `premise: the page is in ${lang}`);
		for (const h of PAGES) {
			await p.go(h);
			await p.page.waitForTimeout(450);
			if (zoom !== 1) {
				await textZoom(p.page, zoom);
				await p.page.waitForTimeout(100);
			}
			const left = await p.page.evaluate(alone);
			check(left.length === 0, `${lang}, text ${zoom}, ${h}: no title ends with one character alone on a line ${JSON.stringify(left)}`);
		}
		await p.close();
	}
});
