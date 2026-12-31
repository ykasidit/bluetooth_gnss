// "The app crashed last time" (owner, 2026-12-23: "no one's going to go inside that menu"): asked once at the next start,
// EN and JA, 320 and 360 px; Send report opens how to send it, with the crash in it; Not now and Back leave it.
// Run: node test/crash_ask_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

let bad = 0;
const ok = (c, m) => {
	console.log((c ? 'ok: ' : 'FAIL: ') + m);
	if (!c)
		bad++;
};
const h = await harness();
const at = '2026-12-23 10:00:00.000:';
const log = [`${at}I:start: === com.clearevo.bluetooth_gnss 2026.12.233 (1) process start (activity) ===`, `${at}E:app: CRASH: uncaught exception in thread "main": java.lang.IllegalStateException: x`, '\tat com.clearevo.a.b(c.java:1)',
	`${at}I:start: === com.clearevo.bluetooth_gnss 2026.12.233 (1) process start (activity) ===`, `${at}I:start: previous exit 2026-12-23 10:00:00.000: crashed (Java) while foreground, status 0`, ''].join('\n');
const files = { files_list: [{ name: 'app_trace.txt', bytes: log.length, mtime_ms: 1 }], file_read: { b64: Buffer.from(log).toString('base64'), total: log.length }, app_info: { version: '2026.12.233', build: '1' }, open_url: true };
try {
	for (const [w, lang, froze] of /** @type {[number, string, boolean][]} */ ([[360, 'en', false], [320, 'ja', false], [360, 'en', true]])) {
		const p = await h.open({ viewport: { width: w, height: 640 }, prefs: { app_lang: lang }, answers: { ...files, crash_last: { ms: Date.UTC(2026, 11, 23, 3), froze }, crash_told: null } });
		const id = `${w} px ${lang} ${froze ? 'freeze' : 'crash'}`;
		const d = p.page.locator('dialog[open]');
		await d.waitFor({ timeout: 5000 });
		if (process.env.SHOTS)
			await p.page.screenshot({ path: `${process.env.SHOTS}/crash_${w}_${lang}_${froze ? 1 : 0}.png` });
		const t = await d.innerText();
		ok(t.includes(lang === 'ja' ? '異常終了' : froze ? 'stopped responding' : 'crashed last time') && t.includes('2026'), `${id}: it is asked, with the time: ${t.replace(/\n/g, ' / ')}`);
		await d.locator('button').last().click();
		await p.page.waitForSelector('#report_github', { timeout: 7000 });
		if (process.env.SHOTS)
			await p.page.screenshot({ path: `${process.env.SHOTS}/crash_${w}_${lang}_${froze ? 1 : 0}_send.png` });
		ok((await p.calls()).filter((c) => c.method === 'crash_told').length === 1, `${id}: it will not be asked again`);
		await p.page.click('#report_github');
		await p.page.click('#report_end');
		await p.page.waitForFunction(() => /** @type {any} */ (window).__calls.some((c) => c.method === 'open_url'));
		const u = decodeURIComponent((await p.calls()).find((c) => c.method === 'open_url').args.url);
		ok(u.includes('CRASH: uncaught exception') && u.includes('c.java:1'), `${id}: the report carries the crash`);
		await p.close();
	}
	for (const how of ['Not now', 'Back']) {
		const p = await h.open({ answers: { ...files, crash_last: { ms: Date.UTC(2026, 11, 23, 3), froze: false }, crash_told: null } });
		await p.page.waitForSelector('dialog[open]');
		if (how === 'Back')
			await p.page.evaluate(() => /** @type {any} */ (window).btgnss.onmessage({ data: '{"k":"back"}' }));
		else
			await p.page.locator('dialog[open] button').first().click();
		await p.page.waitForTimeout(300);
		ok(await p.page.locator('dialog[open]').count() === 0 && (await p.calls()).some((c) => c.method === 'crash_told') && !(await p.page.evaluate(() => location.hash)).includes('log'), `${how}: the main screen, not asked again`);
		await p.close();
	}
	const p = await h.open({ answers: { crash_last: null } });
	await p.page.waitForTimeout(800);
	ok(await p.page.locator('dialog[open]').count() === 0, 'no crash: nothing is asked');
	await p.close();
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
