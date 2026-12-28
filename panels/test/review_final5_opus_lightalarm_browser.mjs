// Final review round 5 (reviewer Opus) O1: Settings > Look and language > Light: the ALARM row, the test-offset banner and "why the
// last session ended" are dark text on a dark red box (index.html `.banner, .alarms { background: #4a2130 }` is fixed,
// the text is the look's own --fg, near black in the light look): 1.3 to 1 where the rule is 4.5 to 1 in both looks
// (theme_test.dart). The navy look is the premise.
// Run: node test/review_final5_opus_lightalarm_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, PREFS, VIEW, contrast, review } from './support/review_final5_opus.mjs';

const ALARM = { active: [{ id: 'link', text: 'Receiver link lost', since_ms: 1766200000000, flaps: 0, flapping: false }], silenced: false };
await review(async ({ h, check }) => {
	for (const look of ['navy', 'light']) {
		const p = await h.open({ prefs: { ...PREFS, app_theme: look, mock_lat_offset_meters: '2.5' }, answers: { ...ANSWERS, alarm_status: ALARM }, viewport: PHONE });
		await p.page.waitForFunction(() => /Receiver link lost/.test(document.body.innerText), null, { timeout: 8000 });
		await p.send(VIEW);
		const sels = await p.page.evaluate(() => [...document.querySelectorAll('.alarms, .banner')].filter((e) => e.getClientRects().length).map((e, i) => {
			const w = document.createTreeWalker(e, NodeFilter.SHOW_TEXT, (n) => (n.textContent.trim() && !n.parentElement.closest('button') ? 1 : 2));
			const t = w.nextNode();
			t.parentElement.dataset.o1 = String(i);
			return [`[data-o1="${i}"]`, t.textContent.trim().slice(0, 40)];
		}));
		check(sels.length >= 2, `${look}: the alarm and the offset banner are shown (premise): ${sels.length}`);
		for (const [sel, text] of sels) {
			const c = await contrast(p, sel);
			check(c >= 4.5, `${look}: "${text}" can be read: contrast ${c} to 1`);
		}
		await p.close();
		const q = await h.open({ prefs: { ...PREFS, app_theme: look }, answers: { ...ANSWERS, is_bt_connected: false, get_last_end: { reason: 'Could not connect', ts: 1766200000000 } }, viewport: PHONE });
		await q.page.waitForFunction(() => /Could not connect/.test(document.body.innerText), null, { timeout: 8000 });
		await q.page.evaluate(() => {
			const w = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
			for (let n = w.nextNode(); n; n = w.nextNode())
				if (/Could not connect/.test(n.textContent))
					n.parentElement.dataset.o1 = 'end';
		});
		const c = await contrast(q, '[data-o1="end"]');
		check(c >= 4.5, `${look}: why the last session ended can be read: contrast ${c} to 1`);
		await q.close();
	}
});
