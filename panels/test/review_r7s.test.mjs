// Review round 7 (Sonnet) of the offline maps page logic (batray_merge phase 7). Each test fails on 0ef9ec3 for the
// reason its comment gives.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { offlineStyle, regionOf } from '../offline-logic.js';

// R7S-1b  offlineStyle hands the file's header bounds to MapLibre whenever they are four finite numbers. MapLibre
// requests no tile outside a source's bounds, so a file whose box is empty (min >= max: a writer that left 0 / 0 / 0 / 0,
// or the engine's own meet of such a source with the region, R7S-1) draws nothing at all; and longitudes / latitudes
// outside the world are no box. Such bounds are no claim: the source must carry none.
test('R7S-1b an empty or impossible bounds box is not given to the map', () => {
	for (const bounds of [[0, 35, 0, 60], [-10, 35, 30, 35], [30, 35, -10, 60], [-200, 35, 30, 60], [-10, -95, 30, 60]]) {
		const st = offlineStyle([{ id: 1, tile_type: 2, min_zoom: 2, max_zoom: 7, bounds }], 'https://x');
		assert.equal(st.sources.m1.bounds, undefined, 'bounds ' + JSON.stringify(bounds) + ' went to the map');
	}
	const ok = offlineStyle([{ id: 1, tile_type: 2, min_zoom: 2, max_zoom: 7, bounds: [-10, 35, 30, 60] }], 'https://x');
	assert.deepEqual(ok.sources.m1.bounds, [-10, 35, 30, 60]);
});

// R7S-3  regionOf clamps the map's bounds to -180..180. A view over the antimeridian (MapLibre's getBounds gives
// west 178, east 182 for a map centred on 180) is then cut to 178..180, the plan line says "at most N tiles" for that
// half, and the person gets half of what the screen shows with no word of it. Not one region: refuse (null: "Move the
// map to the area first.") or say so.
test('R7S-3 a view past the antimeridian is not silently cut in half', () => {
	const r = regionOf({ w: 178, s: 0, e: 182, n: 1 }, 10, 2);
	assert.equal(r, null, 'the view 178..182 became ' + JSON.stringify(r));
});
