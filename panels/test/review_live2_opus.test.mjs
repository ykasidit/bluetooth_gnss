// Live data, review round 2, reviewer Opus. P2: a viewer's screen frame takes its lines from the page around it
// (viewer-logic.js viewerLive / live_rows), and that list already holds the line for the ones that never came. liveTake
// in the frame sees that line's own number as a jump and puts a second gap line in front of it.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as L from '../live-data-logic.js';
import { viewerAnswer, viewerLive, viewerState } from '../viewer-logic.js';

const row = (seq, set = []) => [seq, 1000 + seq, 'rx', 'nmea', 'GNRMC', '$GNRMC,x', 10, 'ok', '', set];
const share = (rows, vals) => ({ v: 1, rows, first: 1, last: rows[rows.length - 1][0], vals });

test('P2 lines that never came to a viewer are said once on its page', () => {
	const S = viewerState(), frame = L.liveState();
	const poll = () => {
		const newest = frame.rows.length ? frame.rows[frame.rows.length - 1][L.SEQ] : -1;
		L.liveTake(frame, viewerAnswer(S, 'live_rows', { after: newest, max: L.PAGE_ROWS }).value);
	};
	viewerLive(S, share([row(1, [['fix', null, 'Rtk']]), row(2)], { fix: 'Rtk' }));
	poll();
	viewerLive(S, share([row(50), row(51)], { fix: 'Gps' })); // a slow link: 3..49 did not fit
	poll();
	const gaps = (s) => s.rows.filter((r) => r[L.KIND] === 'gap').map((r) => [r[L.SEQ], r[L.N]]);
	assert.deepEqual(gaps(S.live), [[49, 47]], 'premise: the page around it says it once');
	assert.equal(frame.vals.fix, 'Gps', 'premise');
	assert.deepEqual(gaps(frame), [[49, 47]], 'the frame says it once too');
});
