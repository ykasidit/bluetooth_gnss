// Final review round 5 (reviewer Opus) O8: controls rebuilt under the person who uses them (the class of the earlier
// redraw findings, on two places left). Settings > Corrections: choosing "Source type" or "Position sent" builds the
// whole page again (pages/ntrip.js render(), replaceChildren), the list just used is gone and the focus falls to the
// page's top (TalkBack, a keyboard). Main screen, Corrections: every row is built again every 2 s though nothing
// changed (corrections.js pollOnce), so TalkBack loses the row it is reading.
// Run: node test/review_final5_opus_focus_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, PREFS, VIEW, review } from './support/review_final5_opus.mjs';

await review(async ({ h, check }) => {
	const p = await h.open({ prefs: PREFS, answers: ANSWERS, viewport: PHONE, hash: '#/ntrip' });
	for (const key of ['ntrip_gga_src', 'ntrip_type']) {
		const sel = `[data-key="${key}"] select`;
		await p.page.focus(sel);
		await p.page.selectOption(sel, { index: 1 });
		await p.page.waitForTimeout(300);
		const at = await p.page.evaluate(() => document.activeElement?.closest('[data-key]')?.getAttribute('data-key') || document.activeElement?.tagName);
		check(at === key, `Settings > Corrections: the focus stays on ${key} after a choice: ${at}`);
	}
	await p.close();
	const q = await h.open({ prefs: PREFS, answers: ANSWERS, viewport: PHONE });
	await q.page.waitForTimeout(500);
	await q.send(VIEW);
	await q.page.waitForFunction(() => window.__calls.some((c) => c.method === 'ntrip_status') && [...document.querySelectorAll('h2')].some((x) => x.textContent === 'Corrections (NTRIP)' && x.getClientRects().length));
	const before = await q.page.evaluate(() => {
		window.__o8 = [...document.querySelectorAll('h2')].find((x) => x.textContent === 'Corrections (NTRIP)');
		window.__o8box = window.__o8.parentElement;
		return window.__o8box.innerText;
	});
	await q.page.waitForTimeout(4500); // two polls
	const r = await q.page.evaluate(() => ({ kept: window.__o8.isConnected, text: window.__o8box.innerText }));
	check(r.text === before, 'Corrections says the same as before (premise)');
	check(r.kept, 'main screen: the Corrections rows are the same nodes after two polls');
	await q.close();
});
