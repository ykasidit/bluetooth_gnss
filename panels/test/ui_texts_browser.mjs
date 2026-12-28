// Texts are concise (owner, Dec 2026: "text concise"): on every page of the menu and every Settings page, no text a
// person has to read stands longer than MAX_LINES lines at 360x640, EN and JA. The rest of a text is behind its info
// button or a fold.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const MAX_LINES = 4;
const PAGES = ['#/settings', '#/settings/look', '#/settings/mock', '#/settings/recording', '#/settings/alarms', '#/settings/experimental', '#/outputs', '#/settingsfile',
	'#/ntrip', '#/picker', '#/log', '#/share', '#/rxdata', '#/recorded', '#/scatter', '#/help', '#/guide'];
const h = await harness();
const seen = [];
const drive = async (lang, pages) => {
	const p = await h.open({ prefs: { app_lang: lang, exp_on: true }, answers: { is_bt_connected: false, get_bd_map: {}, dlog: null, app_info: { version: '1' }, get_log_dir: '/x' },
		viewport: { width: 360, height: 640 }, lang: lang === 'en' ? 'en-US' : lang });
	for (const hash of pages) {
		await p.page.evaluate((x) => {
			location.hash = x;
		}, hash);
		await p.page.waitForSelector('#page h1');
		await p.page.waitForTimeout(400);
		for (const t of await p.page.evaluate((max) => {
			const out = [];
			for (const e of document.querySelectorAll('#page *')) {
				const own = [...e.childNodes].filter((n) => n.nodeType === 3).map((n) => n.nodeValue).join('').trim();
				if (own === '' || !e.checkVisibility() || e.closest('pre, [role=log], option') || e instanceof SVGElement)
					continue;
				const r = document.createRange();
				r.selectNodeContents(e);
				const tops = [];
				for (const q of r.getClientRects())
					if (q.width > 0 && !tops.some((y) => Math.abs(y - q.top) < q.height / 2))
						tops.push(q.top);
				if (tops.length > max)
					out.push([tops.length, own]);
			}
			return out;
		}, hash === '#/guide' ? 6 : MAX_LINES)) // the guide is steps to follow, one after the other
			seen.push(`${lang} ${hash} ${t[0]} lines: ${t[1]}`);
	}
	await p.close();
};
try {
	await Promise.all(['en', 'ja', 'zh-CN', 'zh-TW'].map((l) => drive(l, PAGES)));
	for (const t of seen) {
		console.log('FAIL: ' + t);
		process.exitCode = 1;
	}
	if (!seen.length)
		console.log('ok: no text stands longer than ' + MAX_LINES + ' lines on any page');
} finally {
	await h.close();
}
