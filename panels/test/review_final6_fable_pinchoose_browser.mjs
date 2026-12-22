// Final review round 6 (reviewer Fable) F4: the stream chooser's map on a phone held sideways (640 x 360). The map is
// at least 240 px high under a 174 px head (index.html .streammap), so it ends below the screen, and the row a tap on
// a pin brings ("<stream> ... Choose", #stream_map_picked) is put under the map: off the screen. The person taps a
// pin and nothing they can see happens; a finger on the map moves the map, not the dialog, so the row is reached only
// by dragging the head. The Dart chooser gave the map the room that was left and kept the picked row on screen
// (lib/stream_map.dart: Expanded map, the row under it).
// Run: node test/review_final6_fable_pinchoose_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PREFS, review } from './support/review_final5_opus.mjs';

const row = (m, lat, lon) => `STR;${m};Bangkok;RTCM 3.2;1005(10),1077(1);2;GPS+GLO;NET;THA;${lat};${lon};0;0;x;none;B;N;5000;`;
await review(async ({ h, check }) => {
	const p = await h.open({ prefs: PREFS, answers: ANSWERS, viewport: { width: 640, height: 360 }, hash: '#/ntrip' });
	await p.page.click('#stream_choose');
	await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'get_mountpoint_list'));
	const ask = (await p.calls('get_mountpoint_list'))[0].args.ask;
	await p.event('settings', { callback_src: 'get_mountpoint_list', callback_ask: ask,
		callback_payload: [row('BKK1', 13.75, 100.5), row('CNX1', 18.79, 98.98), row('HKT1', 7.88, 98.39)] });
	await p.page.click('#stream_view_toggle');
	await p.page.waitForFunction(() => {
		const m = document.getElementById('stream_map').__map;
		return !!m && !!m.getLayer && !!m.getLayer('pins');
	}, null, { timeout: 30000 });
	await p.page.waitForTimeout(1000);
	const pin = await p.page.evaluate(() => {
		const box = document.getElementById('stream_map');
		const q = box.__map.project([100.5, 13.75]);
		const b = box.getBoundingClientRect();
		return { x: b.left + q.x, y: b.top + q.y };
	});
	check(pin.y > 0 && pin.y < 360, `the pin is on screen (premise): y ${Math.round(pin.y)}`);
	await p.page.mouse.click(pin.x, pin.y);
	await p.page.waitForSelector('#stream_map_choose', { state: 'attached', timeout: 5000 });
	await p.page.waitForTimeout(400);
	const c = await p.page.evaluate(() => {
		const b = document.getElementById('stream_map_choose').getBoundingClientRect();
		return { top: Math.round(b.top), bottom: Math.round(b.bottom), screen: window.innerHeight };
	});
	check(c.bottom <= c.screen + 1, `after a tap on a pin its Choose button is on screen: at ${c.top}..${c.bottom} px of a ${c.screen} px screen`);
	await p.close();
});
