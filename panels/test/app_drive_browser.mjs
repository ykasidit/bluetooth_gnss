// One drive through the whole web screen (batray_merge phase 4 integration), over the fake Java shell: first run with
// a permission missing -> the Setup checklist -> granted -> "Choose receiver and connect" -> the picker -> Connect ->
// the connected screen with a view state and engine events (status, corrections line, recording card, trip, u-blox
// card) -> every menu page opened and left (and every link row of Settings) -> a setting changed -> Disconnect. In
// English and Japanese, at 412 and 1280 px: no page error, no console error, nothing wider than the screen, no page
// that "could not be opened". Run: node test/app_drive_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const GLO = '00:11:22:33:44:55';
let bad = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	bad++;
};
const answers = {
	permissions_state: () => ({ missing: window.__granted ? [] : ['android.permission.BLUETOOTH_CONNECT'], blocked: false }),
	request_permissions: () => {
		window.__granted = true;
		return true;
	},
	is_bluetooth_on: true, is_mock_location_enabled: true, battery_optimization_ignored: true, dev_options_enabled: true,
	get_last_end: { reason: '', ts: 0 }, clear_last_end: true, alarm_status: { active: [], silenced: false },
	ntrip_status: () => (window.__conn ? { session_on: false } : {}), is_ntrip_connected: false, get_ntrip_cb_count: 0,
	get_log_dir: '/data/log', dlog: null, keep_screen_on: null, demo_session: '', is_conn_thread_alive: false, is_auto_reconnecting: false,
	session_info: () => (window.__conn ? { reconnect_secs: 15 } : null),
	get_bd_list: () => (window.__paired ? [{ addr: '00:11:22:33:44:55', name: 'Garmin GLO 2', major_class: -1, spp: true, type: 1 }] : []),
	get_bd_map: () => (window.__paired ? { '00:11:22:33:44:55': 'Garmin GLO 2' } : {}),
	view_clear_trip: () => { window.__tripCleared = true; return null; },
	is_bt_connected: () => window.__conn === true,
	connect: (a) => {
		window.__args = a;
		window.__conn = true;
		return true;
	},
	disconnect: () => {
		window.__conn = false;
		return true;
	},
	files_list: [], usable_bytes: 5000000000, app_info: { version: '2026.12.201', build: '202612201' }, open_url: true,
	managed_config: {}, geoid_info: null, list_launchable_apps: [], usb_devices: [], list_serial_ports: [], rx_tap_open: true,
	rx_tap_poll: { reads: [], dropped: 0 }, rx_tap_close: true, nmea_out_status: {}, view_track: { rows: [] }, view_samples: { rows: [] },
	compass_declination: null, settings_args: true, setLiveArgs: true, set_alarms: true, set_experimental: true, set_app_lang: true,
	file_read: () => {
		throw new Error('not_found');
	},
	is_mock_location_app: true, mock_location_app_set: true,
};

const VIEW = {
	view_v: 1, send: { state: 'sending', age_s: 0.4, live: true, values_live: true, fix_word_live: true, pvt_off: '' },
	mock_line: { kind: 'sent', ago_s: 0.4 }, held_kmh: 0, position_live: true,
	sats: { list: [{ sys: 'GP', prn: 5, el: 40, az: 120, cn0: 42, used: true }], stale: false, used_prns: [], no_gsv: false },
	pos: { marker: [13.7, 100.5] }, params: { lat: 13.7, lon: 100.5, ANY_fix_quality: 4, n_sats: 9, mock_location_set_accuracy: 0.02, speed_kmh: 12.3,
		ANY_alt: 4.5, ANY_rmc_ts: Date.UTC(2026, 11, 20, 1, 2, 3), rx_model: 'ZED-F9P', rx_protver: '27.31' },
	track: {}, trip: { distance_m: 2500, session_ms: 65000, moving_ms: 60000, avg_moving_speed: 10, max_speed: 20, ascent_m: 12, descent_m: 3 }, samples: {},
};

