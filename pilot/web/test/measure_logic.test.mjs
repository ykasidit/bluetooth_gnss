// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2.
// Contract of ../measure-logic.js (docs/pilot_spec.md "Measurement", amendments A11, A12, A15).
import test from 'node:test';
import assert from 'node:assert/strict';
import { fpsWindow, jank, report } from '../measure-logic.js';

const ticks = (n, step, start = 1000) => Array.from({ length: n }, (_, i) => start + i * step);

test('fpsWindow: frames per second over the times given', () => {
	assert.equal(fpsWindow(ticks(61, 1000 / 60)).toFixed(3), '60.000');
	assert.equal(fpsWindow([0, 100]), 10);
	assert.equal(fpsWindow([5000, 5500, 6000]), 2);
});

test('fpsWindow: under two frames is unknown', () => {
	assert.equal(fpsWindow([]), null);
	assert.equal(fpsWindow([123]), null);
});

test('fpsWindow: bad input is unknown, never NaN or Infinity', () => {
	for (const v of [undefined, null, 'x', 5, {}, [1, NaN, 3], [1, '2', 3], [1, null], [Infinity, 1],
		[7, 7], [7, 7, 7], [10, 5]])
		assert.equal(fpsWindow(v), null, JSON.stringify(v) ?? String(v));
});

test('fpsWindow: does not change its input', () => {
	const t = [0, 16, 33];
	fpsWindow(t);
	assert.deepEqual(t, [0, 16, 33]);
});

test('jank: counts the gaps over the budget', () => {
	assert.equal(jank(ticks(100, 16), 34), 0);
	assert.equal(jank([0, 16, 32, 100, 116, 200, 216], 34), 2);
	assert.equal(jank([0, 34], 34), 0, 'a gap equal to the budget is not jank');
	assert.equal(jank([0, 34.01], 34), 1);
});

test('jank: nothing to count', () => {
	assert.equal(jank([], 34), 0);
	assert.equal(jank([5], 34), 0);
	assert.equal(jank([100, 50, 0], 34), 0, 'time going back is not a long frame');
});

test('jank: bad input counts 0, never NaN', () => {
	for (const v of [undefined, null, 'x', 5, {}])
		assert.equal(jank(v, 34), 0);
	for (const b of [undefined, null, NaN, 'x', -1])
		assert.equal(jank([0, 100, 200], b), 0, `budget ${String(b)}`);
	assert.equal(jank([0, NaN, 200, 300], 34), 1, 'a gap next to a bad time is not counted: 200..300 is');
});

const parts = () => ({
	gl: { webgl1: true, webgl2: true, maxTextureSize: 8192, renderer: 'ANGLE (test)' },
	renderMs: Array.from({ length: 100 }, (_, i) => i + 1),
	frameTimes: ticks(61, 1000 / 60),
	panFrameTimes: [0, 20, 40, 100, 120],
	budgetMs: 34,
	counts: { received: 1000, rendered: 990, ctxLost: 2, ctxRebuilt: 2, blanks: 0 },
	mapIdleMs: 812.5,
	uptimeMs: 60000,
});

test('report: the fields, by name', () => {
	const r = report(parts());
	assert.deepEqual(Object.keys(r).sort(), ['blanks', 'ctx_lost', 'ctx_rebuilt', 'fps', 'jank', 'map_idle_ms',
		'max_texture_size', 'pan_fps', 'pan_jank', 'render_ms', 'renderer', 'states', 'uptime_ms', 'v', 'webgl1',
		'webgl2']);
	assert.equal(r.v, 1);
	assert.equal(r.webgl1, true);
	assert.equal(r.webgl2, true);
	assert.equal(r.max_texture_size, 8192);
	assert.equal(r.renderer, 'ANGLE (test)');
	assert.equal(r.map_idle_ms, 812.5);
	assert.deepEqual(r.states, { received: 1000, rendered: 990 });
	assert.equal(r.fps.toFixed(1), '60.0');
	assert.equal(r.jank, 0);
	assert.equal(r.pan_fps.toFixed(3), (4000 / 120).toFixed(3));
	assert.equal(r.pan_jank, 1);
	assert.equal(r.ctx_lost, 2);
	assert.equal(r.ctx_rebuilt, 2);
	assert.equal(r.blanks, 0, 'a counted 0 is a value');
	assert.equal(r.uptime_ms, 60000);
});

