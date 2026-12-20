// Review round P46 (Opus), phases 4 and 6: each test fails on 040daf2.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { customUrlError } from '../map-logic.js';
import { WARNING } from '../share-logic.js';

const root = new URL('../../', import.meta.url);
const java = (f) => readFileSync(new URL('android/app/src/main/java/com/clearevo/bluetooth_gnss/' + f, root), 'utf8');

// P46-O3: Settings / the map's layers sheet take an http:// tile address for "Your own source" ("Start with https://
// (or http://)", lib/map_base_logic.dart), but the web screen's page is https://appassets.androidplatform.net and
// web_activity leaves the WebView's mixed content mode at its default (MIXED_CONTENT_NEVER_ALLOW): MapLibre's
// fetch of every http tile is blocked and the map stays empty with no word why. Either the address is refused
// with a reason on the web screen, or the shell lets those tiles through.
test('p46_o3 an http:// tile address the map accepts can be loaded by the WebView', () => {
	const accepted = customUrlError('http://tiles.example.org/{z}/{x}/{y}.png') === null;
	const mixedAllowed = /setMixedContentMode\s*\(/.test(java('web_activity.java'));
	assert.ok(!accepted || mixedAllowed, 'http:// tile address accepted, but the https page blocks http tiles (mixed content never allowed)');
});

// P46-O4: the share warning says where the shared screen goes: "through the relay at clearevo.com ... the relay
// cannot read it". The viewer (clearevo_online_tools public/btgnss) then draws the phone's position on a map whose
// tiles come from tiles.openfreemap.org (sky-logic.js DEFAULT_MAP, map-logic mapStyle): every viewer's browser asks
// that third party for the tiles around the shared position, at up to zoom 16 (app.js fitBounds maxZoom 16). A
// person deciding to share should be told, as the warning tells every other place it goes.
test('p46_o4 the share warning names the map service the viewer asks for tiles around the position', () => {
	const text = WARNING.join(' ').toLowerCase();
	assert.ok(/map|tile|openfreemap/.test(text), `the warning does not say the viewer's map loads tiles of the area from a map service: ${text.slice(0, 160)}...`);
});
