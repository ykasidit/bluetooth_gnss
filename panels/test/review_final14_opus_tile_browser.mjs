// Final review round 14 (reviewer Opus) F6: At a glance at 360 x 640 and Android's text size 1.5. The Fix tile's
// "Autonomous" (the everyday fix of a receiver without corrections) is one word wider than its tile in the default font
// and is not made to fit (index.html `.tile .tv`): its last letter is printed over the accuracy beside it. The Dart
// screen's rule (R15-A): "a value without a space (a number, one word) shrinks on one line".
// The WebView applies the system font scale as its text zoom: every font size times 1.5, the layout's px unchanged, as
// review_final4_fable_textsize_browser.mjs. At text 1.0 it fits (premise).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, VIEW, review } from './support/review_final5_opus.mjs';

await review(async ({ h, check }) => {
	for (const zoom of [1, 1.5]) {
		const p = await h.open({ prefs: { app_lang: 'en' }, viewport: PHONE, answers: ANSWERS });
		await p.page.route(/^https:/, (r) => r.abort());
		const v = structuredClone(VIEW);
		v.view.params.mock_location_set_accuracy = 3.2;
		await p.send(v);
		await p.page.waitForTimeout(500);
		await p.page.evaluate((z) => {
			const all = [...document.querySelectorAll('body *')].filter((e) => e instanceof HTMLElement);
			const px = all.map((e) => parseFloat(getComputedStyle(e).fontSize));
			all.forEach((e, i) => {
				/** @type {HTMLElement} */ (e).style.fontSize = px[i] * z + 'px';
			});
		}, zoom);
		await p.page.evaluate(() => document.fonts.ready);
		await p.send(v); // as the page repaints it
		await p.page.waitForTimeout(300);
		const m = await p.page.evaluate(() => [...document.querySelectorAll('#glance .tv')].slice(0, 2).map((e) => {
			const r = document.createRange();
			r.selectNodeContents(e);
			const b = r.getBoundingClientRect();
			return { t: e.textContent, left: Math.round(b.left), right: Math.round(b.right), top: Math.round(b.top), bottom: Math.round(b.bottom) };
		}));
		if (process.env.SHOT)
			await p.page.locator('#glance').screenshot({ path: `${process.env.SHOT}/tile_${zoom}.png` });
		const beside = m[0].top < m[1].bottom && m[1].top < m[0].bottom && m[1].left > m[0].left;
		check(m[0].t === 'Autonomous' && (!beside || m[0].right <= m[1].left), `text ${zoom}: "${m[0].t}" ends at ${m[0].right} px, "${m[1].t}" beside it starts at ${m[1].left} px`);
		await p.close();
	}
});
