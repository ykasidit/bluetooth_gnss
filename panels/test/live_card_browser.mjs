// The main screen's Live data card and the Share button beside Disconnect (owner, 2026-12-24): the card under Receiver
// details, folded, asks for nothing until it is open, then once a second; a tapped line opens the page paused at it; the
// menu has Live data right after Receiver details; the Share button is lit while a share runs and opens the Share page.
// SHOTS=/abs/dir writes pictures. Run: node test/live_card_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, review } from './support/review_ui2.mjs';
import { installLive, liveAnswers, sleepMs } from './support/rx_fake.mjs';

const LINK = 'https://www.clearevo.com/btgnss/?view=rRrRrRrRrRrRrRrRrRrRr1#k=AAECAwQFBgcICQoLDA0ODw';

Object.assign(ANSWERS, liveAnswers, { share_status: () => window.__share || { state: 'off', viewers: 0 } });

await review(async ({ check, open }) => {
	for (const [lang, viewport, theme] of [['en', { width: 360, height: 760 }, 'navy'], ['ja', { width: 360, height: 760 }, 'light'], ['en', { width: 1280, height: 800 }, 'light']]) {
		const w = `${lang} ${viewport.width}`;
		const p = await open({ viewport, lang, connected: true, prefs: { app_theme: theme } });
		const shot = async (n) => process.env.SHOTS && p.page.screenshot({ path: `${process.env.SHOTS}/${n}_${lang}_${viewport.width}.png` });
		await installLive(p.page);
		await p.page.evaluate(() => {
			for (let i = 0; i < 30; i++)
				window.__epoch(i);
		});
		await sleepMs(300);
		check(await p.page.locator('#live').isVisible() && await p.page.evaluate(() => document.getElementById('details').nextElementSibling.id === 'live'), `${w}: the card stands under Receiver details`);
		check(!(await p.page.evaluate(() => window.__polls)), `${w}: a folded card asks for nothing`);
		await shot('main');
		await p.page.click('#live summary');
		await sleepMs(1300);
		check(await p.page.locator('#liverows .lcr').count() === 6, `${w}: the newest lines: ${await p.page.locator('#liverows .lcr').count()}`);
		const n = await p.page.evaluate(() => window.__polls);
		await sleepMs(2000);
		const m = await p.page.evaluate(() => window.__polls) - n;
		check(m >= 1 && m <= 3, `${w}: once a second: ${m}`);
		await p.page.locator('#live').scrollIntoViewIfNeeded();
		await shot('card');
		await p.page.locator('#liverows .lcr', { hasText: 'GNRMC' }).first().click();
		await p.page.waitForSelector('#lv_line:not([hidden])');
		check((await p.page.locator('#lv_line h2').textContent()).startsWith('GNRMC'), `${w}: a tapped line opens at it`);
		await sleepMs(500);
		await shot('line');
		await p.page.click('#lv_resume');
		await sleepMs(500);
		await shot('page');
		await p.go('#/');
		await p.page.evaluate(() => {
			document.getElementById('live').open = false;
			window.scrollTo(0, 0);
		});
		// the menu
		if (await p.page.locator('#menubtn').isVisible())
			await p.page.click('#menubtn');
		const rows = await p.page.locator('#menu nav > :is(a, button)').evaluateAll((a) => a.map((x) => x.dataset.page || x.getAttribute('href') || x.textContent));
		const i = rows.indexOf('rxdata');
		check(i > 0 && rows.length > i + 2, `${w}: Live data in the menu: ${rows}`);
		check((await p.page.locator('#menu nav > :is(a, button)').nth(i - 1).textContent()).match(/Receiver details|受信機の詳細/) !== null, `${w}: right after Receiver details`);
		await sleepMs(350);
		await shot('menu');
		await p.page.locator('#menu nav > :is(a, button)').nth(i - 1).click();
		await sleepMs(500);
		check(await p.page.evaluate(() => /** @type {any} */ (document.getElementById('details')).open), `${w}: Receiver details opens where the menu leads to it`);
		// the Share button
		await p.page.evaluate(() => window.scrollTo(0, 0));
		const b = p.page.locator('#sshare');
		check(await b.isVisible() && await b.getAttribute('aria-pressed') === 'false', `${w}: Share beside Disconnect, not lit`);
		await p.page.evaluate((link) => {
			/** @type {any} */ (window).__share = { state: 'live', viewers: 1, link };
		}, LINK);
		await sleepMs(2500);
		check(await b.getAttribute('aria-pressed') === 'true' && /Sharing live|ライブ共有中/.test(await b.textContent()), `${w}: lit while a share runs`);
		await shot('sharing');
		await b.click();
		await p.page.waitForSelector('#page:not([hidden]) h1');
		check(/Share live|ライブ共有/.test(await p.page.locator('#page h1').textContent()), `${w}: it opens the Share page`);
		const errs = p.errors.filter((e) => !e.includes('net::ERR_FAILED')); // the map's own fetches are cut off here
		check(!errs.length, `${w}: page errors: ${errs.join(' | ')}`);
		await p.close();
	}
});
