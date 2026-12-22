// Final review round 5 (reviewer Opus) O10: Position scatter, "Deviation from the mean over time": the top scale label
// ("+2 m") is cut through the middle by the drawing's edge (pages/scatter.js deviationSvg: baseline at y 4, 11 high),
// in every look and size, and the labels are stretched with the drawing (preserveAspectRatio none): about half their
// width on a 360 px phone, three quarters on a 1280 px tablet. The scale is the one thing that says how large the deviation is.
// Run: node test/review_final5_opus_devscale_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, PREFS, review } from './support/review_final5_opus.mjs';

const SAMPLES = (args) => {
	const rows = [];
	for (let i = 0; i < 300; i++)
		rows.push([13.75 + ((i % 3) - 1) * 9e-6, 100.5 + ((i % 5) - 2) * 9e-6, 10 + (i % 2), 4, 1000000 + i * 1000]);
	return { gen: 1, first_ms: rows[0][4], rows: rows.filter((r) => r[4] > args.after_ms) };
};
await review(async ({ h, check }) => {
	for (const viewport of [PHONE, { width: 1280, height: 720 }]) {
		const p = await h.open({ prefs: PREFS, answers: { ...ANSWERS, view_samples: SAMPLES }, viewport, hash: '#/scatter' });
		await p.page.waitForSelector('svg.dev text', { timeout: 8000 });
		const r = await p.page.evaluate(() => {
			const s = /** @type {SVGSVGElement} */ (document.querySelector('svg.dev')), t = [...s.querySelectorAll('text')].find((x) => x.textContent.startsWith('+')), m = s.getScreenCTM();
			const b = t.getBoundingClientRect(), o = s.getBoundingClientRect();
			return { text: t.textContent, cut: Math.round(o.top - b.top), high: Math.round(b.height), stretch: Math.round(m.a / m.d * 100) / 100 };
		});
		check(r.text.startsWith('+'), `${viewport.width}: the label is the top of the scale (premise): ${r.text}`);
		check(r.cut <= 3, `${viewport.width}: "${r.text}" is whole: ${r.cut} of its ${r.high} px are above the drawing`); // 3: the empty top of the line box
		check(r.stretch > 0.8 && r.stretch < 1.25, `${viewport.width}: the labels keep their shape: width is ${r.stretch} of the height's scale`);
		await p.close();
	}
});
