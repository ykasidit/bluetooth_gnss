// UI review round 3 (reviewer Fable) R3-03: the Corrections card while the stream is down. This is the state in which
// the person needs the card most (the caster does not answer, a wrong stream, no internet). The card then says "Why:
// ..." and "Check the caster, stream and login in Settings" - with nothing to tap: the "Set up" button of round 2 is
// only on the card that is switched off, so the way is again Menu > Settings > scroll > Use RTK corrections. And six
// of its rows say only "-" (Received, Rate, Connected for, Last data, Age of corrections, Reference station): the
// matrix's S08 allows three on the whole main screen. The receiver app with NTRIP in the brief shows a row per step
// with a tick, and its NTRIP row opens the configuration.
// Run: node test/review_ui3_corr_down_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

await review(async ({ check, open }) => {
	const p = await open({ connected: true, prefs: { use_ntrip: true, disable_ntrip: false, ntrip_host: 'caster.example', ntrip_port: '2101', ntrip_mountpoint: 'MOUNT1' } });
	const pg = p.page;
	await pg.evaluate(() => {
		// what the service answers while a stream that was asked for is down (ntrip_reason.TIMED_OUT)
		window.__ntripDown = { session_on: true, host: 'caster.example', port: 2101, mount: 'MOUNT1', type: 'ntrip', tls: false,
			reason: 'No data from the caster for 20 s: the base station may be offline', retry_s: 40 };
	});
	await pg.waitForTimeout(2600);
	const card = pg.locator('#corrections');
	const text = (await card.innerText()).replace(/\s+/g, ' ');
	if (!check(/No data from the caster/.test(text), `premise: the card says why the stream is down ("${text.slice(0, 120)}...")`))
		return;
	const dashes = await card.evaluate((c) => [...c.querySelectorAll('*')].filter((e) => e.children.length === 0 && e.checkVisibility() && /^[-\u2013\u2014]$/.test((e.textContent || '').trim())).length);
	check(dashes <= 3, `at most 3 rows of the card say only "-" (ui_matrix.md S08): ${dashes} do`);
	const taps = card.locator('button, a[href], [role=button], [role=link]');
	const n = await taps.count();
	let opened = '';
	if (n > 0) {
		await taps.first().click();
		await pg.waitForTimeout(500);
		opened = await pg.evaluate(() => location.hash);
	}
	check(n > 0 && /ntrip|settings/.test(opened), `the card tells the person to check the settings; one tap on it opens them (things to tap on the card: ${n}; opened: "${opened}")`);
	await p.close();
});
