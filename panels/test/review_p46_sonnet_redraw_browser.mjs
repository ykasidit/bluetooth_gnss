// Review p46 (sonnet) F1: a page that replaces its whole DOM on every data tick swallows a tap that spans a redraw.
// A tap = pointerdown, ~100 ms (or a long press, a slow thumb), pointerup. Chrome sends no click when the pressed
// button was replaced meanwhile. The Position scatter page redraws (root.replaceChildren) at each new sample (1 Hz);
// the Dart page rebuilt in place and kept the gesture. Expected: "Store point" pressed across a redraw still stores.
// Run: node test/review_p46_sonnet_redraw_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
let failed = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	failed++;
	process.exitCode = 1;
};
// new samples at every ask (a receiver that keeps sending): the page redraws on each answer
const SAMPLES = (args) => {
	window.__n = (window.__n || 0) + 1;
	const rows = [];
	for (let i = 0; i < 50 + window.__n; i++)
		rows.push([13.75 + ((i % 3) - 1) * 9e-6, 100.5, 10, 4, 1000000 + i * 1000]);
	return { gen: 1, first_ms: rows[0][4], rows: rows.filter((r) => r[4] > args.after_ms) };
};
try {
	const p = await h.open({ hash: '#/scatter', answers: { view_samples: SAMPLES } });
	await p.page.waitForSelector('#scstore:not([disabled])');
	const box = await p.page.locator('#scstore').boundingBox();
	await p.page.mouse.move(box.x + box.width / 2, box.y + box.height / 2);
	await p.page.mouse.down();
	const before = await p.page.evaluate(() => window.__n);
	await p.page.waitForFunction((n) => window.__n >= n + 2, before, { timeout: 8000 }); // two redraws while the button is held
	await new Promise((r) => setTimeout(r, 300));
	await p.page.mouse.up();
	await new Promise((r) => setTimeout(r, 800));
	const P = await p.prefs();
	if (typeof P.stored_points !== 'string' || JSON.parse(P.stored_points).length !== 1)
		fail('Store point pressed across a redraw did not store: stored_points=' + P.stored_points);
	await p.close();
} finally {
	await h.close();
}
if (!failed)
	console.log('ok');
