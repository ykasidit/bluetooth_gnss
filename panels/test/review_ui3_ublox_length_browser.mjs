// UI review round 3 (reviewer Fable) R3-04: the main screen with a u-blox receiver and its settings turned on. Round 1
// set the main screen's length at 3 screens with the folds closed (ui_matrix.md S09, measured with a plain receiver).
// With a u-blox F9P and "u-blox receiver settings" / "u-blox base station setup" on - the users who set up RTK - the
// u-blox card alone stands open at about 2500 px (port, rate, six On / Off pairs, save, configuration file, survey-in,
// fixed position, outputs): Receiver details, Sent to Android and the walk-away check lie four screens further down
// and the main screen is twice its limit. u-center (phone and PC, in the brief) keeps configuration on its own view,
// away from the status view. The card's groups fold like Position and Trip do, or the set-up has a page of its own.
// Run: node test/review_ui3_ublox_length_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { VIEW, review } from './support/review_ui2.mjs';

const SCREENS = 3; // ui_matrix.md "Limits": main screen, folds closed, at 412x900

await review(async ({ check, open }) => {
	const p = await open({ viewport: { width: 412, height: 900 }, connected: true, prefs: { exp_on: true, exp_ublox: true, exp_ublox_base: true } });
	const pg = p.page;
	const plain = await pg.evaluate(() => document.documentElement.scrollHeight);
	const v = structuredClone(VIEW);
	Object.assign(v.view.params, { rx_model: 'ZED-F9P', rx_protver: '27.31', rx_fw: 'HPG 1.32' });
	await p.send(v);
	await p.event('engine', { rx_model: 'ZED-F9P', rx_fw: 'HPG 1.32', rx_protver: '27.31' }); // MON-VER answered
	await pg.waitForTimeout(800);
	const m = await pg.evaluate(() => {
		const card = document.querySelector('#ubloxcard');
		return { card: card ? Math.round(card.getBoundingClientRect().height) : 0, page: document.documentElement.scrollHeight, h: innerHeight };
	});
	check(plain <= SCREENS * 900, `premise: with a plain receiver the main screen is ${(plain / 900).toFixed(1)} screens`);
	check(m.card > 0, `premise: the u-blox card shows for a ZED-F9P (${m.card} px)`);
	check(m.page <= SCREENS * m.h, `with a u-blox receiver and its settings on, the main screen is at most ${SCREENS} screens with the folds closed: ${(m.page / m.h).toFixed(1)} screens, the u-blox card alone ${(m.card / m.h).toFixed(1)}`);
	await p.close();
});
