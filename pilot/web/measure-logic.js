// Pure measurement helpers (no DOM, timers or clock). Contract: docs/pilot_spec.md "Measurement", A11, A12, A15.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

export const RENDER_KEEP = 6000;

function num(v) {
	return typeof v === 'number' && Number.isFinite(v);
}

// (n - 1) * 1000 / (last - first); null under 2 times, for a non-array, a non-finite time or a span <= 0.
export function fpsWindow(frameTimes) {
	if (!Array.isArray(frameTimes) || frameTimes.length < 2 || !frameTimes.every(num))
		return null;
	const span = frameTimes[frameTimes.length - 1] - frameTimes[0];
	if (!(span > 0))
		return null;
	return (frameTimes.length - 1) * 1000 / span;
}

// Gaps longer than budgetMs between two finite neighbours; bad input counts 0.
export function jank(frameTimes, budgetMs) {
	if (!Array.isArray(frameTimes) || !num(budgetMs) || budgetMs <= 0)
		return 0;
	let n = 0;
	for (let i = 1; i < frameTimes.length; i++) {
		const a = frameTimes[i - 1], b = frameTimes[i];
		if (num(a) && num(b) && b - a > budgetMs)
			n++;
	}
	return n;
}

// Nearest rank: sorted[ceil(p * n) - 1]; null when empty.
function rank(sorted, p) {
	if (sorted.length === 0)
		return null;
	return sorted[Math.min(sorted.length, Math.max(1, Math.ceil(p * sorted.length))) - 1];
}

function putNum(r, k, v) {
	if (num(v))
		r[k] = v;
}

// One JSON-able object; a missing or bad part leaves out only its own fields (never 0, null or NaN).
export function report(parts) {
	const r = { v: 1 };
	if (!parts || typeof parts !== 'object')
		return r;
	const gl = parts.gl && typeof parts.gl === 'object' ? parts.gl : null;
	if (gl) {
		if (typeof gl.webgl1 === 'boolean')
			r.webgl1 = gl.webgl1;
		if (typeof gl.webgl2 === 'boolean')
			r.webgl2 = gl.webgl2;
		putNum(r, 'max_texture_size', gl.maxTextureSize);
		if (typeof gl.renderer === 'string' && gl.renderer !== '')
			r.renderer = gl.renderer;
	}
	putNum(r, 'map_idle_ms', parts.mapIdleMs);
	const c = parts.counts && typeof parts.counts === 'object' ? parts.counts : {};
	const states = {};
	putNum(states, 'received', c.received);
	putNum(states, 'rendered', c.rendered);
	if (Object.keys(states).length)
		r.states = states;
	if (Array.isArray(parts.renderMs)) {
		const ms = parts.renderMs.slice(-RENDER_KEEP).filter((x) => num(x) && x >= 0).sort((a, b) => a - b);
		if (ms.length)
			r.render_ms = { p50: rank(ms, 0.5), p95: rank(ms, 0.95), max: ms[ms.length - 1] };
	}
	const budget = num(parts.budgetMs) && parts.budgetMs > 0 ? parts.budgetMs : 34;
	if (Array.isArray(parts.frameTimes)) {
		putNum(r, 'fps', fpsWindow(parts.frameTimes));
		r.jank = jank(parts.frameTimes, budget);
	}
	if (Array.isArray(parts.panFrameTimes)) {
		putNum(r, 'pan_fps', fpsWindow(parts.panFrameTimes));
		if ('pan_fps' in r)
			r.pan_jank = jank(parts.panFrameTimes, budget);
	}
	putNum(r, 'ctx_lost', c.ctxLost);
	putNum(r, 'ctx_rebuilt', c.ctxRebuilt);
	putNum(r, 'blanks', c.blanks);
	putNum(r, 'uptime_ms', parts.uptimeMs);
	return r;
}
