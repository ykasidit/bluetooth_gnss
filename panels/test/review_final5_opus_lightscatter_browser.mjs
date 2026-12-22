// Final review round 5 (reviewer Opus) O7: Position scatter in the light look: the CEP50 and CEP95 rings and the mean's
// cross are drawn in the navy look's near white (pages/scatter.js COL.ring '#e6edf5') on the light card, so they, and
// their keys in the legend, are not seen; so is the "North" line of the deviation chart (DEV, the dark set only). The
// Dart page took the look's text colour and had a second set of line colours. 3 to 1 is asked here (WCAG, graphics).
// Run: node test/review_final5_opus_lightscatter_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, PREFS, contrast, review } from './support/review_final5_opus.mjs';

const SAMPLES = (args) => {
	const rows = [];
	for (let i = 0; i < 300; i++)
		rows.push([13.75 + ((i % 3) - 1) * 9e-6, 100.5 + ((i % 5) - 2) * 9e-6, 10 + (i % 2), 4, 1000000 + i * 1000]);
	return { gen: 1, first_ms: rows[0][4], rows: rows.filter((r) => r[4] > args.after_ms) };
};
await review(async ({ h, check }) => {
	for (const look of ['navy', 'light']) {
		const p = await h.open({ prefs: { ...PREFS, app_theme: look }, answers: { ...ANSWERS, view_samples: SAMPLES }, viewport: PHONE, hash: '#/scatter' });
		await p.page.waitForFunction(() => document.querySelector('svg.dev') && document.querySelector('svg.plot circle[stroke-width="2"]'), null, { timeout: 8000 });
		const lines = await p.page.evaluate(() => {
			const sc = document.querySelector('svg.plot'), dev = document.querySelector('svg.dev');
			const st = (e) => getComputedStyle(e).stroke;
			const d = [...dev.querySelectorAll('path')].map(st);
			return [['the CEP50 ring', st(sc.querySelector('circle[stroke-width="2"]'))], ['the CEP95 ring', st(sc.querySelector('circle[stroke-dasharray]'))],
				['the 95 % ellipse', st(sc.querySelector('ellipse'))], ['the East line', d[0]], ['the North line', d[1]], ['the Up line', d[2]]];
		});
		for (const [name, colour] of lines) {
			const c = await contrast(p, 'svg.plot', colour);
			check(c >= 3, `${look}: ${name} is seen: contrast ${c} to 1`);
		}
		await p.close();
	}
});
