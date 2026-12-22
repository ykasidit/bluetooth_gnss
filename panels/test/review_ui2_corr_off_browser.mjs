// UI review round 2 (reviewer Fable) R2-10: the Corrections card, while off, leads to where it is turned on. Round 1
// made the card one line while corrections are off ("State: Off"; the matrix's target: "a heading, one line, one
// button"), but there is no button: from the card the way to a caster is Menu > Settings, scroll to "Corrections (RTK /
// NTRIP)", "Use RTK corrections (NTRIP)" - nothing on the card says so. The NTRIP client in the brief opens its caster
// settings from its first screen (two taps; the receiver app with NTRIP in the brief: one). One tap on the card (a
// button, a link, the row itself) must open the corrections settings.
// Run: node test/review_ui2_corr_off_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

await review(async ({ check, open }) => {
	const p = await open({ connected: true, prefs: { disable_ntrip: true } });
	const pg = p.page;
	await pg.waitForTimeout(2200); // the card's own 2 s poll
	const card = pg.locator('#corrections');
	const text = (await card.innerText()).replace(/\s+/g, ' ');
	check(/Off/.test(text), `premise: the card says corrections are off ("${text}")`);
	const taps = await card.locator('button, a[href], [role=button], [role=link], summary').count();
	let opened = '';
	if (taps > 0) {
		await card.locator('button, a[href], [role=button], [role=link], summary').first().click();
		await pg.waitForTimeout(500);
		opened = await pg.evaluate(() => location.hash);
	}
	check(taps > 0 && /ntrip|settings/.test(opened), `one tap on the card opens the corrections settings (things to tap on the card: ${taps}; opened: "${opened}")`);
	await p.close();
});
