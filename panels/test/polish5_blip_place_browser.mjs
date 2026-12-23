// Polish review 5 (reviewer Fable): the link drops for a few seconds while the person reads another page (Log, About)
// and auto-reconnect brings it back. Nothing of the main screen was seen meanwhile and it is as long as before, but
// 'maintop' (sent for every Connected -> not Connected, also a lost link that is retried) has set its kept place to
// 0: Back lands at the top, not at the section the person left (before this change it came back to its place).
// Run: node test/polish5_blip_place_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PREFS, VIEW, review } from './support/review_ui2.mjs';

const BLIP = {
	...ANSWERS,
	is_auto_reconnecting: () => window.__retry === true,
	session_info: () => (window.__conn || window.__retry ? { reconnect_secs: 15 } : null),
};

await review(async ({ h, check }) => {
	const p = await h.open({ prefs: { ...PREFS, reconnect: true }, answers: BLIP, viewport: { width: 360, height: 640 } });
	const pg = p.page;
	await pg.route(/^https:/, (r) => r.abort());
	await pg.evaluate(() => {
		window.__conn = true;
	});
	await pg.waitForTimeout(2400);
	await p.send(VIEW);
	await pg.waitForTimeout(400);
	await pg.evaluate(() => window.scrollTo(0, 1200));
	await pg.waitForTimeout(200);
	const before = await pg.evaluate(() => Math.round(window.scrollY));
	await pg.evaluate(() => {
		location.hash = '#/about';
	});
	await pg.waitForSelector('#page .pagebar');
	await pg.evaluate(() => Object.assign(window, { __conn: false, __retry: true })); // the link is lost, the service tries again
	await pg.waitForTimeout(2600);
	await pg.evaluate(() => Object.assign(window, { __conn: true, __retry: false })); // and has it back
	await pg.waitForTimeout(2600);
	await p.send(VIEW);
	await pg.click('#page .pagebar .back');
	await pg.waitForSelector('#status', { state: 'visible' });
	await pg.waitForTimeout(800);
	const y = await pg.evaluate(() => Math.round(window.scrollY));
	check(before > 500 && Math.abs(y - before) < 4, `a link lost and back behind another page: the main screen is where it was left (${before} px), not at ${y}`);
	await p.close();
});
