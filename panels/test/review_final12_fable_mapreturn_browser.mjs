// Final review round 12 (reviewer Fable) F2: coming back to the full-screen map undoes what the person did on it.
// Recorded files > Show on map opens the map at "#/fullmap?layers=log:<file>". The address stays the map's for as
// long as it is in the history, and pages/map.js mount reads it at EVERY mount (layersParam: add the files, stop
// following the receiver). The map is mounted again whenever the person returns to it: Back from Position scatter
// (a button of the map's own layers sheet), or a language change. So after "Show on map":
//   - a recording the person took off the map (its switch in the layers sheet, or Remove all) is on it again;
//   - Follow, switched on again by the person, is off again.
// In the Dart screen the map page stayed alive under the scatter page (Navigator.push), and what Recorded files
// asked for was done once (lib/recording_view.dart _showOnMap: addLayer, then openMap; lib/map_screen.dart initState:
// follow = false only while mapLayerFit still holds a fit that was not shown).
// Run: node test/review_final12_fable_mapreturn_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, VIEW, review } from './support/review_final5_opus.mjs';

const NAME = '2026-12-01_10-00-00_location.csv';
const answers = { ...ANSWERS, session_info: { recording: false, rec_files: [] }, view_track: { gen: 1, first_ms: 0, rows: [] }, view_samples: { gen: 1, first_ms: 0, rows: [] },
	files_list: (a) => (a.dir === 'log' ? [{ name: '2026-12-01_10-00-00_location.csv', bytes: 300, mtime_ms: 1796637600000 }] : []),
	file_read: (a) => {
		const row = (i) => `2026-12-07 10:00:0${i}.000,48.1${i},11.5166667,545.4,2026-12-07T10:00:0${i}.000Z,0.9,1.2,3.0,5.0,8,2.5,84.4,1`;
		const b = 'time,lat,lon,alt,gnss_time,hdop,vdop,accuracy,vaccuracy,n_sats,speed_m_s,bearing,segment\n' + row(0) + '\n' + row(1) + '\n';
		return { b64: btoa(b.slice(a.offset, a.offset + a.len)), total: b.length };
	} };

await review(async ({ h, check }) => {
	const p = await h.open({ prefs: { map_base: 'osm' }, answers, viewport: PHONE });
	await p.page.route(/^https:/, (r) => r.abort());
	await p.send(VIEW);
	const sheet = async () => {
		await p.page.click('#fmlayersbtn');
		await p.page.waitForFunction(() => document.querySelector('.fmsheet') && !document.querySelector('.fmsheet').textContent.includes('Reading...'));
		return p.page.evaluate(() => [...document.querySelectorAll('.fmsheet [data-key^="layer_"] input')].filter((x) => /** @type {any} */ (x).checked).length);
	};
	const follow = () => p.page.evaluate(() => document.querySelector('#fmfollow').getAttribute('aria-pressed'));
	await p.go('#/recorded');
	await p.page.click(`.recrow[data-name="${NAME}"] button`);
	await p.page.locator('dialog[open] button', { hasText: 'Show on map' }).click();
	await p.page.waitForSelector('#fmlayersbtn');
	check(await sheet() === 1, 'Show on map: the recording is on the map (premise)');
	// the person takes it off again and follows the receiver
	await p.page.click(`.fmsheet [data-key="layer_${NAME}"] input`);
	await p.page.waitForFunction(() => [...document.querySelectorAll('.fmsheet [data-key^="layer_"] input')].every((x) => !(/** @type {any} */ (x)).checked));
	check(true, 'the person switched the recording off in the layers sheet (premise)');
	await p.page.locator('dialog[open] button', { hasText: 'Close' }).click();
	await p.page.click('#fmfollow');
	await p.page.waitForFunction(() => document.querySelector('#fmfollow').getAttribute('aria-pressed') === 'true');
	check(true, 'and tapped Follow: the map follows the receiver (premise)');
	// the layers sheet's own way to another page, and Back
	await p.page.click('#fmlayersbtn');
	await p.page.click('#fmscatter');
	await p.page.waitForSelector('#scstore');
	await p.send({ k: 'back' });
	await p.page.waitForSelector('#fmlayersbtn');
	await p.page.waitForTimeout(800); // a layer asked for by the address is read by now
	const f = await follow();
	const n = await sheet();
	check(n === 0, `back on the map the recording the person took off is still off: ${n} recording(s) on the map`);
	check(f === 'true', `and the map still follows the receiver (Follow pressed: ${f})`);
	await p.close();
});
