// Review round 8 (Opus) R8-W1, R8-W2: the R7S-4 "A download is already running." note. W1: the note was never taken
// away when that download ended, so with no receiver connected it said a download runs while none does. W2: with a
// receiver connected the next view (up to 20 a second) cleared it at once, so the person who tapped never saw it.
// The note is the full-screen map's Offline maps panel's own line now (the area is chosen there), beside Download.
// Run: node test/review_r8opus_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
import { openOfflinePanel, VIEW } from './support/offline_page.mjs';

const fails = [];
function fail(why) {
	console.error('FAIL: ' + why);
	fails.push(why);
}
const h = await harness();
try {
	const note = (p) => p.page.$eval('#offalready', (e) => (e.hidden ? '' : e.textContent));
	// W1: no receiver connected; a download runs, a second tap is refused, the download ends
	{
		const p = await openOfflinePanel(h);
		await p.send({ k: 'offline_job', job: { phase: 'tiles', done: 1, total: 4, n: 1 } });
		await p.send({ k: 'offline_job', job: { phase: 'error', error: 'already_running' } });
		if (!(await note(p)).includes('already running'))
			fail('control: the refusal shows no note');
		await p.send({ k: 'offline', files: [{ id: 1, bytes: 9000, tile_type: 2, min_zoom: 5, max_zoom: 9 }], broken: [],
			running: false, seq: 1, job: { phase: 'done', done: 4, total: 4, tiles: 2, n: 1 } });
		const t = await note(p);
		if (t.includes('already running'))
			fail('R8-W1: the download ended (#offjob "' + await p.page.textContent('#offjob') + '") but the note still says "' + t + '"');
		await p.close();
	}
	// W2: a receiver is connected (views arrive); the refusal's note must survive the next view
	{
		const p = await openOfflinePanel(h);
		await p.send({ k: 'view', link: 'connected', view: VIEW });
		await p.send({ k: 'offline_job', job: { phase: 'tiles', done: 1, total: 4, n: 1 } });
		await p.send({ k: 'offline_job', job: { phase: 'error', error: 'already_running' } });
		await p.send({ k: 'view', link: 'connected', view: VIEW }); // the next state, 50 ms later
		const t = await note(p);
		if (!t.includes('already running'))
			fail('R8-W2: the refusal\'s note was cleared by the next view 50 ms later; #offalready "' + t + '"');
		await p.close();
	}
	if (fails.length === 0)
		console.log('ok');
} finally {
	await h.close();
}
process.exit(fails.length ? 1 : 0);
