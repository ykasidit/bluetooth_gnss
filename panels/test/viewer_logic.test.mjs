// The live viewer's copy of the screen (viewer-logic.js): what a shared state means for the page's calls, and that the
// phone shares every value the screen shows.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import { VIEW_TRACK_MAX, viewerAnswer, viewerState, viewerTake, viewerTrack } from '../viewer-logic.js';
import { DETAIL_ROWS, QSTARZ_ROWS, SENT_ROWS } from '../connect-logic.js';

const X = { link: 'connected', source: 'usb', name: 'Garmin GLO 2', reconnect_secs: 30, silenced: false, recording: true, mock: { mock_send: true }, alarms: [{ id: 'link', text: 't' }],
	look: { len_unit: 'feet', speed_unit: 'mph', app_theme: 'light' } };
const V = (track, x = {}) => ({ view_v: 1, params: {}, track, x: { ...X, ...x } });
const val = (S, m, a) => viewerAnswer(S, m, a).value;

test('the page gets the phone\'s link, receiver, units and session', () => {
	const S = viewerState();
	assert.deepEqual(viewerTake(S, null), []);
	assert.deepEqual(viewerTake(S, { view_v: 2 }), []);
	assert.deepEqual(viewerTake(S, []), []);
	const out = viewerTake(S, V({ n: 0, last: null }));
	assert.equal(out.at(-1).k, 'view');
	assert.equal(out.at(-1).link, 'connected');
	const p = val(S, 'prefs_all');
	assert.equal(p.len_unit, 'feet');
	assert.equal(p.speed_unit, 'mph');
	assert.equal(p.app_theme, 'light');
	assert.equal(val(S, 'get_bd_map')[p.target_bdaddr], 'Garmin GLO 2');
	assert.equal(val(S, 'is_bt_connected'), true);
	assert.equal(val(S, 'is_auto_reconnecting'), false);
	assert.deepEqual([val(S, 'session_info').source, val(S, 'session_info').reconnect_secs, val(S, 'session_info').recording], ['usb', 30, true]);
	assert.equal(val(S, 'alarm_status').active.length, 1);
	assert.equal(val(S, 'demo_session'), '');
	// a unit changed on the phone is told once, as a change of the settings
	const ch = viewerTake(S, V({ n: 0 }, { look: { ...X.look, len_unit: 'metric' }, demo: 'sent', link: 'reconnecting' }));
	assert.deepEqual(ch.filter((m) => m.k === 'event').map((m) => m.data.key).sort(), ['demo_mock', 'len_unit']);
	assert.equal(viewerTake(S, V({ n: 0 }, { look: { ...X.look, len_unit: 'metric' }, demo: 'sent' })).length, 1);
	assert.equal(val(S, 'demo_session'), 'sent');
});

test('a receiver named a moment later, or another one, is told as the session it is; an unchanged one is not', () => {
	const S = viewerState(), ks = (x) => viewerTake(S, V({ n: 0 }, x)).map((m) => m.k);
	assert.ok(!ks({ name: '' }).includes('session'), 'the first state is where the page starts');
	assert.equal(ks({ name: 'Garmin GLO 2' })[0], 'session', 'before the state that carries it');
	assert.equal(val(S, 'get_bd_map').shared, 'Garmin GLO 2');
	assert.ok(!ks({ name: 'Garmin GLO 2', recording: false }).includes('session'));
	assert.ok(ks({ source: 'demo', demo: 'sent' }).includes('session'));
});

test('junk beside the view is not trusted', () => {
	const S = viewerState();
	viewerTake(S, { view_v: 1, x: { link: 'evil', name: 7, alarms: 'x', look: 'y', mock: 3, reconnect_secs: 'a' } });
	assert.equal(S.link, 'idle');
	assert.deepEqual(val(S, 'alarm_status'), { active: [], silenced: false });
	assert.deepEqual(val(S, 'session_info').mock, {});
	assert.equal(val(S, 'session_info').reconnect_secs, 15);
	viewerTake(S, { view_v: 1 });
	assert.equal(S.link, 'idle');
});

test('nothing on the phone can be changed from here; this viewer\'s own choices stay here', () => {
	const S = viewerState();
	viewerTake(S, V({ n: 0 }));
	for (const m of ['disconnect', 'connect', 'setLiveArgs', 'view_clear_trip', 'view_clear_track', 'share_stop', 'alarm_silence', 'rx_send', 'settings_args', 'nope'])
		assert.deepEqual(viewerAnswer(S, m, {}), { ok: false, code: 'not_implemented' }, m);
	assert.equal(viewerAnswer(S, 'prefs_set', { key: 'map_base', value: 'topo' }).ok, true);
	assert.equal(val(S, 'prefs_all').map_base, 'topo');
	viewerTake(S, V({ n: 0 }));
	assert.equal(val(S, 'prefs_all').map_base, 'topo');
	assert.equal(viewerAnswer(S, 'prefs_set', null).ok, false);
});

