// The connect flow's decisions (connect-logic.js), replayed as the Flutter screen's review rounds drive them:
// R5-B1 / R6-B1 / R7-B1 (the start gap: name and Connecting screen held), R8-A1 / R9-A1 (a refusal held for its
// receiver), R6-A2 (a check read before the tap writes nothing), the checklist rows, the screens' words.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as C from '../connect-logic.js';
import { trIn, LANG_EN, LANG_JA } from '../i18n-logic.js';

const T = (en, a) => trIn(LANG_EN, en, a);
const J = (en, a) => trIn(LANG_JA, en, a);
const GLO = '00:11:22:33:44:55';
const store = (o) => (k) => (k in o ? o[k] : null);
const ready = { connected: false, connecting: false, reconnecting: false, perm: { missing: [], blocked: false }, btOn: true,
	paired: [{ addr: GLO, name: 'Garmin GLO 2', majorClass: -1, spp: true, type: 1 }], mockOn: true, batteryIgnored: true };
const prefs = store({ target_bdaddr: GLO });

/** One 2 s check as the shell runs it. */
function check(s, get, ans, lastEnd = { reason: '', ts: 0 }, beginGen) {
	const gen = beginGen === undefined ? C.checkBegin(s) : beginGen;
	const d = C.deviceDecide(s, get, ans, T);
	if (d.selected) {
		s.selected = d.selected.summary;
		s.receiverName = d.selected.name;
	}
	if (C.stateIndex(d.state) <= C.stateIndex(C.READY))
		s.checklist = C.fillRows(d.rows, get, T);
	return C.checkEnd(s, gen, d, C.stateIndex(d.state) <= C.stateIndex(C.READY) ? lastEnd : null);
}

test('a ready setup: Connect to NAME, every step done, the label', () => {
	const s = C.connState();
	check(s, prefs, ready);
	assert.equal(s.state, C.READY);
	assert.equal(s.status, 'Ready to connect');
	assert.deepEqual(s.checklist.map((r) => [r.id, r.mark]), [['permissions', 'done'], ['bluetooth', 'done'], ['receiver', 'done'], ['mock', 'done'], ['battery', 'done']]);
	assert.equal(C.connectLabel(s, T), 'Connect to Garmin GLO 2');
	assert.equal(C.connectLabel(s, J), 'Garmin GLO 2 に接続');
	assert.equal(C.tapDecision(s), 'connect');
});

test('the checklist steps: permissions, Bluetooth off, nothing paired, no longer paired, mock, battery unknown', () => {
	let s = C.connState();
	check(s, prefs, { ...ready, perm: { missing: ['android.permission.BLUETOOTH_CONNECT', 'android.permission.ACCESS_FINE_LOCATION', 'android.permission.BLUETOOTH_SCAN'], blocked: true } });
	assert.equal(s.state, C.PENDING);
	assert.equal(s.checklist[0].detail, 'Needed: Nearby devices, Location');
	assert.equal(s.checklist[0].blocked, true);
	assert.equal(s.status, 'Android no longer shows the permission request. Open the app settings and allow Nearby devices and Location.');
	assert.deepEqual(s.checklist.map((r) => r.mark), ['todo', 'notYet', 'notYet', 'notYet', 'notYet']);
	assert.equal(C.connectLabel(s, T), null);
	assert.equal(C.tapDecision(s), 'none');
	s = C.connState();
	check(s, prefs, { ...ready, btOn: false });
	assert.equal(s.status, 'Turn on Bluetooth to continue.');
	assert.equal(s.checklist[1].title, 'Bluetooth is off');
	s = C.connState();
	check(s, store({}), { ...ready, paired: [] });
	assert.equal(s.status, 'Pair your receiver to continue.');
	assert.equal(s.checklist[2].blocked, true);
	assert.equal(C.connectLabel(s, T), 'Choose receiver and connect');
	assert.equal(C.tapDecision(s), 'pick');
	s = C.connState();
	check(s, store({ target_bdaddr: '11:22:33:AA:BB' }), ready);
	assert.equal(s.checklist[2].detail, 'The chosen receiver is no longer paired. Choose again.');
	assert.equal(s.selected, 'Receiver ...AA:BB (not paired)');
	s = C.connState();
	check(s, prefs, { ...ready, mockOn: false });
	assert.equal(s.status, 'Set Bluetooth GNSS as the mock location app.');
	s = C.connState();
	check(s, prefs, { ...ready, batteryIgnored: null });
	assert.equal(s.checklist[4].mark, 'todo');
	assert.equal(s.state, C.READY); // the battery step never blocks
});

