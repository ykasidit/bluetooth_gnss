// The bar's three dots and Exit app (owner, 2026-12-23): on the main screen idle and connected, EN and JA, at 320 to 1280
// px and text 1.5: the title stays whole, the list stands under the button, a tap beside it, Escape and Back close it.
// Run: node test/exit_app_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

let bad = 0;
const ok = (c, m) => {
	console.log((c ? 'ok: ' : 'FAIL: ') + m);
	if (!c)
		bad++;
};
const h = await harness();
const view = { view_v: 1, send: { state: 'sending', live: true, values_live: true, fix_word_live: true }, mock_line: { kind: 'sent', ago_s: 0.2 }, position_live: true, pos: { marker: [13.7, 100.5] },
	params: { lat: 13.7, lon: 100.5, ANY_fix_quality: 4 }, sats: { list: [] }, track: { n: 0 }, trip: {} };
try {
	for (const [w, lang, zoom, conn] of /** @type {[number, string, number, boolean][]} */ ([[360, 'en', 1, false], [360, 'ja', 1, true], [320, 'en', 1, true], [360, 'en', 1.5, true], [1280, 'en', 1, true]])) {
		const p = await h.open({ viewport: { width: w, height: 640 }, prefs: { app_lang: lang }, answers: { is_bt_connected: conn, exit_app: true } });
		const at = `${w} px ${lang} text ${zoom} ${conn ? 'connected' : 'idle'}`;
		await p.page.waitForTimeout(600);
		if (conn) {
			await p.page.evaluate((v) => /** @type {any} */ (window).btgnss.onmessage({ data: JSON.stringify({ k: 'view', view: v, link: 'connected' }) }), view);
			await p.page.waitForTimeout(2500);
		}
		if (process.env.SHOTS)
			await p.page.screenshot({ path: `${process.env.SHOTS}/exit_${w}_${lang}_${zoom}.png` });
		const g = await p.page.evaluate(() => {
			const r = (/** @type {string} */ s) => /** @type {Element} */ (document.querySelector(s)).getBoundingClientRect();
			const t = /** @type {HTMLElement} */ (document.querySelector('header h1'));
			return { b: r('#morebtn'), right: innerWidth, cut: t.scrollWidth > t.clientWidth + 1, wide: document.documentElement.scrollWidth > innerWidth, off: r('#disconnect') };
		});
		ok(g.b.width >= 48 && g.b.height >= 48 && g.b.right <= g.right && !g.cut && !g.wide, `${at}: the button is whole, 48 px, and nothing is cut ${JSON.stringify(g)}`);
		const list = p.page.locator('dialog.pop');
		await p.page.click('#morebtn');
		await p.page.waitForTimeout(300);
		if (process.env.SHOTS)
			await p.page.screenshot({ path: `${process.env.SHOTS}/exit_${w}_${lang}_${zoom}_open.png` });
		const box = await list.boundingBox();
		ok(box !== null && box.x >= 0 && box.x + box.width <= w && box.y < 80, `${at}: the list stands at the top right, on the screen`);
		ok((await list.innerText()).includes(lang === 'ja' ? 'アプリを終了' : 'Exit app'), `${at}: Exit app is in it`);
		await p.page.mouse.click(20, 500);
		await p.page.waitForTimeout(200);
		ok(await list.count() === 0, `${at}: a tap beside it closes it`);
		await p.page.click('#morebtn');
		await p.page.keyboard.press('Escape');
		await p.page.waitForTimeout(200);
		ok(await list.count() === 0 && !(await p.calls()).some((c) => c.method === 'exit_app'), `${at}: Escape closes it, nothing was ended`);
		await p.page.click('#morebtn');
		await p.page.evaluate(() => /** @type {any} */ (window).btgnss.onmessage({ data: '{"k":"back"}' }));
		await p.page.waitForTimeout(200);
		ok(await list.count() === 0, `${at}: Back closes it`);
		if (conn) {
			await p.page.click('#morebtn');
			const off = list.locator('button', { hasText: lang === 'ja' ? '切断' : 'Disconnect' });
			ok(await off.count() === (w < 480 ? 1 : 0), `${at}: Disconnect is in the bar or in the list, once`);
			if (w < 480)
				await off.click();
			else
				await p.page.keyboard.press('Escape');
			await p.page.waitForTimeout(200);
			ok((await p.calls()).filter((c) => c.method === 'disconnect').length === (w < 480 ? 1 : 0), `${at}: it disconnects`);
		}
		await p.page.click('#morebtn');
		await list.locator('button').last().click();
		await p.page.waitForTimeout(200);
		ok((await p.calls()).filter((c) => c.method === 'exit_app').length === 1, `${at}: Exit app asks the app to end, once`);
		await p.close();
	}
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
