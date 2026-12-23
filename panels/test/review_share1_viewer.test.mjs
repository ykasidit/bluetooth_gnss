// review_share1: the live viewer's copy of the path (viewer-logic.js), a test that shows a defect.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { test } from 'node:test';
import assert from 'node:assert/strict';
import { viewerAnswer, viewerState, viewerTake, viewerTrack } from '../viewer-logic.js';
import { trackLines } from '../map-logic.js';

const V = (n, segments, last) => ({ view_v: 1, params: {}, track: { n, segments, last }, x: { link: 'connected' } });

test('review_share1: a gap in the path (a tunnel) stays a gap when the state with its first point was not among those shared', () => {
	const S = viewerState();
	viewerTrack(S, [[13.000, 100, 1000, true], [13.001, 100, 2000, false]]);
	viewerTake(S, V(2, 1, [13.001, 100, 2000, false]));
	// 300 s in a tunnel; the first point after it starts segment 2. States go out at most once a second, points come once a
	// second: this one fell between two states. The next state says so itself: 2 more points, one more segment.
	viewerTake(S, V(4, 2, [13.051, 100, 303000, false]));
	viewerTake(S, V(5, 2, [13.052, 100, 304000, false]));
	const lines = trackLines(viewerAnswer(S, 'view_track', {}).value.rows);
	assert.equal(lines.length, 2, 'one line from the tunnel\'s start to its end: ' + JSON.stringify(lines));
});
