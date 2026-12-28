// Final review round 6 (reviewer Fable) F3: Settings > Look and language > Language on a phone held sideways (640 x 360, or any
// screen at a large text size): the row is below the first screen, and choosing a language throws the page back to
// its top (nav.js: onLang mounts the page again, show() scrolls to 0) with the focus on nothing, so the choice just
// made - and the "machine-assisted" note beside it - is off the screen in a language the person may not read. The
// Dart screen changed its words in place (lib/lang_settings.dart: the same route, rebuilt).
// Run: node test/review_final6_fable_langjump_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PREFS, review } from './support/review_final5_opus.mjs';

const row = (p) => p.page.evaluate(() => {
	const r = document.querySelector('[data-key=app_lang]');
	if (!r)
		return null;
	const b = r.getBoundingClientRect();
	return { top: Math.round(b.top), bottom: Math.round(b.bottom), y: Math.round(window.scrollY), seen: b.bottom > 0 && b.top < window.innerHeight,
		focus: document.activeElement ? document.activeElement.tagName : '' };
});
await review(async ({ h, check }) => {
	const p = await h.open({ prefs: PREFS, answers: { ...ANSWERS, set_app_lang: 0 }, viewport: { width: 640, height: 360 }, hash: '#/settings/look', lang: 'en-US' });
	await p.page.waitForSelector('[data-key=app_lang] select');
	const s = p.page.locator('[data-key=app_lang] select');
	await p.page.evaluate(() => document.querySelector('[data-key=app_lang]').scrollIntoView({ block: 'center' })); // as after a finger's scroll
	await p.page.waitForTimeout(100);
	const a = await row(p);
	check(a !== null && a.seen && a.top > 0 && a.y > 150, 'the Language row is on screen, the page scrolled down to it (premise): ' + JSON.stringify(a));
	await s.focus();
	await s.selectOption({ index: 2 }); // Japanese
	await p.page.waitForFunction(() => /言語/.test(document.querySelector('[data-key=app_lang]')?.textContent || ''), null, { timeout: 5000 });
	await p.page.waitForTimeout(2300); // nav's scroll-back gives up after 2 s
	const b = await row(p);
	check(b !== null && b.seen, `after choosing Japanese the Language row is still on screen: ${JSON.stringify(b)} (was ${JSON.stringify(a)})`);
	check(b !== null && b.focus === 'SELECT', `the focus stays on the choice just made: ${b && b.focus}`);
	await p.close();
});
