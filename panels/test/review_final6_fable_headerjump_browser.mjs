// Final review round 6 (reviewer Fable) F5: on a 393 px wide phone in English (the width of many current phones) the
// title bar is one line with the fix badge "GNSS", "DGNSS" or "FLOAT" and two lines with "RTK FIX" or "NO FIX"
// (index.html header: flex-wrap, the Disconnect button drops to its own line). So every change between RTK float and
// RTK fixed, and every tunnel, moves the whole screen under it by 56 px while the person reads it or is about to tap,
// and on the full-screen map (sized once for the bar's height: pages/map.js fit) the map's lower edge with its
// Follow button and the map credit is pushed off the screen. The Dart AppBar kept its height (AppTitle and the badge
// shrank, R12-E / R15-A).
// Run: node test/review_final6_fable_headerjump_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PREFS, VIEW, review } from './support/review_final5_opus.mjs';

const view = (q) => {
	const v = JSON.parse(JSON.stringify(VIEW));
	v.view.params.ANY_fix_quality = q;
	return v;
};
const bar = (p) => p.page.evaluate(() => ({ h: Math.round(document.querySelector('header').getBoundingClientRect().height), badge: document.getElementById('fixbadge').textContent }));
await review(async ({ h, check }) => {
	const p = await h.open({ prefs: PREFS, answers: ANSWERS, viewport: { width: 393, height: 800 }, lang: 'en-US' });
	await p.send(view(5));
	await p.page.waitForFunction(() => document.getElementById('fixbadge').textContent === 'FLOAT');
	await p.page.waitForTimeout(300);
	const a = await bar(p);
	const statusA = await p.page.evaluate(() => Math.round(document.getElementById('status').getBoundingClientRect().top));
	await p.send(view(4));
	await p.page.waitForFunction(() => document.getElementById('fixbadge').textContent === 'RTK FIX');
	await p.page.waitForTimeout(300);
	const b = await bar(p);
	const statusB = await p.page.evaluate(() => Math.round(document.getElementById('status').getBoundingClientRect().top));
	check(a.h === b.h, `the title bar keeps its height when the fix goes from ${a.badge} to ${b.badge}: ${a.h} px, then ${b.h} px`);
	check(statusA === statusB, `the screen under it stays where it was: the status block at ${statusA} px, then ${statusB} px`);

	// the full-screen map, opened with RTK float; then the fix becomes RTK fixed
	await p.send(view(5));
	await p.page.waitForFunction(() => document.getElementById('fixbadge').textContent === 'FLOAT');
	await p.go('#/fullmap');
	await p.page.waitForSelector('#fmfollow');
	await p.page.waitForTimeout(500);
	const low = () => p.page.evaluate(() => Math.round(document.querySelector('.fm').getBoundingClientRect().bottom));
	const m0 = await low();
	check(m0 <= 800, `the map ends on the screen when opened (premise): ${m0} of 800 px`);
	await p.send(view(4));
	await p.page.waitForFunction(() => document.getElementById('fixbadge').textContent === 'RTK FIX');
	await p.page.waitForTimeout(500);
	const m1 = await low();
	check(m1 <= 800, `the map still ends on the screen after the fix became RTK fixed: ${m1} of 800 px`);
	await p.close();
});
