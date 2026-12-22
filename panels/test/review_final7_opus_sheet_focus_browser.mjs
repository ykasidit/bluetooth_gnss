// Final review round 7 (reviewer Opus) O6: the Map layers sheet draws all its rows again at every switch and base map
// choice (pages/map.js renderSheet, replaceChildren), so the control just used is gone and the focus falls out of the
// sheet: TalkBack or a keyboard starts over at the top after each tap (round 5's O8 on the place it left).
// Run: node test/review_final7_opus_sheet_focus_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, VIEW, review } from './support/review_final5_opus.mjs';

await review(async ({ h, check }) => {
	const p = await h.open({ prefs: { map_base: 'osm' }, answers: ANSWERS, viewport: PHONE, hash: '#/fullmap' });
	await p.page.waitForSelector('.fmmap');
	await p.send(VIEW);
	await p.page.click('#fmlayersbtn');
	for (const id of ['fmttrack', 'fmb_topo']) {
		await p.page.waitForSelector(`#${id}`);
		await p.page.focus(`#${id}`);
		const was = await p.page.isChecked(`#${id}`);
		await p.page.keyboard.press('Space');
		await p.page.waitForTimeout(500);
		check(await p.page.isChecked(`#${id}`) !== was, `${id} was switched (premise)`);
		const at = await p.page.evaluate(() => document.activeElement?.id || document.activeElement?.tagName);
		check(at === id, `the focus stays on ${id}: ${at}`);
	}
	await p.close();
});
