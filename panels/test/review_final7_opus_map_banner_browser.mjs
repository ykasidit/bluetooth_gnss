// Final review round 7 (reviewer Opus) O5: a session started with a test offset of its own (Tasker's `config`) moves
// the position sent to every app; the main screen warns with "Remove offset", the full-screen map says nothing though
// its marker is the moved one. pages/map.js renderBanners reads the settings (pref) only; the Dart banner, on both
// screens, read the running session's options first (R15-B2: lib/banners.dart offsetPrefs, sessionOrPref).
// Run: node test/review_final7_opus_map_banner_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, VIEW, review } from './support/review_final5_opus.mjs';

await review(async ({ h, check }) => {
	const session_info = { mock: { mock_send: true, mock_lat_offset_meters: 25 } };
	const p = await h.open({ prefs: { map_base: 'osm' }, answers: { ...ANSWERS, session_info }, viewport: PHONE });
	await p.send(VIEW);
	await p.page.waitForTimeout(2600); // one check of the main screen
	const main = await p.page.evaluate(() => [...document.querySelectorAll('.banner')].filter((x) => x.getClientRects().length).map((x) => x.innerText).join(' | '));
	check(main.includes('Remove offset'), `the main screen warns about the session's offset (premise): ${main}`);
	await p.go('#/fullmap');
	await p.page.waitForSelector('.fmmap');
	await p.send(VIEW);
	await p.page.waitForTimeout(2000);
	const map = await p.page.evaluate(() => [...document.querySelectorAll('.fmbanner')].map((x) => x.innerText).join(' | '));
	check(map.includes('Remove offset'), `the full-screen map warns about it too: "${map}"`);
	await p.close();
});
