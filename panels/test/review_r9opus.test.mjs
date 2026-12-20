// Review round 9 (Opus) R9-W2: regionOf refuses a view that still crosses the 180 degree line after R8-W3's shift
// (null), and planText(null) is ERRORS.bad_area, "Move the map to the area first." - untrue: the map is on the area,
// the refusal is the 180 degree line. At zoom 0-1 on a phone (500 px, the world 512 px wide) every view not centred
// near 0 degrees longitude is such a view (here centred on 100 E); at zoom 2 a view around Fiji (178 E) is one too, so the person is told to move a map that is where
// they want it, with no word on what to change.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { regionOf, planText } from '../offline-logic.js';

test('R9-W2 a view across the 180 degree line is not told "move the map to the area"', () => {
	const r = regionOf({ w: -75.8, s: -80, e: 275.8, n: 80 }, 0, 3); // zoom 0 over Asia: 500 of 512 px, 351.6 degrees
	assert.equal(r, null, 'premise: the view is refused');
	const t = planText(r);
	assert.notEqual(t, 'Move the map to the area first.', 'the reason given is not the reason refused');
	assert.match(t, /180/, 'the text names the 180 degree line');
});
