// Final review round 11 (Opus), F6: the custom datum's parameters cannot be opened again while Custom is the datum in
// use. Dart's menu (lib/datum_settings.dart, PopupMenuButton) opened the parameters each time Custom was chosen; the
// port is a <select>, and a select sends no change event when the option already chosen is picked again, and the row
// has no other control. A mistyped shift can only be corrected by choosing Off first (the sent position jumps to
// WGS84) and then Custom again; nothing says so.
// The keyboard drives the select here (End = its last option, Custom): Playwright's selectOption sends a change event
// even for the same option, which a person's tap does not.
// Run: node test/review_final11_opus_datum_edit_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
import { ANSWERS } from './support/review_final5_opus.mjs';
import { DATUM_CHOICES, DATUM_CUSTOM, datumCustomFromFields } from '../datum-logic.js';

const check = (ok, m) => {
	console.log((ok ? 'ok: ' : 'FAIL: ') + m);
	if (!ok)
		process.exitCode = 1;
};
const custom = datumCustomFromFields(['1', '2', '3', '', '', '', ''], false, 'grs80', (en) => en).text;
const h = await harness();
try {
	for (const id of ['off', DATUM_CUSTOM]) {
		const p = await h.open({ prefs: { mock_datum: id, mock_datum_custom: custom }, answers: ANSWERS });
		await p.go('#/position_out');
		await p.page.waitForSelector('#mock_datum_menu');
		const now = await p.page.inputValue('#mock_datum_menu');
		check(now === id && DATUM_CHOICES[DATUM_CHOICES.length - 1] === DATUM_CUSTOM, `premise: the datum shown is ${now}, Custom is the last choice`);
		await p.page.focus('#mock_datum_menu');
		await p.page.keyboard.press('End');
		await p.page.waitForTimeout(400);
		const shown = () => p.page.locator('dialog[open] #datum_param_0').count();
		for (const b of await p.page.locator('#mock_datum_tile button').all())
			if ((await shown()) === 0) {
				await b.click();
				await p.page.waitForTimeout(400);
			}
		const n = await shown();
		if (id === 'off')
			check(n === 1, 'premise: choosing Custom while the datum is off opens the parameters');
		else
			check(n === 1, 'F6 the parameters can be opened again while Custom is in use (choosing it again, or a button in its row)');
		await p.close();
	}
} finally {
	await h.close();
}
