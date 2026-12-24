// Review live3 (reviewer Fable), round 3 of the Live data page; the check fails first:
// H1 a chip says how many of the kept lines are of its kind ("GNGGA 12"), but a chip is only ever made or updated, never
//    taken away (live-view.js renderChips walks the ids there are now): after Clear, or once a kind of line has left the
//    list (the receiver stopped sending it, the phone's app was started again under a viewer), its chip stays with its last
//    count beside an empty list, and a tap on it finds nothing.
// Run: node test/review_live3_fable_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
import { installLive, liveAnswers, rxAnswers, sleepMs } from './support/rx_fake.mjs';

const h = await harness();
let bad = 0;
const check = (c, m) => {
	console.log((c ? 'ok: ' : 'FAIL: ') + m);
	if (!c)
		bad++;
};
try {
	const p = await h.open({ hash: '#/rxdata', answers: { ...rxAnswers, ...liveAnswers }, viewport: { width: 412, height: 860 } });
	await p.page.waitForSelector('#rx_list');
	await installLive(p.page);
	await p.page.evaluate(() => {
		for (let i = 0; i < 12; i++)
			window.__epoch(i);
	});
	await sleepMs(900);
	const chips = () => p.page.locator('.lvchips button:visible').evaluateAll((a) => a.map((b) => b.textContent).filter((t) => /\d+$/.test(t)));
	check((await chips()).includes('GNGGA 12'), `premise: a chip per kind of line with its count: ${await chips()}`);
	await p.page.locator('#rx_clear').click(); // the receiver sends nothing more
	await sleepMs(900);
	check(await p.page.locator('#rx_list .lvr').count() === 0 && await p.page.locator('#lv_empty').isVisible(), 'premise: the list is empty after Clear');
	check((await chips()).length === 0, `H1: no chip counts lines that are not there: ${await chips()}`);
	await p.close();
} finally {
	await h.close();
}
console.log(bad ? `${bad} failed` : 'all ok');
process.exitCode = bad ? 1 : 0;
