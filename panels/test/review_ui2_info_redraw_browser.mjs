// UI review round 2 (reviewer Fable) R2-03: a text opened with the info button stays open while the person acts on
// it. In Settings the whole of "Ask the receiver for satellite data when it sends none" (what is sent, that some
// receivers keep the change) stands behind its info button. Open it, then flip the switch it explains - or any other
// switch of the card (Reconnect) - and the text closes itself: the section is drawn again and only folded groups are
// kept open. The person loses the warning at the moment they act on it (round 1 put these texts one tap away; they
// must stay once tapped, as an opened "Why?" does over the 2 s check).
// Run: node test/review_ui2_info_redraw_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

await review(async ({ check, open }) => {
	const p = await open({ connected: true });
	const pg = p.page;
	await p.go('#/settings');
	await pg.waitForSelector('#page button[aria-expanded]');
	// the info button of the satellite-data request, found by what it controls: the long text that names GSV
	const state = () => pg.evaluate(() => {
		for (const b of document.querySelectorAll('#page button[aria-expanded][aria-controls]')) {
			const t = document.getElementById(b.getAttribute('aria-controls') || '');
			if (t && /GSV/.test(t.textContent || '') && (t.textContent || '').length > 200)
				return { id: b.getAttribute('aria-controls'), expanded: b.getAttribute('aria-expanded'), shown: t.checkVisibility() };
		}
		return null;
	});
	const openIt = async () => {
		const s = await state();
		if (s && !s.shown)
			await pg.click(`#page button[aria-controls="${s.id}"]`);
	};
	await openIt();
	const a = await state();
	check(!!a && a.shown && a.expanded === 'true', 'premise: the info button opens the whole text and says so (aria-expanded)');
	for (const [what, key] of [['its own switch', 'ask_gsv'], ['another switch of the card (Reconnect)', 'reconnect']]) {
		await openIt();
		await pg.click(`#page [data-key="${key}"] input[role=switch]`);
		await pg.waitForTimeout(400);
		const b = await state();
		check(!!b && b.shown, `after ${what} is flipped the opened text is still shown (shown: ${b ? b.shown : 'gone'}, the button says expanded: ${b ? b.expanded : '-'})`);
	}
	await p.close();
});
