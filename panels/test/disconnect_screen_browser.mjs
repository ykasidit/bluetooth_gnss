// After a Disconnect the main screen is short (owner, 2026-12-23: "it shortens ... I think the app hang or not"):
// it starts at its top, comes up into place and says that and when the session ended; not at a start, not after a
// new Connect, not while a new receiver waits. Never an old position (the cards are gone, not greyed).
// Run: node test/disconnect_screen_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

const SAY = { en: /^Disconnected at \d\d:\d\d$/, ja: /^\d\d:\d\d に切断しました$/ };

await review(async ({ check, open }) => {
	for (const lang of ['en', 'ja'])
		for (const height of [640, 480]) {
			const p = await open({ lang, connected: true, viewport: { width: 360, height } });
			const pg = p.page;
			await pg.evaluate(() => window.scrollTo(0, 1500));
			await pg.waitForTimeout(200);
			const before = await pg.evaluate(() => Math.round(window.scrollY));
			await pg.evaluate(() => {
				window.__moved = 0;
				const a = Element.prototype.animate;
				Element.prototype.animate = function (...x) {
					if (this.id === 'idle')
						window.__moved++;
					return a.apply(this, x);
				};
				document.getElementById('disconnect').click();
			});
			await pg.waitForSelector('#idle', { state: 'visible' });
			await pg.waitForTimeout(500);
			const at = await pg.evaluate(() => ({ y: window.scrollY, c: document.getElementById('connect').getBoundingClientRect().bottom, moved: window.__moved,
				conn: [...document.querySelectorAll('#page-main .conn')].filter((e) => e.checkVisibility()).length, say: document.getElementById('iended').innerText }));
			check(before > 500 && at.y === 0 && at.c <= height, `${lang} ${height}: from ${before} px down to the top, Connect in sight (y ${at.y}, ${Math.round(at.c)})`);
			check(SAY[lang].test(at.say), `${lang} ${height}: it says "${at.say}"`);
			check(at.moved === 1 && at.conn === 0, `${lang} ${height}: the card comes up once (${at.moved}), no card of the session is left (${at.conn})`);
			await pg.waitForTimeout(2300);
			check(await pg.evaluate(() => window.__moved) === 1 && await pg.isVisible('#iended'), `${lang} ${height}: the next check moves nothing and the line stays`);
			if (height === 640) {
				await pg.click('#connect');
				await pg.waitForSelector('#status', { state: 'visible' });
				check(!(await pg.isVisible('#iended')), `${lang}: connected again: the line is gone`);
			}
			await p.close();
		}

	// disconnected while another page is open: back on the main screen it is at its top
	const q = await open({ connected: true });
	await q.page.evaluate(() => window.scrollTo(0, 1500));
	await q.page.waitForTimeout(200);
	await q.page.evaluate(() => {
		location.hash = '#/about';
	});
	await q.page.waitForSelector('#page .pagebar');
	await q.page.evaluate(() => {
		window.__conn = false;
	});
	await q.page.waitForTimeout(2600);
	await q.page.click('#page .pagebar .back');
	await q.page.waitForSelector('#idle', { state: 'visible' });
	await q.page.waitForTimeout(300);
	check(await q.page.evaluate(() => window.scrollY) === 0 && SAY.en.test(await q.page.innerText('#iended')), 'ended behind another page: the main screen is at its top and says so');
	await q.close();

	const n = await open({});
	check(!(await n.page.isVisible('#iended')), 'no session in this run: no line');
	await n.close();
});
