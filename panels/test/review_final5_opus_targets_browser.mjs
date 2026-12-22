// Final review round 5 (reviewer Opus) O6: things to tap that are much smaller than the 48 px rule. Recorded files:
// the tick box is 28 x 28 and nothing around it answers (the name beside it is no label). Output to other apps:
// "Sentences to send" is one text line high. The stream chooser's map: a pin is 20 px across (circle radius 8 plus its
// edge, only a tap on the drawn circle counts; the Dart map gave each pin 28 px), so a tap 11 px beside the middle of
// a lone pin picks nothing.
// Run: node test/review_final5_opus_targets_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, PREFS, review, under } from './support/review_final5_opus.mjs';

const ROW = ['STR;PIN;Bangkok;RTCM 3.2;1005(10),1077(1);2;GPS;NET;THA;13.75;100.50;0;0;x;none;B;N;5000;'];
await review(async ({ h, check }) => {
	const p = await h.open({ prefs: PREFS, answers: { ...ANSWERS, files_list: [{ name: '2026-12-07_10-00-00_location.csv', bytes: 12345, mtime_ms: 1766200000000 }] }, viewport: PHONE, hash: '#/recorded' });
	await p.page.waitForSelector('.recrow input');
	await p.page.evaluate(() => document.fonts.ready); // the row stays where it is measured
	await p.page.waitForTimeout(300);
	const b = await p.page.locator('.recrow input').boundingBox();
	await p.page.mouse.click(b.x + b.width / 2, b.y + b.height / 2 - 20); // inside a 48 px target around the box
	check(await p.page.isChecked('.recrow input'), `Recorded files: a tap 20 px above the middle of the tick box ticks it (box ${b.width} x ${b.height})`);
	await p.close();
	const o = await h.open({ prefs: { ...PREFS, nmea_out_server: true }, answers: ANSWERS, viewport: PHONE, hash: '#/outputs' });
	await o.page.waitForSelector('#nmea_out_sentences summary');
	const s = await under(o, '#nmea_out_sentences summary');
	check(s.h >= 48, `Output to other apps: "Sentences to send" is 48 px high: ${s.h}`);
	await o.close();
	const m = await h.open({ prefs: PREFS, answers: ANSWERS, viewport: PHONE, hash: '#/ntrip' });
	await m.page.click('#stream_choose');
	await m.event('settings', { callback_src: 'get_mountpoint_list', callback_payload: ROW });
	await m.page.locator('dialog button', { hasText: 'Show on a map' }).click();
	const pin = await m.page.waitForFunction(() => {
		const box = document.getElementById('stream_map'), map = box && box.__map;
		if (!map || !map.getLayer || !map.getLayer('pins') || !map.loaded())
			return null;
		const f = map.queryRenderedFeatures({ layers: ['pins'] })[0];
		if (!f)
			return null;
		const q = map.project(f.geometry.coordinates), r = box.getBoundingClientRect();
		return { x: r.left + q.x, y: r.top + q.y };
	}, null, { timeout: 20000 });
	const at = await pin.jsonValue();
	const picked = () => m.page.evaluate(() => [...document.querySelectorAll('dialog button')].some((x) => x.textContent === 'Choose' && x.getClientRects().length > 0));
	await m.page.mouse.click(at.x - 11, at.y);
	await m.page.waitForTimeout(500);
	const beside = await picked();
	await m.page.mouse.click(at.x, at.y);
	await m.page.waitForTimeout(500);
	check(await picked(), 'Stream map: a tap on the middle of the pin picks the stream (premise)');
	check(beside, 'Stream map: a tap 11 px beside the middle picks it too');
	await m.close();
});
