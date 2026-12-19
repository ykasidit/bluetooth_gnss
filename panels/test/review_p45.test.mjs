// Review of batray_merge phase 4 (the web screen's words), reviewer Fable.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { glance } from '../view-text.js';

// P4-6  view-text.js glance(): the Accuracy / Satellites used / Speed / Altitude / HDOP tiles are
// drawn old unless send.live (the engine's send_is_live: sending, demoLocal, off). The Flutter
// screen dims them by valuesLive (lib/connect_screen_connected.dart liveParams: "final live =
// valuesLive(sendStateNotifier.value)"), which is also true while fixes that Android did not take
// still arrive (review R33-A: "the tiles had called a fix that moved every epoch old"). The view
// state carries that as send.values_live, and the page uses it for the Position section only.
test('P4-6 the glance tiles are current while fixes Android did not take still arrive (valuesLive)', () => {
	const view = {
		send: { state: 'notSent', age_s: 0, live: false, values_live: true, fix_word_live: true },
		params: { n_sats: 9, hdop: 0.81, ANY_fix_quality: 1, mock_location_set_accuracy: 3.2, speed_kmh: 50, ANY_alt: 12.5 },
	};
	const tiles = glance(view);
	assert.equal(tiles[0][3], true, 'premise: the Fix word is current');
	for (const t of tiles.slice(1))
		assert.equal(t[3], true, `"${t[0]}" is drawn as old while its value changes every epoch`);
	// negative: once those fixes stop, everything is old (values_live false)
	const stopped = glance({ ...view, send: { state: 'notSent', age_s: 4, live: false, values_live: false, fix_word_live: false } });
	for (const t of stopped)
		assert.equal(t[3], false, t[0]);
	// and a sending state stays current
	for (const t of glance({ ...view, send: { state: 'sending', age_s: 0.2, live: true, values_live: true, fix_word_live: true } }))
		assert.equal(t[3], true, t[0]);
});