test('USB / network / DEMO: no Bluetooth step; a DEMO shown here only needs no mock step', () => {
	let s = C.connState();
	check(s, store({ source: 'tcp', tcp_host: '10.0.0.2', tcp_port: '10110', mock_send: true }), { ...ready, mockOn: false });
	assert.deepEqual(s.checklist.map((r) => r.id), ['permissions', 'receiver', 'mock', 'battery']);
	assert.equal(s.checklist[1].title, 'Receiver: 10.0.0.2:10110 (Network, beta)');
	s = C.connState();
	check(s, store({ source: 'demo' }), { ...ready, mockOn: false });
	assert.equal(s.state, C.READY);
	assert.deepEqual(s.checklist.map((r) => r.id), ['permissions', 'receiver']);
	s = C.connState();
	check(s, store({ source: 'usb' }), ready);
	assert.equal(s.checklist[1].detail, 'Plug in the receiver and choose it');
	s = C.connState();
	check(s, store({ target_bdaddr: GLO, mock_send: false }), { ...ready, mockOn: false });
	assert.equal(s.state, C.READY); // sending off: Android's setting is not needed (WP7)
	assert.deepEqual(s.checklist.map((r) => r.id), ['permissions', 'bluetooth', 'receiver', 'battery']);
});

test('R6-B1 / R7-B1: the start gap keeps the Connecting screen and the name for 3 checks, then idle', () => {
	const s = C.connState();
	check(s, prefs, ready);
	C.connectStart(s, prefs);
	C.connectAnswered(s, true, null, C.receiverKey(prefs, T));
	assert.equal(s.state, C.CONNECTING);
	assert.equal(s.sessionReceiverName, 'Garmin GLO 2');
	for (let i = 0; i < C.START_GRACE_CHECKS; i++) {
		const r = check(s, prefs, ready);
		assert.equal(r.write, false, 'check ' + i);
		assert.equal(s.state, C.CONNECTING);
		assert.equal(s.sessionReceiverName, 'Garmin GLO 2');
	}
	check(s, prefs, ready);
	assert.equal(s.state, C.READY);
	assert.equal(s.sessionReceiverName, '');
	assert.equal(s.sessionSeen, false);
});

test('R7-B1: a start that ended with a reason is not held', () => {
	const s = C.connState();
	check(s, prefs, ready);
	C.connectStart(s, prefs);
	C.connectAnswered(s, true, null, 'k');
	check(s, prefs, ready, { reason: 'Could not connect to Garmin GLO 2', ts: 5 });
	assert.equal(s.state, C.READY);
	assert.equal(s.lastEnd.reason, 'Could not connect to Garmin GLO 2');
});

test('R6-B1: the person\'s Disconnect in the gap: idle at the next check', () => {
	const s = C.connState();
	check(s, prefs, ready);
	C.connectStart(s, prefs);
	C.connectAnswered(s, true, null, 'k');
	C.disconnectTap(s);
	check(s, prefs, ready);
	assert.equal(s.state, C.READY);
});

test('R5-B1 / R6-A2: a check that began before the tap writes no idle state and keeps the name', () => {
	const s = C.connState();
	check(s, prefs, ready);
	const gen = C.checkBegin(s); // in flight
	C.connectStart(s, prefs);
	C.connectAnswered(s, true, null, 'k');
	const r = check(s, prefs, ready, undefined, gen);
	assert.equal(r.write, false);
	assert.equal(s.state, C.CONNECTING);
	assert.equal(s.sessionReceiverName, 'Garmin GLO 2');
	// a check after the session ended still clears it (R5-B1)
	s.startGrace = 0;
	check(s, prefs, ready);
	assert.equal(s.sessionReceiverName, '');
});

