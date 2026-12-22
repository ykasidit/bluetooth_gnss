// UI review round 2 (reviewer Fable) R2-04: the full-screen map's credit takes only the room of its words. The credit
// link was made a 48 px high button (round 1, tap targets), but the map under it is a touch surface: the button's
// unseen upper part lies over the map's lower right corner (up to 80 % of the map's width, 48 px high). A drag or a
// long press that starts there does not reach the map, a tap there opens a web page, and at 360 x 640 it also lies
// over the lowest 4 px of the "follow" button. The map app in the brief draws the credit as small text in the
// map's corner; M3's 48 dp is for a control with free room around it.
// Run: node test/review_ui2_map_credit_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { review } from './support/review_ui2.mjs';

await review(async ({ check, open }) => {
	const p = await open({ connected: true });
	const pg = p.page;
	await p.go('#/fullmap');
	await pg.waitForSelector('#fmfollow');
	await pg.waitForTimeout(1200);
	// the credit's words: the lowest small text over the map that names the map's source
	const g = await pg.evaluate(() => {
		const map = /** @type {HTMLElement} */ (document.querySelector('#fmfollow')).closest('main') || document.body;
		const words = [...map.querySelectorAll('span, a, button, div')].filter((e) => e.checkVisibility() && e.children.length === 0 && /©|OpenStreetMap|\(c\)/.test(e.textContent || '') && !e.closest('.maplibregl-map'));
		const w = words.pop();
		if (!w)
			return null;
		const r = w.getBoundingClientRect();
		const f = /** @type {HTMLElement} */ (document.querySelector('#fmfollow')).getBoundingClientRect();
		return { text: (w.textContent || '').trim(), left: r.left, top: r.top, width: r.width, height: r.height, follow: { x: f.left + f.width / 2, y: f.bottom - 2 } };
	});
	if (!check(g !== null && g.height < 30, `premise: the credit's words stand over the map (${g ? `"${g.text}", ${Math.round(g.height)} px high` : 'not found'})`))
		return;
	const at = (x, y) => pg.evaluate(([px, py]) => {
		const e = document.elementFromPoint(px, py);
		const b = e ? e.closest('button') : null;
		return b ? b.id || (b.textContent || '').trim() : e && e.closest('.maplibregl-map') ? 'map' : e ? e.tagName : 'nothing';
	}, [x, y]);
	const x = g.left + g.width / 2, y = g.top - 18; // 18 px above the words: map to the eye
	const hit = await at(x, y);
	check(hit === 'map', `a finger 18 px above the credit's words is on the map; it is on: ${hit}`);
	const before = (await p.calls('open_url')).length;
	await pg.mouse.click(x, y);
	await pg.waitForTimeout(300);
	check((await p.calls('open_url')).length === before, 'a tap on the map there opens no web page');
	const low = await at(g.follow.x, g.follow.y);
	check(low === 'fmfollow', `the whole "follow" button is its own (its lowest 2 px belong to: ${low})`);
	await p.close();
});
