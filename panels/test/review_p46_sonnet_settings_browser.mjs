// Review p46 (sonnet): Settings page findings against lib/settings_screen.dart / lib/connection_reach.dart.
// F3: DEMO track > Change while the receiver is the DEMO: the Dart page refreshes connectSelectedDevice (the Receiver
//     row at the top); the web page reads the summary once, at mount, so the row keeps the old file name.
// F4: a test offset typed wrong shows its error; Clear stores 0.0 and the field shows it, but the error text stays
//     (Dart rebuilt the field: no error).
// Run: node test/review_p46_sonnet_settings_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
let failed = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	failed++;
	process.exitCode = 1;
};
const rowText = (p) => p.page.locator('#page [data-key="source"] .rs').innerText();
try {
	const p = await h.open({ hash: '#/settings', prefs: { source: 'demo', demo_uri: 'content://x/1', demo_name: 'oldtrack.nmea' }, answers: { get_bd_map: {}, dlog: null } });
	await p.page.waitForFunction(() => /oldtrack\.nmea/.test(document.querySelector('#page [data-key="source"] .rs')?.textContent || ''));
	await p.page.click('#page [data-key="demo_uri"] button:not(.info)');
	await p.page.waitForSelector('dialog input[type=radio]');
	await p.page.locator('dialog input[type=radio]').first().check(); // the bundled track
	await p.page.click('dialog button.main');
	await p.page.waitForFunction(() => window.__prefs.demo_uri === '');
	await new Promise((r) => setTimeout(r, 600));
	const t = await rowText(p);
	if (/oldtrack\.nmea/.test(t))
		fail('the Receiver row still names the replaced DEMO file after Change > bundled: ' + JSON.stringify(t));
	await p.close();
	// F4
	{
		const p = await h.open({ hash: '#/settings', answers: { get_bd_map: {}, dlog: null, setLiveArgs: 0 } });
		await p.page.waitForSelector('#page details.fold summary');
		await p.page.evaluate(() => document.querySelectorAll('#page details.fold').forEach((d) => { d.open = true; }));
		const sel = '#page [data-key="mock_lat_offset_meters"]';
		await p.page.fill(sel + ' input', 'abc');
		await p.page.dispatchEvent(sel + ' input', 'change');
		await p.page.waitForFunction((s) => !document.querySelector(s + ' .err').hidden && document.querySelector(s + ' .err').textContent !== '', sel);
		await p.page.click(sel + ' button');
		await p.page.waitForFunction(() => window.__prefs.mock_lat_offset_meters === '0.0');
		await new Promise((r) => setTimeout(r, 400));
		const v = await p.page.inputValue(sel + ' input');
		const e = await p.page.evaluate((s) => { const x = document.querySelector(s + ' .err'); return x.hidden ? '' : x.textContent; }, sel);
		if (v !== '0.0')
			fail('Clear did not show 0.0: ' + v);
		else if (e !== '')
			fail('Clear: the field shows 0.0 but still carries the error text ' + JSON.stringify(e));
		await p.close();
	}
} finally {
	await h.close();
}
if (!failed)
	console.log('ok');
