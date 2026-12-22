// UI review round 3 (reviewer Fable) R3-01: the open menu does not move under the finger. Round 2's fix shows the
// section rows (Position ... Corrections) only while connected. The rows are added and taken away while the menu is
// open: when the link drops (or comes back: auto-reconnect does both every few seconds on a weak link) six rows
// vanish, every row below jumps 300 px up, and a tap aimed at Settings lands on another row; the focus, if it was on
// a section row, is lost (everything behind the menu is inert, so it is on nothing). A list the person is reading
// stays as it is until it is closed (Material: a menu does not change while open).
// Run: node test/review_ui3_menu_jump_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

await review(async ({ check, open }) => {
	const p = await open({ viewport: { width: 412, height: 900 }, connected: true });
	const pg = p.page;
	await pg.click('#menubtn');
	await pg.waitForTimeout(200);
	const read = () => pg.evaluate(() => {
		const rows = [...document.querySelectorAll('#menu a, #menu button')].filter((r) => r.checkVisibility());
		const s = rows.find((r) => /Settings/.test(r.textContent || ''));
		const a = document.activeElement;
		return { n: rows.length, settings: s ? Math.round(s.getBoundingClientRect().top) : -1, open: !!document.querySelector('#scrim')?.checkVisibility(),
			focus: a && a.closest('#menu') ? (a.textContent || '').trim() : 'not in the menu' };
	});
	await pg.keyboard.press('Tab'); // the focus on the first section row
	const a = await read();
	check(a.open && a.n > 12 && a.focus !== 'not in the menu', `premise: connected, the menu is open with ${a.n} rows, Settings at ${a.settings} px, the focus on "${a.focus}"`);
	await pg.evaluate(() => {
		window.__conn = false; // the link drops; the 2 s check sees it
	});
	await pg.waitForTimeout(2600);
	const b = await read();
	check(b.open, 'premise: the menu is still open after the link dropped');
	check(b.settings === a.settings, `the Settings row stays where it was while the menu is open: ${a.settings} px before, ${b.settings} px after the link dropped (${a.n} rows, then ${b.n})`);
	check(b.focus !== 'not in the menu', `the focus is still in the menu (it was on "${a.focus}", now: ${b.focus})`);
	await p.close();
});
