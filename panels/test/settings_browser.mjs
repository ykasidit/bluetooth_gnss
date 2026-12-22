// The Settings pages (WP-P1a) in headless Chromium over the fake Java shell: every page in English and Japanese at
// 412 and 1280 px (no error, nothing wider than the screen), and the main paths: the reconnect subtitle follows its
// choices, a DEMO sent to apps and an antenna height / hold / datum ask first (Cancel stores nothing), a preset is one
// set_alarms, the experimental switches go to Java and only by a tick, the look and the language apply at once, a
// typed offset Dart would refuse is not stored, and the saved connect settings follow a change (settings_args).
// Run: node test/settings_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
let fails = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	fails++;
};
let seen = 0; // the fails before this block: its ok line only when it added none
const ok = (m) => {
	if (fails === seen)
		console.log('ok: ' + m);
	seen = fails;
};
const ANSWERS = {
	get_bd_map: { 'AA:BB:CC:DD:EE:FF': 'GNSS X' }, get_log_dir: '/storage/emulated/0/Android/data/x/files', geoid_info: null,
	setLiveArgs: 0, set_alarms: true, settings_args: true, set_experimental: 0, set_app_lang: 0, open_url: true,
	list_launchable_apps: [{ package: 'com.example.maps', label: 'Maps' }],
	list_usb_devices: [{ name: '/dev/bus/usb/001/002', vendor_id: 1027, product_id: 24577, product_name: 'Radio X', chip: 'ftdi', ports: 1, has_permission: true }],
};
const PAGES = ['#/settings', '#/settings/look', '#/settings/mock', '#/settings/alarms', '#/settings/experimental', '#/settings/recording'];
const open = (o = {}) => h.open({ answers: ANSWERS, ...o, prefs: { target_bdaddr: 'AA:BB:CC:DD:EE:FF', ...(o.prefs || {}) } });
const ready = (p) => p.page.waitForSelector('#page main.page .card');
const settle = (p, ms = 150) => p.page.waitForTimeout(ms);
const dialogBtn = (p, text) => p.page.locator('dialog button', { hasText: text }).last().click();

