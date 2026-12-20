// Final review round 3 (reviewer Fable): round 2 keeps redrawn rows "by key" through ui.js syncChildren / syncKeyed
// (F1, F2, the gate: "a node the person can be pressing is never taken out of the document"). syncChildren walks
// the wanted list and puts each node before whatever stands at its place: when an EARLIER child is built again (its
// signature changed) or is gone, the old node still stands there, so every later child - unchanged, kept by key - is
// inserted again in front of it: taken out of the document and put back. Chrome sends no click to a pressed node
// that left the document, drops the keyboard focus from it, and TalkBack's focus with it.
//   F1a ui.js syncChildren itself: [row, button] -> [row built again, the same button] removes the button once.
//   F1b The alarm row (main-connect.js renderAlarms): an alarm's line carries "(32 s)", so its node is built again
//       at every 2 s check, and the Silence button after it is re-inserted every 2 s: a mouse / trackpad press on
//       Silence that spans a check does not silence the alarm tone, and the button loses the focus every 2 s
//       (round 2 F1 names "the alarms and Silence" as kept).
//   F1c Receiver data (pages/rxdata.js renderLines): once its 2000 lines are full, every 250 ms poll drops the
//       oldest lines from the front, so each of the ~2000 remaining line nodes is removed and inserted again at
//       every poll (a press on a UBX / RTCM line to decode it is lost again, review P46; 8000 node moves a second
//       on the page a person leaves open while watching a receiver).
// Each check fails on 57de26d. Run: node test/review_final3_fable_sync_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
import { rxAnswers } from './support/rx_fake.mjs';

const GLO = '00:11:22:33:44:55';
const h = await harness();
let bad = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	bad++;
};
const ok = (m) => console.log('ok: ' + m);
const SINCE = Date.now() - 30000;
const base = {
	permissions_state: { missing: [], blocked: false }, is_bluetooth_on: true, is_mock_location_enabled: true, battery_optimization_ignored: true,
	get_last_end: { reason: '', ts: 0 }, ntrip_status: {}, get_log_dir: '/data/log', clear_last_end: true,
	dlog: null, keep_screen_on: null, demo_session: '', is_conn_thread_alive: false, is_auto_reconnecting: false,
	get_bd_list: [{ addr: GLO, name: 'Garmin GLO 2', major_class: -1, spp: true, type: 1 }], get_bd_map: { [GLO]: 'Garmin GLO 2' },
	settings_args: true, set_app_lang: 0, set_experimental: 0, take_track_import: false, take_ntrip_import: false, is_ntrip_connected: false,
	get_ntrip_cb_count: 0, is_bt_connected: true, session_info: false, files_list: [], managed_config: {},
	alarm_silence: true,
	alarm_status: { active: [{ id: 'no_position', text: 'No position sent', since_ms: SINCE, flaps: 0, flapping: false }], silenced: false },
};

/** Count how often the node matching `sel` leaves `box` (a move is a removal and an insertion). */
const watchRemovals = (p, box, sel) => p.page.evaluate(([b, s]) => {
	/** @type {any} */ (window).__gone = 0;
	new MutationObserver((l) => {
		for (const m of l)
			for (const n of m.removedNodes)
				if (n instanceof Element && n.matches(s))
					/** @type {any} */ (window).__gone++;
	}).observe(/** @type {Element} */ (document.querySelector(b)), { childList: true });
}, [box, sel]);
const gone = (p) => p.page.evaluate(() => /** @type {any} */ (window).__gone);

