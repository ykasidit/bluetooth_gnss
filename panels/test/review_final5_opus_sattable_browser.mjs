// Final review round 5 (reviewer Opus) O5: main screen, Satellite table opened at Android's text size 1.5 on a 360 px
// phone, English, a GLONASS satellite in the list: the table is wider than its card and the screen (index.html
// #sattab), so the whole main screen scrolls sideways and the last column is cut. Text size as in
// review_final4_fable_textsize_browser.mjs; at 1.0 it fits (premise).
// Run: node test/review_final5_opus_sattable_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, PREFS, VIEW, review } from './support/review_final5_opus.mjs';

await review(async ({ h, check }) => {
	for (const zoom of [1, 1.5]) {
		const p = await h.open({ prefs: PREFS, answers: ANSWERS, viewport: PHONE });
		await p.page.waitForTimeout(500);
		await p.send(VIEW);
		await p.page.waitForFunction(() => document.querySelectorAll('#sattab tr').length > 2);
		await p.page.click('#hsattable');
		const r = await p.page.evaluate((z) => {
			const all = [...document.querySelectorAll('body *')].filter((e) => e instanceof HTMLElement);
			const sizes = all.map((e) => parseFloat(getComputedStyle(e).fontSize));
			all.forEach((e, i) => {
				/** @type {HTMLElement} */ (e).style.fontSize = (sizes[i] * z) + 'px';
			});
			const t = document.getElementById('sattab').getBoundingClientRect();
			return { page: document.documentElement.scrollWidth, right: Math.round(t.right), w: window.innerWidth };
		}, zoom);
		check(r.page <= r.w + 1 && r.right <= r.w, `text ${zoom}: the page fits ${r.w} px: page ${r.page}, the table ends at ${r.right}`);
		await p.close();
	}
});
