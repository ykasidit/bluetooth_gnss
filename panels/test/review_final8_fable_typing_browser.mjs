// Final review round 8 (reviewer Fable) F3: a position being typed is cut off when the receiver's answer comes. The
// u-blox card (ublox-card.js renderCard(true)) and the Septentrio page (pages/septentrio.js renderPage) build
// themselves again when a command's result arrives; their number fields are kept and put back, so the text stays, but
// a field taken out of the page loses the focus: the keyboard closes and the rest of what the person types goes
// nowhere. Asking the receiver something (Survey-in progress, Read the settings back, a setup command) and typing
// the base's latitude while it answers is the way through these cards: the answer takes up to 2 s a question.
// Here: the question is tapped, then "35.6812345678" is typed at 300 ms a key (the answer, or its 2 s time limit,
// lands in the middle).
// Run: node test/review_final8_fable_typing_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, VIEW, review } from './support/review_final5_opus.mjs';
import { installUbx, rxAnswers } from './support/rx_fake.mjs';

const LAT = '35.6812345678';
async function typeSlowly(p, sel) {
	await p.page.click(sel);
	for (const ch of LAT) {
		await p.page.keyboard.type(ch);
		await p.page.waitForTimeout(300);
	}
	return [await p.page.inputValue(sel), await p.page.evaluate(() => document.activeElement && (document.activeElement.id || document.activeElement.tagName))];
}

await review(async ({ h, check }) => {
	const answers = { ...ANSWERS, ...rxAnswers };
	let p = await h.open({ prefs: { exp_on: true, exp_ublox: true, exp_ublox_base: true }, answers, viewport: PHONE });
	await installUbx(p.page);
	await p.send(VIEW);
	await p.event('engine', { lat: 35.68, lon: 139.76, rx_model: 'ZED-F9P', rx_fw: 'HPG 1.32', rx_protver: '27.31' });
	await p.page.waitForSelector('#ubloxcard [data-key=svin_progress]', { state: 'visible' });
	await p.page.click('#ubloxcard [data-key=svin_progress]');
	let [value, at] = await typeSlowly(p, '#ubloxcard #nf_fix_lat');
	check((await p.page.locator('#ubx_base_result').count()) === 1, 'u-blox card: the question was answered while typing (premise)');
	check(value === LAT && at === 'nf_fix_lat', `u-blox card: a latitude typed while the receiver answers is taken whole: "${value}", the focus on ${at}`);
	await p.close();

	p = await h.open({ prefs: { exp_on: true, exp_septentrio: true }, answers, viewport: PHONE, hash: '#/septentrio' });
	await p.page.waitForSelector('[data-key=sept_rover]');
	await p.page.evaluate(() => {
		window.__reply = (d) => [{ k: 'nmea', id: '?', t: `$R: ${String.fromCharCode(...d).trim()}` }];
	});
	await p.page.click('[data-key=sept_rover]');
	await p.page.click('dialog button.main');
	[value, at] = await typeSlowly(p, '#nf_sept_lat');
	check(/accepted/.test(await p.text('#sept_result')), 'Septentrio: the command was answered while typing (premise)');
	check(value === LAT && at === 'nf_sept_lat', `Septentrio: a latitude typed while the receiver answers is taken whole: "${value}", the focus on ${at}`);
	await p.close();
});
