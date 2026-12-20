// Final review round 2 (reviewer Opus): the connected main screen over a long session. Thousands of Rust view states
// (a 10 Hz receiver whose satellite list changes) and page visits; checked: the DOM and the page's event listeners
// stay flat, the 2 s check keeps its rhythm, the channel listens are balanced, and (FR2-O1) the phone's compass is
// not held while another page covers the main screen (lib/compass.dart CompassHold released the sensor while its
// route was covered, review R12-E: TickerMode). FR2-O3: the Satellite table and Receiver details are made anew for
// every view state (up to 20 a second): TalkBack's focus on a row and a text selection there are lost at once,
// where the Dart rows kept their elements and only changed their text (and main-view.js already updates the
// Position rows in place).
// Run: timeout 400 node test/review_final2_opus_longrun_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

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
	is_bt_connected: true, compass_declination: 0.5,
};
const LAT = 13.7563309, LON = 100.5017651;
function view(i) {
	const list = [];
	for (let k = 0; k < 14; k++) {
		const prn = 1 + ((i + k * 3) % 32);
		list.push({ sys: k % 2 ? 'GL' : 'GP', prn: k % 2 ? 64 + prn : prn, el: (k * 7 + i) % 90, az: (k * 40 + i) % 360, cn0: 20 + (i + k) % 30, used: k % 3 !== 0,
			sigs: i % 50 < 25 ? [] : [[1, 30 + k % 10], [7, 25]] });
	}
	return { k: 'view', link: 'connected', view: { view_v: 1,
		send: { state: 'sending', age_s: 0, live: true, values_live: true, fix_word_live: true, pvt_off: '' },
		mock_line: { kind: 'sent', age_s: 0 }, held_kmh: 0, position_live: true,
		sats: { list, stale: false, used_prns: [], no_gsv: false }, pos: { marker: [LAT, LON + i * 1e-6], antenna: [LAT, LON], by_sys: {} },
		params: { lat: LAT, lon: LON + i * 1e-6, ANY_fix_quality: 1, mock_location_set_ts: 1766200000000 + i * 100, mock_location_set_accuracy: 2.5, n_sats: 9, speed_kmh: 10,
			speed_m_s: 2.78, mock_location_gnss_bearing: 45.5, ANY_alt: 100, hdop: 0.9, ANY_rmc_ts: 1766200000000 + i * 100 },
		track: { n: i, segments: 1, last: [LAT, LON] }, trip: {}, samples: { n: 0, last: null } } };
}
const PAGESEQ = ['settings', 'log', 'scatter', 'about', 'help', 'rxdata', 'recorded', 'outputs'];
let n = 0;
async function views(p, count) {
	for (let j = 0; j < count; j++)
		await p.send(view(n++));
}
async function metrics(p) {
	const cdp = await p.page.context().newCDPSession(p.page);
	await cdp.send('Performance.enable');
	await cdp.send('HeapProfiler.collectGarbage');
	const m = Object.fromEntries((await cdp.send('Performance.getMetrics')).metrics.map((x) => [x.name, x.value]));
	await cdp.detach();
	return m;
}
/** The channel listens the page holds now, by its last listen message per channel. */
const listening = (p) => p.page.evaluate(() => {
	const on = {};
	for (const m of window.__posted)
		if (m.k === 'listen')
			on[m.channel] = m.on;
	return on;
});

