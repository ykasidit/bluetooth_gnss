// Final review round 6 (reviewer Fable) F1: Choose stream for a caster that is slow to answer, leave the Corrections
// page and open it again (its ask counter starts again at 0: pages/ntrip.js mount()), show another profile, Choose
// stream again: the first caster's late answer carries the same ask number (1) as the new ask, so it is taken as the
// new caster's - its list opens over the other profile, the stream tapped is stored into it, and the new caster's
// own answer is then dropped as "the answer to an earlier ask". Round 5's rule (a stream list only for the caster it
// was asked from) does not hold over a second visit of the page.
// Run: node test/review_final6_fable_staleask_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, PREFS, review } from './support/review_final5_opus.mjs';

const row = (m) => `STR;${m};Bangkok;RTCM 3.2;1005(10),1077(1);2;GPS;NET;THA;13.75;100.50;0;0;x;none;B;N;5000;`;
const A = { id: 1, name: 'Caster A', host: 'a.example', port: '2101', mount: 'MA' }, B = { id: 2, name: 'Caster B', host: 'b.example', port: '2101', mount: 'MB' };
await review(async ({ h, check }) => {
	const p = await h.open({ prefs: { ...PREFS, ntrip_host: 'a.example', ntrip_profile_active: 1, ntrip_profiles: JSON.stringify([A, B]) }, answers: ANSWERS, viewport: PHONE, hash: '#/ntrip' });
	await p.page.click('#stream_choose');
	await p.page.waitForFunction(() => /Asking the caster/.test(document.getElementById('ntrip_test_result').textContent));
	// the caster does not answer yet; the person leaves the page and comes back
	await p.go('#/settings');
	await p.page.waitForSelector('#stream_choose', { state: 'detached' });
	await p.go('#/ntrip');
	await p.page.waitForSelector('#profile_change');
	await p.page.click('#profile_change');
	await p.page.locator('dialog button', { hasText: 'Caster B' }).click();
	await p.page.waitForFunction(() => window.__prefs.ntrip_host === 'b.example' && window.__prefs.ntrip_mountpoint === 'MB');
	await p.page.waitForTimeout(300);
	await p.page.click('#stream_choose');
	await p.page.waitForFunction(() => window.__calls.filter((c) => c.method === 'get_mountpoint_list').length === 2);
	const calls = await p.calls('get_mountpoint_list');
	check(calls[0].args.ntrip_host === 'a.example' && calls[1].args.ntrip_host === 'b.example', 'caster A was asked, then caster B (premise): ' + calls.map((c) => c.args.ntrip_host));
	// Java gives each ask's own number back with its answer; caster A's comes first, late
	await p.event('settings', { callback_src: 'get_mountpoint_list', callback_payload: [row('ONLY_A')], callback_ask: calls[0].args.ask });
	await p.page.waitForTimeout(500);
	const openA = await p.page.locator('dialog button', { hasText: 'ONLY_A' }).count() > 0;
	check(!openA, "caster A's late list does not open over profile B");
	if (openA) {
		await p.send({ k: 'back' });
		await p.page.waitForTimeout(300);
	}
	await p.event('settings', { callback_src: 'get_mountpoint_list', callback_payload: [row('ONLY_B')], callback_ask: calls[1].args.ask });
	await p.page.waitForTimeout(500);
	check(await p.page.locator('dialog button', { hasText: 'ONLY_B' }).count() > 0, "caster B's own answer opens its list");
	await p.close();
});
