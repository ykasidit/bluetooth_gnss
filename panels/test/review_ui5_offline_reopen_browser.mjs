// UI review round 5 (reviewer Fable) R5-02: a running download is in sight however its panel is reached. Round 4's fix
// scrolls the progress and Cancel into view when a download begins with the panel open. On a 360 x 640 phone the same
// screen is still reached two other ways with a download running, and then shows only a greyed-out "Download the area
// on the map" (Cancel 28 px, the bar and "Downloading: ..." about 100 px under the edge): (1) the main screen's Offline
// maps card says "Downloading: 1.0 MB of 4.0 MB" and its button "Choose area" opens the panel - the way a person goes
// to cancel it; (2) the full map was open with the panel closed when it began, and the panel is opened then.
// Run: node test/review_ui5_offline_reopen_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

const JOB = { k: 'offline_job', job: { phase: 'tiles', done: 1024 * 1024, total: 4 * 1024 * 1024, tiles: 0 } };

await review(async ({ check, open }) => {
	const seen = (pg) => pg.evaluate(() => {
		const inView = (e) => {
			if (!e.checkVisibility())
				return false;
			const r = e.getBoundingClientRect();
			return r.height > 0 && r.top >= 0 && r.bottom <= innerHeight;
		};
		const all = (sel) => /** @type {HTMLElement[]} */ ([...document.querySelectorAll(sel)]).filter((e) => e.checkVisibility());
		const prog = all('#page progress, #page [role=progressbar]');
		const words = all('#page [role=status], #notice').filter((e) => /MB/.test(e.textContent || ''));
		const stop = all('#page button').filter((b) => /^Cancel$/.test((b.textContent || '').trim()));
		const y = (l) => l.map((e) => Math.round(e.getBoundingClientRect().top)).join('/') || 'none';
		return { progress: prog.some(inView) || words.some(inView), cancel: stop.some(inView), there: stop.length > 0, at: `bar ${y(prog)}, words ${y(words)}, Cancel ${y(stop)} px of ${innerHeight}` };
	});
	{
		const p = await open({ connected: true });
		const pg = p.page;
		await p.send(JOB);
		await pg.waitForFunction(() => /Downloading/.test(document.querySelector('#offline')?.textContent || ''));
		await pg.locator('#offline button').click(); // "Choose area"
		await pg.waitForSelector('#offurl');
		await pg.waitForTimeout(1200);
		const a = await seen(pg);
		check(a.there, 'premise: from the main screen\'s Offline maps card, the panel opens with the download running (it has a Cancel)');
		check(a.progress && a.cancel, `opened from the main screen's card: the download's progress and Cancel are on the screen: ${a.at}`);
		await p.close();
	}
	{
		const p = await open({ connected: true });
		const pg = p.page;
		await p.go('#/fullmap');
		await pg.waitForSelector('#fmoffbtn');
		await pg.waitForTimeout(1000);
		await p.send(JOB); // it begins while the panel is closed
		await pg.waitForTimeout(300);
		await pg.click('#fmoffbtn');
		await pg.waitForTimeout(600);
		const b = await seen(pg);
		check(b.there, 'premise: the panel, opened after the download began, has a Cancel');
		check(b.progress && b.cancel, `panel opened after the download began: its progress and Cancel are on the screen: ${b.at}`);
		await p.close();
	}
});
