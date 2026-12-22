// UI review round 2 (reviewer Fable) R2-08: the tablet's two columns close up when a card is not shown. With a
// receiver that is not a u-blox (a Garmin GLO: the u-blox card has nothing to show) the Corrections card stands alone
// in the left column with an empty half screen beside it, and Receiver details / Sent to Android start a new row
// under it: the empty u-blox card still takes its place in the grid. A card that shows nothing takes no room.
// Run: node test/review_ui2_tablet_gap_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

await review(async ({ check, open }) => {
	const p = await open({ viewport: { width: 1280, height: 800 }, connected: true, prefs: { disable_ntrip: true } });
	await p.page.waitForTimeout(2200); // the corrections card's own 2 s poll
	const m = await p.page.evaluate(() => {
		const main = /** @type {HTMLElement} */ (document.querySelector('#page-main'));
		const full = main.getBoundingClientRect().width;
		const cards = [...main.children].filter((e) => e.checkVisibility() && e.getBoundingClientRect().height > 8).map((e) => {
			const r = e.getBoundingClientRect();
			const h = e.querySelector('h2, summary');
			return { name: ((h && h.textContent) || e.id).trim(), left: r.left, right: r.right, top: r.top, bottom: r.bottom, half: r.width < full * 0.6 };
		});
		const halves = cards.filter((c) => c.half);
		const mid = main.getBoundingClientRect().left + full / 2;
		const alone = [];
		halves.forEach((c, i) => {
			const side = c.left < mid ? 'left' : 'right';
			const beside = halves.some((o) => o !== c && (o.left < mid ? 'left' : 'right') !== side && o.top < c.bottom && o.bottom > c.top);
			if (!beside && i < halves.length - 1) // not the last one: a card comes after it that could stand beside it
				alone.push(`${c.name} (${side}, the next card is ${halves[i + 1].name})`);
		});
		return { halves: halves.map((c) => c.name), alone };
	});
	check(m.halves.length >= 4, `premise: the main screen stands in two columns (${m.halves.join(', ')})`);
	check(m.alone.length === 0, `no card stands beside an empty half while a later card starts a new row; alone: ${m.alone.join('; ') || 'none'}`);
	await p.close();
});