test('connected: the session is seen once, a drop reason from before is cleared', () => {
	const s = C.connState();
	s.lastEnd = { reason: 'Lost the connection', ts: 1 };
	const gen = C.checkBegin(s);
	const d = C.deviceDecide(s, prefs, { ...ready, connected: true }, T);
	assert.equal(C.seeSession(s, prefs), true);
	assert.equal(C.seeSession(s, prefs), false);
	const r = C.checkEnd(s, gen, d, null);
	assert.equal(r.clearLastEnd, true);
	assert.equal(s.state, C.CONNECTED);
	assert.equal(s.status, 'Connected');
	assert.equal(C.tapDecision(s), 'disconnect');
	// auto-reconnect between tries is Connecting with the session's interval
	const d2 = C.deviceDecide(s, prefs, { ...ready, reconnecting: true, reconnectSecs: 30 }, T);
	C.checkEnd(s, C.checkBegin(s), d2, null);
	assert.equal(s.state, C.CONNECTING);
	assert.equal(s.status, 'Link lost. Trying again every 30 seconds.');
	assert.equal(J(s.status) === s.status, true); // a pattern: the screen shows it through trFrom
});

test('R8-A1 / R9-A1: a refusal stays 5 checks for its receiver, ends when another is chosen or at a tap', () => {
	const s = C.connState();
	check(s, prefs, ready);
	C.connectStart(s, prefs);
	C.connectAnswered(s, false, null, C.receiverKey(prefs, T));
	assert.equal(s.status, 'Could not start the connection');
	for (let i = 0; i < 4; i++) {
		check(s, prefs, ready);
		assert.equal(s.status, 'Could not start the connection', 'check ' + i);
	}
	check(s, prefs, ready);
	assert.equal(s.status, 'Ready to connect');
	// another receiver chosen
	C.refused(s, 'The USB receiver is not plugged in.', C.receiverKey(prefs, T));
	const other = store({ target_bdaddr: 'AA:AA:AA:AA:AA:AA' });
	check(s, other, { ...ready, paired: [...ready.paired, { addr: 'AA:AA:AA:AA:AA:AA', name: 'Bad Elf', majorClass: -1, spp: true, type: 1 }] });
	assert.equal(s.status, 'Ready to connect');
	check(s, prefs, ready);
	assert.equal(s.status, 'Ready to connect', 'it does not come back');
	// a tap ends it
	C.refused(s, 'x', C.receiverKey(prefs, T));
	C.tapDecision(s);
	check(s, prefs, ready);
	assert.equal(s.status, 'Ready to connect');
	// the setup no longer ready ends it
	C.refused(s, 'x', C.receiverKey(prefs, T));
	check(s, prefs, { ...ready, btOn: false });
	check(s, prefs, ready);
	assert.equal(s.status, 'Ready to connect');
});

test('connectAnswered: an error says why; a tap before Java answered nothing is "Could not start the connection: ..."', () => {
	const s = C.connState();
	check(s, prefs, ready);
	C.connectStart(s, prefs);
	C.connectAnswered(s, false, 'timeout', 'k');
	assert.equal(s.status, 'Could not start the connection: timeout');
	assert.equal(s.state, C.READY);
	assert.equal(s.startGrace, 0);
});

test('connectPrecheck', () => {
	const s = C.connState();
	assert.equal(C.connectPrecheck(s, store({}), T), 'No receiver chosen');
	assert.equal(C.connectPrecheck(s, store({ source: 'tcp', tcp_host: '', tcp_port: '1' }), T), 'No receiver chosen');
	assert.equal(C.connectPrecheck(s, prefs, T), null);
	s.connecting = true;
	assert.equal(C.connectPrecheck(s, prefs, T), 'Already connecting, please wait...');
});

test('sortPaired and looksLikeReceiver: receivers first, last used first, never hidden', () => {
	const ds = [{ addr: '1', name: 'Headphones', majorClass: 0x0400, spp: true, type: 1 }, { addr: '2', name: 'zz GNSS', majorClass: -1, spp: false, type: 1 },
		{ addr: '3', name: 'Car', majorClass: -1, spp: true, type: 1 }, { addr: '4', name: 'Phone', majorClass: 0x0200, spp: false, type: 1 }];
	const [a, b] = C.sortPaired(ds, '4');
	assert.deepEqual(a.map((d) => d.addr), ['4', '3', '2']);
	assert.deepEqual(b.map((d) => d.addr), ['1']);
	assert.equal(C.pairedOf({ addr: '' }), null);
	assert.equal(C.pairedOf({ addr: 'X', name: '' }).name, 'X');
	assert.equal(C.pairedOf(null), null);
});

