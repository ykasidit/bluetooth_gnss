// Final review round 8 (reviewer Fable) F2: the full-screen map's zoom buttons jump back to a zoom of minutes ago.
// pages/map.js mapCommand 'zoom' (final 7): a tap while the map is zooming counts from S.zoomTo, "where the last tap
// goes" - but the map is also zooming while a pinch runs out (MapLibre eases on after the fingers lift), a double tap
// eases or the wheel turns, and S.zoomTo is then the target of whatever button tap came last, however long ago. So:
// "-" once (18 -> 17), later pinch in to about 19, tap "-" while the pinch still eases: the map goes to 16, three
// levels away, instead of one level out from where it is.
// The zoom is read from the map itself: the pixels between two "position by system" markers 0.0002 deg apart.
// Run: node test/review_final8_fable_zoomto_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, VIEW, review } from './support/review_final5_opus.mjs';

await review(async ({ h, check }) => {
	const p = await h.open({ prefs: { map_base: 'osm' }, answers: ANSWERS, viewport: PHONE, hash: '#/fullmap' });
	await p.page.waitForSelector('.fmmap canvas');
	const w = structuredClone(VIEW);
	w.view.pos.by_sys = { GP: [35.68, 139.76], GL: [35.68, 139.7602] };
	await p.send(w);
	await p.page.waitForFunction(() => document.querySelectorAll('.fmsys').length === 2);
	await p.page.waitForTimeout(1000);
	const zoom = () => p.page.evaluate(() => {
		const a = [...document.querySelectorAll('.fmsys')].map((e) => e.getBoundingClientRect().left);
		return Math.log2(Math.abs(a[1] - a[0]) * 360 / (512 * 0.0002));
	});
	const z0 = await zoom();
	await p.page.click('#fmzout');
	await p.page.waitForTimeout(1500); // that tap's zoom is long over
	const z1 = await zoom();
	check(Math.abs(z1 - (z0 - 1)) < 0.1, `"-" zooms one level out (premise): ${z0.toFixed(2)} -> ${z1.toFixed(2)}`);
	const b = await p.page.locator('.fmmap').boundingBox();
	const cx = b.x + b.width / 2, cy = b.y + b.height / 2 + 60;
	const c = await p.page.context().newCDPSession(p.page);
	const touch = (type, d) => c.send('Input.dispatchTouchEvent', { type, touchPoints: d === null ? [] : [{ x: cx - d, y: cy, id: 0 }, { x: cx + d, y: cy, id: 1 }] });
	await touch('touchStart', 30);
	for (let i = 1; i <= 10; i++) {
		await touch('touchMove', 30 + i * i * 0.9);
		await p.page.waitForTimeout(16);
	}
	await touch('touchEnd', null);
	await p.page.waitForTimeout(150); // the pinch still runs out
	const z2 = await zoom();
	check(z2 > z1 + 1.5, `two fingers zoomed in by about two levels (premise): ${z1.toFixed(2)} -> ${z2.toFixed(2)}`);
	await p.page.click('#fmzout');
	await p.page.waitForTimeout(1500);
	const z3 = await zoom();
	check(z3 > z2 - 1.6 && z3 < z2 - 0.4, `"-" tapped as a pinch runs out zooms one level out from where the map is (${z2.toFixed(2)}): it went to ${z3.toFixed(2)}`);
	await p.close();
});
