// The full-screen map page (WP-P6) in headless Chromium over the fake Java shell: EN and JA, a 412 px phone and a
// 1280 px tablet; the hint, the puck, the layers sheet (base maps, own address checked, track, stored points, a track
// file layer through a faked readers module), the long-press test offset with its confirmation and Remove offset, a
// DEMO replay shown here only refusing it, the compass note, the last view kept. Run: node test/fullmap_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
let fails = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	fails++;
};
let seen = 0;
const ok = (m) => {
	if (fails === seen)
		console.log('ok: ' + m);
	seen = fails;
};

const view = (o = {}) => ({
	view_v: 1, send: { state: 'sent', age_s: 0, live: true, values_live: true, fix_word_live: true, pvt_off: '' }, mock_line: { kind: 'sent', ago_s: 0.2, expired: false, held: false },
	held_kmh: 0, position_live: true, sats: { list: [], stale: false, used_prns: [], no_gsv: false },
	pos: { marker: [13.75, 100.5], antenna: [13.75, 100.5], by_sys: { GP: [13.7501, 100.5001], GN: [13.75, 100.5] } },
	params: { mock_location_set_accuracy: 3.5, speed_m_s: 3, mock_location_gnss_bearing: 90, lat: 13.75, lon: 100.5 },
	track: { n: 3, segments: 1, last: [13.7502, 100.5, 3000, false] }, trip: {}, samples: { n: 0, last: null }, ...o,
});
const STORED = JSON.stringify([{ lat: 13.751, lon: 100.501, n: 5, at_ms: 1, alt: null, fix: 'RTK fixed', span_s: 4 }, { lat: 13.752, lon: 100.502, n: 5, at_ms: 2 }]);
const ANSWERS = {
	view_track: { gen: 1, first_ms: 1000, rows: [[13.7500, 100.5, 1000, true], [13.7501, 100.5, 2000, false]] },
	session_info: { mock: { mock_send: true } },
	demo_session: '',
	setLiveArgs: null,
	view_clear_track: null,
	take_track_import: null,
	files_list: [{ name: '20261220-101010_track.gpx', bytes: 30, mtime_ms: 5 }, { name: '20261220-101010_rx.txt', bytes: 9, mtime_ms: 5 }],
	file_read: (a) => {
		const g = '<gpx><trk><trkseg><trkpt lat="13.74" lon="100.49"/><trkpt lat="13.745" lon="100.495"/><trkpt lat="13.746" lon="100.497"/></trkseg></trk></gpx>';
		return { b64: btoa(g.slice(a.offset, a.offset + a.len)), total: g.length };
	},
};

// the tiles and styles of the network bases are not reached from a test: only the page's own errors count
const pageErrors = (p) => p.errors.filter((e) => !/Failed to load resource|ERR_|AJAXError|Failed to fetch/.test(e));

async function waitText(p, sel, re, ms = 8000) {
	try {
		await p.page.waitForFunction(([s, r]) => {
			const e = document.querySelector(s);
			return e && new RegExp(r).test(e.innerText);
		}, [sel, re.source], { timeout: ms });
		return true;
	} catch {
		return false;
	}
}

