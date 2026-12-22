// Final review round 13 (Opus), F2: in Japanese the Settings row and page "Recording" are called "記録中" ("recording
// is running"), the recording card's state word, because both use the one key "Recording" of strings-ja.js. With
// recording off the row reads "記録中 ... : オフ". Every text that sends the person there says "設定 > 記録".
// Run: node test/review_final13_opus_ja_recording_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const fail = (m) => {
	console.log('FAIL: ' + m);
	process.exitCode = 1;
};
const h = await harness();
try {
	const p = await h.open({ prefs: { app_lang: 'ja', log_bt_rx: false }, viewport: { width: 360, height: 640 }, lang: 'ja-JP', hash: '#/settings',
		answers: { dlog: null, managed_config: {}, get_bd_map: {}, geoid_info: null } });
	await p.page.waitForSelector('#go_recording');
	const row = (await p.text('#go_recording')).replace(/\s+/g, ' ');
	if (!row.includes('オフ'))
		fail('premise: the row says recording is off: ' + row);
	else if (row.includes('記録中'))
		fail(`Settings says "recording is running" while recording is off: ${row}`);
	else
		console.log('ok: the row names the settings, not a running recording');
	await p.page.click('#go_recording');
	await p.page.waitForFunction(() => location.hash.includes('recording'));
	await p.page.waitForTimeout(400);
	const page = await p.text('#page');
	if (/(^|\n)記録中(\n|$)/.test(page))
		fail('the recording settings page is titled "記録中" while recording is off');
	else
		console.log('ok: the recording settings page is not titled as a running recording');
	await p.close();
} finally {
	await h.close();
}