const noisy = (e) => /net::|Failed to load resource|ERR_NAME_NOT_RESOLVED|ERR_CONNECTION|WebGL|GPU stall/.test(e);

async function checkScreen(p, where, width) {
	const errs = p.errors.filter((e) => !noisy(e));
	if (errs.length)
		fail(`${where}: errors: ${errs.join(' | ').slice(0, 400)}`);
	p.errors.length = 0;
	const wide = await p.page.evaluate(() => document.documentElement.scrollWidth);
	if (wide > width + 1)
		fail(`${where}: ${wide} px wide in a ${width} px view`);
	const junk = await p.page.evaluate(() => /(^|\s)(null|undefined|NaN|\[object Object\])(\s|$)/m.exec(document.body.innerText));
	if (junk)
		fail(`${where}: the screen shows "${junk[2]}"`);
	const off = await p.page.locator('#page p.err', { hasText: /could not be opened|開けません/ }).count();
	if (off)
		fail(`${where}: the page could not be opened`);
}

async function openPage(p, id) {
	if (await p.page.isVisible('#menubtn')) // a wide screen has the menu beside the page
		await p.page.click('#menubtn');
	await p.page.click(`#menu a[data-page="${id}"]`);
	await p.page.waitForFunction((x) => location.hash.startsWith('#/' + x) && !document.getElementById('page').hidden, id, { timeout: 8000 });
	await p.page.waitForTimeout(350);
}

async function back(p) {
	await p.page.click('#page .pagebar .back');
	await p.page.waitForFunction(() => !document.getElementById('page-main').hidden, null, { timeout: 8000 });
}

