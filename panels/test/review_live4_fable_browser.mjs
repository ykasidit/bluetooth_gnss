// Review live4 (reviewer Fable), TalkBack on the Live data page; the check fails first:
// I1 the "View paused" banner is role="status" (a live region) and holds the count of the lines that came meanwhile
//    ("... 130 new lines."), written again with every answer of the phone: at 10 Hz that is 4 times a second, for as long
//    as the view is paused, so TalkBack is told to read the banner over and over while the person reads the line they
//    stopped at. The rule of final review 7 (O7): what starts may be announced, a number that ticks may not.
// Run: node test/review_live4_fable_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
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
	const p = await h.open({ hash: '#/rxdata', answers: { ...rxAnswers, ...liveAnswers }, viewport: { width: 360, height: 640 } });
	await p.page.waitForSelector('#rx_list');
	await installLive(p.page);
	await p.page.evaluate(() => {
		let i = 0;
		for (; i < 50; i++)
			window.__epoch(i);
		setInterval(() => window.__epoch(i++), 100); // a 10 Hz receiver
	});
	await sleepMs(800);
	await p.page.locator('#rx_list .lvr', { hasText: 'GNGGA' }).last().click();
	await p.page.waitForSelector('#lv_paused:not([hidden])');
	await sleepMs(600); // the banner itself has been said
	await p.page.evaluate(() => {
		window.__said = [];
		const live = (n) => {
			for (let e = n instanceof Element ? n : n.parentElement; e; e = e.parentElement)
				if (e.getAttribute('aria-live') === 'polite' || e.getAttribute('aria-live') === 'assertive' || ['status', 'alert', 'log'].includes(e.getAttribute('role') || ''))
					return e;
			return null;
		};
		new MutationObserver((ms) => {
			for (const m of ms) {
				const r = live(m.target);
				if (r && !r.hidden)
					window.__said.push(r.textContent);
			}
		}).observe(document.body, { subtree: true, childList: true, characterData: true });
	});
	await sleepMs(3000);
	const said = await p.page.evaluate(() => [...new Set(window.__said)]);
	check(said.length <= 1, `I1: a paused view does not keep talking: ${said.length} different texts of a live region in 3 s, the last "${said[said.length - 1] ?? ''}"`);
	await p.close();
} finally {
	await h.close();
}
console.log(bad ? `${bad} failed` : 'all ok');
process.exitCode = bad ? 1 : 0;
