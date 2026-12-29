import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { CHARTS, figures, flow, packStatus, path, range, shareText, span, steps, unprovenText, logText } from '../page-logic.js';

const ok = { near: true, bluetooth: true, location: true, battery: true, notify: true, old: false };
test('a battery says what it is doing, and how old the reading is', () => {
  assert.deepEqual(packStatus({ phase: 'reading', age_s: 1 }), { text: 'Reading', tone: 'good' });
  assert.equal(packStatus({ phase: 'reading' }).text, 'Connected, waiting for a reading.');
  assert.equal(packStatus({ phase: 'waiting', next_s: 40, why: 'the link dropped (Android code 8)', age_s: 7200 }).text, 'Not connected, next try in 40 s. The link dropped (Android code 8). Last reading 2 h ago.');
  assert.equal(packStatus({ phase: 'connecting', attempt: 1, why: 'old' }).text, 'Connecting.');
  assert.equal(packStatus({ phase: 'stopped' }).tone, 'off');
});
test('unknown figures are a dash, never 0', () => {
  for (const [, v] of figures({})) assert.equal(v, '-');
  assert.deepEqual(figures(null), []);
  assert.equal(figures({ cellDelta: 0.0124 })[5][1], '12 mV');
  assert.equal(flow(null), ''); assert.equal(flow(-3), 'discharging'); assert.equal(flow(0.01), 'resting');
  assert.equal(span(89), '89 s'); assert.equal(span(400), '7 min'); assert.equal(span(undefined), '-');
});
test('the steps are only what is missing', () => {
  assert.deepEqual(steps({ setup: ok, packs: [] }), []);
  assert.deepEqual(steps({ setup: { ...ok, near: false, bluetooth: false, battery: false, location: false }, packs: [{}] }).map((x) => x.id), ['permissions', 'bluetooth', 'battery']);
});
test('the share says who watches, and what stopped it', () => {
  assert.match(shareText({ on: true, state: 'live', viewers: 1 }), /1 screen is/);
  assert.match(shareText({ on: true, state: 'replaced' }), /within 5 minutes/);
  assert.match(shareText({ on: true, state: 'live', viewers: 1, proven: true }), /On, verified\./);
  assert.match(unprovenText({ on: true, unproven: 'the phone is unlocked or modified' }), /Not verified: the phone is unlocked.*Sharing works/);
  assert.equal(unprovenText({ on: true, unproven: '' }) + unprovenText({ on: false, unproven: 'x' }) + unprovenText({ on: true }), '', 'a server that does not ask is not the phone\'s fault');
  assert.match(shareText({ on: false }), /Nothing leaves/);
});
test('a chart breaks its line at a hole and keeps zero for a current', () => {
  assert.equal(path([0, 10, null, 10], 30, 10, 0, 10), 'M0.0 10.0L10.0 0.0M30.0 0.0');
  const a = CHARTS.find((c) => c.id === 'a');
  assert.equal(range(a, { a: [null] }), null);
  const [lo, hi] = range(a, { a: [5, 10] });
  assert.equal(lo, 0); assert.ok(hi > 10);
});
test('the logic touches no browser, and no text is built into markup', () => {
  assert.doesNotMatch(readFileSync(new URL('../page-logic.js', import.meta.url), 'utf8'), /document|window|fetch|setTimeout|Date\.now/);
  assert.doesNotMatch(readFileSync(new URL('../main.js', import.meta.url), 'utf8'), /innerHTML|\.then\(/);
});

test('the log\'s upload is said as long as it is on', () => {
  const now = new Date(2026, 11, 29, 15, 0);
  assert.equal(logText({ on: false, sent_at: 1, why: 'x' }, now, true), '');
  assert.equal(logText({ on: true, sent_at: 0, why: '' }, now, true), 'The log is sent to clearevo.com every 15 minutes.');
  assert.match(logText({ on: true, sent_at: +new Date(2026, 11, 29, 9, 5), why: '' }, now, true), /Last sent 09:05\./);
  assert.match(logText({ on: true, sent_at: 0, why: 'no network' }, now, false), /while BatRay is watching\. The last try failed \(no network\)/);
});
