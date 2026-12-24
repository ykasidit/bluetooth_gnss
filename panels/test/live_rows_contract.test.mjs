// The engine's own rows (test/vectors/live_rows.json, written by rust/src/live_rows_tests.rs) through the page's logic:
// every row is taken, every changed value has a name, every verdict a sentence, and undoing the changes ends at nothing.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import * as L from '../live-data-logic.js';
import { nmeaDecode } from '../nmea-decode-logic.js';

const A = JSON.parse(fs.readFileSync(new URL('../../test/vectors/live_rows.json', import.meta.url), 'utf8'));
const t = (s) => s;

test('the engine\'s rows and the page agree', () => {
	const s = L.liveState();
	assert.equal(L.liveTake(s, A), A.rows.length);
	assert.ok(A.rows.length > 60);
	const names = new Set(L.VALUES.map((v) => v[0]));
	for (const r of s.rows) {
		for (const c of r[L.CHANGES])
			assert.ok(names.has(c[0]), `no words for ${c[0]}`);
		assert.ok(L.verdictText(r), `no sentence for ${r[L.VERDICT]} ${r[L.WHY]}`);
		assert.ok(L.lineTexts(r, t).name);
		if (r[L.KIND] === 'nmea' && r[L.VERDICT] === 'ok' && !/PUBX/.test(r[L.ID]))
			assert.ok(nmeaDecode(r[L.TEXT], t), r[L.TEXT]);
	}
	assert.deepEqual(['fix', 'date', 'time', 'mode', 'status', 'lat', 'alt'].map((k) => L.valueText(k, s.vals[k], t)), ['Autonomous', '2026-12-03', '10:11:10.00', '3D', 'valid', '48.1173000°', '545.4 m']);
	assert.ok(s.rows.flatMap((r) => r[L.CHANGES]).filter((c) => c[0] === 'view_GP').length <= 1, 'two bands do not make the count jump');
	const first = L.valuesAt(s.rows, 0, s.vals);
	for (const [k, was] of s.rows[0][L.CHANGES]) {
		assert.equal(was, null);
		delete first[k];
	}
	assert.deepEqual(first, {}, 'nothing was known before the first line');
	assert.ok(s.rows.some((r) => r[L.VERDICT] === 'refused' && r[L.WHY] === 'checksum' && r[L.CHANGES].length === 0), 'the damaged line changed nothing');
	const gga = s.rows.findIndex((r) => r[L.ID] === 'GNGGA');
	assert.equal(L.valuesAt(s.rows, gga, s.vals).alt, 545.4);
	assert.equal(L.setterOf(s.rows, gga, 'alt'), gga);
});
