// Review round 10 (Sonnet) R10S-2: the offline plan line ("Zoom a to b, at most N tiles") and the Download button's
// enabled state were recomputed only on a view message and a list message, and the app sends a view message only
// when the view version moved (no receiver: never). So with no receiver connected - the normal case when saving a
// map before a trip - panning or zooming the map left the plan line, the button and the area as they were.
// Since the main screen's map became Dart's fixed preview, the area is chosen on the full-screen map (its Offline
// maps panel): checked there, panned with the mouse and zoomed with its + button, no view message at all.
// Run: node test/review_r10s_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const fails = [];
function fail(why) {
	console.error('FAIL: ' + why);
	fails.push(why);
}
const h = await harness({ args: ['--use-gl=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'] });
try {
	const p = await h.open({ hash: '#/fullmap?offline=1', prefs: { map_base: 'osm', map_last_view: '13.756300,100.501800,12.0' },
		answers: { view_track: { gen: 1, first_ms: null, rows: [] }, session_info: null, demo_session: '', take_track_import: null }, viewport: { width: 700, height: 900 } });
	const page = p.page;
	await p.send({ k: 'offline', files: [], broken: [], running: false, seq: 1 }); // the one list the app sends at start
	await page.waitForSelector('.fmmap canvas', { timeout: 8000 });
	await page.waitForFunction(() => /^Zoom 12 to 15,/.test(document.getElementById('offplan').textContent), null, { timeout: 8000 })
		.catch(async () => fail('control: the plan line at the left view: ' + await page.textContent('#offplan')));
	const ask = async () => {
		await page.fill('#offurl', 'https://example.org/m.pmtiles');
		await page.evaluate(() => {
			window.__posted = window.__posted.filter((m) => m.k !== 'offline_get');
		});
		await page.click('#offget');
		return page.evaluate(() => (window.__posted.find((m) => m.k === 'offline_get') || {}).region || null);
	};
	const r1 = await ask();
	if (!r1 || !(r1.min_lon < 100.5018 && 100.5018 < r1.max_lon && r1.min_lat < 13.7563 && 13.7563 < r1.max_lat))
		fail('control: the download area is not around the view the map was left at: ' + JSON.stringify(r1));
	// pan: drag the map half its width to the left (the area moves east), no view message
	const plan1 = await page.textContent('#offplan');
	const box = await page.locator('.fmmap').boundingBox();
	const y = box.y + box.height / 2;
	await page.mouse.move(box.x + box.width * 0.8, y);
	await page.mouse.down();
	for (let i = 1; i <= 10; i++)
		await page.mouse.move(box.x + box.width * (0.8 - 0.05 * i), y);
	await page.mouse.up();
	await page.waitForTimeout(1500);
	const r2 = await ask();
	if (!r2 || !r1 || !(r2.min_lon > r1.min_lon + (r1.max_lon - r1.min_lon) * 0.3))
		fail('R10S-2: the map was panned but the download area is still the old one: ' + JSON.stringify([r1, r2]));
	// zoom with the map's own + button: the plan line follows (another level, fewer tiles)
	await page.click('#fmzin');
	await page.waitForFunction(() => /^Zoom 13 to 16,/.test(document.getElementById('offplan').textContent), null, { timeout: 8000 })
		.catch(async () => fail('R10S-2: the map was zoomed in but the plan line says "' + await page.textContent('#offplan') + '" (was "' + plan1 + '")'));
	if (await page.isDisabled('#offget'))
		fail('Download is disabled for a small area');
	await p.close();
	if (fails.length === 0)
		console.log('ok');
} finally {
	await h.close();
}
process.exit(fails.length ? 1 : 0);
