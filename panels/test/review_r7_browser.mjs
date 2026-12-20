// Review round 7 (Opus) R7-W1. A late list's terminal job (R6S-3) is the end of an EARLIER download: applied
// over a download that runs now, the page says "Saved.", enables Download and hides Cancel while the new one runs.
// On the full-screen map's Offline maps panel (where the area is chosen).
// Run: node test/review_r7_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
import { openOfflinePanel, VIEW } from './support/offline_page.mjs';

function fail(why) {
	console.error('FAIL: ' + why);
	process.exitCode = 1;
}
const h = await harness();
try {
	const p = await openOfflinePanel(h);
	// reports carry the download's number n (offline_map job.n, R7-W1 fix): A is 1, B is 2
	await p.send({ k: 'view', link: 'connected', view: VIEW });
	// download A runs and ends: the app asks for the end-of-download list (seq 5, carrying A's "done"); it is slow
	await p.send({ k: 'offline_job', job: { phase: 'tiles', done: 3, total: 4, n: 1 } });
	// the person starts download B at once; its first report reaches the page
	await p.send({ k: 'offline_job', job: { phase: 'index', done: 0, total: 0, tiles: 0, n: 2 } });
	// a list asked later (a Delete, a page reload) finishes first: B runs
	await p.send({ k: 'offline', files: [], broken: [], running: true, seq: 6, job: { phase: 'tiles', done: 1, total: 9, n: 2 } });
	// then A's end-of-download list arrives late
	await p.send({ k: 'offline', files: [], broken: [], running: true, seq: 5, job: { phase: 'done', done: 4, total: 4, tiles: 2, n: 1 } });
	const t = await p.page.textContent('#offjob');
	const cancelHidden = await p.page.$eval('#offcancel', (e) => e.hidden);
	if (t.includes('Saved') || cancelHidden)
		fail('download B runs, but the late end report of download A took over: #offjob "' + t + '", Cancel hidden: ' + cancelHidden);
	if (!process.exitCode)
		console.log('ok');
} finally {
	await h.close();
}
