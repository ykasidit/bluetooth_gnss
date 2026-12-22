// Final review round 7 (reviewer Opus) O1: a settings file that also changes the language is stored, but the running
// session is not told. The stored language redraws the page (nav.js onLang), which ends the page's signal in the middle
// of settings-transfer.js storeSettings; every push after it (setLiveArgs, set_alarms) is skipped and "Settings
// imported." is never said. The file turns "Send positions to Android" off: Settings says off, the session still sends.
// Run: node test/review_final7_opus_import_lang_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, review } from './support/review_final5_opus.mjs';

const file = (settings) => ({ text: JSON.stringify({ app: 'Bluetooth GNSS', kind: 'settings', version: 1, settings }) });

await review(async ({ h, check }) => {
	for (const [name, extra] of [['same language (premise)', {}], ['the file changes the language', { app_lang: 'ja' }]]) {
		const p = await h.open({ answers: { ...ANSWERS, pick_settings_file: file({ ...extra, alarm_link: true, mock_send: false }) }, viewport: PHONE, hash: '#/settingsfile' });
		await p.page.click('#settings_import');
		await p.page.click('dialog button.main');
		await p.page.waitForFunction(() => window.__prefs.mock_send === false && window.__prefs.alarm_link === true);
		await p.page.waitForTimeout(1500);
		const live = await p.calls('setLiveArgs');
		check(live.length > 0 && live[live.length - 1].args.mock_send === false, `${name}: the service is told that sending is off (setLiveArgs calls: ${live.length})`);
		check((await p.calls('set_alarms')).length > 0, `${name}: the service is told the alarms (set_alarms)`);
		const note = await p.page.evaluate(() => document.getElementById('notice')?.textContent || '');
		check(note !== '', `${name}: the person is told the settings were imported: "${note}"`);
		await p.close();
	}
});
