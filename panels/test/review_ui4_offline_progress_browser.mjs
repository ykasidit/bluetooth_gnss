// UI review round 4 (reviewer Fable) R4-01: a download that starts is seen to start. Full-screen map > Offline maps on a
// 360 x 640 phone: with the address typed, "Download the area on the map" is the last thing on the screen. A tap on it
// greys it out - and that is all the person sees: Cancel, the progress bar and "Downloading: 1.0 MB of 4.0 MB" stand
// under the screen's edge (648, 713 and 731 px of 640). The standing rule of the page reviews: an answer appears where
// the person looks (scrolled into view, or a notice). On a tablet they are in sight (must keep).
// Run: node test/review_ui4_offline_progress_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

await review(async ({ check, open }) => {
	for (const [w, h, lang] of [[1280, 800, 'en'], [360, 640, 'en'], [360, 640, 'ja']]) {
		const p = await open({ viewport: { width: w, height: h }, connected: true, lang });
		const pg = p.page;
		await p.go('#/fullmap?offline=1');
		await pg.waitForSelector('#offurl');
		await pg.waitForTimeout(1200);
		await pg.fill('#offurl', 'https://example.org/m.pmtiles');
		await pg.waitForFunction(() => !(/** @type {HTMLButtonElement} */ (document.querySelector('#offget')).disabled));
		const seen = () => pg.evaluate(() => {
			const inView = (e) => {
				if (!e || !e.checkVisibility())
					return false;
				const r = e.getBoundingClientRect();
				return r.height > 0 && r.top >= 0 && r.bottom <= innerHeight;
			};
			const prog = /** @type {HTMLElement[]} */ ([...document.querySelectorAll('#page progress, #page [role=progressbar]')]).filter((e) => e.checkVisibility());
			const words = /** @type {HTMLElement[]} */ ([...document.querySelectorAll('#page [role=status], #notice')]).filter((e) => e.checkVisibility() && /\d/.test(e.textContent || '') && /MB/.test(e.textContent || ''));
			const stop = /** @type {HTMLElement[]} */ ([...document.querySelectorAll('#page button')]).filter((b) => b.checkVisibility() && /^(Cancel|キャンセル)$/.test((b.textContent || '').trim()));
			const y = (l) => l.map((e) => Math.round(e.getBoundingClientRect().top)).join('/') || 'none';
			const g = /** @type {HTMLElement} */ (document.querySelector('#offget')).getBoundingClientRect();
			return { get: g.top >= 0 && g.top + g.height / 2 < innerHeight, // its words are on the screen
				 progress: prog.some(inView), words: words.some(inView), cancel: stop.some(inView), at: `bar ${y(prog)}, words ${y(words)}, Cancel ${y(stop)} px of ${innerHeight}` };
		});
		const before = await seen();
		check(before.get, `premise ${w}x${h} ${lang}: the Download button is on the screen with the address typed`);
		await pg.click('#offget');
		await p.send({ k: 'offline_job', job: { phase: 'tiles', done: 1024 * 1024, total: 4 * 1024 * 1024, tiles: 0 } }); // the app's first report
		await pg.waitForTimeout(500);
		const a = await seen();
		check(a.progress || a.words, `${w}x${h} ${lang}: after the tap, the download's progress (its bar or its words) is on the screen: ${a.at}`);
		check(a.cancel, `${w}x${h} ${lang}: and the way to stop it: ${a.at}`);
		await p.close();
	}
});
