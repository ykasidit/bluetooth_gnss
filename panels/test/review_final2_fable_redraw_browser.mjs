// Final review round 2 (reviewer Fable): the main screen and the Recorded files page still redraw by replacing
// their nodes on a timer or on data (docs/web_pages.md "A redraw never replaces a node the person can be pressing",
// review P46-F1; the gate only reads `root.replaceChildren` in a render* / tick*). Each check below fails on 1b73e9e.
//   F1  The idle screen is built again at every 2 s check (main-connect.js renderIdle / renderChecklist): the
//       "Other apps get a position only while this app is connected. Why?" explanation the person opens closes
//       itself within 2 s (they cannot read it, nor reach its "Open Developer options" button), and every
//       button of the Setup list (Allow, Turn on, Choose, Show me how, Open battery settings, Change) is a new
//       node every 2 s (a press that spans a check is lost with a mouse; TalkBack's focus on it is dropped).
//   F2  The recording card (recording-card.js paint -> fill) is built again at every recorded row (the engine
//       event's logfile_*_n_bytes change at the receiver's rate) and at every 2 s poll: while recording, a press on
//       Pause / Stop / Recorded files that is held over one row (1 Hz: a tenth of the taps, 10 Hz: every one)
//       gets no click with a mouse or trackpad. The Recorded files page rebuilds its bar and list the same way
//       while recording (pages/recorded.js render on recEventStep): "More" and the tick boxes.
// A touch tap still lands (Chromium hit-tests the tap at touch end), so on a phone F2 is a mouse / keyboard /
// TalkBack-focus defect; F1's closing explanation is seen with any input.
// Run: node test/review_final2_fable_redraw_browser.mjs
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
	permissions_state: { missing: [], blocked: false }, is_bluetooth_on: true, is_mock_location_enabled: true, battery_optimization_ignored: false,
	get_last_end: { reason: '', ts: 0 }, alarm_status: { active: [], silenced: false }, ntrip_status: {}, get_log_dir: '/data/log', clear_last_end: true,
	dlog: null, keep_screen_on: null, demo_session: '', is_conn_thread_alive: false, is_auto_reconnecting: false,
	get_bd_list: [{ addr: GLO, name: 'Garmin GLO 2', major_class: -1, spp: true, type: 1 }], get_bd_map: { [GLO]: 'Garmin GLO 2' },
	settings_args: true, set_app_lang: 0, set_experimental: 0, take_track_import: false, take_ntrip_import: false, is_ntrip_connected: false,
	get_ntrip_cb_count: 0, rx_log_set: true, rec_pause: true, usable_bytes: 5000000000,
};
const REC = '2026-12-20_10-00-00_location.csv';
const recEvent = (n) => ({ lat: 13.7, lon: 100.5, logfile_location: REC, logfile_location_n_bytes: n, logfile_rx_n_bytes: n * 2, logfile_paused: false,
	logfile_files: [REC], logfile_files_n_bytes: [n] });

/** Rows of a recording at `hz` until the returned stop() is called. */
function recordAt(p, hz) {
	let n = 1000;
	const t = setInterval(() => {
		n += 80;
		p.event('engine', recEvent(n)).catch(() => undefined);
	}, 1000 / hz);
	return () => clearInterval(t);
}

/** A mouse press on `sel` held for `ms` (a person's click is 80 - 200 ms). */
async function press(p, sel, ms) {
	const r = await p.page.evaluate((s) => {
		const b = document.querySelector(s).getBoundingClientRect();
		return { x: b.x + b.width / 2, y: b.y + b.height / 2 };
	}, sel);
	await p.page.mouse.move(r.x, r.y);
	await p.page.mouse.down();
	await p.page.waitForTimeout(ms);
	await p.page.mouse.up();
}

try {
	// F1: the ready idle screen over two checks
	{
		const p = await h.open({ prefs: { target_bdaddr: GLO }, answers: { ...base, is_bt_connected: false, session_info: false } });
		await p.page.waitForSelector('#idlesend details', { state: 'visible', timeout: 8000 });
		await p.page.click('#idlesend summary');
		const opened = await p.page.evaluate(() => /** @type {HTMLDetailsElement} */ (document.querySelector('#idlesend details')).open);
		await p.page.evaluate(() => {
			for (const b of document.querySelectorAll('#checkrows button'))
				/** @type {HTMLElement} */ (b).dataset.kept = '1';
		});
		const before = await p.page.locator('#checkrows button[data-kept]').count();
		await p.page.waitForTimeout(4600); // two checks
		const still = await p.page.evaluate(() => /** @type {HTMLDetailsElement} */ (document.querySelector('#idlesend details')).open);
		if (!opened)
			fail('F1: premise: the Why? explanation did not open');
		else if (!still)
			fail('F1: the "Why?" explanation under "Other apps get a position only while this app is connected" closed itself within two checks (4.6 s): the idle card is built again at every 2 s check');
		else
			ok('F1: an opened explanation stays open');
		const kept = await p.page.locator('#checkrows button[data-kept]').count();
		if (before === 0)
			fail('F1: premise: the Setup list shows no button');
		else if (kept !== before)
			fail(`F1: ${before - kept} of the Setup list's ${before} buttons were replaced by new nodes within two checks with nothing changed (a press spanning a check gets no click; TalkBack loses its place)`);
		else
			ok('F1: the Setup list keeps its buttons while nothing changes');
		await p.close();
	}

	// F2: the recording card while a recording grows at 10 Hz
	{
		const p = await h.open({ prefs: { target_bdaddr: GLO, log_bt_rx: true }, answers: { ...base, is_bt_connected: true, session_info: { recording: true, rec_paused: false, rec_files: [REC] } } });
		await p.page.waitForSelector('#status', { state: 'visible', timeout: 8000 });
		const stop = recordAt(p, 10);
		await p.page.waitForSelector('#rec_stop', { state: 'attached', timeout: 8000 });
		await p.page.waitForTimeout(400);
		await press(p, '#rec_stop', 150);
		await p.page.waitForTimeout(600);
		stop();
		const calls = await p.calls('rx_log_set');
		if (!calls.some((c) => c.args && c.args.on === false))
			fail('F2: while recording at 10 Hz a 150 ms mouse press on the recording card\'s Stop did nothing (rx_log_set not called): the card\'s buttons are replaced at every recorded row');
		else
			ok('F2: Stop on the recording card takes a press held over a recorded row');
		await p.close();
	}

	// F2: the Recorded files page while a recording grows at 10 Hz
	{
		const files = [{ name: REC, bytes: 1000, mtime_ms: 1766224800000 }, { name: '2026-12-19_09-00-00_location.csv', bytes: 2000, mtime_ms: 1766134800000 }];
		const p = await h.open({ prefs: { target_bdaddr: GLO, log_bt_rx: true }, hash: '#/recorded',
			answers: { ...base, is_bt_connected: true, files_list: files, session_info: { recording: true, rec_paused: false, rec_files: [REC] } } });
		await p.page.waitForSelector('.recrow', { state: 'attached', timeout: 8000 });
		const stop = recordAt(p, 10);
		await p.page.waitForTimeout(600);
		await press(p, '.recrow[data-name^="2026-12-19"] button', 150);
		await p.page.waitForTimeout(600);
		stop();
		const open = await p.page.locator('dialog[open]').count();
		if (open === 0)
			fail('F2: on Recorded files, while a recording grows at 10 Hz, a 150 ms mouse press on an older recording\'s "More" opened nothing: the list is built again at every recorded row');
		else
			ok('F2: Recorded files takes a press on More while recording');
		await p.close();
	}
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