try {
	// every page, both languages, both widths
	for (const lang of ['en', 'ja'])
		for (const width of [412, 1280])
			for (const hash of PAGES) {
				const p = await open({ hash, viewport: { width, height: 900 }, prefs: { app_lang: lang } });
				await ready(p);
				await settle(p, 300);
				const t = await p.text('#page');
				const wide = await p.page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth);
				if (wide > 0)
					fail(`${hash} ${lang} ${width}: ${wide} px wider than the screen`);
				if (lang === 'ja' && !/[\u3040-\u30ff]/.test(t))
					fail(`${hash} ja: no Japanese on the page`);
				if (p.errors.length)
					fail(`${hash} ${lang} ${width}: ${p.errors.join(' | ')}`);
				await p.close();
			}
	ok('six Settings pages open in English and Japanese at 412 and 1280 px, nothing wider than the screen');

	// main page: the receiver, the reconnect subtitle, sub-page links, saved connect settings
	{
		const p = await open({ hash: '#/settings' });
		await ready(p);
		await settle(p, 300);
		if (!(await p.text('[data-key="source"]')).includes('GNSS X'))
			fail('the Receiver row does not name the paired receiver');
		const first = (await p.calls('settings_args')).length;
		if (first < 1)
			fail('the saved connect settings were not given to Java at the start');
		if (await p.page.locator('[data-key="reconnect_interval_secs"]').count())
			fail('how often to reconnect is asked while reconnecting is off');
		await p.page.click('[data-key="reconnect"] input');
		await p.page.selectOption('[data-key="reconnect_interval_secs"] select', { label: '30 seconds' });
		await settle(p);
		if ((await p.prefs()).reconnect_interval_secs !== 30)
			fail('the interval is not stored as the number 30');
		if (!(await p.text('[data-key="reconnect"]')).includes('every 30 seconds'))
			fail('the reconnect subtitle does not follow the interval');
		await p.page.click('[data-key="autostart"] input');
		await settle(p, 300);
		const sa = await p.calls('settings_args');
		if (sa.length <= first || sa[sa.length - 1].args.autostart !== true || 'open_app' in sa[sa.length - 1].args)
			fail('a changed setting did not reach the saved connect settings: ' + JSON.stringify(sa.slice(-1)));
		// DEMO sent to other apps asks first; Cancel keeps it off
		await p.page.click('[data-key="demo_mock"] input');
		await p.page.waitForSelector('dialog');
		await dialogBtn(p, 'Cancel');
		await settle(p);
		if ((await p.prefs()).demo_mock === true || await p.page.isChecked('[data-key="demo_mock"] input'))
			fail('Cancel on the DEMO question still turned sending on');
		await p.page.click('[data-key="demo_mock"] input');
		await dialogBtn(p, 'Send them');
		await settle(p);
		if ((await p.prefs()).demo_mock !== true)
			fail('the DEMO question answered yes did not store it');
		// an app to open after connecting
		await p.page.click('[data-key="open_app"] button:not(.info)');
		await p.page.click('dialog label:has-text("Maps")');
		await dialogBtn(p, 'OK');
		await settle(p);
		const pr = await p.prefs();
		if (pr.open_app !== 'com.example.maps' || pr.open_app_label !== 'Maps')
			fail('the app chosen is not stored: ' + JSON.stringify(pr));
		// the USB radio is greyed out while its feature is off
		if (!(await p.text('#page')).includes('Experimental, turned off'))
			fail('the USB radio row does not say its feature is off');
		// the test offsets: a text Dart refuses is not stored, Clear stores 0.0 and tells the service
		await p.page.click('details.fold:has-text("Advanced settings") summary');
		await p.page.fill('[data-key="mock_lat_offset_meters"] input', 'abc');
		await p.page.press('[data-key="mock_lat_offset_meters"] input', 'Enter');
		await settle(p);
		if ((await p.prefs()).mock_lat_offset_meters !== undefined)
			fail('an offset that is not a number was stored');
		if (!(await p.text('[data-key="mock_lat_offset_meters"]')).includes('Numbers with fractions only'))
			fail('the refused offset says nothing');
		await p.page.fill('[data-key="mock_lat_offset_meters"] input', '-2.5');
		await p.page.press('[data-key="mock_lat_offset_meters"] input', 'Enter');
		await settle(p);
		const live = await p.calls('setLiveArgs');
		if ((await p.prefs()).mock_lat_offset_meters !== '-2.5' || !live.length || live[live.length - 1].args.mock_lat_offset_meters !== -2.5)
			fail('a typed offset did not reach the service');
		await p.page.click('button:has-text("Reset all position offsets")');
		await settle(p);
		if ((await p.prefs()).mock_lat_offset_meters !== '0.0' || await p.page.inputValue('[data-key="mock_lat_offset_meters"] input') !== '0.0')
			fail('Reset all position offsets did not clear the field');
		await p.page.click('#go_alarms');
		await p.page.waitForFunction(() => location.hash === '#/settings/alarms');
		await p.page.waitForSelector('#alarm_summary');
		if (p.errors.length)
			fail('main page errors: ' + p.errors.join(' | '));
		await p.close();
	}
	ok('main page: receiver, reconnect, DEMO question, app to open, offsets, saved connect settings follow');

	// alarms: a preset is one push with its values; a hand change is pushed too
	{
		const p = await open({ hash: '#/settings/alarms' });
		await ready(p);
		await p.page.click('#alarm_preset_rtk');
		await settle(p, 400);
		const sa = await p.calls('set_alarms');
		const pr = await p.prefs();
		if (sa.length !== 1 || sa[0].args.alarm_acc_m !== 0.05 || sa[0].args.alarm_rtk_lost !== true)
			fail('the RTK preset is not one set_alarms with its values: ' + JSON.stringify(sa));
		if (pr.alarm_ntrip_down_s !== 30 || pr.alarm_link !== true)
			fail('the preset did not store its values');
		if (!(await p.text('#alarm_summary')).includes('6 alarms are on.'))
			fail('the summary does not count the preset: ' + await p.text('#alarm_summary'));
		if ((await p.page.getAttribute('#alarm_preset_rtk', 'aria-pressed')) !== 'true')
			fail('the chosen preset is not shown as chosen');
		if (!(await p.calls('dlog')).some((c) => c.args.msg === 'alarms: preset rtk'))
			fail('no trace line for the preset (lib/alarm_view.dart "alarms: preset <id>")');
		await p.page.selectOption('[data-key="alarm_pdop"] select', { label: '6' });
		await settle(p);
		if ((await p.calls('set_alarms')).length !== 2 || (await p.page.getAttribute('#alarm_preset_rtk', 'aria-pressed')) !== 'false')
			fail('a hand change was not pushed or still shows the preset');
		await p.close();
	}
	ok('alarms: a preset stores its values and is one set_alarms; a hand change is pushed and leaves the preset');

	// sent to Android: the antenna height and the hold ask first; the send switch goes to the service
	{
		const p = await open({ hash: '#/settings/mock' });
		await ready(p);
		await p.page.click('[data-key="mock_antenna_height_m"] button');
		await p.page.fill('#antenna_height_field', 'abc');
		await dialogBtn(p, 'Apply');
		await settle(p);
		if (!(await p.page.isVisible('#antenna_height_field')) || !(await p.text('dialog')).includes('A number of metres'))
			fail('a height that is not a number closed the dialog');
		await p.page.fill('#antenna_height_field', '1.8');
		await dialogBtn(p, 'Apply');
		await p.page.waitForSelector('dialog:has-text("Subtract 1.80 m?")');
		await dialogBtn(p, 'Cancel');
		await settle(p);
		if ((await p.prefs()).mock_antenna_height_m !== undefined)
			fail('Cancel on "Subtract?" still stored the height');
		await p.page.click('[data-key="mock_antenna_height_m"] button');
		await p.page.fill('#antenna_height_field', '1.8');
		await dialogBtn(p, 'Apply');
		await dialogBtn(p, 'Subtract');
		await settle(p, 300);
		const live = await p.calls('setLiveArgs');
		if ((await p.prefs()).mock_antenna_height_m !== '1.8' || !live.length || live[live.length - 1].args.mock_antenna_height_m !== 1.8)
			fail('the confirmed height did not reach the store and the service');
		if (!(await p.text('[data-key="mock_antenna_height_m"]')).includes('1.80 m subtracted'))
			fail('the row does not say the height is subtracted');
		await p.page.click('[data-key="mock_hold_kmh"] button');
		await p.page.click('dialog label:has-text("Below 3 km/h")');
		await dialogBtn(p, 'OK');
		await p.page.waitForSelector('dialog:has-text("Hold the position below 3 km/h?")');
		await dialogBtn(p, 'Cancel');
		await settle(p);
		if ((await p.prefs()).mock_hold_kmh !== undefined)
			fail('Cancel on the hold question still stored it');
		// the datum row is position_out.js's mount, shown inside Sent to Android (lib/mock_options.dart)
		await p.page.selectOption('#mock_datum_menu', { label: 'ETRF2020' });
		await p.page.waitForSelector('dialog:has-text("Transform positions to ETRF2020?")');
		await dialogBtn(p, 'Cancel');
		await settle(p);
		if ((await p.prefs()).mock_datum !== undefined || (await p.page.inputValue('#mock_datum_menu')) !== 'off')
			fail('Cancel on the datum question still changed it');
		const n = (await p.calls('setLiveArgs')).length;
		await p.page.click('[data-key="mock_send"] input');
		await settle(p, 300);
		const l2 = await p.calls('setLiveArgs');
		if (l2.length !== n + 1 || l2[l2.length - 1].args.mock_send !== false)
			fail('the send switch did not go to the service');
		if (!(await p.text('[data-key="mock_send"]')).startsWith('Send positions to Android') || !(await p.text('[data-key="mock_send"]')).includes('Off: apps'))
			fail('the send switch does not say what off means');
		if (p.errors.length)
			fail('mock page errors: ' + p.errors.join(' | '));
		await p.close();
	}
	ok('sent to Android: antenna height, hold and datum ask first, Cancel stores nothing; changes go to the service');

	// experimental: off by default and greyed; only a tick turns one on; Turn off all
	{
		const p = await open({ hash: '#/settings/experimental' });
		await ready(p);
		if (!(await p.page.isDisabled('[data-key="exp_usb"] input')) || !(await p.page.isDisabled('#exp_off_all')))
			fail('with the master off a feature can be ticked, or Turn off all is offered');
		await p.page.click('[data-key="exp_on"] input');
		await settle(p);
		await p.page.click('[data-key="exp_usb"] input');
		await settle(p);
		const c = await p.calls('set_experimental');
		if (JSON.stringify(c[c.length - 1].args) !== JSON.stringify({ on: true, ids: ['usb'] }))
			fail('set_experimental does not carry the ticked feature: ' + JSON.stringify(c));
		await p.page.click('#exp_off_all');
		await settle(p, 300);
		const pr = await p.prefs();
		const c2 = await p.calls('set_experimental');
		if (pr.exp_on !== false || pr.exp_usb !== false || JSON.stringify(c2[c2.length - 1].args) !== JSON.stringify({ on: false, ids: [] }))
			fail('Turn off all did not switch everything off and tell Java');
		if (!(await p.text('#notice')).includes('All experimental features are turned off.'))
			fail('Turn off all says nothing');
		if (!(await p.calls('dlog')).some((c) => c.args.msg === 'experimental: all turned off (1 features were on)'))
			fail('no trace line for Turn off all: ' + JSON.stringify((await p.calls('dlog')).map((c) => c.args.msg)));
		await p.close();
	}
	ok('experimental: greyed while off, a tick goes to Java with its id, Turn off all clears and says so');

	// look: theme, font and language at once; the length unit re-words the alarms
	{
		const p = await open({ hash: '#/settings/look' });
		await ready(p);
		await p.page.selectOption('[data-key="app_theme"] select', { label: 'Light' });
		await p.page.selectOption('[data-key="app_font"] select', { label: 'IBM Plex Sans' });
		await settle(p);
		const look = await p.page.evaluate(() => [document.documentElement.dataset.theme, document.documentElement.dataset.font, getComputedStyle(document.body).backgroundColor]);
		if (look[0] !== 'light' || look[1] !== 'plex' || look[2] !== 'rgb(244, 251, 248)')
			fail('the look did not apply: ' + look.join(' '));
		await p.page.selectOption('[data-key="len_unit"] select', { label: 'US survey feet' });
		await settle(p);
		const sa = await p.calls('set_alarms');
		if (!sa.length || sa[sa.length - 1].args.alarm_len_unit !== 'us_ft')
			fail('the length unit did not reach the alarms');
		await p.page.selectOption('[data-key="app_lang"] select', { label: '日本語' });
		await p.page.waitForFunction(() => document.documentElement.lang === 'ja');
		await settle(p, 300);
		const sl = await p.calls('set_app_lang');
		if (!sl.length || sl[sl.length - 1].args.lang !== 'ja')
			fail('the language was not told to Java');
		if (!(await p.text('#page')).includes('表示'))
			fail('the page did not switch to Japanese');
		await p.close();
	}
	ok('look: theme and font apply at once, the language switches the page and tells Java, the unit reaches the alarms');

	// recording: every file type off is said; the folder is named
	{
		const p = await open({ hash: '#/settings/recording', prefs: { rec_csv: false, rec_raw: false } });
		await ready(p);
		await settle(p, 300);
		if (!(await p.text('#page')).includes('Internal storage: Android/data/x/files'))
			fail('the recording folder is not named');
		if (!(await p.text('#page')).includes('Every file type is off'))
			fail('every file type off is not said');
		await p.page.click('[data-key="rec_gpx"] input');
		await settle(p);
		if (await p.page.locator('#rec_types_warn').count())
			fail('the warning stays with GPX on');
		await p.close();
	}
	ok('recording: the folder is named, every file type off is said and goes with GPX on');

	// the USB radio with its feature on; a sub-page another worker has not registered says so
	{
		const p = await open({ hash: '#/settings', prefs: { exp_on: true, exp_usb_radio: true } });
		await ready(p);
		await p.page.click('#usb_radio_on');
		await settle(p);
		await p.page.click('[data-key="usb_radio_choose"] button');
		await p.page.click('dialog label:has-text("Radio X")');
		await dialogBtn(p, 'OK');
		await settle(p, 300);
		const pr = await p.prefs();
		if (pr.corr_src !== 'usb_radio' || pr.usb_radio_name !== '/dev/bus/usb/001/002' || pr.usb_radio_vid !== '1027' || pr.usb_radio_product !== 'Radio X')
			fail('the radio chosen is not stored: ' + JSON.stringify(pr));
		await p.close();
		const q = await open({ hash: '#/settings/ntrip' });
		await q.page.waitForSelector('#page main.page');
		await settle(q);
		if (!(await q.text('#page')).includes('This page could not be opened.'))
			fail('an unknown sub-page is not said');
		await q.close();
	}
	ok('USB radio: chosen from the list with its ids; an unregistered sub-page says it could not be opened');
} finally {
	await h.close();
}
if (fails)
	process.exitCode = 1;
