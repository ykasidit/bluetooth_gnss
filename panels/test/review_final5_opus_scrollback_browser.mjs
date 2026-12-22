// Final review round 5 (reviewer Opus) O9: a page opened from far down the main screen (or from far down Settings),
// then Back: the screen is at its top again (nav.js show() always scrolls to 0). The Dart pages were pushed over the
// screen, which stayed where it was; on a phone the person has to scroll down through several screens each time.
// Run: node test/review_final5_opus_scrollback_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, PREFS, VIEW, review } from './support/review_final5_opus.mjs';

await review(async ({ h, check }) => {
	const p = await h.open({ prefs: PREFS, answers: ANSWERS, viewport: PHONE });
	await p.page.waitForTimeout(500);
	await p.send(VIEW);
	await p.page.waitForTimeout(300);
	for (const [from, to] of [['the main screen', '#/scatter'], ['Settings', '#/ntrip']]) {
		if (from === 'Settings') {
			await p.go('#/settings');
			await p.page.waitForTimeout(500);
		}
		await p.page.evaluate(() => window.scrollTo(0, 700));
		await p.page.waitForTimeout(100);
		const y = await p.page.evaluate(() => window.scrollY);
		check(y > 600, `${from} is scrolled down (premise): ${y}`);
		await p.go(to);
		await p.page.waitForTimeout(500);
		await p.send({ k: 'back' });
		await p.page.waitForTimeout(700);
		const back = await p.page.evaluate(() => window.scrollY);
		check(Math.abs(back - y) < 100, `${from}: Back from ${to} returns to where it was (${y}): ${back}`);
	}
	await p.close();
});
