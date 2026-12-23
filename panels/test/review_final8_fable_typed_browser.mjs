// Final review round 8 (reviewer Fable) F1: Settings > Corrections acts on the settings as they were before the field
// the person just typed in. A text field stores on "change" (ui.js textRow: when the field is left), the store is a
// call to Java, and the cache prefs.js reads from follows only its answer. A finger's tap on a button sends, in one go,
// the field's change and the button's click: the click's handler reads the cache before the answer is back.
//   a) type the password, tap Test (or Choose stream): the caster is asked without it (pages/ntrip.js listStreamsOf
//      -> ntripArgs(get)) - a caster that needs the login refuses, a second tap works;
//   b) type the password, tap New (or Copy, Change): saveActive() writes the profile with the old value and the new
//      profile's values then replace the fields - what was typed is lost with no word.
// The Dart screen stored at each keystroke (PrefText), in memory at once. The taps here are touches (CDP), as on a
// phone; the fake Java answers after 5 ms, as page_harness does for every check.
// Run: node test/review_final8_fable_typed_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PREFS, review } from './support/review_final5_opus.mjs';

async function typedThenTap(h, button) {
	const p = await h.open({ prefs: { ...PREFS }, answers: ANSWERS, viewport: { width: 360, height: 1400 }, hash: '#/ntrip' });
	await p.page.waitForSelector('[data-key="ntrip_pass"] input');
	await p.page.click('[data-key="ntrip_pass"] input');
	await p.page.keyboard.type('secret1');
	await p.page.locator(button).scrollIntoViewIfNeeded();
	const b = await p.page.locator(button).boundingBox();
	const c = await p.page.context().newCDPSession(p.page);
	await c.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x: b.x + b.width / 2, y: b.y + b.height / 2 }] });
	await c.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
	await p.page.waitForTimeout(800);
	return p;
}

await review(async ({ h, check }) => {
	let p = await typedThenTap(h, '#stream_test');
	const asks = await p.calls('get_mountpoint_list');
	check(asks.length === 1, `the tap on Test asked the caster (premise): ${asks.length}`);
	check(asks.length === 1 && asks[0].args.ntrip_pass === 'secret1', `Test right after typing the password asks the caster with it: "${asks.length ? asks[0].args.ntrip_pass : ''}"`);
	await p.close();

	p = await typedThenTap(h, '#profile_new');
	const prefs = await p.prefs();
	const list = JSON.parse(prefs.ntrip_profiles || '[]');
	check(list.length === 2 && prefs.ntrip_profile_active === 2, `the tap on New made a second profile (premise): ${list.length}`);
	const first = list.find((x) => x.id === 1);
	check(!!first && first.pass === 'secret1', `New right after typing the password keeps it in the profile it was typed for: "${first ? first.pass : ''}"`);
	await p.close();
});
