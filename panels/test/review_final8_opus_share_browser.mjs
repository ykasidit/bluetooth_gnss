// Final review round 8 (Opus), F4: Recorded files > Select all > Share selected with more than 100 files (51
// recordings with their CSV and raw file). The shell refuses a share_files of over SHARE_FILES_MAX names with
// "bad_args" (shell_calls.share), the page neither knows the limit nor says it: "Could not share. See Report a problem in the menu.",
// where the line is "refused: bad_args (files)". The Flutter screen shared them (share_plus has no such limit).
// Either the files are shared, or the person is told how many can be.
// Run: node test/review_final8_opus_share_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import fs from 'node:fs';
import path from 'node:path';
import { WEB, harness } from './support/page_harness.mjs';

const JAVA = fs.readFileSync(path.join(WEB, '../android/app/src/main/java/com/clearevo/bluetooth_gnss/shell_logic.java'), 'utf8');
const MAX = Number(/SHARE_FILES_MAX = (\d+);/.exec(JAVA)[1]);

const answers = {
	files_list: (a) => (a.dir === 'log' ? (window.__names || []).map((name) => ({ name, bytes: 100, mtime_ms: Date.UTC(2026, 11, 7, 10) })) : []),
	get_log_dir: '/x/logs',
	usable_bytes: 5000000000,
	share_files: (a) => {
		if (a.files.length > window.__max)
			throw new Error('bad_args');
		window.__shared = (window.__shared || 0) + a.files.length;
		return { shared: true };
	},
};

const h = await harness();
try {
	for (const n of [MAX, MAX + 2]) {
		const p = await h.open({ answers });
		const names = Array.from({ length: n / 2 }, (_, k) => `2026-12-07_10-${String(Math.floor(k / 60)).padStart(2, '0')}-${String(k % 60).padStart(2, '0')}`)
			.flatMap((s) => [s + '_location.csv', s + '_rx.txt']);
		await p.page.evaluate(([l, m]) => {
			window.__names = l;
			window.__max = m;
		}, [names, MAX]);
		await p.go('#/recorded');
		await p.page.waitForFunction((k) => document.querySelectorAll('.recrow').length === k, n);
		await p.page.click('#rec_selall');
		await p.page.click('#rec_selshare');
		await p.page.click('dialog[open] .brow button:text-is("CSV (as recorded)")');
		await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'share_files') || /\b100\b/.test(document.body.innerText), null, { timeout: 5000 });
		await p.page.waitForTimeout(500);
		const shared = await p.page.evaluate(() => window.__shared || 0);
		const vague = (await p.page.locator('body').innerText()).includes('Could not share. See Report a problem in the menu.');
		if (shared === n || (shared === 0 && !vague))
			console.log(`ok: ${n} files: ${shared} shared`);
		else {
			console.log(`FAIL: F4 ${n} files selected: ${shared} shared, the page says only "Could not share. See Report a problem in the menu."`);
			process.exitCode = 1;
		}
		await p.close();
	}
} finally {
	await h.close();
}
