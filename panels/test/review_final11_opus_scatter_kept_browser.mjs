// Final review round 11 (Opus), F4: Position scatter forgets the chosen window and "RTK fixed only" whenever the page
// is left. Dart kept both for the run (lib/plot_screen.dart plotWindowS / plotFixedOnly: "The person's window and
// filter (kept for the run)"); pages/scatter.js state() starts at 5 min / all fixes at every mount. A look at the map
// or the main screen during an hour's RTK check, and Store point then stores the mean of 5 minutes with float fixes.
// Run: node test/review_final11_opus_scatter_kept_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const check = (ok, m) => {
	console.log((ok ? 'ok: ' : 'FAIL: ') + m);
	if (!ok)
		process.exitCode = 1;
};
const h = await harness();
try {
	const p = await h.open({ answers: { view_samples: { gen: 1, first_ms: 0, rows: [] } } });
	const read = () => p.page.evaluate(() => ({ win: document.querySelector('[data-win][aria-pressed=true]').getAttribute('data-win'), fixed: document.querySelector('#scfixed').getAttribute('aria-pressed') }));
	await p.go('#/scatter');
	await p.page.click('[data-win="3600"]');
	await p.page.click('#scfixed');
	let s = await read();
	check(s.win === '3600' && s.fixed === 'true', 'premise: 1 h and RTK fixed only are chosen');
	await p.go('#/');
	await p.page.waitForFunction(() => !document.querySelector('.sc'));
	await p.go('#/scatter');
	await p.page.waitForSelector('#scfixed');
	s = await read();
	check(s.win === '3600' && s.fixed === 'true', `F4 the window and the filter are kept when the page is opened again (window ${s.win} s, RTK fixed only ${s.fixed})`);
	await p.close();
} finally {
	await h.close();
}
