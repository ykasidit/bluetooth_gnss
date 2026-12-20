// Review round 8 (Opus) R8-W3: regionOf after R7S-3. A view that holds the whole world (MapLibre's bounds run past
// +-180 once the map is wider than the world: zoom 0-1 on a tablet or a phone held sideways) crosses nothing and was
// downloadable before (clamped to -180..180); it is now refused as "Move the map to the area first.", so the world's
// low zoom levels cannot be saved there. A view panned into the next world copy (bounds 190..210, a plain area) is
// refused with the same words.
// Run: node --test test/review_r8opus.test.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { regionOf } from '../offline-logic.js';

test('R8-W3 a view wider than the world is the whole world, not refused', () => {
	// a 1280 px wide map at zoom 1: the world is 1024 px, the bounds span 450 degrees
	const r = regionOf({ w: -225, s: -80, e: 225, n: 80 }, 1, 6);
	assert.notEqual(r, null, 'the whole world at zoom 1-7 is refused');
	assert.equal(r.min_lon, -180);
	assert.equal(r.max_lon, 180);
});

test('R8-W3 a view in the next world copy is the same area, not refused', () => {
	const r = regionOf({ w: 190, s: 10, e: 210, n: 20 }, 6, 2);
	assert.notEqual(r, null, 'lon 190..210 (= -170..-150) is refused');
	assert.equal(r.min_lon, -170);
	assert.equal(r.max_lon, -150);
});

test('R8-W3 a view across the 180 degree line is still refused (R7S-3)', () => {
	assert.equal(regionOf({ w: 170, s: 10, e: 190, n: 20 }, 6, 2), null);
});
