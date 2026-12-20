// Settings > Sent to Android: datum and geoid model (WP18) through the real page over the fake Java shell: a datum is
// stored only after its confirmation and the running session is told (setLiveArgs); custom parameters are checked as
// Java checks them; the geoid model's import refusals, import, remove; EN and JA, 412 and 1280 px.
// Run: node test/position_out_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
const fail = (m) => {
	console.log('FAIL: ' + m);
	process.exitCode = 1;
};
const GRID = { rows: 721, cols: 1440, dlat: 0.25, dlon: 0.25, global: true };
const answers = {
	setLiveArgs: null,
	dlog: 0,
	geoid_info: () => (window.__geoid === undefined ? null : window.__geoid),
	pick_geoid_file: () => window.__pick,
	geoid_remove: () => {
		window.__geoid = null;
		return true;
	},
};
const dlg = (p, text) => p.page.locator('dialog button', { hasText: text }).first().click();
const noDialog = (p) => p.page.waitForFunction(() => !document.querySelector('dialog'));

try {
	for (const viewport of [{ width: 412, height: 900 }, { width: 1280, height: 800 }]) {
		const p = await h.open({ viewport, hash: '#/position_out', answers });
		await p.page.waitForSelector('#mock_datum_menu');
		await p.page.waitForFunction(() => document.getElementById('geoid_info') && document.getElementById('geoid_info').textContent === 'No geoid model imported.');
		if ((await p.page.evaluate(() => document.documentElement.scrollWidth)) > viewport.width)
			fail(`${viewport.width}: wider than the screen`);
		if (!(await p.text('#mock_datum_tile')).includes('Off: WGS84 as received'))
			fail('the datum row: ' + await p.text('#mock_datum_tile'));

		// a preset: Cancel keeps off, Transform stores and tells the session
		await p.page.selectOption('#mock_datum_menu', 'etrf2020');
		await p.page.waitForSelector('dialog');
		if (!(await p.text('dialog')).includes('Transform positions to ETRF2020?'))
			fail('no confirmation: ' + await p.text('dialog'));
		await dlg(p, 'Cancel');
		await noDialog(p);
		await p.page.waitForFunction(() => document.getElementById('mock_datum_menu').value === 'off');
		if ((await p.prefs()).mock_datum !== undefined)
			fail('a cancelled datum was stored');
		await p.page.selectOption('#mock_datum_menu', 'etrf2020');
		await p.page.waitForSelector('dialog');
		await dlg(p, 'Transform');
		await noDialog(p);
		await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'setLiveArgs' && c.args.mock_datum === 'etrf2020'));
		if ((await p.prefs()).mock_datum !== 'etrf2020')
			fail('the datum was not stored');
		await p.page.waitForFunction(() => document.getElementById('mock_datum_tile').innerText.includes('EUREF Technical Note 1'));

		// custom parameters: a bad number names its field; a good set is stored with its text
		await p.page.selectOption('#mock_datum_menu', 'custom');
		await p.page.waitForSelector('#datum_param_0');
		await p.page.fill('#datum_param_1', 'x');
		await dlg(p, 'Use');
		await p.page.waitForSelector('#datum_error');
		if ((await p.text('#datum_error')) !== 'Y shift (m): a number, for example -446.448')
			fail('the field error: ' + await p.text('#datum_error'));
		if ((await p.page.inputValue('#datum_param_1')) !== 'x')
			fail('the typed values are not kept');
		await p.page.fill('#datum_param_1', '125.157');
		await p.page.fill('#datum_param_0', '-446.448');
		await p.page.selectOption('#datum_ellipsoid', 'airy');
		await dlg(p, 'Use');
		await p.page.waitForFunction(() => document.querySelector('dialog') && document.querySelector('dialog').innerText.includes('Transform positions to'));
		await dlg(p, 'Transform');
		await noDialog(p);
		await p.page.waitForFunction(() => window.__prefs.mock_datum === 'custom');
		const pr = await p.prefs();
		if (pr.mock_datum_custom !== '-446.448,125.157,0.0,0.0,0.0,0.0,0.0,pv,airy')
			fail('the custom text: ' + pr.mock_datum_custom);
		await p.page.waitForSelector('#mock_datum_custom_text');

		// geoid: a refused file is said, an imported one shown, Remove asks
		await p.page.evaluate(() => { window.__pick = { error: 'not a GTX header' }; });
		await p.page.click('#geoid_import');
		await p.page.waitForFunction(() => document.getElementById('notice') && document.getElementById('notice').textContent.includes('not a GTX geoid grid'));
		await p.page.evaluate((g) => {
			window.__pick = g;
			window.__geoid = g;
		}, GRID);
		const lives = (await p.calls('setLiveArgs')).length;
		await p.page.click('#geoid_import');
		await p.page.waitForFunction(() => document.getElementById('notice').textContent.startsWith('Geoid model imported: 721 x 1440 points'));
		await p.page.waitForSelector('#geoid_remove');
		if ((await p.calls('setLiveArgs')).length <= lives)
			fail('the session was not told about the new model');
		if (!(await p.text('#geoid_tile')).includes('Used when Altitude sent is set to the geoid model.'))
			fail('the geoid hint');
		await p.page.click('#geoid_remove');
		await p.page.waitForSelector('dialog');
		await dlg(p, 'Remove');
		await noDialog(p);
		await p.page.waitForFunction(() => document.getElementById('geoid_info').textContent === 'No geoid model imported.');
		if (!(await p.calls('geoid_remove')).length)
			fail('geoid_remove not called');
		const tr = (await p.calls('dlog')).map((c) => c.args.msg).join('\n');
		if (tr.includes('446'))
			fail('the trace holds the typed parameters');
		if (p.errors.length)
			fail('page errors: ' + p.errors.join(' | '));
		await p.close();
	}

	const j = await h.open({ hash: '#/position_out', prefs: { app_lang: 'ja', mock_datum: 'osgb36', mock_alt_ref: 'geoid_model' }, answers });
	await j.page.waitForSelector('#mock_datum_tile');
	const t = await j.text('#page');
	if (t.includes('Datum of the position sent') || t.includes('Geoid model') || !t.includes('OSGB36'))
		fail('the page is not in Japanese: ' + t.slice(0, 200));
	if (j.errors.length)
		fail('page errors (ja): ' + j.errors.join(' | '));
	await j.close();
	if (!process.exitCode)
		console.log('ok: datum and geoid model (EN, JA, 412 / 1280 px)');
} finally {
	await h.close();
}
