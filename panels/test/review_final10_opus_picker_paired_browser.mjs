// Final review round 10 (reviewer Opus) F3: a receiver paired in Android's settings does not appear in the picker.
// First use: "Choose your receiver" with nothing paired, a tap on "Not listed? Pair a new receiver" ("Opens Android's
// Bluetooth settings. Come back here when it is paired."), pairing, Back to the app: the page still says "No paired
// Bluetooth devices yet" for as long as it stands. pages/picker.js btPart reads get_bd_list once per drawing; the Dart
// screen's list was the notifier the 2 s check kept (lib/connect.dart pairedDevices, lib/receiver_picker.dart
// ValueListenableBuilder). The web screen's own 2 s check goes on behind the page and gets the new list meanwhile.
// Run: node test/review_final10_opus_picker_paired_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, review } from './support/review_final5_opus.mjs';

const EMPTY = 'No paired Bluetooth devices yet';
const NAME = 'GNSS-1234';

await review(async ({ h, check }) => {
	const p = await h.open({ viewport: PHONE, hash: '#/picker', answers: { ...ANSWERS, is_bt_connected: false, open_phone_blueooth_settings: true,
		get_bd_list: () => window.__paired || [] } });
	const text = () => p.page.evaluate(() => document.querySelector('#page').innerText);
	await p.page.waitForFunction((t) => document.querySelector('#page').innerText.includes(t), EMPTY);
	await p.page.getByText('Not listed? Pair a new receiver').click();
	await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'open_phone_blueooth_settings'));
	check(true, 'Android\'s Bluetooth settings were opened (premise)');
	const asked = (await p.calls('get_bd_list')).length;
	await p.page.evaluate((name) => { // paired there; back in the app
		window.__paired = [{ addr: '00:11:22:33:44:55', name, major_class: 7936, spp: true, type: 1 }];
		document.dispatchEvent(new Event('visibilitychange'));
		window.dispatchEvent(new Event('focus'));
	}, NAME);
	await p.page.waitForTimeout(7000); // three rounds of the 2 s check
	check((await p.calls('get_bd_list')).length > asked, 'the app asked Java for the paired devices meanwhile (premise)');
	const t = await text();
	check(t.includes(NAME), `the receiver just paired is in the list 7 s after coming back (shown: ${t.includes(EMPTY) ? EMPTY : 'something else'})`);
	await p.page.getByText('Refresh the list').click();
	await p.page.waitForFunction((n) => document.querySelector('#page').innerText.includes(n), NAME, { timeout: 5000 });
	check(true, 'it is there once "Refresh the list" is tapped (premise: only the page\'s own reading is missing)');
	await p.close();
});