try {
	// F1a: the function alone, in the page
	{
		const p = await h.open({ prefs: { target_bdaddr: GLO }, answers: { ...base, alarm_status: { active: [], silenced: false } } });
		const r = await p.page.evaluate(async () => {
			const ui = await import('./ui.js');
			const box = document.createElement('div');
			document.body.append(box);
			const row = document.createElement('div'), btn = document.createElement('button'), last = document.createElement('button');
			box.append(row, btn, last);
			let moved = 0;
			const seen = [];
			const mo = new MutationObserver((l) => {
				for (const m of l)
					for (const n of m.removedNodes)
						if (n === btn || n === last)
							moved++;
			});
			mo.observe(box, { childList: true });
			btn.focus();
			ui.syncChildren(box, [document.createElement('div'), btn, last]); // the first row was built again
			seen.push(...mo.takeRecords());
			for (const m of seen)
				for (const n of m.removedNodes)
					if (n === btn || n === last)
						moved++;
			const focusKept = document.activeElement === btn;
			const order = box.children.length === 3 && box.children[1] === btn && box.children[2] === last;
			box.remove();
			return { moved, focusKept, order };
		});
		if (!r.order)
			fail('F1a: premise: syncChildren did not leave [new row, button, button]');
		else if (r.moved > 0 || !r.focusKept)
			fail(`F1a: ui.js syncChildren([row, A, B] -> [row built again, A, B]) took the two unchanged buttons out of the document ${r.moved} times (focus on A ${r.focusKept ? 'kept' : 'lost'}): a later child is re-inserted whenever an earlier one is replaced or removed`);
		else
			ok('F1a: syncChildren leaves the children after a replaced one where they are');
		await p.close();
	}

	// F1b: Silence, pressed over one 2 s check while an alarm stands
	{
		const p = await h.open({ prefs: { target_bdaddr: GLO }, answers: base });
		await p.page.waitForSelector('#silence', { state: 'visible', timeout: 8000 });
		await watchRemovals(p, '#alarms', '#silence');
		await p.page.focus('#silence');
		const b = await p.page.evaluate(() => {
			const r = /** @type {Element} */ (document.querySelector('#silence')).getBoundingClientRect();
			return { x: r.x + r.width / 2, y: r.y + r.height / 2 };
		});
		await p.page.mouse.move(b.x, b.y);
		await p.page.mouse.down();
		await p.page.waitForTimeout(2600); // one check
		const focused = await p.page.evaluate(() => document.activeElement !== null && document.activeElement.id === 'silence');
		await p.page.mouse.up();
		await p.page.waitForTimeout(400);
		const calls = (await p.calls('alarm_silence')).length;
		const n = await gone(p);
		if (calls !== 1 || n > 0 || !focused)
			fail(`F1b: Silence pressed across one 2 s check while "No position sent" stands: alarm_silence called ${calls} times (wanted 1), the button left the document ${n} times, focus ${focused ? 'kept' : 'lost'} - the alarm's "(32 s)" line is built again at each check and syncChildren re-inserts the Silence button after it`);
		else
			ok('F1b: Silence takes a press that spans a check');
		await p.close();
	}

	// F1c: Receiver data with its 2000 lines full, one more poll
	{
		const p = await h.open({ hash: '#/rxdata', prefs: { target_bdaddr: GLO }, answers: { ...base, ...rxAnswers, alarm_status: { active: [], silenced: false } } });
		await p.page.waitForFunction(() => /** @type {any} */ (window).__tapOpen === true, null, { timeout: 8000 });
		const GGA = '$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47';
		await p.page.evaluate((g) => {
			/** @type {any} */ (window).__rxq.push(...Array.from({ length: 2000 }, () => ({ k: 'nmea', id: 'GPGGA', t: g, cs: 1 })));
		}, GGA);
		await p.page.waitForFunction(() => document.querySelectorAll('#rx_list .ln').length === 2000, null, { timeout: 8000 });
		await p.page.waitForTimeout(600);
		const box = await p.page.evaluate(() => {
			const l = /** @type {Element} */ (document.querySelector('#rx_list .ln')).parentElement;
			/** @type {Element} */ (l).id = 'f1c_lines';
			return true;
		});
		void box;
		await watchRemovals(p, '#f1c_lines', '.ln');
		await p.page.evaluate((g) => {
			/** @type {any} */ (window).__rxq.push({ k: 'nmea', id: 'GPGGA', t: g, cs: 1 }, { k: 'nmea', id: 'GPGGA', t: g, cs: 1 }); // one epoch of a receiver
		}, GGA);
		await p.page.waitForTimeout(900);
		const n = await gone(p);
		const count = await p.page.locator('#rx_list .ln').count();
		if (count !== 2000)
			fail(`F1c: premise: ${count} lines shown, wanted 2000`);
		else if (n > 10)
			fail(`F1c: Receiver data with its 2000 lines full: two new lines made ${n} line nodes leave the document (wanted 2, the two oldest): every shown line is removed and inserted again at each poll`);
		else
			ok(`F1c: a full Receiver data list drops only its oldest lines (${n} nodes left)`);
		await p.close();
	}
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
