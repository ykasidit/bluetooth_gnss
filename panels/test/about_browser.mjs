// About: the licence texts packed with the app open from the page.
// Run: node test/about_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, review } from './support/review_final5_opus.mjs';

await review(async ({ h, check }) => {
	const p = await h.open({ viewport: PHONE, hash: '#/about', answers: ANSWERS });
	await p.page.click('#about_privacy');
	await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'open_url'));
	check((await p.calls('open_url'))[0].args.url === 'https://www.clearevo.com/privacy', 'the privacy policy opens from the page');
	await p.page.click('#about_lic');
	await p.page.waitForSelector('dialog[open] pre.lic');
	const r = await p.page.evaluate(() => ({ t: [...document.querySelectorAll('dialog[open] pre.lic')].map((x) => x.textContent), wide: document.querySelector('dialog[open]').scrollWidth <= innerWidth }));
	check(r.t.length === 5 && r.t.every((x) => x.length > 500 && /copyright/i.test(x)), 'five licence texts are shown');
	check(r.wide, 'no text runs off the screen');
	await p.close();
});
