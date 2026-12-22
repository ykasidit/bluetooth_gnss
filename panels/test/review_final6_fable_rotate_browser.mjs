// Final review round 6 (reviewer Fable) F2: the Position scatter page's "Deviation from the mean over time" chart is
// drawn at the width the page had when the last sample came (pages/scatter.js chartWidth, read only in render(), and
// render() runs only for a new sample). With the samples standing (the receiver disconnected or without a fix - when
// the person looks at the plot), turning the phone leaves the chart at the other orientation's width: from landscape
// to portrait its labels are about half size (6 px), from portrait to landscape the chart fills half its card.
// Run: node test/review_final6_fable_rotate_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PREFS, review } from './support/review_final5_opus.mjs';

const rows = [];
for (let i = 0; i < 50; i++)
	rows.push([35.68 + Math.sin(i) * 1e-6, 139.76 + Math.cos(i) * 1e-6, 10 + i % 3, 4, 1766200000000 + i * 1000]);
/** The chart's drawn width against the width it was laid out for, and its label's height on screen. */
const chart = (p) => p.page.evaluate(() => {
	const s = document.querySelector('svg.dev');
	if (!s)
		return null;
	const t = s.querySelector('text');
	return { made: Number((s.getAttribute('viewBox') || '').split(' ')[2]), box: Math.round(s.getBoundingClientRect().width), label: Math.round(t.getBoundingClientRect().height * 10) / 10 };
});
await review(async ({ h, check }) => {
	// the session's samples stand: Java answers the same 50 each second
	const p = await h.open({ prefs: PREFS, answers: { ...ANSWERS, view_samples: { gen: 1, rows } }, viewport: { width: 640, height: 360 }, hash: '#/scatter' });
	await p.page.waitForSelector('svg.dev');
	const a = await chart(p);
	check(a !== null && Math.abs(a.made - a.box) <= 2 && a.label >= 10, 'landscape: the chart is drawn at its own width (premise): ' + JSON.stringify(a));
	await p.page.setViewportSize({ width: 360, height: 640 });
	await p.page.waitForTimeout(2500); // two of the page's 1 s rounds
	const b = await chart(p);
	check(b !== null && Math.abs(b.made - b.box) <= 2, `turned to portrait: the chart is drawn for the width it has now: made for ${b && b.made} px, shown in ${b && b.box} px`);
	check(b !== null && b.label >= 10, `turned to portrait: the chart's labels keep their size: ${b && b.label} px high (${a && a.label} before)`);
	await p.close();
});
