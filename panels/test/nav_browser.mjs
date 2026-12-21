// The page frame (phase 4): menu, a page opened by its address and by the menu, Back through the shell's
// {k:"back"}, the language from the stored setting. Run: node test/nav_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
const fail = (m) => {
	console.log('FAIL: ' + m);
	process.exitCode = 1;
};
try {
	const p = await h.open({ answers: { app_info: { version: '2026.12.200' } } });
	if (await p.page.isVisible('#menubtn')) // a wide screen has the menu beside the page
		await p.page.click('#menubtn');
	if (await p.page.locator('#menu').isHidden())
		fail('the menu does not open');
	await p.page.click('#menu a[href="#/about"]');
	await p.page.waitForSelector('#page main.page');
	const t = await p.text('#page');
	if (!t.includes('2026.12.200'))
		fail('the About page shows no version: ' + t);
	if (!(await p.page.locator('#page-main').isHidden()))
		fail('the main screen stays shown under a page');
	await p.send({ k: 'back' });
	await p.page.waitForFunction(() => !document.getElementById('page-main').hidden);
	const done = (await p.page.evaluate(() => window.__posted.filter((m) => m.k === 'back_done')));
	if (done.length !== 1 || done[0].leave !== false)
		fail('Back on a page must not leave: ' + JSON.stringify(done));
	await p.send({ k: 'back' });
	const done2 = (await p.page.evaluate(() => window.__posted.filter((m) => m.k === 'back_done')));
	if (done2.length !== 2 || done2[1].leave !== true)
		fail('Back on the main screen leaves: ' + JSON.stringify(done2));
	if (p.errors.length)
		fail('page errors: ' + p.errors.join(' | '));
	await p.close();

	const j = await h.open({ prefs: { app_lang: 'ja' }, answers: { app_info: { version: 'x' } }, hash: '#/about' });
	await j.page.waitForSelector('#page main.page');
	const lang = await j.page.evaluate(() => document.documentElement.lang);
	if (lang !== 'ja')
		fail('the stored language is not used: ' + lang);
	await j.close();
	// a wide screen (lib/home.dart wideLayoutWidth 900): the menu stands beside the page, always, and never covers it
	const w = await h.open({ prefs: {}, answers: { app_info: { version: 'x' } }, viewport: { width: 1280, height: 720 } });
	await w.page.waitForSelector('#menu nav a[data-page=about]', { state: 'visible' });
	await w.page.click('#menu nav a[data-page=about]');
	await w.page.waitForSelector('#page main.page');
	const g = await w.page.evaluate(() => ({ menu: document.getElementById('menu').getBoundingClientRect().right, page: document.getElementById('page').getBoundingClientRect().left,
		btn: document.getElementById('menubtn').getClientRects().length, wide: document.documentElement.scrollWidth,
		off: [...document.querySelectorAll('#menu .sec')].map((b) => /** @type {HTMLButtonElement} */ (b).disabled) }));
	if (g.menu > g.page || g.btn !== 0 || g.wide > 1280)
		fail('the wide menu: ' + JSON.stringify(g));
	if (g.off.join() !== [false, true, true, true, true, true, true].join())
		fail('not connected, only Status can be jumped to: ' + g.off.join());
	await w.page.setViewportSize({ width: 412, height: 800 });
	await w.page.waitForSelector('#menu', { state: 'hidden' });
	await w.close();
	if (!process.exitCode)
		console.log('ok: menu, pages, Back and the stored language');
} finally {
	await h.close();
}
