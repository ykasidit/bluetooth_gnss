// Live data, review round 1, reviewer Opus. O7: live-data-logic.js liveTake says a gap and takes the engine's values only
// when the answer reaches the newest line ("whole"). A page that slept longer than the engine's ring holds (the screen off
// for over 10 min: MainActivity pauses the WebView) gets the ring in parts of PAGE_ROWS: the first part has the gap and is not
// whole, the later ones are whole and have no gap. No row says that lines are missing, and a value that changed only in
// the gap stays wrong from then on, also at the newest line.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as L from '../live-data-logic.js';

const row = (seq, id, set = []) => [seq, 1000 + seq, 'rx', 'nmea', id, `$${id},x`, 10, 'ok', '', set];

/** The engine's ring_rows(after, max) over rows. */
function engine(rows, vals, after, max) {
	const from = after >= 0 ? rows.filter((r) => r[0] > after).slice(0, max) : rows.slice(-max);
	return { v: 1, rows: from, first: rows[0][0], last: rows[rows.length - 1][0], vals, connected: true, writable: true };
}

test('O7 a page behind the ring by more than one answer says the gap and ends with the right values', () => {
	const s = L.liveState();
	L.liveTake(s, engine([row(1, 'GNGGA', [['fix', null, 'Rtk']])], { fix: 'Rtk' }, -1, L.PAGE_ROWS));
	assert.equal(s.vals.fix, 'Rtk');
	// asleep: line 500 changed the fix to Gps and left the ring, which now holds 10001..15000
	const ring = Array.from({ length: 5000 }, (_, i) => row(10001 + i, 'GNRMC', [['time', String(i), String(i + 1)]]));
	const now = { fix: 'Gps', time: '5000' };
	for (let i = 0; i < 5; i++)
		L.liveTake(s, engine(ring, now, s.rows[s.rows.length - 1][L.SEQ], L.PAGE_ROWS));
	assert.equal(s.rows[s.rows.length - 1][L.SEQ], 15000, 'premise: it caught up');
	assert.deepEqual(s.vals, now, 'the values at the newest line are the engine\'s');
	assert.ok(s.rows.some((r) => r[L.KIND] === 'gap'), 'the missing lines are said');
});
