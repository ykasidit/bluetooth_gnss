// Final review round 15 (reviewer Opus) F2: the answer to a tap on the u-blox card is written where the person is not
// looking. ublox-card.js appends the result line (#ubx_base_result, "Check the numbers: one is empty or out of
// range.", "... accepted / refused by the receiver") at the very end of the base section, #ubx_result after the whole
// card, and nothing brings it into view: on a phone a tap on "Start survey-in" / "Use the fixed position" with a bad
// number, or a rate accepted or refused by the receiver, looks as if nothing happened. The Dart card scrolled to it
// (git show ef87927:lib/ublox_base_view.dart _showResult, Scrollable.ensureVisible; WP17: "The result line is pinned
// at the bottom of the Septentrio page and scrolled into view in the u-blox base section"); the port lost it. The
// Septentrio page (sticky) is the premise that a result can be seen.
// The real main screen, connected, 360 x 640 and 412 x 900 at text 1.0 (a larger text only puts the line further down),
// English and Japanese. Run: node test/review_final15_opus_ubxresult_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, VIEW, review } from './support/review_final5_opus.mjs';
import { installUbx, rxAnswers, until } from './support/rx_fake.mjs';

const EXP = { exp_on: true, exp_ublox: true, exp_ublox_base: true, exp_septentrio: true };
const F9P = { rx_model: 'ZED-F9P', rx_fw: 'HPG 1.32', rx_protver: '27.31' };

// where the element is against the part of the window the person sees
const seen = (p, sel) => p.page.evaluate((s) => {
	const e = document.querySelector(s);
	if (!e)
		return { there: false, text: '', top: 0, in: false };
	const b = e.getBoundingClientRect();
	return { there: true, text: e.textContent, top: Math.round(b.top), in: b.height > 0 && b.top >= 0 && b.bottom <= window.innerHeight };
}, sel);

await review(async ({ h, check }) => {
	for (const lang of ['en', 'ja'])
		for (const viewport of [PHONE, { width: 412, height: 900 }]) {
			const where = `${lang} ${viewport.width}x${viewport.height}`;
			const p = await h.open({ prefs: { app_lang: lang, ...EXP }, viewport, answers: { ...ANSWERS, ...rxAnswers } });
			await p.page.route(/^https:/, (r) => r.abort());
			await installUbx(p.page);
			const v = structuredClone(VIEW);
			Object.assign(v.view.params, F9P);
			await p.send(v);
			await p.page.waitForSelector('#status', { state: 'visible', timeout: 10000 });
			await p.event('engine', { ...F9P });
			await p.page.waitForSelector('#ubloxcard [data-key=fix_send]');
			await p.page.waitForTimeout(300);
			// a latitude out of range, then the button under it: the finger is on the button
			await p.page.fill('#ubloxcard #nf_fix_lat', '91');
			await p.page.locator('#ubloxcard [data-key=fix_send]').scrollIntoViewIfNeeded();
			await p.page.click('#ubloxcard [data-key=fix_send]');
			await p.page.waitForSelector('#ubx_base_result', { state: 'attached' });
			await p.page.waitForTimeout(600); // a smooth scroll may take its time
			const b = await seen(p, '#ubx_base_result');
			check(b.in, `F2 (${where}): "Use the fixed position" with latitude 91: ${JSON.stringify(b.text)} is written at y ${b.top} of a ${viewport.height} px screen`);
			// a change the receiver refuses
			await p.page.evaluate(() => {
				window.__reply = (d) => [window.__ack(d, false)];
			});
			await p.page.locator('#ubloxcard button:text-is("5 Hz")').scrollIntoViewIfNeeded();
			await p.page.click('#ubloxcard button:text-is("5 Hz")');
			await p.page.click('dialog button.main');
			await until(p.page, () => window.__tapOpen === false && document.querySelector('#ubloxcard #ubx_result') !== null);
			await p.page.waitForTimeout(600);
			const r = await seen(p, '#ubx_result');
			check(r.in, `F2 (${where}): the receiver refused 5 Hz: ${JSON.stringify(r.text)} is written at y ${r.top} of a ${viewport.height} px screen`);
			await p.close();
		}
	// premise: the Septentrio page keeps its result in view
	const p = await h.open({ prefs: { app_lang: 'en', ...EXP }, viewport: PHONE, answers: { ...ANSWERS, ...rxAnswers }, hash: '#/septentrio' });
	await p.page.waitForSelector('[data-key=sept_base_fixed]');
	await p.page.fill('#nf_sept_lat', '91');
	await p.page.click('[data-key=sept_base_fixed]');
	await p.page.waitForTimeout(300);
	const s = await seen(p, '#sept_result');
	check(s.in, `premise: the Septentrio page shows ${JSON.stringify(s.text)} at y ${s.top}`);
	await p.close();
});
