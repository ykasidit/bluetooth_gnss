// UI review round 2 (reviewer Fable) R2-07: a row that cannot be tapped says why. Before a receiver is connected the
// menu's first rows after "Main screen" (Position, Signal levels, Sky view, Trip, Map, Corrections) are greyed out and
// do nothing, and no word in the menu says they work once connected: a third of the menu looks broken on the first
// day. Either the rows are not shown then, or the menu (or each row) says when they work.
// Run: node test/review_ui2_menu_disabled_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

await review(async ({ check, open }) => {
	for (const lang of ['en', 'ja']) {
		const p = await open({ lang });
		await p.page.click('#menubtn');
		await p.page.waitForTimeout(200);
		const m = await p.page.evaluate(() => {
			const menu = /** @type {HTMLElement} */ (document.querySelector('#menu'));
			const rows = [...menu.querySelectorAll('a, button')].filter((r) => r.checkVisibility());
			const off = rows.filter((r) => /** @type {HTMLButtonElement} */ (r).disabled || r.getAttribute('aria-disabled') === 'true');
			const said = (r) => {
				const d = r.getAttribute('aria-describedby');
				const n = d ? document.getElementById(d) : null;
				return (n && n.checkVisibility() ? n.textContent || '' : '').trim();
			};
			// words in the menu that are not a row's own name
			let other = menu.innerText;
			for (const r of rows)
				other = other.replace(/** @type {HTMLElement} */ (r).innerText, '');
			return { off: off.map((r) => (r.textContent || '').trim()), unexplained: off.filter((r) => said(r) === '').length, other: other.replace(/\s+/g, ' ').trim() };
		});
		check(m.off.length === 0 || m.unexplained === 0 || m.other.length >= 8,
			`${lang}, not connected: ${m.off.length} menu rows are greyed out (${m.off.join(', ')}); words in the menu that say why: "${m.other}"`);
		await p.close();
	}
});
