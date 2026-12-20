// Review round 6 (Sonnet) R6S-3: a download's end carried by a list that finishes after a newer list (seq order) is
// still shown; the page took the newer list and dropped the older one whole, so a failed download ended without its
// reason. On the full-screen map's Offline maps panel (where the area is chosen), and the main screen's short line.
// Run: node test/review_r6s_browser.mjs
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
	await p.send({ k: 'view', link: 'connected', view: VIEW });
	// a download runs; the app asks for the end-of-download list (seq 5, carrying the job's error), and a list
	// asked later (a Delete) finishes first (seq 6, no job)
	await p.send({ k: 'offline_job', job: { phase: 'tiles', done: 1, total: 4 } });
	await p.send({ k: 'offline', files: [], broken: [], running: false, seq: 6 });
	await p.send({ k: 'offline', files: [], broken: [], running: false, seq: 5, job: { phase: 'error', error: 'no_space' } });
	const t = await p.page.textContent('#offjob');
	if (!t.includes('Not enough free space'))
		fail('the download ended with an error the person never sees; #offjob is: "' + t + '"');
	const m = await p.page.textContent('#offmainjob');
	if (m !== t)
		fail('the main screen\'s line says "' + m + '", the panel "' + t + '"');
	if (!process.exitCode)
		console.log('ok');
} finally {
	await h.close();
}
