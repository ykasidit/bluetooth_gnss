// Final review round 1 (reviewer Fable): the connected main screen against the Dart screen it replaced
// (git show 040daf2:lib/connect_screen_connected.dart GlanceGrid, PositionSection, SignalsSection, SkySection). The
// sections At a glance, Position, Sky view and Signal levels are still app.js's first beta drawing: they read
// none of Settings > Look and language and show a part of what the Dart sections showed. Each check below failed on 0a7b45d.
//   F3  At a glance ignores "Heights and accuracy in" (len_unit) and "Speed unit" (speed_unit): always m and km/h.
//   F4  Position ignores "Coordinate format" (Settings says "Latitude / longitude on screen and in Copy") and
//       shows latitude and longitude only: no altitude, heights, speed, course, time, date, DOPs, accuracy, UTM,
//       no "Last known" over old values, no Share / Copy position.
//   F5  A receiver that sends no GSV (the owner's third phone trace, review R40) gets an empty sky and no bars
//       with no word why, and the satellites its GSA name (view.sats.used_prns) are not shown; before the first
//       list there is no "Waiting for satellite data..." line; an old list has no "Last known" line; no
//       satellite table; the sky plot's "turn with the phone" switch (sky_compass) is gone.
// Run: node test/review_final1_fable_main_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
import { latFmt, lonFmt, lenText } from '../coord-format-logic.js';

const GLO = '00:11:22:33:44:55';
const h = await harness();
let bad = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	bad++;
};
const ok = (m) => console.log('ok: ' + m);
const base = {
	permissions_state: { missing: [], blocked: false }, is_bluetooth_on: true, is_mock_location_enabled: true, battery_optimization_ignored: true,
	get_last_end: { reason: '', ts: 0 }, alarm_status: { active: [], silenced: false }, ntrip_status: {}, get_log_dir: '/data/log', clear_last_end: true,
	dlog: null, keep_screen_on: null, session_info: null, demo_session: '', is_conn_thread_alive: false, is_auto_reconnecting: false,
	get_bd_list: [{ addr: GLO, name: 'Garmin GLO 2', major_class: -1, spp: true, type: 1 }], get_bd_map: { [GLO]: 'Garmin GLO 2' },
	is_bt_connected: true,
};
const LAT = 13.7563309, LON = 100.5017651;
const view = (o = {}) => ({ k: 'view', link: 'connected', view: { view_v: 1,
	send: { state: 'sending', age_s: 0, live: true, values_live: true, fix_word_live: true, pvt_off: '', ...(o.send || {}) },
	mock_line: { kind: 'sent', age_s: 0 }, held_kmh: 0, position_live: true,
	sats: { list: [], stale: false, used_prns: [], no_gsv: false, ...(o.sats || {}) }, pos: { marker: [LAT, LON], antenna: [LAT, LON], by_sys: {} },
	params: { lat: LAT, lon: LON, ANY_fix_quality: 1, mock_location_set_ts: 1766200000000, mock_location_set_accuracy: 2.5, n_sats: 9, speed_kmh: 100, speed_m_s: 27.78,
		mock_location_gnss_bearing: 45.5, ANY_alt: 100, ANY_ellipsoidal_height: 70, ANY_geoidal_height: -30, hdop: 0.9, vdop: 1.2, ANY_pdop: 1.5, ANY_rmc_ts: 1766200000000 },
	track: { n: 0, segments: 0, last: null }, trip: {}, samples: { n: 0, last: null } } });

async function connected(prefs, v) {
	const p = await h.open({ prefs: { target_bdaddr: GLO, ...prefs }, answers: base });
	await p.page.waitForSelector('#status', { state: 'visible', timeout: 8000 });
	await p.send(v);
	await p.page.waitForFunction(() => document.getElementById('lat').textContent.trim() !== '-', null, { timeout: 8000 });
	return p;
}
const main = (p) => p.page.evaluate(() => /** @type {HTMLElement} */ (document.getElementById('page-main')).innerText);

