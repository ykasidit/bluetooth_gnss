// Final review round 11 (Opus), F3: the full-screen map does not warn that an antenna height, a stationary hold or
// another datum changes the position sent to every app. Dart showed MockOptionsBanner there, between the test offset's
// and the DEMO banner (lib/map_screen.dart build); pages/map.js renderBanners has only the other two. A hold is where
// it matters most: the marker stands still while the receiver creeps, and the map says nothing.
// Run: node test/review_final11_opus_map_mockbanner_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, VIEW, review } from './support/review_final5_opus.mjs';

await review(async ({ h, check }) => {
	const mock = { mock_send: true, mock_hold_kmh: 3, mock_antenna_height_m: '2.0', mock_datum: 'osgb36' };
	const p = await h.open({ prefs: { map_base: 'osm', ...mock }, answers: { ...ANSWERS, session_info: { mock } }, viewport: PHONE });
	await p.send(VIEW);
	await p.page.waitForTimeout(2600); // one check of the main screen
	const main = await p.page.evaluate(() => [...document.querySelectorAll('.banner[data-banner="mock"]')].filter((x) => x.getClientRects().length).map((x) => x.innerText).join(' | '));
	check(main.includes('Turn off'), `the main screen warns (premise): ${main}`);
	await p.go('#/fullmap');
	await p.page.waitForSelector('.fmmap');
	await p.send(VIEW);
	await p.page.waitForTimeout(2000);
	const map = await p.page.evaluate(() => document.querySelector('.fmtop').innerText);
	check(map.includes('Turn off'), `F3 the full-screen map warns about the same options: "${map}"`);
	await p.close();
});
