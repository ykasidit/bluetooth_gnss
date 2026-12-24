// Review live1 (reviewer Fable), the Live data page as a person meets it; each check fails first:
// F1 a tapped line must SHOW what it changed (spec: "tap a line = the view is paused and shows what the line changed").
//    At text 1.5 on a 360x640 phone and on a phone on its side (640x360) the paused banner and the list take the screen and
//    the panel with "What it changed" starts at or under the lower edge: the person sees the bar change colour and nothing else.
// F2 the opened line's title is not broken inside the sentence's name (R13 / R15: a title wraps between words): at text 1.5
//    the three icon buttons leave the title about 50 px and "GNGGA" is drawn as "GN / GG / A".
// F3 everything tappable is 48 px (the standing rule, ux_parity/ui_matrix.md I21): a line of the list is 44 px.
// Run: node test/review_live1_fable_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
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
	for (const [w, hh, lang, zoom] of /** @type {[number, number, string, number][]} */ ([[360, 640, 'en', 1], [360, 640, 'en', 1.5], [360, 640, 'ja', 1.5], [640, 360, 'en', 1]])) {
		const at = `${w}x${hh} ${lang} text ${zoom}`;
		const p = await h.open({ hash: '#/rxdata', answers: { ...rxAnswers, ...liveAnswers }, viewport: { width: w, height: hh }, lang, prefs: { app_lang: lang } });
		await p.page.waitForSelector('#rx_list');
		await installLive(p.page);
		await p.page.evaluate((z) => {
			if (z !== 1)
				document.body.style.zoom = String(z); // as exit_app_browser.mjs does text 1.5
			for (let i = 0; i < 100; i++)
				window.__epoch(i);
		}, zoom);
		await sleepMs(1000);
		if (zoom === 1 && w === 360) {
			const rows = await p.page.locator('#rx_list .lvr').evaluateAll((a) => a.map((n) => Math.round(n.getBoundingClientRect().height)));
			check(rows.length > 0 && Math.min(...rows) >= 48, `F3 ${at}: a line of the list is a 48 px target: ${Math.min(...rows)} px`);
		}
		await p.page.locator('#rx_list .lvr', { hasText: 'GNGGA' }).last().click(); // nothing new comes: the list stands still
		await p.page.waitForSelector('#lv_line:not([hidden]) [data-change]');
		await sleepMs(400);
		const g = await p.page.evaluate(() => {
			const box = (e) => e.getBoundingClientRect();
			const h2 = document.querySelector('#lv_line h2'), word = document.createRange();
			word.setStart(h2.firstChild, 0);
			word.setEnd(h2.firstChild, 5); // "GNGGA"
			return { vh: innerHeight, scrolled: scrollY, lineTop: Math.round(box(document.getElementById('lv_line')).top), changeBottom: Math.round(box(document.querySelector('#lv_line [data-change]')).bottom),
				title: h2.textContent, nameLines: new Set([...word.getClientRects()].map((r) => Math.round(r.top))).size };
		});
		check(g.scrolled === 0 && g.changeBottom <= g.vh, `F1 ${at}: the tapped line shows what it changed without scrolling: its first changed value ends at ${g.changeBottom} px of a ${g.vh} px screen (the panel starts at ${g.lineTop})`);
		check(g.nameLines === 1, `F2 ${at}: the title "${g.title}" keeps "GNGGA" whole: drawn on ${g.nameLines} lines`);
		if (process.env.SHOTS)
			await p.page.screenshot({ path: `${process.env.SHOTS}/live1_fable_${w}_${lang}_${zoom}.png` });
		await p.close();
	}
} finally {
	await h.close();
}
console.log(bad ? `${bad} failed` : 'all ok');
process.exitCode = bad ? 1 : 0;
