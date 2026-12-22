// About: the licence texts packed with the app open from the page.
// Run: node test/about_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, review } from './support/review_final5_opus.mjs';

await review(async ({ h, check }) => {
	const p = await h.open({ viewport: PHONE, hash: '#/about', answers: ANSWERS });
	await p.page.click('#about_lic');
	await p.page.waitForSelector('dialog[open] pre.lic');
	const r = await p.page.evaluate(() => ({ t: [...document.querySelectorAll('dialog[open] pre.lic')].map((x) => x.textContent), wide: document.querySelector('dialog[open]').scrollWidth <= innerWidth }));
	check(r.t.length === 4 && r.t.every((x) => x.length > 500 && /copyright/i.test(x)), 'four licence texts are shown');
	check(r.wide, 'no text runs off the screen');
	await p.close();
});
