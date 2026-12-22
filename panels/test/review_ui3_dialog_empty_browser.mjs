// UI review round 3 (reviewer Fable) R3-02: a dialog without text has no hole. Round 2's fix keeps a dialog's title and
// buttons in sight by letting only its body scroll, and gives the body at least 96 px. A dialog that has no body -
// Recorded files > More on a file: the file's name, then Cancel / Show on map / Share / Rename / Delete - now shows
// 96 px of nothing between the name and its buttons (it was 0 before the fix). The body takes the room of what is in
// it; the least height is for a body that scrolls.
// Run: node test/review_ui3_dialog_empty_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PREFS } from './support/review_ui2.mjs';
import { harness } from './support/page_harness.mjs';

const GAP = 32; // the air between a dialog's title and its buttons: the title's 12 px margin and a line of slack
let bad = 0;
const check = (c, m) => {
	console.log((c ? 'ok: ' : 'FAIL: ') + m);
	if (!c)
		bad++;
};
const h = await harness();
try {
	const p = await h.open({ prefs: PREFS, viewport: { width: 360, height: 640 }, hash: '#/recorded', answers: { ...ANSWERS,
		files_list: (a) => (a.dir === 'log' ? [{ name: '2026-12-20_01-02-03_location.csv', bytes: 5400000, mtime_ms: 1797728523000 }] : []) } });
	const pg = p.page;
	await pg.waitForSelector('#page main input[type=checkbox]');
	// the file's own menu: the last button of its row
	await pg.locator('#page main li button, #page main .row button').last().click();
	await pg.waitForSelector('dialog[open] button');
	const m = await pg.evaluate(() => {
		const d = /** @type {HTMLElement} */ (document.querySelector('dialog[open]'));
		const title = /** @type {HTMLElement} */ (d.querySelector('h1, h2'));
		const buttons = [...d.querySelectorAll('button')].filter((b) => b.checkVisibility());
		const top = Math.min(...buttons.map((b) => b.getBoundingClientRect().top));
		// what stands between the title and the first button
		const between = [...d.querySelectorAll('*')].filter((e) => e.children.length === 0 && (e.textContent || '').trim() !== '' && !e.closest('h1, h2, button') && e.checkVisibility());
		return { title: (title.textContent || '').trim(), gap: Math.round(top - title.getBoundingClientRect().bottom), words: between.length, buttons: buttons.map((b) => (b.textContent || '').trim()) };
	});
	check(m.words === 0 && m.buttons.length >= 3, `premise: the file's menu is a title ("${m.title}") and buttons only (${m.buttons.join(', ')})`);
	check(m.gap <= GAP, `nothing but air stands between the title and the buttons, so they are close (at most ${GAP} px): ${m.gap} px of empty dialog`);
	await p.close();
} finally {
	await h.close();
}
process.exit(bad ? 1 : 0);
