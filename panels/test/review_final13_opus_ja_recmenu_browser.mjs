// Final review round 13 (Opus), F3: Japanese, Recorded files, More on the file being recorded: the dialog's line is
// "、記録中", a sentence that starts with a comma. pages/recorded.js takes the list's ", recording now" and strips the
// English ", " only; the Japanese text starts with "、".
// Run: node test/review_final13_opus_ja_recmenu_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const NAME = '2026-12-22_10-00-00_location.csv';
const fail = (m) => {
	console.log('FAIL: ' + m);
	process.exitCode = 1;
};
const h = await harness();
try {
	const p = await h.open({ prefs: { app_lang: 'ja' }, viewport: { width: 360, height: 640 }, lang: 'ja-JP', hash: '#/recorded',
		answers: { dlog: null, managed_config: {}, files_list: [{ name: NAME, bytes: 52311, mtime_ms: 1766370000000 }], get_log_dir: '/data/log', usable_bytes: 5e9,
			session_info: { reconnect_secs: 15, recording: true, rec_paused: false, rec_files: [NAME] } } });
	await p.page.waitForFunction(() => document.querySelector('.recrow')?.textContent.includes('記録中'));
	await p.page.click('.recrow button');
	await p.page.waitForSelector('dialog .dbody p');
	const line = (await p.text('dialog .dbody p')).trim();
	if (!line.includes('記録中'))
		fail('premise: the menu says the file is being recorded: ' + line);
	else if (/^[、,]/.test(line))
		fail(`the menu's line starts with a comma: "${line}"`);
	else
		console.log('ok: the menu says ' + line);
	await p.close();
} finally {
	await h.close();
}
