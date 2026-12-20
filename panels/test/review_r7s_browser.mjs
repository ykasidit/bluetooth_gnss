// Review round 7 (Sonnet) R7S-4, on the full-screen map's Offline maps panel (where the area is chosen).
// Run: node test/review_r7s_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
import { openOfflinePanel } from './support/offline_page.mjs';

function fail(why) {
	console.error('FAIL: ' + why);
	process.exitCode = 1;
}
const h = await harness();
try {
	const p = await openOfflinePanel(h);
	// R7S-4: a download runs (reading the index: no report for seconds on a slow server); a second Download tapped in the
	// instant before the page heard of the first one is answered by the app with an error JOB ("already_running"),
	// which the page takes as the state of THE download: Cancel goes, the bar goes, "Download" is enabled, and the
	// running one cannot be cancelled until its next progress report.
	await p.send({ k: 'offline_job', job: { phase: 'index' } });
	await p.send({ k: 'offline_job', job: { phase: 'error', error: 'already_running' } });
	const hidden = await p.page.evaluate(() => document.getElementById('offcancel').hidden);
	if (hidden)
		fail('a download is running (the app said so) but Cancel is hidden; #offjob: "' + await p.page.textContent('#offjob') + '"');
	if (!process.exitCode)
		console.log('ok');
} finally {
	await h.close();
}
