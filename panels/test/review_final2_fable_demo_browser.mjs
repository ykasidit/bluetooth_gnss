// Final review round 2 (reviewer Fable): a DEMO replay that is SENT to other apps, on the connected main screen.
//   F7  The Dart status block began with DemoBanner (git show 040daf2:lib/connection_reach.dart DemoBanner /
//       demoBannerText, first child of SendStatusBlock in lib/connect_screen_connected.dart): a coloured card
//       "DEMO - positions from a recorded file, SENT to other apps" for as long as such a session is connected
//       (CLAUDE.md section 6: "Demo/simulated devices must be clearly labeled DEMO/simulated - never look like
//       real hardware data"; section 11 WP8: "labelled DEMO on status block, notification and map"). The web
//       main screen has no such banner (only pages/map.js draws it): with "Send the DEMO to other apps" on, the
//       status block reads "Sending location to your apps" in the colour of a real session, with a fix,
//       satellites, speed and a position, and nothing says that the recorded positions are what other apps are
//       getting; the one word of the replay is the small "Connected to DEMO replay (file)" line. (A replay shown
//       here only is told by its headline "DEMO - shown here only, nothing is sent": no finding there.)
// Fails on 1b73e9e. Run: node test/review_final2_fable_demo_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
let bad = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	bad++;
};
const ok = (m) => console.log('ok: ' + m);
const answers = (demo) => ({
	permissions_state: { missing: [], blocked: false }, is_bluetooth_on: true, is_mock_location_enabled: true, battery_optimization_ignored: true,
	get_last_end: { reason: '', ts: 0 }, alarm_status: { active: [], silenced: false }, ntrip_status: {}, get_log_dir: '/data/log', clear_last_end: true,
	dlog: null, keep_screen_on: null, session_info: { recording: false, source: 'demo', mock: { mock_send: true } }, demo_session: demo, is_conn_thread_alive: false,
	is_auto_reconnecting: false, get_bd_list: [], get_bd_map: {}, is_bt_connected: true, settings_args: true, set_app_lang: 0, set_experimental: 0, files_list: [],
	take_track_import: false, take_ntrip_import: false, is_ntrip_connected: false, get_ntrip_cb_count: 0,
});
const view = (state, line) => ({ k: 'view', link: 'connected', view: { view_v: 1,
	send: { state, age_s: 0, live: state === 'sending', values_live: true, fix_word_live: true, pvt_off: '' },
	mock_line: line, held_kmh: 0, position_live: true,
	sats: { list: [{ sys: 'GP', prn: 5, el: 40, az: 120, cn0: 42, used: true, sigs: [] }], stale: false, used_prns: [], no_gsv: false },
	pos: { marker: [35.6812, 139.7671], antenna: [35.6812, 139.7671], by_sys: {} },
	params: { lat: 35.6812, lon: 139.7671, ANY_fix_quality: 1, mock_location_set_ts: state === 'sending' ? 1766200000000 : 0, n_sats: 9, speed_kmh: 42, speed_m_s: 11.7, hdop: 0.9, ANY_alt: 40 },
	track: { n: 0, segments: 0, last: null }, trip: {}, samples: { n: 0, last: null } } });

/** The connected main screen's words for a DEMO session (the map and the offline section left out). */
async function screen(demo, state, line) {
	const p = await h.open({ prefs: { source: 'demo', demo_mock: demo === 'sent', demo_uri: 'content://x/y', demo_name: 'drive_to_osaka.nmea' }, answers: answers(demo) });
	await p.page.waitForSelector('#status', { state: 'visible', timeout: 8000 });
	await p.send(view(state, line));
	await p.page.waitForTimeout(2600);
	const t = await p.page.evaluate(() => /** @type {HTMLElement} */ (document.getElementById('status')).innerText);
	await p.close();
	return t.replace(/\n+/g, ' | ');
}

try {
	const sent = await screen('sent', 'sending', { kind: 'sent', ago_s: 0.2, expired: false, held: false });
	if (!/Sending location to your apps/.test(sent))
		fail(`F7: premise: the status block of a DEMO replay sent to other apps does not say it sends: ${JSON.stringify(sent)}`);
	else if (!/DEMO - positions from a recorded file, SENT to other apps/.test(sent))
		fail(`F7: a DEMO replay that is SENT to other apps: the status block has no DEMO banner (Dart: "DEMO - positions from a recorded file, SENT to other apps"); it reads ${JSON.stringify(sent)}`);
	else
		ok('F7: a DEMO replay sent to other apps is labelled on the status block');
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
