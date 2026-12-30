// Leaving the full-screen map releases it (2026-12-30): the page's loop ended without map.remove(), so every opening
// kept a MapLibre map, its WebGL context and about 110 nodes until the app was closed.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
const h = await harness();
let bad = 0;
try {
	const p = await h.open({ answers: {} });
	const c = await p.page.context().newCDPSession(p.page);
	await c.send('Performance.enable');
	const visits = async (n) => {
		for (let i = 0; i < n; i++) {
			await p.page.evaluate(() => { location.hash = '#/fullmap'; });
			await p.page.waitForSelector('.fm canvas', { timeout: 8000 });
			await p.page.waitForTimeout(150);
			await p.page.evaluate(() => { location.hash = ''; });
			await p.page.waitForTimeout(100);
		}
		await p.page.waitForTimeout(700);
		for (let i = 0; i < 3; i++)
			await c.send('HeapProfiler.collectGarbage');
		const { metrics } = await c.send('Performance.getMetrics');
		return ['Nodes', 'JSEventListeners'].map((k) => metrics.find((m) => m.name === k).value);
	};
	const a = await visits(3), b = await visits(12);
	const flat = b[0] - a[0] < 240 && b[1] - a[1] < 40; // about 9 nodes a visit are waitForSelector's own handles
	console.log(`${flat ? 'ok' : 'FAIL'}: 12 openings of the map: nodes ${a[0]} -> ${b[0]}, listeners ${a[1]} -> ${b[1]}`);
	bad += flat ? 0 : 1;
	if (p.errors.some((e) => !/^console/.test(e))) {
		console.log('FAIL: page errors: ' + p.errors.join(' | '));
		bad++;
	}
	await p.close();
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
