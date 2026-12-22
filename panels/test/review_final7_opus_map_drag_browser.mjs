// Final review round 7 (reviewer Opus) O2: the full-screen map cannot be dragged away while it follows a 10 Hz
// receiver. pages/map.js paint() calls jumpTo at every view state while following; a jumpTo between the finger's touch
// and MapLibre's dragstart resets the gesture, and the rest of that swipe does nothing (follow stays on, the map does
// not move). At 10 Hz a view comes in that gap of nearly every swipe. The deleted Dart map let go at once.
// The check puts one view 30 ms after the touch, 1 Hz and 10 Hz receivers alike.
// Run: node test/review_final7_opus_map_drag_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, VIEW, review } from './support/review_final5_opus.mjs';

await review(async ({ h, check }) => {
	for (const during of [false, true]) {
		const p = await h.open({ prefs: { map_base: 'osm' }, answers: ANSWERS, viewport: PHONE, hash: '#/fullmap' });
		await p.page.waitForSelector('.fmmap canvas');
		await p.send(VIEW);
		await p.page.waitForSelector('[aria-label^="Receiver position"]');
		await p.page.waitForTimeout(1000);
		check(await p.page.getAttribute('#fmfollow', 'aria-pressed') === 'true', 'the map follows the receiver (premise)');
		const b = await p.page.locator('.fmmap').boundingBox();
		const x = b.x + b.width / 4, y = b.y + b.height / 2 + 50;
		const c = await p.page.context().newCDPSession(p.page);
		const touch = (type, dx) => c.send('Input.dispatchTouchEvent', { type, touchPoints: dx === null ? [] : [{ x: x + dx, y }] });
		await touch('touchStart', 0);
		if (during) {
			await p.page.waitForTimeout(30);
			const w = structuredClone(VIEW);
			w.view.pos.marker = [35.680001, 139.76];
			w.view.pos.antenna = w.view.pos.marker;
			await p.send(w);
			await p.page.waitForTimeout(50);
		}
		for (let i = 1; i <= 20; i++) {
			await touch('touchMove', i * 8);
			await p.page.waitForTimeout(16);
		}
		await touch('touchEnd', null);
		await p.page.waitForTimeout(400);
		check(await p.page.getAttribute('#fmfollow', 'aria-pressed') === 'false',
			`a 160 px swipe moves the map and ends following${during ? ', also when a position arrives just after the finger lands' : ' (premise: no position during it)'}`);
		await p.close();
	}
});