test('the path: what was driven before, then each new point; a new session starts it again', () => {
	const S = viewerState();
	const at = (ms, seg = false) => [1, 2, ms, seg];
	viewerTake(S, V({ n: 10, last: at(10) }));
	assert.deepEqual(viewerTrack(S, 'x'), []);
	assert.deepEqual(viewerTrack(S, [at(1, true), at(5), at(9), ['bad']]), [{ k: 'track' }]);
	assert.deepEqual(val(S, 'view_track').rows.map((r) => r[2]), [1, 5, 9, 10], 'the newer point stays after the older path');
	viewerTake(S, V({ n: 11, last: at(11) }));
	viewerTake(S, V({ n: 11, last: at(11) }));
	assert.deepEqual(val(S, 'view_track').rows.map((r) => r[2]), [1, 5, 9, 10, 11]);
	viewerTake(S, V({ n: 1, last: at(20) }));
	assert.deepEqual(val(S, 'view_track').rows.map((r) => r[2]), [20], 'fewer points than before: another session');
	viewerTake(S, V({ n: 0, last: null }));
	assert.equal(val(S, 'view_track').rows.length, 0);
	viewerTrack(S, Array.from({ length: 5000 }, (_, i) => at(i)));
	assert.equal(S.path.rows.length, VIEW_TRACK_MAX);
	viewerTake(S, V({ n: 3600, last: at(6000) }));
	viewerTake(S, V({ n: 3600, last: at(6001) }));
	assert.equal(S.path.rows.at(-2)[2], 6000, 'a full ring keeps its count and goes on');
});

test('points between two updates come with the next one (its tail), with their own gaps', () => {
	const at = (ms, seg = false) => [13 + ms / 1000, 100, ms, seg];
	const S = viewerState(), V = (track) => ({ view_v: 1, send: {}, params: {}, track });
	const ms = () => viewerAnswer(S, 'view_track', null).value.rows.map((r) => (r[3] ? -r[2] : r[2]));
	viewerTake(S, V({ n: 3, segments: 1, last: at(3), tail: [at(1, true), at(2), at(3)] }));
	assert.deepEqual(ms(), [-1, 2, 3]);
	viewerTake(S, V({ n: 6, segments: 2, last: at(6), tail: [at(2), at(3), at(4), at(5, true), at(6)] }));
	assert.deepEqual(ms(), [-1, 2, 3, 4, -5, 6], 'the skipped ones too, the gap where it was');
	viewerTake(S, V({ n: 7, segments: 2, last: at(7), tail: ['x', [1], null, at(6)] }));
	assert.deepEqual(ms(), [-1, 2, 3, 4, -5, 6, 7], 'junk in the tail is left out');
	viewerTake(S, V({ n: 1, segments: 1, last: at(9), tail: [at(9, true)] }));
	assert.deepEqual(ms(), [-9], 'a new session starts its own path');
	viewerTake(S, V({ n: 0, last: null, tail: [at(10)] }));
	assert.deepEqual(ms(), []);
});

test('the phone shares every value the screen has a row for (share_logic.java VIEW_PARAMS)', () => {
	const src = fs.readFileSync(new URL('../../android/app/src/main/java/com/clearevo/bluetooth_gnss/share_logic.java', import.meta.url), 'utf8');
	const list = /VIEW_PARAMS = java\.util\.List\.of\(([^;]+)\);/.exec(src);
	assert.ok(list);
	const shared = new Set([...list[1].matchAll(/"(\w+)"/g)].map((m) => m[1]));
	const read = fs.readFileSync(new URL('../main-view-logic.js', import.meta.url), 'utf8');
	const keys = [...DETAIL_ROWS, ...QSTARZ_ROWS, ...SENT_ROWS].map((r) => r[1]).concat([...read.matchAll(/acc\('(\w+)'\)/g)].map((m) => m[1]),
		['rx_model', 'rx_fw', 'rx_hw', 'rx_protver', 'rx_pkts', 'rx_bad', 'accuracy_h_src', 'accuracy_v_src', 'gnss_week_rollover', 'fix_quality']);
	assert.deepEqual(keys.filter((k) => !shared.has(k)), []);
	const set = (t, name) => [...new RegExp(`${name} = [^"']*([^;]+);`).exec(t)[1].matchAll(/["'](\w\w)["']/g)].map((m) => m[1]).sort();
	assert.deepEqual(set(src, 'MPH_COUNTRIES'), set(fs.readFileSync(new URL('../trip-logic.js', import.meta.url), 'utf8'), 'MPH_COUNTRIES'), 'the same regions');
});