test('report: render percentiles are nearest rank', () => {
	assert.deepEqual(report(parts()).render_ms, { p50: 50, p95: 95, max: 100 });
	const p = parts();
	p.renderMs = [9, 1, 5];
	assert.deepEqual(report(p).render_ms, { p50: 5, p95: 9, max: 9 }, 'unsorted input');
	assert.deepEqual(p.renderMs, [9, 1, 5], 'input left as it was');
	p.renderMs = [3];
	assert.deepEqual(report(p).render_ms, { p50: 3, p95: 3, max: 3 });
});

test('report: is JSON (what goes over the bridge), with no null, NaN or undefined', () => {
	const r = report(parts());
	const s = JSON.stringify(r);
	assert.deepEqual(JSON.parse(s), r);
	assert.ok(!/null|NaN|undefined/.test(s), s);
});

test('report: unknown is absent, never 0', () => {
	const r = report({});
	assert.deepEqual(r, { v: 1 });
	for (const v of [undefined, null, 'x', 5])
		assert.deepEqual(report(v), { v: 1 });
});

test('report: each missing or bad part leaves out only its own fields', () => {
	let p = parts();
	p.renderMs = [];
	assert.ok(!('render_ms' in report(p)));
	p = parts();
	p.renderMs = [1, NaN, 3, 'x', null, Infinity, -1];
	assert.deepEqual(report(p).render_ms, { p50: 1, p95: 3, max: 3 }, 'only finite times >= 0 are samples');
	p = parts();
	p.frameTimes = [5];
	let r = report(p);
	assert.ok(!('fps' in r));
	assert.equal(r.jank, 0);
	p = parts();
	delete p.panFrameTimes;
	r = report(p);
	assert.ok(!('pan_fps' in r) && !('pan_jank' in r), 'no pan yet: no pan numbers');
	p = parts();
	p.gl = { webgl1: false, webgl2: false };
	r = report(p);
	assert.equal(r.webgl1, false);
	assert.equal(r.webgl2, false);
	assert.ok(!('max_texture_size' in r) && !('renderer' in r));
	p = parts();
	p.mapIdleMs = NaN;
	p.uptimeMs = '60000';
	p.counts = { received: 10, rendered: NaN, ctxLost: null };
	r = report(p);
	assert.ok(!('map_idle_ms' in r) && !('uptime_ms' in r));
	assert.deepEqual(r.states, { received: 10 });
	assert.ok(!('ctx_lost' in r) && !('ctx_rebuilt' in r) && !('blanks' in r));
});

test('report: a renderer string that is not text is left out', () => {
	const p = parts();
	p.gl.renderer = null;
	assert.ok(!('renderer' in report(p)));
	p.gl.renderer = '';
	assert.ok(!('renderer' in report(p)));
});

test('report: only the last 6000 render times count', () => {
	const p = parts();
	p.renderMs = [...Array.from({ length: 5000 }, () => 500), ...Array.from({ length: 6000 }, () => 2)];
	assert.deepEqual(report(p).render_ms, { p50: 2, p95: 2, max: 2 });
});

test('measure-logic is pure: no DOM, timers or clock in the source', async () => {
	const { readFile } = await import('node:fs/promises');
	const src = await readFile(new URL('../measure-logic.js', import.meta.url), 'utf8');
	for (const word of ['document', 'window', 'setTimeout', 'setInterval', 'requestAnimationFrame', 'Date.now',
		'performance.', 'navigator'])
		assert.ok(!src.includes(word), `measure-logic.js mentions ${word}`);
});
