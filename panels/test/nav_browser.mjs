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
	if (!process.exitCode)
		console.log('ok: menu, pages, Back and the stored language');
} finally {
	await h.close();
}
