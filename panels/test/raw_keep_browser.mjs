// The raw data's card on Settings > Recording (Java raw_rec), in headless Chromium over the fake Java shell: the
// switch is on by default and stored at once, what is kept is said with its size, Delete asks first, Share says that
// the file holds positions, makes one file, shows its progress, can be cancelled, and says why nothing was shared;
// a phone (412 px) and a tablet (1280 px), English and Japanese at text 1.0 and 1.3; an older shell without the calls.
// Run: node test/raw_keep_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
let fails = 0;
const ok = (cond, m) => {
	if (cond)
		return;
	console.log('FAIL: ' + m);
	fails++;
	process.exitCode = 1;
};
const NAME = 'bluetooth_gnss_receiver_data_20261224-010203_UTC.log.gz';
const ANSWERS = {
	get_log_dir: '/storage/emulated/0/Android/data/x/files', geoid_info: null, settings_args: true, share_files: { shared: true }, share_file: { shared: true }, raw_export_cancel: null,
	files_list: [], file_delete: true, usable_bytes: 5e9,
	raw_status: () => ({ on: true, full: !!window.__full, bytes: window.__kept ?? 42_500_000, files: 5, oldest_ms: new Date(2026, 11, 23, 9, 5).getTime(), export_done: 21_000_000, export_total: 42_500_000 }),
	raw_delete: () => {
		window.__kept = 0;
		return { bytes: 42_500_000 };
	},
	raw_export: () => window.__export ?? { name: 'bluetooth_gnss_receiver_data_20261224-010203_UTC.log.gz', bytes: 90_000_000, file_bytes: 20_000_000 },
};
const open = async (o = {}) => {
	const p = await h.open({ answers: ANSWERS, hash: '#/settings/recording', ...o });
	await p.page.waitForSelector('#raw_kept');
	await p.page.waitForTimeout(300);
	return p;
};
const press = (p, text) => p.page.locator('dialog[open] button', { hasText: text }).last().click();
const shares = async (p) => (await p.calls()).filter((c) => c.method === 'share_files' || c.method === 'share_file');

try {
	for (const lang of ['en', 'ja'])
		for (const width of [360, 412, 1280])
			for (const zoom of [100, 130]) {
				const p = await open({ viewport: { width, height: 900 }, prefs: { app_lang: lang } });
				await p.page.addStyleTag({ content: `html{font-size:${zoom}%;-webkit-text-size-adjust:${zoom}%}` });
				ok(await p.page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), `${lang} ${width} ${zoom}: wider than the screen`);
				const t = await p.text('#raw_kept');
				ok(t.includes('42.5 MB') || t.includes('40.5 MB'), `${lang}: the size is said: ${t}`);
				ok(t.includes('2026-12-23 09:05'), `${lang}: since when: ${t}`);
				const box = await p.page.evaluate(() => ['raw_share', 'raw_delete'].map((i) => {
					const b = document.getElementById(i).getBoundingClientRect();
					return { l: b.left, r: b.right, t: b.top, b: b.bottom, h: b.height };
				}));
				ok(box.every((b) => b.h >= 48), `${lang} ${width}: 48 px targets`);
				ok(box[1].l - box[0].r >= 8 || box[1].t - box[0].b >= 8, `${lang} ${width}: 8 px between the buttons`);
				ok(p.errors.length === 0, p.errors.join(' | '));
				if (process.env.SHOTS && zoom === 100)
					await p.page.locator('#raw_kept').evaluate((n) => n.closest('.card').scrollIntoView()).then(() => p.page.screenshot({ path: `${process.env.SHOTS}/raw_${lang}_${width}.png` }));
				await p.close();
			}
	console.log('ok: the card in English and Japanese at 360, 412 and 1280 px');

	{
		const p = await open();
		const sw = p.page.locator('[data-key="raw_keep"] [role=switch], [data-key="raw_keep"][role=switch]').first();
		ok(await sw.getAttribute('aria-checked') === 'true' || await sw.isChecked().catch(() => false), 'on by default');
		ok((await p.text('[data-key="raw_keep"]')).includes('positions included'), 'positions are named on the screen, not only behind the info button');
		const before = (await p.calls('raw_status')).length;
		await sw.click();
		await p.page.waitForTimeout(150);
		ok((await p.prefs()).raw_keep === false, 'off is stored');
		ok((await p.calls('raw_status')).length > before, 'and Java is asked at once, which makes it read the setting');
		await p.page.click('#raw_delete');
		await press(p, 'Cancel');
		await p.page.waitForTimeout(100);
		ok((await p.calls('raw_delete')).length === 0, 'Cancel deletes nothing');
		await p.page.click('#raw_delete');
		await press(p, 'Delete');
		await p.page.waitForFunction(() => document.getElementById('raw_kept').textContent.includes('Nothing is kept yet'));
		ok(await p.page.isDisabled('#raw_delete') && await p.page.isDisabled('#raw_share'), 'nothing to share or delete then');
		ok(p.errors.length === 0, p.errors.join(' | '));
		await p.close();
		console.log('ok: the switch, Delete now');
	}
	{
		const p = await open();
		await p.page.click('#raw_share');
		ok((await p.text('dialog[open]')).includes('It holds your positions'), 'the question says so');
		await press(p, 'Cancel');
		ok((await p.calls('raw_export')).length === 0, 'Cancel makes nothing');
		await p.page.click('#raw_share');
		await press(p, 'Share...');
		await p.page.waitForFunction(() => window.__calls.some((c) => c.method.startsWith('share_file')));
		const s = await shares(p);
		ok(s.length === 1 && JSON.stringify(s[0].args).includes(NAME) && JSON.stringify(s[0].args).includes('application/gzip'), JSON.stringify(s));
		// says why nothing came
		for (const [err, text] of [['storage_full', 'Not enough free space'], ['empty', 'has sent nothing'], ['io_failed', 'Could not share']]) {
			await p.page.evaluate((e) => {
				window.__export = { error: e };
			}, err);
			await p.page.click('#raw_share');
			await press(p, 'Share...');
			await p.page.waitForFunction((t) => document.body.innerText.includes(t), text);
		}
		// a long one: progress, then Cancel
		await p.page.evaluate(() => {
			window.__export = '__never__';
		});
		await p.page.click('#raw_share');
		await press(p, 'Share...');
		await p.page.waitForFunction(() => (document.querySelector('dialog[open] progress') || {}).value > 0.4);
		await press(p, 'Cancel');
		await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'raw_export_cancel'));
		ok((await shares(p)).length === 1, 'a cancelled one is not shared');
		await p.page.evaluate(() => {
			window.__full = true;
		});
		await p.page.waitForFunction(() => document.getElementById('raw_kept').textContent.includes('Not being kept for now'), null, { timeout: 8000 });
		ok(p.errors.length === 0, p.errors.join(' | '));
		await p.close();
		console.log('ok: Share asks, makes, shares; errors, progress, Cancel; a full storage is said');
	}
	{
		const p = await h.open({ answers: { get_log_dir: '/x' }, hash: '#/settings/recording' });
		await p.page.waitForSelector('#raw_kept', { state: 'attached' });
		await p.page.waitForTimeout(300);
		ok(await p.page.isDisabled('#raw_share') && p.errors.length === 0, 'without the calls: nothing offered, no error');
		await p.close();
	}
} catch (e) {
	ok(false, String(e && e.stack || e));
} finally {
	await h.close();
}
console.log(fails ? `${fails} failed` : 'raw_keep_browser: all ok');
