// The Position scatter page (WP-P6) in headless Chromium over the fake Java shell: samples from view_samples,
// the statistics, the window and RTK-fixed filters, Store point (stored in the preferences, nothing in the trace),
// Delete all after its question, Restart samples, the fallback to the view state's newest sample when Java has no
// view_samples; EN and JA, 412 and 1280 px. Run: node test/scatter_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
let fails = 0, seen = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	fails++;
};
const ok = (m) => {
	if (fails === seen)
		console.log('ok: ' + m);
	seen = fails;
};
const has = async (p, re, ms = 6000) => {
	try {
		await p.page.waitForFunction((r) => new RegExp(r).test(document.body.innerText), re.source, { timeout: ms });
		return true;
	} catch {
		return false;
	}
};
// 600 samples a second apart: the first 300 RTK float, then RTK fixed; 1 m north / south around 13.75, 100.5
const SAMPLES = (args) => {
	const rows = [];
	for (let i = 0; i < 600; i++)
		rows.push([13.75 + ((i % 3) - 1) * 9e-6, 100.5, 10 + (i % 2), i < 300 ? 5 : 4, 1000000 + i * 1000]);
	return { gen: 1, first_ms: rows[0][4], rows: rows.filter((r) => r[4] > args.after_ms) };
};

try {
	const p = await h.open({ hash: '#/scatter', answers: { view_samples: SAMPLES, view_clear_samples: null, share_text: { shared: true } } });
	await p.page.waitForSelector('#page main.page .sc');
	if (!(await has(p, /Samples\s+301/)))
		fail('5 min window: ' + (await p.text('#page')).slice(0, 300));
	for (const t of ['Scatter around the mean', 'Statistics', 'Std. dev. north', 'CEP95 (95 % within)', 'Deviation from the mean over time', 'RTK fixed 100 %'])
		if (!(await p.text('#page')).includes(t))
			fail('missing: ' + t);
	if (!(await p.page.locator('svg.plot[aria-label="Scatter plot of 301 positions around their mean"]').count()))
		fail('no scatter drawing');
	await p.page.click('button[data-win="0"]');
	if (!(await has(p, /Samples\s+600/)))
		fail('All window');
	await p.page.click('#scfixed');
	if (!(await has(p, /Samples\s+300/)))
		fail('RTK fixed only');
	await p.page.click('button[data-win="60"]');
	if (!(await has(p, /Samples\s+61/)))
		fail('1 min window with RTK fixed only');
	ok('statistics, windows and the RTK filter (EN 412)');

	await p.page.click('#scstore');
	await p.page.waitForFunction(() => typeof window.__prefs.stored_points === 'string' && JSON.parse(window.__prefs.stored_points).length === 1).catch(() => fail('Store point did not store'));
	const stored = JSON.parse((await p.prefs()).stored_points)[0];
	if (stored.n !== 61 || stored.fix !== 'RTK fixed' || Math.abs(stored.lat - 13.75) > 1e-4)
		fail('stored point: ' + JSON.stringify(stored));
	if (!(await has(p, /Stored as point 1: the mean of 61 samples\./)))
		fail('no store notice');
	if (!(await has(p, /61 samples over 60 s/)))
		fail('the stored point row');
	const logged = await p.page.evaluate(() => JSON.stringify(window.__posted.filter((m) => m.k !== 'call')));
	if (/13\.75/.test(logged))
		fail('a position was posted outside a call: ' + logged.slice(0, 200));
	await p.page.click('#scshare');
	await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'share_text' && /^time_utc,lat,lon/.test(c.args.text))).catch(() => fail('Share all as CSV'));
	await p.page.click('#scdelall');
	await p.page.waitForSelector('dialog');
	if (!/1 points will be deleted/.test(await p.text('dialog')))
		fail('delete question: ' + await p.text('dialog'));
	await p.page.click('dialog button.main');
	await p.page.waitForFunction(() => window.__prefs.stored_points === '[]').catch(() => fail('Delete all'));
	await p.page.click('#screstart');
	await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'view_clear_samples')).catch(() => fail('Restart samples not sent'));
	if (p.errors.length)
		fail('errors: ' + p.errors.join(' | '));
	await p.close();
	ok('Store point, share CSV, Delete all, Restart samples');

	// a damaged preference and no view_samples: the newest sample of the view state is taken; JA 1280
	const j = await h.open({ hash: '#/scatter', lang: 'ja-JP', viewport: { width: 1280, height: 800 }, prefs: { app_lang: 'ja', stored_points: '{broken' } });
	await j.page.waitForSelector('#page main.page .sc');
	if (!/まだ|なし|ありません/.test(await j.text('#page')))
		fail('JA empty page: ' + (await j.text('#page')).slice(0, 200));
	for (let i = 0; i < 3; i++)
		await j.send({ k: 'view', link: 'connected', view: { view_v: 1, send: {}, pos: {}, params: { alt_type: 'ellipsoidal' }, track: { n: 0 }, samples: { n: i + 1, last: [13.75 + i * 1e-6, 100.5, 5, 1, 2000 + i * 1000] } } });
	if (!(await j.page.waitForSelector('svg.plot', { timeout: 5000 }).catch(() => null)))
		fail('the view state\'s samples were not drawn');
	const wide = await j.page.evaluate(() => getComputedStyle(document.querySelector('.sc .grid2')).gridTemplateColumns.split(' ').length);
	if (wide !== 2)
		fail('1280 px: not side by side');
	if (j.errors.length)
		fail('JA errors: ' + j.errors.join(' | '));
	await j.close();
	ok('JA 1280: damaged preference, samples from the view state, side by side');
} finally {
	await h.close();
}
if (fails)
	process.exitCode = 1;
