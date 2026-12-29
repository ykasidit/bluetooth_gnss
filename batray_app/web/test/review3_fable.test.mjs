// Review round 3 (Fable), the app's page. Each test fails until its finding is fixed.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = (rel) => readFileSync(new URL(rel, import.meta.url), 'utf8');

// R3-5. The app keeps at most store.PACKS_MAX = 7 batteries (review round 1, O8: three kept messages each and three
// more fill the room's 24 slots). The page still tells the person whose eighth battery was refused that the list is
// full at "8 batteries" (main.js addPack), so somebody with seven is told they have room for one more and that the
// one they tapped "is in your list already". The number on the screen is the store's.
test('R3-5: the "list is full" message names the number of batteries the app really keeps', () => {
  const max = Number(/PACKS_MAX\s*=\s*(\d+)/.exec(read('../../app/src/main/java/com/clearevo/batray/store.java'))[1]);
  const said = /list is full \((\d+) batteries\)/.exec(read('../main.js'));
  assert.ok(said, 'the message is still in main.js (changed? then point this test at it)');
  assert.equal(Number(said[1]), max);
});