try {
	// F3: the glance tiles in the chosen units (Dart GlanceGrid: lenGlance(v, lu), lenText(alt, lu, 1), speed x unit)
	{
		const p = await connected({ len_unit: 'feet', speed_unit: 'mph' }, view());
		const g = await p.text('#glance');
		const alt = lenText(100, 'feet', 1); // ["328.1", "ft"]
		if (!g.includes('mph') || g.includes('km/h'))
			fail(`F3: Speed unit mph chosen in Settings > Look and language, At a glance shows: ${JSON.stringify(g.replace(/\n+/g, ' | '))}`);
		else
			ok('F3: the glance speed is in the chosen unit');
		if (!g.includes(alt[0]) || !g.includes('ft'))
			fail(`F3: "Heights and accuracy in" feet chosen, At a glance shows metres (want altitude ${alt[0]} ${alt[1]}): ${JSON.stringify(g.replace(/\n+/g, ' | '))}`);
		else
			ok('F3: the glance altitude and accuracy are in the chosen unit');
		await p.close();
	}

	// F4: Position in the chosen coordinate format, with the Dart section's rows
	{
		const p = await connected({ coord_format: 'dms' }, view());
		const pos = await p.text('#position');
		const [la] = latFmt(LAT, 'dms'), [lo] = lonFmt(LON, 'dms');
		if (!pos.includes(la) || !pos.includes(lo))
			fail(`F4: Coordinate format "dms" chosen (want ${la} / ${lo}), Position shows: ${JSON.stringify(pos.replace(/\n+/g, ' | '))}`);
		else
			ok('F4: Position is in the chosen coordinate format');
		await p.page.click('#posmore summary'); // the values beside the coordinates are one tap away (UI round, Dec 2026)
		await p.page.waitForTimeout(400); // the fold has opened
		const full = await p.text('#position');
		const missing = ['Altitude (MSL)', 'Ellipsoidal height', 'Geoid separation', 'Speed', 'Course', 'PDOP', 'HDOP', 'VDOP', 'UTM zone'].filter((w) => !full.includes(w));
		if (missing.length)
			fail(`F4: the Position section lacks the Dart section's rows: ${missing.join(', ')}`);
		else
			ok('F4: Position has the rows');
		const all = await p.page.evaluate(() => [...document.querySelectorAll('#position button, #position [role=button]')].map((b) => (b.getAttribute('aria-label') || b.textContent || '').trim()));
		if (!all.some((t) => t.includes('Copy position')) || !all.some((t) => t.includes('Share position')))
			fail(`F4: no Share position / Copy position on the Position section (buttons: ${JSON.stringify(all)})`);
		else
			ok('F4: Share and Copy position');
		// values no longer this moment's: said in words, not only dimmed (Dart: "Last known")
		await p.send(view({ send: { state: 'stale', age_s: 30, live: false, values_live: false, fix_word_live: false } }));
		await p.page.waitForFunction(() => document.getElementById('position').classList.contains('old'), null, { timeout: 8000 });
		if (!(await p.text('#position')).includes('Last known'))
			fail('F4: an old position is only dimmed: no "Last known" line over it');
		else
			ok('F4: Last known over an old position');
		await p.close();
	}

	// F5: a receiver without GSV is told so, with the satellites its GSA name (R40-2, R40-3)
	{
		const p = await connected({}, view({ sats: { no_gsv: true, used_prns: [['GP', [2, 5, 12, 25]], ['GL', [70, 71]]] } }));
		await p.page.waitForTimeout(300);
		const t = await main(p);
		if (!t.includes('Your receiver is sending positions but no satellite list (GSV sentences)'))
			fail('F5: positions without GSV: Sky view and Signal levels are empty and say nothing (no "Your receiver is sending positions but no satellite list (GSV sentences)...")');
		else
			ok('F5: no GSV is said');
		const sats = await p.text('#sats');
		if (!/\b12\b/.test(sats) || !/\b25\b/.test(sats) || !/\b71\b/.test(sats))
			fail(`F5: the satellites used in the fix (view.sats.used_prns, from GSA) are not shown: ${JSON.stringify(sats.replace(/\n+/g, ' | '))}`);
		else
			ok('F5: used satellites by number');
		await p.close();
	}
	{
		const p = await connected({}, view());
		await p.page.waitForTimeout(300);
		if (!(await main(p)).includes('Waiting for satellite data. The receiver must send GSV sentences'))
			fail('F5: before the first satellite list the sections are blank: no "Waiting for satellite data. The receiver must send GSV sentences; some send them only once it has a fix."');
		else
			ok('F5: waiting for satellite data is said');
		const list = [{ sys: 'GP', prn: 2, el: 40, az: 120, cn0: 41, used: true, sigs: [] }, { sys: 'GP', prn: 5, el: 10, az: 300, cn0: 22, used: false, sigs: [] }];
		await p.send(view({ sats: { list, stale: true } }));
		await p.page.waitForFunction(() => document.getElementById('sats').classList.contains('old'), null, { timeout: 8000 });
		const s = await p.text('#sats');
		if (!s.includes('Last known: no satellite data for over'))
			fail('F5: an old satellite list is only dimmed: no "Last known: no satellite data for over N s" line');
		else
			ok('F5: Last known over an old list');
		if (!s.includes('Satellite table'))
			fail('F5: no Satellite table under the bars');
		else
			ok('F5: the satellite table');
		const compass = await p.page.evaluate(() => [...document.querySelectorAll('#sats button, #sats input')].some((b) => /turn with the phone|north up/i.test((b.getAttribute('aria-label') || '') + (b.getAttribute('title') || '') + (b.textContent || '') + (b.parentElement ? b.parentElement.textContent : ''))));
		if (!compass)
			fail('F5: the sky plot has no "North up / turned with the phone" switch (the stored setting sky_compass has no effect and no place on screen)');
		else
			ok('F5: the sky compass switch');
		await p.close();
	}
} catch (e) {
	fail('the check itself failed: ' + (e && e.stack || e));
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
