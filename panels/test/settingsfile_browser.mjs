// Settings > Settings file (WP19, WP20) through the real page over the fake Java shell: Export (private left out
// unless ticked, the file shared then deleted), Import (refused whole with reasons, confirmation, Cancel keeps
// everything, stored with the pushes), Load from a link (refused link in the dialog, a fetch failure, Cancel while
// loading, Java's settings_fetch and the page's own fetch), the device manager line; EN and JA, 412 and 1280 px.
// Run: node test/settingsfile_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
const fail = (m) => {
	console.log('FAIL: ' + m);
	process.exitCode = 1;
};
const fileOf = (settings) => JSON.stringify({ app: 'Bluetooth GNSS', kind: 'settings', version: 1, settings });
// the page's own fetch is a cross-origin request: a server without these headers is refused by the WebView
const CORS = { 'access-control-allow-origin': '*' };
const SECRET_URL = 'https://cfg.example/fleet.json?key=TOPSECRETKEY';
const answers = {
	app_info: { version: '2026.12.200' },
	file_write: (a) => ({ bytes: atob(a.b64).length }),
	share_file: () => ({ shared: true }),
	file_delete: true,
	dlog: 0,
	managed_config: {},
	set_app_lang: null,
	set_experimental: null,
	set_alarms: true,
	setLiveArgs: null,
	pick_settings_file: () => window.__pick,
	settings_fetch: () => {
		if (window.__fetch === 'not_implemented')
			throw new Error('not_implemented');
		return window.__fetch;
	},
	settings_fetch_cancel: null,
};

async function dlg(p, text) {
	await p.page.locator('dialog button', { hasText: text }).first().click();
}
async function dialogText(p) {
	await p.page.waitForSelector('dialog:not(:has(#settings_link_progress))');
	return p.page.locator('dialog').innerText();
}
async function noDialog(p) {
	await p.page.waitForFunction(() => !document.querySelector('dialog'));
}
const dlogs = async (p) => (await p.calls('dlog')).map((c) => c.args.msg).join('\n');

