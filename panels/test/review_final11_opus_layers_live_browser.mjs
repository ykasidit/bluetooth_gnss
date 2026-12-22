// Final review round 11 (Opus), F2: the open Map layers sheet does not follow the session. Dart's sheet listened to
// trackVersion, posBySys, demoSession, sessionMock (lib/map_screen.dart _layers); pages/map.js draws it on a tap or
// when a list was read, never on a view state. Opened before the first position it goes on saying "0 now" with
// "Clear track" greyed out, and that the receiver sends one combined position, while the map behind it draws the
// track and the per-system positions.
// Run: node test/review_final11_opus_layers_live_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const answers = { session_info: null, demo_session: '', take_track_import: null, files_list: [], view_track: { gen: 1, first_ms: 0, rows: [] } };
const view = (n, by) => ({ view_v: 1, position_live: true, send: { state: 'sending', live: true, values_live: true, fix_word_live: true },
	pos: { marker: [13.75 + n * 1e-4, 100.5], antenna: null, by_sys: by }, params: {},
	track: { n, segments: 1, last: n ? [13.75 + n * 1e-4, 100.5, n * 1000, n === 1] : null } });
const check = (ok, m) => {
	console.log((ok ? 'ok: ' : 'FAIL: ') + m);
	if (!ok)
		process.exitCode = 1;
};
const read = (p) => p.page.evaluate(() => ({
	track: document.querySelector('[data-key="track"] .rs').textContent,
	sys: document.querySelector('[data-key="sys"] .rs').textContent,
	clear: !(/** @type {any} */ (document.querySelector('#fmcleartrack')).disabled),
}));
const h = await harness();
try {
	const p = await h.open({ prefs: { map_base: 'osm' }, answers, viewport: { width: 360, height: 640 } });
	await p.page.route(/^https:/, (r) => r.abort());
	await p.go('#/fullmap');
	await p.page.waitForSelector('#fmlayersbtn');
	await p.send({ k: 'view', view: view(0, {}), link: 'connected' });
	await p.page.click('#fmlayersbtn');
	await p.page.waitForSelector('#fmcleartrack');
	await p.page.waitForTimeout(500);
	const by = { GP: [13.75, 100.5], GL: [13.7501, 100.5] };
	for (let n = 1; n <= 5; n++) {
		await p.send({ k: 'view', view: view(n, by), link: 'connected' });
		await p.page.waitForTimeout(300);
	}
	await p.page.waitForTimeout(2500); // longer than any 2 s check
	const open = await read(p);
	await p.page.locator('dialog[open] button', { hasText: 'Close' }).click();
	await p.page.click('#fmlayersbtn');
	await p.page.waitForSelector('#fmcleartrack');
	const again = await read(p);
	check(again.track.includes('5 now') && again.sys.startsWith('Sent by the receiver') && again.clear, `premise: a sheet opened now says it right: ${again.track} | ${again.sys}`);
	check(open.track.includes('5 now'), `F2 the open sheet counts the track: "${open.track}"`);
	check(open.clear, 'F2 Clear track can be pressed in the open sheet once there is a track');
	check(open.sys.startsWith('Sent by the receiver'), `F2 the open sheet names the systems that came: "${open.sys}"`);
	await p.close();
} finally {
	await h.close();
}
