// The phone's large font size (Android font size 1.5, as the WebView applies it) on the new screens: Live data's lines do
// not run into each other, a tapped line shows what it changed, and the consent's buttons and box can be reached.
// Run: node test/text_zoom_browser.mjs [SHOTS=/abs/dir]. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
import { installLive, liveAnswers, rxAnswers, sleepMs } from './support/rx_fake.mjs';
import { textZoom } from './support/text_zoom.mjs';

const h = await harness();
let bad = 0;
const check = (c, m) => {
	console.log((c ? 'ok: ' : 'FAIL: ') + m);
	if (!c)
		bad++;
};
const shot = async (p, n) => {
	if (process.env.SHOTS)
		await p.page.screenshot({ path: `${process.env.SHOTS}/${n}.png` });
};
try {
	for (const [w, hh, lang] of /** @type {[number, number, string][]} */ ([[360, 640, 'en'], [360, 640, 'ja'], [360, 640, 'zh-CN'], [412, 860, 'en']])) {
		const at = `${w}x${hh} ${lang}`;
		const p = await h.open({ hash: '#/rxdata', answers: { ...rxAnswers, ...liveAnswers }, viewport: { width: w, height: hh }, lang, prefs: { app_lang: lang } });
		await p.page.waitForSelector('#rx_list');
		await textZoom(p.page, 1.5);
		await installLive(p.page);
		await p.page.evaluate(() => {
			for (let i = 0; i < 100; i++)
				window.__epoch(i);
		});
		await sleepMs(1000);
		await p.page.setViewportSize({ width: w, height: hh - 1 }); // the list measures its rows when it is laid out
		await sleepMs(300);
		const over = await p.page.locator('#rx_list .lvr').evaluateAll((a) => Math.max(...a.map((n) => n.scrollHeight - n.clientHeight)));
		check(over <= 0, `${at}: a line's two texts fit in it (${over} px too high)`);
		await shot(p, `zoom_list_${w}_${lang}`);
		await p.page.locator('#rx_list .lvr', { hasText: 'GNGGA' }).last().click();
		await p.page.waitForSelector('#lv_line:not([hidden]) [data-change]');
		await sleepMs(300);
		const b = await p.page.evaluate(() => Math.round(document.querySelector('#lv_line [data-change]').getBoundingClientRect().bottom) - innerHeight);
		check(b <= 0, `${at}: what the line changed is in sight (${b} px below the edge)`);
		await shot(p, `zoom_line_${w}_${lang}`);
		await p.close();

		const c = await h.open({ hash: '#/share', answers: { share_status: { state: 'off' } }, viewport: { width: w, height: hh }, lang, prefs: { app_lang: lang } });
		await textZoom(c.page, 1.5);
		await c.page.locator('#share_start').click();
		await c.page.waitForSelector('dialog[open]');
		await sleepMs(400);
		const d = await c.page.evaluate(() => {
			const q = document.querySelector('dialog[open]'), r = q.getBoundingClientRect();
			const bs = [...q.querySelectorAll('button')].filter((x) => x.getClientRects().length).map((x) => x.getBoundingClientRect());
			return { top: r.top, over: r.bottom - innerHeight, wide: q.scrollWidth - q.clientWidth, last: Math.max(...bs.map((x) => x.bottom)) - innerHeight, scrolls: q.scrollHeight > q.clientHeight || [...q.querySelectorAll('*')].some((e) => e.scrollHeight > e.clientHeight + 4 && /auto|scroll/.test(getComputedStyle(e).overflowY)) };
		});
		check(d.top >= 0 && d.over <= 0 && d.wide <= 0 && (d.last <= 0 || d.scrolls), `${at}: the consent is on the screen and its buttons can be reached: ${JSON.stringify(d)}`);
		await shot(c, `zoom_consent_${w}_${lang}`);
		await c.close();
	}
} finally {
	await h.close();
}
console.log(bad ? `${bad} failed` : 'all ok');
process.exitCode = bad ? 1 : 0;
