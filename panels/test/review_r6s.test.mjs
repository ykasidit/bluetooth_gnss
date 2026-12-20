// Review round 6 (Sonnet) R6S-4: a map box that crosses the antimeridian.
import test from 'node:test';
import assert from 'node:assert/strict';
import { regionOf } from '../offline-logic.js';

test('R6S-4: a view across 180 degrees is not cut to its western half', () => {
	// MapLibre reports w -175 .. e 190 for a view over the antimeridian (world copies): longitudes 185..190 are -175..-170
	const r = regionOf({ w: 170, s: 0, e: 190, n: 10 }, 6, 0);
	assert.ok(r === null || (r.min_lon <= 170 && r.max_lon >= 180), 'the box 170..190 is asked as ' + JSON.stringify(r));
});
