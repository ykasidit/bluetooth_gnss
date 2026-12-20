// Final review round 2 (reviewer Fable): the sky plot's "turned with the phone" (sky_compass, round 1's main-view.js).
//   F4  main-view.js holdCompass() says the compass is "held only while the option is on and the section is shown"
//       (lib/compass.dart CompassHold, review R12-E: the sensor is released while its route is covered), but it
//       tests only #sats' own `hidden` and is called only from a view state, a language / pref change or
//       visibilitychange. So (a) with another page open (#page-main hidden: Settings, the full-screen map, the
//       Log) the phone's rotation-vector sensor stays registered and its readings keep crossing the bridge,
//       and (b) after Disconnect the Sky view is hidden but no view state comes any more, so the sensor is
//       held on the idle screen for as long as the app is in front.
// Each check fails on 1b73e9e. Run: node test/review_final2_fable_compass_browser.mjs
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
const answers = {
	permissions_state: { missing: [], blocked: false }, is_bluetooth_on: true, is_mock_location_enabled: true, battery_optimization_ignored: true,
	get_last_end: { reason: '', ts: 0 }, alarm_status: { active: [], silenced: false }, ntrip_status: {}, get_log_dir: '/data/log', clear_last_end: true,
	dlog: null, keep_screen_on: null, session_info: false, demo_session: '', is_conn_thread_alive: false, is_auto_reconnecting: false,
	get_bd_list: [{ addr: GLO, name: 'Garmin GLO 2', major_class: -1, spp: true, type: 1 }], get_bd_map: { [GLO]: 'Garmin GLO 2' },
	is_bt_connected: () => /** @type {any} */ (window).__off !== true, settings_args: true, set_app_lang: 0, set_experimental: 0, take_track_import: false,
	take_ntrip_import: false, files_list: [], compass_declination: 0, is_ntrip_connected: false, get_ntrip_cb_count: 0, disconnect: false,
	managed_config: {}, list_launchable_apps: [],
};
const view = () => ({ k: 'view', link: 'connected', view: { view_v: 1,
	send: { state: 'sending', age_s: 0, live: true, values_live: true, fix_word_live: true, pvt_off: '' },
	mock_line: { kind: 'sent', ago_s: 0, expired: false, held: false }, held_kmh: 0, position_live: true,
	sats: { list: [{ sys: 'GP', prn: 3, el: 40, az: 100, cn0: 40, used: true, sigs: [] }], stale: false, used_prns: [], no_gsv: false },
	pos: { marker: [13.7, 100.5], antenna: [13.7, 100.5], by_sys: {} }, params: { lat: 13.7, lon: 100.5, ANY_fix_quality: 1, mock_location_set_ts: 1766200000000, n_sats: 9 },
	track: { n: 0, segments: 0, last: null }, trip: {}, samples: { n: 0, last: null } } });
/** Whether Java is asked to forward the compass now (the last {k:"listen", channel:"compass"}). */
const listening = (p) => p.page.evaluate(() => {
	const l = /** @type {any} */ (window).__posted.filter((m) => m.k === 'listen' && m.channel === 'compass');
	return l.length > 0 && l[l.length - 1].on === true;
});

async function connected() {
	const p = await h.open({ prefs: { target_bdaddr: GLO, sky_compass: true }, answers });
	await p.page.waitForSelector('#status', { state: 'visible', timeout: 8000 });
	await p.send(view());
	await p.page.waitForFunction(() => /** @type {any} */ (window).__posted.some((m) => m.k === 'listen' && m.channel === 'compass' && m.on === true), null, { timeout: 8000 });
	return p;
}

try {
	{
		const p = await connected();
		await p.go('#/settings');
		await p.page.waitForFunction(() => !document.getElementById('page').hidden, null, { timeout: 8000 });
		for (let i = 0; i < 6; i++) { // the session goes on behind the page: view states keep coming
			await p.send(view());
			await p.page.waitForTimeout(500);
		}
		if (await listening(p))
			fail('F4: with Settings open over the main screen (the Sky view not shown) for 3 s the page still listens to the phone\'s compass: the sensor stays on');
		else
			ok('F4: the compass is released while another page covers the Sky view');
		await p.close();
	}
	{
		const p = await connected();
		await p.page.evaluate(() => {
			/** @type {any} */ (window).__off = true; // the link ended (Disconnect, or lost without auto-reconnect)
		});
		await p.page.waitForSelector('#idle', { state: 'visible', timeout: 8000 });
		await p.page.waitForTimeout(3000);
		const hidden = await p.page.evaluate(() => document.getElementById('sats').hidden);
		if (!hidden)
			fail('F4: premise: the Sky view is still shown after the session ended');
		else if (await listening(p))
			fail('F4: 3 s after the session ended (idle screen, the Sky view hidden) the page still listens to the phone\'s compass: the sensor stays on while the app is in front');
		else
			ok('F4: the compass is released when the session ends');
		await p.close();
	}
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
