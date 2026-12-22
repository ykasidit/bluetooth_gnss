// Final review round 5 (reviewer Opus) O2: the full-screen map's Offline maps button lies under Zoom in. The two
// button columns share the right edge (.fmlayers from the top, .fmzoom from the bottom, pages/map.js) and meet once the
// map is 320 px high: on every phone and tablet while the Offline maps panel is open (the button that closes it again
// zooms the map), and always on a phone held sideways (640 x 360), where the panel cannot be opened at all.
// Run: node test/review_final5_opus_offlinebtn_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, PREFS, VIEW, review, under } from './support/review_final5_opus.mjs';

await review(async ({ h, check }) => {
	for (const [name, viewport, open] of [['360x640', PHONE, true], ['1280x720', { width: 1280, height: 720 }, true], ['640x360', { width: 640, height: 360 }, false]]) {
		const p = await h.open({ prefs: PREFS, answers: ANSWERS, viewport, hash: '#/fullmap' });
		await p.page.waitForSelector('#fmoffbtn');
		await p.send(VIEW);
		await p.page.waitForTimeout(500);
		if (open) {
			const u = await under(p, '#fmoffbtn');
			check(u.hit, `${name}: the button can be tapped while the panel is closed (premise)`);
			await p.page.click('#fmoffbtn');
			await p.page.waitForSelector('#fmoff:not([hidden])');
		}
		const b = await p.page.locator('#fmoffbtn').boundingBox();
		await p.page.mouse.click(b.x + b.width / 2, b.y + b.height / 2);
		await p.page.waitForTimeout(300);
		const shown = await p.page.evaluate(() => !document.getElementById('fmoff').hidden);
		const u = await under(p, '#fmoffbtn');
		check(shown !== open, `${name}: a tap in the middle of Offline maps ${open ? 'closes' : 'opens'} the panel (on top there: ${u.by})`);
		await p.close();
	}
});
