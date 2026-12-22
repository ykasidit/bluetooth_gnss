// UI review round 5 (reviewer Fable) R5-01: the mock location guide keeps its text off the screen's edge. The guide is
// on every first-time user's path (the big button "Show me how" opens it). Its opening paragraph ("Android takes
// positions from another app only when ...") and the notes under the steps ("On a tablet ...", "These steps are from
// ...") start at the screen's very first pixel, while the cards between them stand 28 px in: the text looks cut by the
// phone's bezel. The matrix's N03: text keeps 16 px off the edge (no other page fails it).
// Run: node test/review_ui5_guide_edge_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

const MARGIN = 16; // ui_matrix.md "Limits": edge margin

await review(async ({ check, open }) => {
	for (const [w, h, lang] of [[412, 900, 'en'], [360, 640, 'ja']]) {
		const p = await open({ viewport: { width: w, height: h }, lang, flags: { __mockOff: true } });
		const pg = p.page;
		await pg.click('#connect'); // "Show me how"
		await pg.waitForSelector('#page main p');
		await pg.waitForTimeout(400);
		const near = await pg.evaluate((m) => {
			const out = [];
			const walk = document.createTreeWalker(/** @type {Node} */ (document.querySelector('#page main')), NodeFilter.SHOW_TEXT);
			for (let n = walk.nextNode(); n; n = walk.nextNode()) {
				const e = /** @type {HTMLElement} */ (n.parentElement);
				if (!(n.nodeValue || '').trim() || !e.checkVisibility() || e.closest('svg'))
					continue;
				const r = document.createRange();
				r.selectNodeContents(n);
				const q = [...r.getClientRects()].find((x) => x.width > 2 && (x.left < m - 0.5 || x.right > innerWidth - m + 0.5));
				if (q)
					out.push(`"${(n.nodeValue || '').trim().slice(0, 32)}..." at ${Math.round(Math.min(q.left, innerWidth - q.right))} px`);
			}
			return out;
		}, MARGIN);
		check(/guide/.test(await pg.evaluate(() => location.hash)), `premise ${w}x${h} ${lang}: the big button opened the guide`);
		check(near.length === 0, `${w}x${h} ${lang}: every text of the guide keeps ${MARGIN} px off the screen's edge; ${near.length} do not: ${near.slice(0, 3).join(' | ')}`);
		await p.close();
	}
});