const h = await harness();
const t0 = Date.now();
try {
	for (const [lang, width] of [['en', 412], ['ja', 1280], ['ja', 412], ['en', 1280]]) {
		const ja = lang === 'ja';
		const where = `${lang} ${width}`;
		const p = await h.open({ prefs: { app_lang: lang }, answers, viewport: { width, height: 900 }, lang: ja ? 'ja-JP' : 'en-US' });
		// first run: a permission is missing -> the checklist says so
		await p.page.waitForSelector('#checkrows li', { timeout: 8000 });
		const rows = await p.text('#checkrows');
		if (!rows.includes(ja ? '付近のデバイス' : 'Nearby devices'))
			fail(`${where}: the checklist does not name the missing permission: ${rows.slice(0, 200)}`);
		await checkScreen(p, `${where} checklist`, width);
		// granted, nothing paired: Choose receiver and connect -> picker -> the receiver -> Connect
		await p.page.evaluate(() => {
			window.__granted = true;
			window.__paired = false;
		});
		await p.page.waitForFunction((x) => document.getElementById('connect').textContent.includes(x), ja ? '受信機を選んで接続' : 'Choose receiver and connect', { timeout: 10000 });
		await p.page.evaluate(() => { window.__paired = true; });
		await p.page.click('#connect');
		await p.page.waitForSelector('#page button.tile.pick', { timeout: 8000 });
		await checkScreen(p, `${where} picker`, width);
		await p.page.locator('#page button.tile.pick', { hasText: 'Garmin GLO 2' }).click();
		await p.page.waitForFunction(() => window.__args && window.__args.bdaddr === '00:11:22:33:44:55', null, { timeout: 10000 });
		// connected: the view state and engine events
		await p.page.waitForSelector('#status', { state: 'visible', timeout: 10000 });
		await p.send({ k: 'view', link: 'connected', view: VIEW });
		await p.event('engine', { lat: 13.7, lon: 100.5, rx_model: 'ZED-F9P', rx_fw: 'HPG 1.32', rx_protver: '27.31', mock_location_set_ts: Date.now() });
		await p.page.waitForTimeout(600);
		const head = await p.text('#headline');
		if (head !== (ja ? '位置情報をアプリに送信中' : 'Sending location to your apps') && !(ja && /[^\x20-\x7e]/.test(head)))
			fail(`${where}: headline "${head}"`);
		if (ja && /[A-Za-z]{4}/.test(await p.text('#hpos') + await p.text('#hsky') + await p.text('#htrip')))
			fail(`${where}: section headings not in Japanese`);
		const trip = await p.text('#triprows');
		if (!trip.includes('2.50 km') || !trip.includes('01:05'))
			fail(`${where}: trip rows: ${trip}`);
		// the trip figures start again (lib/trip_view.dart's restart button)
		await p.page.click('#tripreset');
		await p.page.waitForFunction(() => window.__tripCleared === true, null, { timeout: 3000 }).catch(() => fail(`${where}: the Trip section's Reset asked nothing`));
		if (!(await p.page.locator('#reccard').innerText()).trim())
			fail(`${where}: no recording card on the connected screen`);
		const order = await p.page.evaluate(() => ['glancesec', 'reccard', 'position', 'tripsec', 'corrections', 'ubloxcard', 'details']
			.map((id) => document.getElementById(id)).every((e, i, a) => i === 0 || (a[i - 1].compareDocumentPosition(e) & Node.DOCUMENT_POSITION_FOLLOWING)));
		if (!order)
			fail(`${where}: the connected sections are not in the Dart screen's order`);
		await checkScreen(p, `${where} connected`, width);
		// every page of the menu, opened and left
		const ids = await p.page.$$eval('#menu a[data-page]', (l) => l.map((a) => a.getAttribute('data-page')));
		if (ids.length < 10)
			fail(`${where}: ${ids.length} menu pages`);
		if (ids.includes('septentrio'))
			fail(`${where}: Septentrio in the menu while its experimental switch is off`);
		for (const id of ids) {
			await openPage(p, id);
			await checkScreen(p, `${where} ${id}`, width);
			await back(p);
		}
		// every link row of Settings reaches a page
		await openPage(p, 'settings');
		const links = await p.page.$$eval('#page button.link', (l) => l.map((b) => b.id).filter((x) => x));
		for (const id of links) {
			await p.page.click('#' + id);
			await p.page.waitForTimeout(400);
			await checkScreen(p, `${where} settings ${id}`, width);
			await p.page.click('#page .pagebar .back');
			await p.page.waitForSelector('#page button.link#' + id, { timeout: 8000 });
		}
		// a setting changed: Look > keep the screen on, stored and kept
		await p.page.click('#go_look');
		await p.page.waitForSelector('#page [data-key="keep_screen_on"] input', { timeout: 8000 });
		await p.page.click('#page [data-key="keep_screen_on"] input');
		await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'prefs_set' && c.args.key === 'keep_screen_on'), null, { timeout: 5000 });
		if ((await p.prefs()).keep_screen_on !== false)
			fail(`${where}: keep_screen_on not stored`);
		await p.page.click('#page .pagebar .back'); // Look -> Settings (pushed), then Settings -> the main screen
		await p.page.waitForSelector('#page #go_look', { timeout: 8000 });
		await back(p);
		// the experimental switch shows Septentrio in the menu at once
		await p.page.evaluate(async () => {
			const m = await import('./prefs.js');
			await m.setPref('exp_on', true);
			await m.setPref('exp_septentrio', true);
		});
		await p.page.waitForSelector('#menu a[data-page="septentrio"]', { state: 'attached', timeout: 5000 });
		// Disconnect
		await p.page.click('#sdisconnect');
		await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'disconnect'), null, { timeout: 5000 });
		await p.page.waitForSelector('#idle', { state: 'visible', timeout: 10000 });
		await checkScreen(p, `${where} after Disconnect`, width);
		await p.close();
		console.log(`ok: ${where}: first run, checklist, picker, connect, connected screen, ${ids.length} pages and ${links.length} settings links, a setting, Disconnect`);
	}
} finally {
	await h.close();
}
console.log(`drive took ${Math.round((Date.now() - t0) / 1000)} s`);
if (bad)
	process.exitCode = 1;
