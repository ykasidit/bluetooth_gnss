// Final review round 5 (reviewer Opus) O4: Choose stream for one caster, then Change to another profile before the
// caster answers (it may take 20 s; nothing blocks the page, the Dart screen was covered while it asked): the old
// caster's list opens over the new profile, and the stream tapped is stored into it (pages/ntrip.js: onProfileSwitch
// clears the result line but not what was asked). The new profile then asks its caster for a stream it does not have.
// Run: node test/review_final5_opus_streamswitch_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, PREFS, review } from './support/review_final5_opus.mjs';

const ROW = ['STR;ONLY_A;Bangkok;RTCM 3.2;1005(10),1077(1);2;GPS;NET;THA;13.75;100.50;0;0;x;none;B;N;5000;'];
const A = { id: 1, name: 'Caster A', host: 'a.example', port: '2101', mount: 'MA' }, B = { id: 2, name: 'Caster B', host: 'b.example', port: '2101', mount: 'MB' };
await review(async ({ h, check }) => {
	const p = await h.open({ prefs: { ...PREFS, ntrip_host: 'a.example', ntrip_profile_active: 1, ntrip_profiles: JSON.stringify([A, B]) }, answers: ANSWERS, viewport: PHONE, hash: '#/ntrip' });
	await p.page.click('#stream_choose');
	await p.page.waitForFunction(() => /Asking the caster/.test(document.getElementById('ntrip_test_result').textContent));
	const asked = (await p.calls('get_mountpoint_list')).map((c) => c.args.ntrip_host);
	check(JSON.stringify(asked) === '["a.example"]', 'caster A was asked (premise): ' + asked);
	await p.page.click('#profile_change');
	await p.page.locator('dialog button', { hasText: 'Caster B' }).click();
	await p.page.waitForFunction(() => window.__prefs.ntrip_host === 'b.example');
	const before = 'MB'; // B's own (its values are stored one by one: reading it here could still see A's)
	await p.event('settings', { callback_src: 'get_mountpoint_list', callback_payload: ROW });
	await p.page.waitForTimeout(500);
	const row = p.page.locator('dialog button', { hasText: 'ONLY_A' });
	const open = await row.count() > 0;
	if (open) {
		await row.first().click();
		await p.page.waitForTimeout(400);
	}
	const P = await p.prefs();
	check(P.ntrip_host === 'b.example' && P.ntrip_mountpoint === before, `profile B keeps its own stream (${before}): ${P.ntrip_host} / ${P.ntrip_mountpoint}, caster A's list ${open ? 'opened' : 'not opened'} over it`);
	// two asks in a row: only the answer to the last one is taken (Java gives the ask's number back)
	await p.page.click('#stream_test');
	await p.page.click('#stream_choose');
	const asks = (await p.calls('get_mountpoint_list')).slice(-2).map((c) => c.args.ask);
	await p.event('settings', { callback_src: 'get_mountpoint_list', callback_payload: ROW, callback_ask: asks[0] });
	await p.page.waitForTimeout(300);
	check(await row.count() === 0, 'the answer to the earlier ask opens nothing');
	await p.event('settings', { callback_src: 'get_mountpoint_list', callback_payload: ROW, callback_ask: asks[1] });
	await row.first().waitFor({ timeout: 3000 });
	check(true, 'the answer to the last ask opens the chooser');
	await p.close();
});
