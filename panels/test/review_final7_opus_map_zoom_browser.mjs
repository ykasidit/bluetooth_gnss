// Final review round 7 (reviewer Opus) O3: the full-screen map's + and - (and North up) barely work while it follows a
// 10 Hz receiver. mapCommand eases the zoom over 200 ms; paint()'s jumpTo at the next position (every 100 ms) stops the
// ease where it is. Three taps on + should be three levels, as with a still receiver.
// Run: node test/review_final7_opus_map_zoom_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, VIEW, review } from './support/review_final5_opus.mjs';

await review(async ({ h, check }) => {
	for (const hz of [0, 10]) {
		const p = await h.open({ prefs: { map_base: 'osm' }, answers: ANSWERS, viewport: PHONE, hash: '#/fullmap' });
		await p.page.waitForSelector('.fmmap canvas');
		await p.send(VIEW);
		await p.page.waitForSelector('[aria-label^="Receiver position"]');
		await p.page.waitForTimeout(1000); // the first position is shown at zoom 18
		if (hz)
			await p.page.evaluate(([v, ms]) => {
				let n = 0;
				setInterval(() => {
					const w = structuredClone(v);
					w.view.pos.marker = [35.68 + ++n * 1e-6, 139.76];
					w.view.pos.antenna = w.view.pos.marker;
					window.btgnss.onmessage({ data: JSON.stringify(w) });
				}, ms);
			}, [VIEW, 1000 / hz]);
		for (let i = 0; i < 3; i++) {
			await p.page.click('#fmzout');
			await p.page.waitForTimeout(600);
		}
		await p.go('#/'); // the page stores where it was left
		await p.page.waitForFunction(() => typeof window.__prefs.map_last_view === 'string');
		const zoom = Number((await p.prefs()).map_last_view.split(',')[2]);
		check(Math.abs(zoom - 15) < 0.2, `${hz ? hz + ' Hz receiver' : 'no new position (premise)'}: three taps on - go from zoom 18 to 15: ${zoom}`);
		await p.close();
	}
});
