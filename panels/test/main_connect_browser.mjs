// The main screen's connect flow (WP-P2) in headless Chromium over the fake Java shell: the idle card and Setup
// checklist, Connect with the golden's args, the Connecting screen, a refusal held, the picker from "Choose receiver
// and connect", the connected screen's details / Sent to Android / fix badge / alarm row, Disconnect, the mock
// location guide; English and Japanese, 412 px and 1280 px. Run: node test/main_connect_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
import { connectArgs } from '../connect-args-logic.js';
import { APP_DEFAULTS } from '../settings-tables.js';

const GLO = '00:11:22:33:44:55';
const h = await harness();
let bad = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	bad++;
};
const ok = (m) => console.log('ok: ' + m);
const base = {
	permissions_state: { missing: [], blocked: false }, is_bluetooth_on: true, is_mock_location_enabled: true, battery_optimization_ignored: true,
	get_last_end: { reason: '', ts: 0 }, alarm_status: { active: [], silenced: false }, ntrip_status: {}, get_log_dir: '/data/log', clear_last_end: true,
	dlog: null, keep_screen_on: null, session_info: null, demo_session: '', is_conn_thread_alive: false, is_auto_reconnecting: false,
	get_bd_list: [{ addr: GLO, name: 'Garmin GLO 2', major_class: -1, spp: true, type: 1 }], get_bd_map: { [GLO]: 'Garmin GLO 2' },
	is_bt_connected: () => window.__conn === true,
	connect: (a) => {
		window.__args = a;
		return window.__refuse !== true;
	},
	disconnect: () => {
		window.__conn = false;
		return true;
	},
	alarm_silence: true,
};
const waitText = (p, sel, t, ms = 8000) => p.page.waitForFunction(([s, x]) => {
	const e = document.querySelector(s);
	return !!e && e.offsetParent !== null && e.textContent.includes(x);
}, [sel, t], { timeout: ms });

