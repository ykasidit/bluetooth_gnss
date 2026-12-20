// Review round 10 (Opus) R10-W1: a saved map's own attribution never reaches the map. The PMTiles metadata of an
// OpenStreetMap-based file names "(c) OpenStreetMap contributors" (the ODbL asks for it to be shown), the saved file
// keeps that metadata, but offlineStyle writes 'Offline map' for every source whatever the listing says.
// The Java side (offline_tiles.list gives no attribution) is test_review_r10opus_offline r10_w1.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { offlineStyle } from '../offline-logic.js';

test('R10-W1 a saved map is credited with its own attribution, not only "Offline map"', () => {
	const files = [{ id: 1, bytes: 411, tile_type: 2, min_zoom: 2, max_zoom: 4, bounds: [-10, 35, 30, 60],
		attribution: '(c) OpenStreetMap contributors' }];
	const st = offlineStyle(files, 'https://appassets.androidplatform.net');
	assert.ok(st);
	assert.ok(String(st.sources.m1.attribution).includes('OpenStreetMap'),
		'the source attribution is "' + st.sources.m1.attribution + '": the data\'s own credit is dropped');
});