try {
	const p = await h.open({ prefs: { target_bdaddr: GLO, sky_compass: true }, answers: base });
	await p.page.waitForSelector('#status', { state: 'visible', timeout: 8000 });
	await views(p, 50);
	await p.page.waitForFunction(() => !document.getElementById('sats').hidden, null, { timeout: 8000 });
	if ((await listening(p)).compass !== true)
		fail('premise: the compass is not listened to on the main screen with "turned with the phone" on');

	// FR2-O1: another page over the main screen: the compass is let go (CompassHold, TickerMode)
	await p.go('#/settings');
	await p.page.waitForFunction(() => document.getElementById('page-main').hidden, null, { timeout: 8000 });
	await views(p, 30); // the session goes on behind the page
	await p.page.waitForTimeout(300);
	const onSettings = await listening(p);
	if (onSettings.compass !== false)
		fail(`FR2-O1: Settings covers the main screen and the phone's compass (rotation vector sensor) is still held: last listen message for "compass" is on=${onSettings.compass}; the Dart screen let it go while the route was covered`);
	else
		ok('FR2-O1: the compass is let go under another page');
	await p.go('#/');
	await p.page.waitForFunction(() => !document.getElementById('page-main').hidden, null, { timeout: 8000 });

	// FR2-O3: rows kept over a view state that changes only values
	{
		const mark = () => p.page.evaluate(() => {
			const td = document.querySelector('#sattab tbody tr td');
			const dr = document.querySelector('#drows .prow');
			if (td)
				td.dataset.mark = 'x';
			if (dr)
				dr.dataset.mark = 'x';
			return [!!td, !!dr];
		});
		const has = await mark();
		const v = view(n);
		await p.send(v);
		v.view.params.mock_location_set_ts += 100;
		v.view.params.ANY_rmc_ts += 100;
		await p.send(v);
		await p.page.waitForTimeout(200);
		const kept = await p.page.evaluate(() => [!!document.querySelector('#sattab td[data-mark]'), !!document.querySelector('#drows .prow[data-mark]')]);
		if (!has[0] || !has[1])
			fail('premise: no satellite table row or Receiver details row');
		else if (!kept[0] || !kept[1])
			fail(`FR2-O3: a view state with the same satellites makes ${!kept[0] ? 'the Satellite table' : ''}${!kept[0] && !kept[1] ? ' and ' : ''}${!kept[1] ? 'Receiver details' : ''} anew (TalkBack focus and a selection are lost several times a second)`);
		else
			ok('FR2-O3: rows kept');
	}

	// a long session: views at 10 Hz with page visits between
	await views(p, 500);
	const m1 = await metrics(p);
	for (let round = 0; round < 6; round++) {
		for (const pg of PAGESEQ) {
			await p.go('#/' + pg);
			await p.page.waitForFunction(() => document.getElementById('page-main').hidden, null, { timeout: 8000 });
			await views(p, 20);
			await p.go('#/');
			await p.page.waitForFunction(() => !document.getElementById('page-main').hidden, null, { timeout: 8000 });
			await views(p, 20);
		}
	}
	await views(p, 500);
	const m2 = await metrics(p);
	console.log(`views ${n}; nodes ${m1.Nodes} -> ${m2.Nodes}; listeners ${m1.JSEventListeners} -> ${m2.JSEventListeners}; heap ${(m1.JSHeapUsedSize / 1e6).toFixed(1)} -> ${(m2.JSHeapUsedSize / 1e6).toFixed(1)} MB`);
	if (m2.JSEventListeners > m1.JSEventListeners + 20)
		fail(`event listeners grow with page visits: ${m1.JSEventListeners} -> ${m2.JSEventListeners}`);
	else
		ok('event listeners flat');
	if (m2.Nodes > m1.Nodes * 1.2 + 200)
		fail(`DOM nodes grow: ${m1.Nodes} -> ${m2.Nodes}`);
	else
		ok('DOM nodes flat');
	if (m2.JSHeapUsedSize > m1.JSHeapUsedSize * 1.5 + 5e6)
		fail(`JS heap grows: ${m1.JSHeapUsedSize} -> ${m2.JSHeapUsedSize}`);
	else
		ok('heap flat');
	const lis = await listening(p);
	const posted = await p.page.evaluate(() => window.__posted.filter((m) => m.k === 'listen').length);
	console.log('listens now ' + JSON.stringify(lis) + ', listen messages ' + posted);

	// the 2 s check keeps one rhythm after all those visits
	const c0 = (await p.calls('is_bt_connected')).length;
	await p.page.waitForTimeout(10000);
	const c1 = (await p.calls('is_bt_connected')).length;
	if (c1 - c0 > 7)
		fail(`the 2 s check runs ${c1 - c0} times in 10 s after page visits (more than one loop)`);
	else
		ok(`the 2 s check: ${c1 - c0} in 10 s`);
	if (p.errors.length)
		fail('page errors: ' + p.errors.slice(0, 5).join(' | '));
	await p.close();
} catch (e) {
	fail('the check itself failed: ' + (e && e.stack || e));
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