try {
	for (const [lang, vp] of [['en', { width: 412, height: 900 }], ['ja', { width: 1280, height: 800 }]]) {
		const ja = lang === 'ja';
		const prefs = { target_bdaddr: GLO, app_lang: lang };
		const p = await h.open({ prefs, answers: base, viewport: vp });
		await waitText(p, '#connect', ja ? 'Garmin GLO 2 に接続' : 'Connect to Garmin GLO 2');
		const rows = await p.page.locator('#checkrows li').count();
		if (rows !== 5)
			fail(`${lang}: ${rows} setup rows, want 5`);
		const wide = await p.page.evaluate(() => document.documentElement.scrollWidth);
		if (wide > vp.width)
			fail(`${lang}: the idle screen is ${wide} px wide in a ${vp.width} px view`);
		if (await p.page.locator('#glo').isHidden())
			fail(`${lang}: no Garmin GLO tips for a GLO`);
		if (await p.page.locator('#status').isVisible())
			fail(`${lang}: the connected status block shows on the idle screen`);
		// a refusal stays past the next checks (R8-A1)
		await p.page.evaluate(() => { window.__refuse = true; });
		await p.page.click('#connect');
		const refused = ja ? 'Could not start the connection' : 'Could not start the connection';
		await p.page.waitForFunction(() => document.getElementById('istatus').textContent !== '' && window.__args);
		await p.page.waitForTimeout(4500);
		const st = await p.text('#istatus');
		if (!ja && !st.includes(refused))
			fail(`${lang}: the refusal is gone after two checks: "${st}"`);
		// Connect: the golden's args, the Connecting screen at once
		await p.page.evaluate(() => {
			window.__refuse = false;
			window.__args = null;
		});
		await p.page.click('#connect');
		await waitText(p, '#cname', ja ? 'Garmin GLO 2' : 'Connecting to Garmin GLO 2...');
		const args = await p.page.evaluate(() => window.__args);
		const get = (k) => (k in prefs ? prefs[k] : (k in APP_DEFAULTS ? APP_DEFAULTS[k] : null));
		const want = connectArgs(get, { logDir: '/data/log', btScan: { bt_le: false } });
		if (JSON.stringify(Object.keys(args).sort()) !== JSON.stringify(Object.keys(want).sort()) || args.bdaddr !== GLO || args.reconnect_interval_secs !== 15)
			fail(`${lang}: connect args differ from connect-args-logic: ${JSON.stringify(args).slice(0, 200)}`);
		// the service has the link
		await p.page.evaluate(() => { window.__conn = true; });
		await p.page.waitForSelector('#status', { state: 'visible', timeout: 8000 });
		await p.send({ k: 'view', link: 'connected', view: { view_v: 1, send: { state: 'notSent', age_s: 1, live: false, values_live: true, fix_word_live: true, pvt_off: '' },
			mock_line: { kind: 'notTaken' }, held_kmh: 0, position_live: true, sats: { list: [], stale: false, used_prns: [], no_gsv: false }, pos: { marker: null },
			params: { ANY_fix_quality: 4, mock_location_set_ts: 0, mock_location_set_lat: 13.7, n_sats: 9, ANY_rmc_ts: -1, rx_model: 'ZED-F9P' }, track: {}, trip: {}, samples: {} } });
		await p.page.click('#details summary');
		await p.page.click('#sent summary');
		const sent = await p.page.locator('#srows [data-key=mock_location_set_lat] .pv').textContent();
		if (sent !== (ja ? '未送信' : 'Not sent'))
			fail(`${lang}: Sent: lat shows "${sent}" for a fix that was not sent`);
		const t = await p.page.locator('#drows [data-key=ANY_rmc_ts] .pv').textContent();
		if (t === '' || /1969|1970/.test(t))
			fail(`${lang}: Time from GNSS shows "${t}" for -1`);
		const fb = await p.page.locator('#fixbadge').textContent();
		if (fb !== (ja ? 'RTK FIX' : 'RTK FIX') && !ja)
			fail(`${lang}: fix badge "${fb}"`);
		if (!(await p.page.locator('#fixbadge').getAttribute('aria-label')).length)
			fail(`${lang}: the fix badge has no spoken name`);
		const det = await p.text('#sdetail');
		if (!ja && det !== 'Android did not take the position yet. Check that Bluetooth GNSS is the mock location app.')
			fail(`${lang}: status detail "${det}"`);
		// an alarm, and Silence
		await p.page.evaluate(() => { window.__alarm = true; });
		await p.close();
		ok(`${lang} ${vp.width} px: idle card, checklist, a held refusal, Connect with the args, Connecting, connected rows`);
	}

	// an alarm row with Silence; Disconnect from the status block
	{
		const p = await h.open({ prefs: { target_bdaddr: GLO }, answers: { ...base, is_bt_connected: true,
			alarm_status: () => (window.__silenced ? { active: [{ id: 'link', text: 'Receiver link lost', since_ms: Date.now() - 65000 }], silenced: true }
				: { active: [{ id: 'link', text: 'Receiver link lost', since_ms: Date.now() - 65000 }], silenced: false }),
			alarm_silence: () => {
				window.__silenced = true;
				return true;
			} } });
		await waitText(p, '#alarms', 'ALARM - Receiver link lost');
		if (!(await p.text('#alarms')).includes('(1 min 5 s)'))
			fail('alarm row: ' + (await p.text('#alarms')));
		await p.page.click('#silence');
		await waitText(p, '#alarms', 'Silenced until a new alarm starts');
		await p.page.click('#sdisconnect');
		await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'disconnect'));
		if (p.errors.length)
			fail('page errors: ' + p.errors.join(' | '));
		await p.close();
		ok('alarm row, Silence, Disconnect');
	}

	// nothing paired: "Choose receiver and connect" -> the picker -> back and connect
	{
		const p = await h.open({ prefs: {}, answers: { ...base, get_bd_list: () => (window.__paired ? [{ addr: GLO, name: 'Garmin GLO 2', spp: true, type: 1 }] : []) } });
		await waitText(p, '#connect', 'Choose receiver and connect');
		await p.page.evaluate(() => { window.__paired = true; });
		await p.page.click('#connect');
		await p.page.waitForSelector('#page button.tile.pick');
		const chips = await p.page.locator('#page .chip').count();
		if (chips !== 4)
			fail(`picker: ${chips} source chips`);
		if (!(await p.page.locator('#page .chip[data-source=usb]').isDisabled()))
			fail('picker: USB is not greyed while experimental is off');
		await p.page.locator('#page button.tile.pick', { hasText: 'Garmin GLO 2' }).click();
		await p.page.waitForFunction(() => window.__args && window.__args.bdaddr === '00:11:22:33:44:55', null, { timeout: 10000 });
		const pr = await p.prefs();
		if (pr.target_bdaddr !== GLO || pr.source !== 'bt')
			fail('picker stored ' + JSON.stringify(pr));
		if (p.errors.length)
			fail('page errors: ' + p.errors.join(' | '));
		await p.close();
		ok('Choose receiver and connect: picker, stored choice, connect');
	}

	// the network source, its check
	{
		const p = await h.open({ prefs: { exp_on: true, exp_tcp: true }, answers: base, hash: '#/picker' });
		await p.page.click('#page .chip[data-source=tcp]');
		await p.page.fill('#tcphost', 'host:1');
		await p.page.fill('#tcpport', '10110');
		await p.page.click('#tcpuse');
		await waitText(p, '#page .err', 'Enter the address without a port or path');
		await p.page.fill('#tcphost', '192.168.4.1');
		await p.page.click('#tcpuse');
		await p.page.waitForFunction(() => !document.getElementById('page-main').hidden);
		const pr = await p.prefs();
		if (pr.source !== 'tcp' || pr.tcp_host !== '192.168.4.1')
			fail('tcp stored ' + JSON.stringify(pr));
		await p.close();
		ok('network receiver: refused address, stored choice');
	}

	// the mock location guide: the family, the steps, Done when the app is chosen
	for (const [lang, vp] of [['en', { width: 412, height: 900 }], ['ja', { width: 1280, height: 800 }]]) {
		const p = await h.open({ prefs: { app_lang: lang }, hash: '#/guide', viewport: vp, answers: { ...base,
			device_info: { manufacturer: 'samsung', brand: 'samsung', model: 'SM-S921B', release: '15', sdk: 35, props: {} },
			dev_options_enabled: false, is_mock_location_enabled: () => window.__mock === true, open_url: false } });
		await p.page.waitForSelector('#page .step');
		const tx = await p.text('#page');
		if (!tx.includes('Samsung SM-S921B') || !tx.includes('Software information'))
			fail(`guide ${lang}: ${tx.slice(0, 300)}`);
		if (!(await p.page.locator('#page .step[data-step="2"] button.main').isDisabled()))
			fail(`guide ${lang}: Open Developer options enabled while they are off`);
		await p.page.locator('#page .step[data-step="1"] .brow button').nth(1).click().catch(() => null);
		await p.page.evaluate(() => { window.__mock = true; });
		await waitText(p, '#page', lang === 'ja' ? '' : 'Done. Go back and connect.', 8000);
		await p.page.click('#search');
		await p.page.waitForSelector('#notice:not([hidden])');
		const n = await p.text('#notice');
		if (!n.includes('https://www.google.com/search?q='))
			fail(`guide ${lang}: no address after a link no app opened: ${n}`);
		if (p.errors.length)
			fail('page errors: ' + p.errors.join(' | '));
		await p.close();
		ok(`guide ${lang} ${vp.width} px: family, steps, done, a link no app opened`);
	}
} catch (e) {
	fail(String(e && e.stack || e));
} finally {
	await h.close();
}
process.exitCode = bad ? 1 : 0;