test('words: idle line, advice, recording, offsets, held, the fix badge, packets', () => {
	assert.equal(C.idleNoSendText('sends', T), '');
	assert.match(C.idleNoSendText('nmea', T), /NMEA output is on/);
	assert.notEqual(C.idleNoSendText('demo', J), C.idleNoSendText('demo', T));
	assert.equal(C.connectingAdvice('tcp', T), 'Make sure the receiver is switched on and this device is on its network.');
	assert.equal(C.sessionRecOf({ recording: true, rec_paused: true }), 'paused');
	assert.equal(C.sessionRecOf({ recording: 'yes' }), 'off');
	assert.deepEqual(C.sessionRecFilesOf({ recording: true, rec_files: ['a', 3, '', 'b'] }), ['a', 'b']);
	assert.equal(C.connectingRecText('off', T), null);
	assert.equal(C.offsetsActive(store({ mock_lat_offset_meters: '0.0' })), false);
	assert.equal(C.offsetsActive(store({ mock_lon_offset_meters: '1.5' })), true);
	assert.equal(C.offsetsActive(store({ mock_lon_offset_meters: 'x' })), false);
	assert.equal(C.offsetNotice(false, '', T), 'A test offset moves the position shown and recorded here');
	assert.equal(C.offsetNotice(true, 'local', T), 'A test offset is set. It does not move a DEMO replay shown here only');
	assert.deepEqual(C.mockShiftNotices(store({ mock_antenna_height_m: '1.8', mock_hold_kmh: 2 }), '', 'off', T),
		['Antenna height 1.80 m is subtracted from the altitude sent to other apps', 'The position sent to other apps is held while slower than 2 km/h']);
	assert.deepEqual(C.mockShiftNotices(store({ mock_send: false }), '', 'etrf2020', T), ['Datum transformation to ETRF2020 is set. Nothing is sent: Send positions to Android is off']);
	assert.equal(C.heldText(0, true, T), null);
	assert.equal(C.heldText(3, false, T), 'Held while stopped (below 3 km/h): the stop position is shown and recorded, not the live one.');
	assert.deepEqual(C.fixBadgeOf(4, true, T), { word: 'RTK FIX', spoken: 'Fix: RTK fixed', tone: 'best', live: true });
	assert.equal(C.fixBadgeOf(1, false, T).spoken, 'Fix: Autonomous, last known, not current');
	assert.equal(C.fixBadgeOf(undefined, false, T).spoken, 'Fix: not known yet'); // R32-A2
	assert.equal(C.fixBadgeOf('rtk', true, T).word, 'RTK FIX');
	assert.equal(C.packetsText(0, 1, T), '-');
	assert.equal(C.packetsText(100, -2, T), '0 damaged of 100');
	assert.equal(C.sendStateDetail('waiting', 12, 'demo', T), 'Nothing the app can show has arrived from the DEMO replay for 12 s.');
	assert.equal(C.sendStateDetail('sending', 0.4, 'bt', T), 'Last position sent just now');
	assert.equal(C.checkRowSpoken(2, 'Bluetooth on', 'done', '', T), 'Step 2: Bluetooth on, done.');
});

test('alarms: malformed entries skipped, since text, flapping', () => {
	const st = C.parseAlarmStatus({ active: [{ id: 'link', text: 'Receiver link lost', since_ms: 1000 }, { id: 3 }, { id: 'x', text: 't', since_ms: 1.5 }], silenced: true });
	assert.equal(st.active.length, 1);
	assert.equal(st.silenced, true);
	assert.deepEqual(C.parseAlarmStatus({ active: [], silenced: true }), { active: [], silenced: false });
	assert.deepEqual(C.parseAlarmStatus('x'), { active: [], silenced: false });
	assert.equal(C.sinceText(0, 125000, [14, 3, 10], true, T), 'since 14:03:10 UTC (2 min 5 s)');
	assert.equal(C.alarmDetail({ flapping: true, flaps: 3 }, 'since x', T), 'since x, comes and goes (3 times)');
});