try {
	for (const viewport of [{ width: 412, height: 900 }, { width: 1280, height: 800 }]) {
		const p = await h.open({ viewport, hash: '#/settingsfile', answers, prefs: { ntrip_pass: 's3cret', ntrip_user: 'jane', speed_unit: 'auto' } });
		await p.page.waitForSelector('#settings_export');
		const w = await p.page.evaluate(() => document.documentElement.scrollWidth);
		if (w > viewport.width)
			fail(`${viewport.width}: the page is wider than the screen (${w})`);

		// export without, then with private settings
		for (const priv of [false, true]) {
			await p.page.click('#settings_export');
			const d = await dialogText(p);
			if (!d.includes('Include private settings'))
				fail('the export dialog has no private choice: ' + d);
			if (priv) {
				await p.page.click('#export_private');
				if (!(await dialogText(p)).includes('Anyone who gets this file'))
					fail('no warning when private settings are ticked');
			}
			await dlg(p, 'Export');
			await noDialog(p);
			await p.page.waitForFunction((n) => window.__calls.filter((c) => c.method === 'share_file').length >= n, priv ? 2 : 1); // the file stays for the chosen app (P46-F5)
		}
		const writes = await p.calls('file_write');
		const texts = writes.map((c) => Buffer.from(c.args.b64, 'base64').toString('utf8'));
		if (writes.length !== 2 || writes.some((c) => c.args.dir !== 'share_tmp' || !/^bluetooth_gnss_settings_\d{8}-\d{4}\.json$/.test(c.args.name)))
			fail('export writes: ' + JSON.stringify(writes.map((c) => [c.args.dir, c.args.name])));
		if (texts[0].includes('s3cret') || texts[0].includes('jane') || JSON.parse(texts[0]).private_included !== false)
			fail('the plain export carries private settings');
		if (!texts[1].includes('s3cret') || JSON.parse(texts[1]).app_version !== '2026.12.200')
			fail('the private export lacks the password or the version');
		const shares = await p.calls('share_file');
		if (shares.length !== 2 || shares[0].args.mime !== 'application/json')
			fail('share_file: ' + JSON.stringify(shares));
		if ((await dlogs(p)).includes('s3cret'))
			fail('the trace holds the password');

		// import: refused whole
		await p.page.evaluate((t) => { window.__pick = { text: t }; }, fileOf({ speed_unit: 'mph', reconnect_interval_secs: 7 }));
		await p.page.click('#settings_import');
		let d = await dialogText(p);
		if (!d.includes('Settings not imported') || !d.includes('reconnect_interval_secs: must be one of 5, 15, 30, 60'))
			fail('a refused file: ' + d);
		await dlg(p, 'Close');
		await noDialog(p);
		if ((await p.prefs()).speed_unit !== 'auto')
			fail('a refused file changed a setting');

		// a good file: asked, Cancel keeps all, then Import stores and pushes
		await p.page.evaluate((t) => { window.__pick = { text: t }; }, fileOf({ speed_unit: 'mph', ntrip_pass: 'new-pass', mock_lat_offset_meters: '3', alarm_link: true, exp_usb: true }));
		await p.page.click('#settings_import');
		d = await dialogText(p);
		for (const want of ['4 settings, 1 of them private', 'Speed unit: Automatic -> mph', 'Corrections (RTK / NTRIP) > Password: (private value, not shown)',
			'Test offsets > Latitude offset (meters): 0.0 -> 3', 'Listed first', '1 experimental switch in this file is not turned on'])
			if (!d.includes(want))
				fail(`the confirmation lacks "${want}": ${d}`);
		if (d.includes('new-pass'))
			fail('the confirmation shows a private value');
		const first = await p.page.locator('dialog [data-change]').first().getAttribute('data-change');
		if (first !== 'mock_lat_offset_meters')
			fail('a risky change is not listed first: ' + first);
		await dlg(p, 'Cancel');
		await noDialog(p);
		if ((await p.prefs()).speed_unit !== 'auto')
			fail('Cancel stored');
		await p.page.click('#settings_import');
		await dialogText(p);
		await dlg(p, 'Import');
		await noDialog(p);
		await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'set_alarms'));
		const pr = await p.prefs();
		if (pr.speed_unit !== 'mph' || pr.ntrip_pass !== 'new-pass' || pr.mock_lat_offset_meters !== '3' || pr.exp_usb !== undefined)
			fail('import stored: ' + JSON.stringify(pr));
		const live = await p.calls('setLiveArgs');
		if (!live.length || live[live.length - 1].args.mock_lat_offset_meters !== 3)
			fail('the running session was not told the offset (R13-B1): ' + JSON.stringify(live));
		const al = await p.calls('set_alarms');
		if (al[al.length - 1].args.alarm_link !== true)
			fail('set_alarms: ' + JSON.stringify(al));
		if ((await p.text('#notice')) !== 'Settings imported.')
			fail('no result notice');
		if ((await dlogs(p)).includes('new-pass'))
			fail('the trace holds the imported password');

		// all or nothing: Java refuses one key; the keys already stored by this import are put back (review P46)
		{
			const before = await p.prefs();
			await p.page.evaluate((t) => {
				window.__pick = { text: t };
				window.__prefsRefuse = ['speed_unit'];
			}, fileOf({ ntrip_pass: 'other-pass', mock_lon_offset_meters: '7', speed_unit: 'kmh' }));
			const n0 = (await p.calls('prefs_set')).length;
			await p.page.click('#settings_import');
			await dialogText(p);
			await dlg(p, 'Import');
			await noDialog(p);
			await p.page.waitForFunction(() => (document.getElementById('notice') || {}).textContent === 'The settings could not be stored. Nothing was changed.', null, { timeout: 5000 })
				.catch(() => fail('a refused store says nothing'));
			const after = await p.prefs();
			for (const k of ['ntrip_pass', 'mock_lon_offset_meters', 'speed_unit'])
				if (after[k] !== before[k])
					fail(`a refused import left ${k} = ${after[k]} (was ${before[k]})`);
			const sets = (await p.calls('prefs_set')).slice(n0).map((c) => c.args.key);
			if (sets.filter((k) => k === 'ntrip_pass').length < 2 && sets.filter((k) => k === 'mock_lon_offset_meters').length < 2)
				fail('premise: a key was stored before the refused one and put back: ' + JSON.stringify(sets));
			if (!(await dlogs(p)).includes('settings: storing refused (bad_pref)'))
				fail('no trace line for the refused store');
			if ((await dlogs(p)).includes('other-pass'))
				fail('the trace holds the imported password');
			await p.page.evaluate(() => { window.__prefsRefuse = []; });
		}

		// too big
		await p.page.evaluate(() => { window.__pick = { error: 'too_big' }; });
		await p.page.click('#settings_import');
		await p.page.waitForFunction(() => document.getElementById('notice') && document.getElementById('notice').textContent.includes('larger than 1 MB'));

		// link: an http link is refused in the dialog, nothing fetched
		await p.page.click('#settings_link');
		await dialogText(p);
		await p.page.fill('#settings_link_field', 'http://cfg.example/s.json');
		await dlg(p, 'Load');
		await p.page.waitForSelector('#settings_link_error');
		if ((await p.text('#settings_link_error')) !== 'Only https links are loaded.')
			fail('the http refusal');
		if ((await p.page.inputValue('#settings_link_field')) !== 'http://cfg.example/s.json')
			fail('the typed link is not kept');
		await dlg(p, 'Cancel');
		await noDialog(p);
		if ((await p.calls('settings_fetch')).length)
			fail('a refused link was fetched');

		const openLink = async (url) => {
			await p.page.click('#settings_link');
			await dialogText(p);
			await p.page.fill('#settings_link_field', url);
			await dlg(p, 'Load');
		};
		// a fetch failure is said
		await p.page.evaluate(() => { window.__fetch = { error: 'http', code: 404 }; });
		await openLink(SECRET_URL);
		await p.page.waitForFunction(() => document.getElementById('notice').textContent === 'Not loaded: the server answered 404.');
		const sf = await p.calls('settings_fetch');
		if (sf.length !== 1 || sf[0].args.url !== SECRET_URL || sf[0].args.max_bytes !== 1048576 || sf[0].args.redirects_max !== 3)
			fail('settings_fetch args: ' + JSON.stringify(sf));
		// a good file from Java's fetch
		await p.page.evaluate((t) => { window.__fetch = { text: t }; }, fileOf({ speed_unit: 'knots' }));
		await openLink(SECRET_URL);
		d = await dialogText(p);
		if (!d.includes('Speed unit: mph -> knots'))
			fail('the link confirmation: ' + d);
		await dlg(p, 'Import');
		await noDialog(p);
		await p.page.waitForFunction(() => window.__prefs.speed_unit === 'knots');
		// the page's own fetch (no settings_fetch in the shell), redirected to http: refused
		await p.page.evaluate(() => { window.__fetch = 'not_implemented'; });
		await p.page.route('https://cfg.example/**', (route) => {
			const u = route.request().url();
			if (u.includes('redir'))
				return route.fulfill({ status: 302, headers: { location: 'http://plain.example/s.json', 'access-control-allow-origin': '*' } });
			if (u.includes('big'))
				return route.fulfill({ status: 200, headers: CORS, contentType: 'application/json', body: 'x'.repeat(1048577) });
			return route.fulfill({ status: 200, headers: CORS, contentType: 'application/json', body: JSON.stringify({ app: 'Bluetooth GNSS', kind: 'settings', version: 1, settings: { speed_unit: 'kmh' } }) });
		});
		await p.page.route('http://plain.example/**', (route) => route.fulfill({ status: 200, headers: CORS, body: '{}' }));
		// a redirect to http: the browser refuses it itself (a failed fetch), or the page sees an http final address
		await openLink('https://cfg.example/redir.json');
		await p.page.waitForFunction(() => /not https|could not be reached/.test(document.getElementById('notice').textContent));
		if ((await p.prefs()).speed_unit !== 'knots')
			fail('a redirect to http stored something');
		await openLink('https://cfg.example/big.json');
		await p.page.waitForFunction(() => document.getElementById('notice').textContent.includes('larger than 1 MB'));
		await openLink('https://cfg.example/ok.json');
		d = await dialogText(p);
		if (!d.includes('Speed unit: knots -> km/h'))
			fail('the page fetch confirmation: ' + d);
		await dlg(p, 'Import');
		await noDialog(p);
		await p.page.waitForFunction(() => window.__prefs.speed_unit === 'kmh');

		// Cancel while loading: nothing changes, Java is told
		await p.page.evaluate(() => { window.__fetch = '__never__'; });
		await openLink(SECRET_URL);
		await p.page.waitForSelector('#settings_link_progress');
		await dlg(p, 'Cancel');
		await noDialog(p);
		await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'settings_fetch_cancel'));
		if ((await p.prefs()).speed_unit !== 'kmh')
			fail('Cancel changed a setting');
		const tr = await dlogs(p);
		for (const want of ['settings: link not loaded (http 404)', 'settings: link loaded (', 'from a link', 'settings: link not loaded (cancelled)', 'settings: exported'])
			if (!tr.includes(want))
				fail(`the trace lacks "${want}"`);
		for (const leak of ['TOPSECRETKEY', 'cfg.example', 'new-pass', 's3cret'])
			if (tr.includes(leak))
				fail('the trace holds ' + leak);
		// the redirect to http is refused by the browser before our route sees it: it reports the host as unknown
		const errs = p.errors.filter((e) => !e.includes('net::ERR_NAME_NOT_RESOLVED'));
		if (errs.length)
			fail('page errors: ' + errs.join(' | '));
		await p.close();
	}

	// the device manager line, in Japanese
	const j = await h.open({ hash: '#/settingsfile', prefs: { app_lang: 'ja' }, answers: { ...answers, managed_config: { reconnect: true, ntrip_host: 'fleet.example' } }, viewport: { width: 412, height: 900 } });
	await j.page.waitForSelector('#managed_set:not([hidden])');
	const mt = await j.text('#managed_set');
	if (!mt.includes('2') || mt.includes('fleet.example') || /device manager/.test(mt))
		fail('the managed line (Japanese, names not values): ' + mt);
	// the app start (app-start.js, lib/main.dart applyManagedConfig) stored the set whole, once; the page only lists it
	const ms = (await j.calls('prefs_set')).filter((c) => (c.args.key === 'reconnect' && c.args.value === true) || c.args.value === 'fleet.example');
	if (ms.length !== 2 || (await j.prefs()).reconnect !== true || (await j.prefs()).ntrip_host !== 'fleet.example')
		fail('the app start did not store the managed configuration once: ' + JSON.stringify(ms));
	const before = (await j.calls('prefs_set')).length;
	await j.go('#/');
	await j.page.waitForTimeout(100);
	await j.go('#/settingsfile');
	await j.page.waitForSelector('#managed_set:not([hidden])');
	if ((await j.calls('prefs_set')).length !== before)
		fail('the Settings file page stored a managed configuration (only the app start does)');
	await j.page.click('#settings_export');
	const jd = await dialogText(j);
	if (jd.includes('Include private settings'))
		fail('the export dialog is not in Japanese: ' + jd);
	if (j.errors.length)
		fail('page errors (ja): ' + j.errors.join(' | '));
	await j.close();
	if (!process.exitCode)
		console.log('ok: settings file export, import, link, managed configuration (EN, JA, 412 / 1280 px)');
} finally {
	await h.close();
}
