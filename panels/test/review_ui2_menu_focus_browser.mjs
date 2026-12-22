// UI review round 2 (reviewer Fable) R2-01: the menu over the screen keeps the focus. With the menu open on a phone,
// the screen behind it is dimmed and a tap there only closes the menu - but a keyboard's Tab (and TalkBack's swipe,
// which walks the same order) goes on past the menu's last row into the dimmed screen: the next stops are the menu
// button and then Disconnect, which then acts while the person believes they are in the menu. Closing the menu
// with Escape leaves the focus where it wandered, not on the button that opened it (Material's modal drawer: the
// scrim blocks the content; the focus returns to the opener).
// Run: node test/review_ui2_menu_focus_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

await review(async ({ check, open }) => {
	const p = await open({ connected: true });
	const pg = p.page;
	await pg.click('#menubtn');
	const rows = await pg.locator('#menu a, #menu button').count();
	check(rows > 5 && await pg.evaluate(() => !!document.activeElement && !!document.activeElement.closest('#menu')), `premise: the menu opens with ${rows} rows and takes the focus`);
	const outside = [];
	for (let i = 0; i < rows + 3; i++) {
		await pg.keyboard.press('Tab');
		const at = await pg.evaluate(() => {
			const a = /** @type {HTMLElement} */ (document.activeElement);
			const scrim = document.querySelector('#scrim');
			// the page's own controls only (a desktop browser's Tab also visits its toolbar: the body then has the focus)
			const dimmed = !!scrim && scrim.checkVisibility() && a !== document.body && a !== document.documentElement && !a.closest('#menu');
			return dimmed ? (a.getAttribute('aria-label') || (a.textContent || '').trim() || a.id).slice(0, 30) : '';
		});
		if (at !== '')
			outside.push(at);
	}
	check(outside.length === 0, `Tab from the open menu stays in it; it reached, behind the dimmed screen: ${[...new Set(outside)].join(', ') || 'nothing'}`);
	const behind = await pg.evaluate(() => {
		const b = /** @type {HTMLElement} */ (document.querySelector('#sdisconnect'));
		return { inert: !!b.closest('[inert]'), hidden: !!b.closest('[aria-hidden="true"]'), modal: !!document.querySelector('#menu[aria-modal="true"], #menu [aria-modal="true"]') };
	});
	check(behind.inert || behind.hidden || behind.modal, `a screen reader is kept off the dimmed screen while the menu is open (inert ${behind.inert}, hidden from it ${behind.hidden}, menu marked modal ${behind.modal})`);
	await pg.keyboard.press('Escape');
	await pg.waitForTimeout(100);
	const after = await pg.evaluate(() => (document.activeElement ? document.activeElement.id || document.activeElement.tagName : 'nothing'));
	check(after === 'menubtn', `Escape closes the menu and the focus is back on the menu button; it is on: ${after}`);
	await p.close();
});