test('paramCell: Not sent for an unsent fix (R19-A1, R20-A3), No data for a 0 time (R21-C1), old values dimmed (R22-A, R33-A3)', () => {
	const ts = (ms) => 'T' + ms;
	assert.deepEqual(C.paramCell('mock_location_set_lat', 13.7, 0, true, T, ts), { text: 'Not sent', old: false });
	assert.deepEqual(C.paramCell('mock_location_system_ts', 5, 0, true, T, ts), { text: 'Not sent', old: false });
	assert.deepEqual(C.paramCell('mock_location_set_lat', 13.7, 99, false, T, ts), { text: '13.7000000', old: true });
	assert.deepEqual(C.paramCell('ANY_rmc_ts', -1, 99, true, T, ts), { text: 'No data', old: false });
	assert.deepEqual(C.paramCell('ANY_rmc_ts', 1700000000000, 99, true, T, ts), { text: 'T1700000000000', old: false });
	assert.deepEqual(C.paramCell('n_sats', 9, 99, false, T, ts), { text: '9', old: true });
	assert.deepEqual(C.paramCell('speed_kmh', 0, 99, true, T, ts), { text: '0.00', old: false });
	assert.deepEqual(C.paramCell('hdop', undefined, 99, true, T, ts), { text: 'No data', old: false });
	assert.deepEqual(C.paramCell('logfile_rx_n_bytes', 12345, 99, true, T, ts), { text: '12 kB', old: false });
	assert.deepEqual(C.paramCell('ANY_status', 'A', 99, true, T, ts), { text: 'A', old: false });
	assert.equal(C.paramCell('hdop', 0.8, 99, true, J, ts).text, '0.80');
	assert.deepEqual(C.receiverInfoRows({ rx_model: ' ZED-F9P ', rx_fw: '' }, T), [['Receiver model', 'ZED-F9P']]);
});

test('every English text of the flow has its Japanese (no text new to the app)', () => {
	const missing = [];
	const probe = (en, a) => {
		if (trIn(LANG_JA, en, a) === trIn(LANG_EN, en, a) && !/^[-A-Z0-9 ().,]+$/.test(en))
			missing.push(en);
		return trIn(LANG_EN, en, a);
	};
	const s = C.connState();
	check(s, prefs, ready);
	for (const [k, d] of [['perm', { ...ready, perm: { missing: ['android.permission.BLUETOOTH_CONNECT'], blocked: false } }], ['bt', { ...ready, btOn: false }],
		['mock', { ...ready, mockOn: false }], ['bat', { ...ready, batteryIgnored: false }]]) {
		const t = C.connState();
		const r = C.deviceDecide(t, prefs, d, probe);
		C.fillRows(r.rows, prefs, probe).forEach((x) => [x.title, x.detail]);
		assert.ok(k);
	}
	for (const k of ['demo', 'off', 'nmea', 'rtcm'])
		C.idleNoSendText(k, probe);
	for (const k of ['bt', 'usb', 'tcp', 'serial', 'demo'])
		C.connectingAdvice(k, probe);
	for (const st of ['sending', 'stale', 'shownStale', 'noFix', 'notSent', 'noRmc', 'demoLocal', 'off', 'waiting'])
		C.sendStateDetail(st, 3, 'bt', probe);
	for (const [en] of [...C.DETAIL_ROWS, ...C.SENT_ROWS, ...C.QSTARZ_ROWS])
		if (!/^(HDOP|VDOP|GPS|Galileo|GLONASS|BeiDou|QZSS|GST RMS \(m\))$/.test(en))
			probe(en);
	assert.deepEqual(missing, []);
});

test('the line after a session: its time only when the end was seen, DEMO named', () => {
	const T1 = (k, v) => Object.entries(v || {}).reduce((t, [a, b]) => t.replace(`{${a}}`, b), k);
	assert.equal(C.endedText(20000, 18000, false, '09:31', T1), 'Disconnected at 09:31');
	assert.equal(C.endedText(9000000, 18000, false, '09:31', T1), 'Disconnected', 'the page slept: when it ended is unknown');
	assert.equal(C.endedText(10000, 18000, false, '09:31', T1), 'Disconnected', 'the clock was set back');
	assert.equal(C.endedText(20000, 18000, true, '09:31', T1), 'DEMO replay stopped at 09:31');
	assert.equal(C.endedText(9000000, 18000, true, '09:31', T1), 'DEMO replay stopped');
});
