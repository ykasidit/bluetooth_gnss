// Review p46 (sonnet) F5: the page deletes the file it shares as soon as share_file answers. Java answers
// {shared:true} when the chooser was SHOWN (docs/web_pages.md: "Android does not say what was picked"); the person then
// picks an app, which opens the content:// address of the file seconds later. The pages' `finally` blocks delete
// share_tmp at once (settings-transfer.js exportSettings, log.js sendFile, recorded.js share / rinex, rxdata.js
// share, track-files.js clearShareTmp), so the chosen app finds no file. The Dart pages deleted after share_plus
// answered, i.e. after the person's choice. Expected: a shared file lives until the next page open / app start.
// Run: node test/review_p46_sonnet_share_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
let failed = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	failed++;
	process.exitCode = 1;
};
try {
	// Settings > Settings file > Export settings
	const p = await h.open({ hash: '#/settingsfile', answers: {
		app_info: { version: '1', build: 1 }, file_write: { bytes: 10 }, share_file: { shared: true }, file_delete: true, managed_config: null, dlog: null,
	} });
	await p.page.waitForSelector('#settings_export');
	await p.page.click('#settings_export');
	await p.page.waitForSelector('dialog button.main');
	await p.page.click('dialog button.main'); // Export
	await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'share_file'));
	await new Promise((r) => setTimeout(r, 1500)); // the person is still choosing an app in the chooser
	const calls = await p.calls();
	const shared = calls.find((c) => c.method === 'share_file');
	const gone = calls.filter((c) => c.method === 'file_delete' && shared && c.args.name === shared.args.name);
	if (gone.length)
		fail('the exported file was deleted right after the chooser was shown (before any app opened it): file_delete ' + JSON.stringify(gone[0].args));
	await p.close();
} finally {
	await h.close();
}
if (!failed)
	console.log('ok');