try {
	// ---- English, phone
	const p = await h.open({ hash: '#/fullmap', prefs: { stored_points: STORED, map_base: 'osm' }, answers: ANSWERS });
	await p.page.waitForSelector('.fm .fmmap');
	const menu = await p.page.evaluate(() => [...document.querySelectorAll('#menu a')].map((a) => a.textContent));
	if (!menu.includes('Full-screen map') || !menu.includes('Position scatter') || menu.indexOf('Full-screen map') > menu.indexOf('Position scatter'))
		fail('menu order: ' + menu.join(' | '));
	if (!(await waitText(p, '.fmhint', /Not connected/)))
		fail('hint without a session: ' + await p.text('.fmhint'));
	const gl = await p.page.evaluate(() => !!document.querySelector('.fmmap canvas'));
	if (!gl)
		fail('no map canvas (WebGL)');
	await p.send({ k: 'view', view: view(), link: 'connected' });
	if (!(await waitText(p, '.fmhint', /Long press the map to move the position for a test/)))
		fail('hint while sending: ' + await p.text('.fmhint'));
	if (gl) {
		await p.page.waitForSelector('[aria-label="Receiver position, course 90 degrees"]', { timeout: 8000 }).catch(() => fail('no puck with its course'));
		const sys = await p.page.evaluate(() => [...document.querySelectorAll('.fmsys')].map((e) => e.getAttribute('aria-label')));
		if (sys.join() !== 'GPS position')
			fail('positions by system (never GN): ' + sys.join());
		const pts = await p.page.evaluate(() => [...document.querySelectorAll('.fmpt')].map((e) => e.textContent).join());
		if (pts !== '1,2')
			fail('stored points numbered: ' + pts);
		// an old position: grey puck, no cone, the old-position hint
		await p.send({ k: 'view', view: view({ position_live: false, send: { state: 'stale', live: false } }), link: 'connected' });
		if (!(await waitText(p, '.fmhint', /Last known position: no new fix is being sent/)))
			fail('old hint: ' + await p.text('.fmhint'));
		await p.page.waitForSelector('[aria-label="Last known receiver position"]', { timeout: 4000 }).catch(() => fail('no grey puck'));
		await p.send({ k: 'view', view: view(), link: 'connected' });
	}
	ok('hint, puck, positions by system, stored points (EN 412)');

	// the layers sheet
	await p.page.click('#fmlayersbtn');
	await p.page.waitForSelector('dialog .fmsheet');
	await waitText(p, 'dialog', /20261220-101010_track\.gpx/); // the recordings are read after the sheet opens
	const sheet = await p.text('dialog');
	for (const t of ['Map layers', 'Accuracy circle', 'Radius = the accuracy sent to Android', 'Sent by the receiver: GPS. Apps still get', 'Track', '3 now', 'Stored points', '2 stored',
		'Base map', 'Street map (OpenFreeMap)', 'Topographic map (OpenTopoMap)', 'My own tile source', 'Recorded tracks', '20261220-101010_track.gpx', 'Files from other apps'])
		if (!sheet.includes(t))
			fail('sheet lacks: ' + t);
	if (/undefined|null|NaN/.test(sheet))
		fail('the sheet shows a value that is none: ' + sheet);
	if (sheet.includes('_rx.txt'))
		fail('the raw log is offered as a map layer');
	if (!(await p.page.isChecked('#fmb_osm')))
		fail('the stored base is not chosen');
	await p.page.click('label[for=fmb_topo]');
	await p.page.waitForFunction(() => window.__prefs.map_base === 'topo').catch(() => fail('topo not stored'));
	await p.page.click('label[for=fmb_liberty]');
	await p.page.waitForFunction(() => !('map_base' in window.__prefs)).catch(() => fail('the default base should be stored as no value'));
	await p.page.click('label[for=fmb_sat_recent]');
	await p.page.waitForSelector('#fmsatprev');
	const d0 = await p.text('dialog .fmsheet');
	await p.page.click('#fmsatprev');
	await p.page.waitForSelector('#fmsatnew');
	if (d0 === await p.text('dialog .fmsheet'))
		fail('the day stepper did not move');
	if (!(await p.page.isDisabled('#fmsatprev')) === false)
		fail('day before should stay usable');
	ok('layers sheet: rows, base choice stored, satellite day stepper');

	// the own address: refused until it is a tile address without a placeholder
	await p.page.click('label[for=fmb_custom]');
	await p.page.waitForSelector('#fmcustomedit');
	if (!(await p.text('dialog .fmsheet')).includes('Not set up: the street map is shown.'))
		fail('custom not set up note');
	await p.page.click('#fmcustomedit');
	await p.page.waitForSelector('#fmurl');
	await p.page.fill('#fmurl', 'example.com/{z}/{x}/{y}.png');
	await p.page.click('dialog:last-of-type button.main');
	await p.page.waitForFunction(() => /Start with https/.test(document.querySelector('dialog:last-of-type .err')?.textContent || '')).catch(() => fail('a bad address shows no reason'));
	await p.page.click('dialog:last-of-type button:has-text("MapTiler Streets")');
	await p.page.click('dialog:last-of-type button.main');
	await p.page.waitForFunction(() => /Replace YOUR_KEY/.test(document.querySelector('dialog:last-of-type .err')?.textContent || '')).catch(() => fail('a placeholder is taken'));
	await p.page.fill('#fmurl', 'https://tiles.example.org/{z}/{x}/{y}.png');
	await p.page.click('dialog:last-of-type button.main');
	await p.page.waitForFunction(() => window.__prefs.map_custom_url === 'https://tiles.example.org/{z}/{x}/{y}.png' && window.__prefs.map_base === 'custom').catch(() => fail('a good address not stored'));
	ok('own tile source: refused with a reason, a placeholder refused, a good one stored');

	// a recorded track file as a layer, read by the real readers (track-layers-logic.js; merged, no fake any more)
	await p.page.click('[data-key="layer_20261220-101010_track.gpx"] input');
	if (!(await waitText(p, 'dialog .fmsheet', /3 points/)))
		fail('a recorded track layer was not read: ' + await p.text('dialog .fmsheet'));
	await p.page.click('#fmcleartrack');
	await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'view_clear_track')).catch(() => fail('Clear track not sent'));
	await p.page.click('dialog:last-of-type button.main'); // Close
	ok('a recorded track as a layer; Clear track');

	// the long press: a confirmation, then setLiveArgs with the offset; the banner removes it
	if (gl) {
		await p.page.click('label[for=fmb_osm]').catch(() => null);
		await p.page.click('#fmfollow'); // back on the receiver (the layer's fit had stopped following)
		await p.page.waitForTimeout(500);
		const b = await p.page.locator('.fmpuck').boundingBox();
		await p.page.mouse.move(b.x + b.width / 2 + 40, b.y + b.height / 2);
		await p.page.mouse.down();
		await p.page.waitForSelector('dialog', { timeout: 3000 }).catch(() => fail('no long-press question'));
		await p.page.mouse.up();
		const q = await p.text('dialog').catch(() => '');
		if (!/Move the position for testing\?/.test(q) || !/Every app will get a position \d+ m (north|south), \d+ m east of the receiver/.test(q))
			fail('question: ' + q);
		await p.page.click('dialog button.main');
		await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'setLiveArgs' && c.args.mock_lon_offset_meters > 0)).catch(() => fail('no setLiveArgs with the offset'));
		if (!(await waitText(p, '.fmtop', /A test offset moves the position sent to other apps/)))
			fail('no offset banner');
		await p.page.click('.fmbanner button');
		await p.page.waitForFunction(() => window.__calls.filter((c) => c.method === 'setLiveArgs').pop().args.mock_lon_offset_meters === 0).catch(() => fail('Remove offset did not send 0'));
		ok('long press: question, offset sent, Remove offset');
	}
	if (pageErrors(p).length)
		fail('page errors: ' + pageErrors(p).join(' | '));
	await p.go('#/');
	await p.page.waitForFunction(() => typeof window.__prefs.map_last_view === 'string').catch(() => fail('the last view was not kept'));
	await p.close();

	// ---- a DEMO replay shown here only: no offset, its own hint; JA, tablet; compass note
	const j = await h.open({ hash: '#/fullmap', lang: 'ja-JP', viewport: { width: 1280, height: 800 }, prefs: { app_lang: 'ja', map_compass: true, map_base: 'osm' },
		answers: { ...ANSWERS, demo_session: 'local' } });
	await j.page.waitForSelector('.fm .fmmap');
	await j.send({ k: 'view', view: view(), link: 'connected' });
	await j.page.waitForFunction(() => /デモ/.test(document.querySelector('.fmhint').innerText)).catch(() => null);
	const jh = await j.text('.fmhint');
	if (!/デモ/.test(jh) || /Long press|DEMO replay/.test(jh))
		fail('JA DEMO hint: ' + jh);
	const pb = await j.page.locator('.fmpuck').boundingBox().catch(() => null);
	if (pb) {
		await j.page.mouse.move(pb.x + pb.width / 2 + 40, pb.y + pb.height / 2);
		await j.page.mouse.down();
		await j.page.waitForTimeout(1200);
		await j.page.mouse.up();
		if (await j.page.locator('dialog').count())
			fail('a DEMO replay shown here only asked for a test offset');
	}
	await j.event('compass', { az_mag: 90, acc: 3 });
	if (!(await waitText(j, '.fmtop', /90/)))
		fail('compass note: ' + await j.text('.fmtop'));
	if (await j.page.locator('#fmnorth').isHidden())
		fail('North up hidden while the compass turned the map');
	const bx = await j.page.evaluate(() => [...document.querySelectorAll('.fmbtn button')].map((e) => { const r = e.getBoundingClientRect(); return [r.left, r.right, r.width]; }));
	if (bx.some(([l, r, w]) => l < 0 || r > 1280 || w < 48))
		fail('buttons out of the 1280 view or under 48 px: ' + JSON.stringify(bx));
	if (pageErrors(j).length)
		fail('JA page errors: ' + pageErrors(j).join(' | '));
	await j.close();
	ok('DEMO hint, compass note, JA 1280');

	// ---- a map file base: Java's answer is needed (map_file_open); without it the sheet says so
	const fm = await h.open({ hash: '#/fullmap', prefs: { map_base: 'file', map_file_uri: 'content://x/y', map_file_name: 'area.mbtiles' }, answers: ANSWERS });
	await fm.page.waitForSelector('.fm .fmmap');
	await fm.page.click('#fmlayersbtn');
	if (!(await waitText(fm, 'dialog .fmsheet', /The file could not be opened\. Choose it again\./)))
		fail('a file Java did not open: ' + await fm.text('dialog .fmsheet'));
	await fm.close();
	const fo = await h.open({ hash: '#/fullmap', prefs: { map_base: 'file', map_file_uri: 'content://x/y', map_file_name: 'area.mbtiles' },
		answers: { ...ANSWERS, map_file_open: { url: 'https://appassets.androidplatform.net/mapfile/1/{z}/{x}/{y}', kind: 'MBTiles', min_zoom: 0, max_zoom: 12, attribution: '<b>Me</b>' } } });
	await fo.page.waitForSelector('.fm .fmmap');
	await fo.page.click('#fmlayersbtn');
	if (!(await waitText(fo, 'dialog .fmsheet', /area\.mbtiles: MBTiles, zoom 0 to 12/)))
		fail('an open file: ' + await fo.text('dialog .fmsheet'));
	if (!(await waitText(fo, '.fmcredit', /^Me$/)))
		fail('the file credit as plain text: ' + await fo.text('.fmcredit'));
	// another base frees the app's copy of the file; back again opens it again (final 14 F2)
	await fo.page.click('#fmb_osm');
	await fo.page.waitForFunction(() => window.__calls.some((c) => c.method === 'close_map_file' && c.args && c.args.forget === true), null, { timeout: 5000 })
		.catch(() => fail('leaving the file base does not free its copy'));
	const opens = (await fo.calls('map_file_open')).length;
	await fo.page.click('#fmb_file');
	await fo.page.waitForFunction((n) => window.__calls.filter((c) => c.method === 'map_file_open').length === n + 1, opens, { timeout: 5000 })
		.catch(() => fail('back on the file base the file is not opened again'));
	if (!(await waitText(fo, 'dialog .fmsheet', /area\.mbtiles: MBTiles, zoom 0 to 12/)))
		fail('the file opened again: ' + await fo.text('dialog .fmsheet'));
	await fo.close();
	ok('map file base: refused and opened');

	// ---- a phone, Japanese, never connected: the old view starts there
	const k = await h.open({ hash: '#/fullmap', lang: 'ja-JP', prefs: { app_lang: 'ja', map_last_view: '6.700000,101.620000,14.0' }, answers: ANSWERS });
	await k.page.waitForSelector('.fm .fmmap');
	if (!(await waitText(k, '.fmhint', /./)) || /Not connected/.test(await k.text('.fmhint')))
		fail('JA hint not translated: ' + await k.text('.fmhint'));
	if (pageErrors(k).length)
		fail('JA 412 errors: ' + pageErrors(k).join(' | '));
	await k.close();
	ok('JA 412');
} finally {
	await h.close();
}
if (fails)
	process.exitCode = 1;
