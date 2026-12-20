// Settings > Output to other apps (WP6, WP17) and its Output status page through the real page over the fake Java
// shell: rows shown only when their switch is on, the checks that refuse a port or host, the experimental gate, the
// NTRIP server's missing list, the sentence switches, and the status poll (one call at a time, none after the page
// went); EN and JA, 412 and 1280 px. Run: node test/outputs_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
const fail = (m) => {
	console.log('FAIL: ' + m);
	process.exitCode = 1;
};
const EXP_ON = { exp_on: true, exp_ntrip_server: true, exp_out_udp_bt: true };
const answers = {
	nmea_out_status: () => window.__status || {},
};
const has = (p, sel) => p.page.locator(sel).count();
const visible = async (p, sel) => (await has(p, sel)) > 0 && p.page.locator(sel).first().isVisible();

try {
	for (const viewport of [{ width: 412, height: 900 }, { width: 1280, height: 800 }]) {
		const p = await h.open({ viewport, hash: '#/outputs', answers });
		await p.page.waitForSelector('[data-key="nmea_out_server"]');
		if ((await p.page.evaluate(() => document.documentElement.scrollWidth)) > viewport.width)
			fail(`${viewport.width}: wider than the screen`);
		if (await has(p, '[data-key="nmea_out_lan"]'))
			fail('the network switch shows while the server is off');
		if (await has(p, '#nmea_out_sentences'))
			fail('Sentences to send shows while every output is off');
		for (const id of ['exp_ntrip_server_off', 'exp_out_udp_bt_off'])
			if (!(await visible(p, '#' + id)))
				fail('no experimental hint ' + id);
		for (const k of ['ntrip_srv_on', 'caster_on', 'udp_out_on', 'bt_out_on'])
			if (!(await p.page.locator(`[data-key="${k}"] input`).isDisabled()))
				fail(k + ' is usable while its experimental feature is off');

		// the server: port and the network switch, which stays a second explicit switch
		await p.page.click('[data-key="nmea_out_server"] input');
		await p.page.waitForSelector('[data-key="nmea_out_lan"]');
		if ((await p.prefs()).nmea_out_lan === true)
			fail('the network switch turned on with the server');
		if (!(await p.text('[data-key="nmea_out_lan"]')).includes('There is no password.'))
			fail('no LAN warning');
		await p.page.fill('[data-key="nmea_out_port"] input', '80');
		await p.page.press('[data-key="nmea_out_port"] input', 'Enter');
		await p.page.waitForSelector('[data-key="nmea_out_port"] .err:not([hidden])');
		if ((await p.text('[data-key="nmea_out_port"] .err')) !== 'A port from 1024 to 65535')
			fail('the port refusal');
		if ((await p.prefs()).nmea_out_port !== undefined)
			fail('a refused port was stored');
		await p.page.fill('[data-key="nmea_out_port"] input', ' 20175 ');
		await p.page.press('[data-key="nmea_out_port"] input', 'Enter');
		await p.page.waitForFunction(() => window.__prefs.nmea_out_port === ' 20175 ');

		// the client: no host = said; a URL refused; a host takes the line away
		await p.page.click('[data-key="nmea_out_client"] input');
		await p.page.waitForSelector('#nmea_out_client_nohost');
		if (!(await visible(p, '#nmea_out_client_nohost')))
			fail('no "no host" line');
		await p.page.fill('[data-key="nmea_out_client_host"] input', 'http://x');
		await p.page.press('[data-key="nmea_out_client_host"] input', 'Enter');
		await p.page.waitForSelector('[data-key="nmea_out_client_host"] .err:not([hidden])');
		await p.page.fill('[data-key="nmea_out_client_host"] input', '192.168.1.20');
		await p.page.press('[data-key="nmea_out_client_host"] input', 'Enter');
		await p.page.waitForFunction(() => window.__prefs.nmea_out_client_host === '192.168.1.20');
		await p.page.waitForFunction(() => document.getElementById('nmea_out_client_nohost').hidden);

		// sentences: all off = said
		await p.page.click('#nmea_out_sentences summary');
		for (const k of ['gga', 'rmc', 'vtg', 'gsa', 'gsv', 'gll', 'other']) {
			await p.page.click(`[data-key="nmea_out_s_${k}"] input`);
			await p.page.waitForFunction((x) => window.__prefs[`nmea_out_s_${x}`] === false, k);
		}
		await p.page.waitForSelector('#nmea_out_no_sentence');
		if (!(await p.page.locator('#nmea_out_sentences').evaluate((d) => d.open)))
			fail('the sentence list folded on its own while ticking');
		if (p.errors.length)
			fail('page errors: ' + p.errors.join(' | '));
		await p.close();

		// the experimental outputs once their switches are on
		const e = await h.open({ viewport, hash: '#/outputs', answers, prefs: { ...EXP_ON, ntrip_srv_on: true, caster_on: true } });
		await e.page.waitForSelector('[data-key="ntrip_srv_host"]');
		if (await has(e, '#exp_ntrip_server_off'))
			fail('the hint shows with the feature on');
		for (const k of ['ntrip_srv_on', 'caster_on', 'udp_out_on', 'bt_out_on'])
			if (await e.page.locator(`[data-key="${k}"] input`).isDisabled())
				fail(k + ' disabled with its feature on');
		if (!(await visible(e, '#ntrip_srv_missing')) || !(await e.text('#ntrip_srv_missing')).includes('caster host, mountpoint, password'))
			fail('the missing list: ' + await e.text('#ntrip_srv_missing'));
		if ((await e.page.locator('[data-key="ntrip_srv_pass"] input').getAttribute('type')) !== 'password')
			fail('the password is shown');
		if (!(await has(e, '[data-key="caster_lan"]')))
			fail('no caster LAN switch');
		for (const [k, v] of [['ntrip_srv_host', 'caster.example'], ['ntrip_srv_mount', 'BASE1'], ['ntrip_srv_pass', 'p'], ['ntrip_srv_user', 'u']]) {
			await e.page.fill(`[data-key="${k}"] input`, v);
			await e.page.press(`[data-key="${k}"] input`, 'Enter');
			await e.page.waitForFunction(([kk, vv]) => window.__prefs[kk] === vv, [k, v]);
		}
		await e.page.waitForFunction(() => document.getElementById('ntrip_srv_missing').hidden);
		await e.page.selectOption('[data-key="ntrip_srv_version"] select', { index: 1 });
		await e.page.waitForFunction(() => window.__prefs.ntrip_srv_version === '1');
		await e.page.waitForFunction(() => !document.querySelector('[data-key="ntrip_srv_user"]'));
		if (e.errors.length)
			fail('page errors (exp): ' + e.errors.join(' | '));
		await e.close();
	}

	// the Output status page: rows and extras, one poll at a time, none after leaving
	const s = await h.open({ hash: '#/outputs/status', answers });
	await s.page.evaluate(() => {
		window.__status = { server: 'listening', port: 10110, lan: false, clients: 1, client: 'off', sentences: 50, dropped_bytes: 0,
			extras: { satellites: 12, hdop: '0.8', diffStatus: '4', mockProvider: 'BluetoothGNSS' }, extra: { udp: 'exp_off' } };
	});
	await s.page.waitForFunction(() => document.getElementById('output_status_rows').innerText.includes('Listening on port 10110 (this device only)'));
	const st = await s.text('#output_status_rows');
	for (const want of ['BluetoothGNSS', 'diffStatus', 'Experimental feature turned off - not started', 'Location extras of the last position'])
		if (!st.includes(want))
			fail(`the status page lacks "${want}"`);
	await s.page.evaluate(() => { window.__status = { server: 'listening', port: 10110, clients: 3, client: 'off' }; });
	await s.page.waitForFunction(() => document.getElementById('output_status_rows').innerText.includes('Extras'), null, { timeout: 6000 });
	const n = (await s.calls('nmea_out_status')).length;
	if (n < 2)
		fail('no second poll');
	await s.go('#/main');
	await s.page.waitForTimeout(4500);
	if ((await s.calls('nmea_out_status')).length > n + 1)
		fail('polls go on after the page went');
	if (s.errors.length)
		fail('page errors (status): ' + s.errors.join(' | '));
	await s.close();

	// Japanese
	const j = await h.open({ viewport: { width: 412, height: 900 }, hash: '#/outputs', prefs: { app_lang: 'ja' }, answers });
	await j.page.waitForSelector('[data-key="nmea_out_server"]');
	const title = await j.text('#page h1');
	if (title === 'Output to other apps' || !(await j.text('[data-key="nmea_out_server"]')).length)
		fail('the page is not in Japanese: ' + title);
	if ((await j.text('#page')).includes('NMEA TCP server\n'))
		fail('an English row title in Japanese');
	if (j.errors.length)
		fail('page errors (ja): ' + j.errors.join(' | '));
	await j.close();
	if (!process.exitCode)
		console.log('ok: outputs and output status (EN, JA, 412 / 1280 px)');
} finally {
	await h.close();
}
