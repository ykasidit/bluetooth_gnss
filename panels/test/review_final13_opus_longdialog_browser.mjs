// Final review round 13 (Opus), F1: a question longer than the screen opens at its END (ui.js dialog). showModal()
// puts the focus on the first control, the buttons are the last row, so the browser scrolls the dialog down to them.
// Settings > Settings file > Import on a phone (360x640) with a file from another phone: the person sees the tail of
// the list and "Import"; the title and the red warning "Listed first: settings that change the position other apps
// get ... Check them before you import." with the test offset under it are above the edge. The same for About > View
// licenses (it opens at the last licence's last line). The Flutter dialogs opened at their top.
// Run: node test/review_final13_opus_longdialog_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

// an ordinary export of another phone: a dozen settings that differ, one of them moves the position sent
const SETTINGS = { mock_lat_offset_meters: '3', speed_unit: 'mph', len_unit: 'feet', time_ref: 'local', coord_format: 'dms', reconnect: true,
	reconnect_interval_secs: 30, log_bt_rx: true, rec_gpx: true, rec_kml: true, rec_interval_s: 5, alarm_link: true, app_theme: 'light', keep_screen_on: false, autostart: true };
const answers = {
	app_info: { version: '2026.12.221' }, managed_config: {}, dlog: null, set_alarms: true, setLiveArgs: null, set_app_lang: null, set_experimental: null,
	pick_settings_file: () => ({ text: window.__file }),
};
const fail = (m) => {
	console.log('FAIL: ' + m);
	process.exitCode = 1;
};
/** The first match in the open dialog: is it inside the dialog's visible box, and is the dialog longer than that? */
const look = (p, sel) => p.page.evaluate((s) => {
	const d = document.querySelector('dialog'), e = d && d.querySelector(s);
	if (!e)
		return null;
	const t = d.querySelector('.dbody'); // the text scrolls between the title and the buttons
	const b = (t.contains(e) ? t : d).getBoundingClientRect(), r = e.getBoundingClientRect();
	return { seen: r.top >= b.top - 1 && r.top < b.bottom, long: t.scrollHeight > t.clientHeight + 40, down: Math.round(t.scrollTop) };
}, sel);

const h = await harness();
try {
	const p = await h.open({ viewport: { width: 360, height: 640 }, hash: '#/settingsfile', answers });
	await p.page.waitForSelector('#settings_import');
	await p.page.evaluate((t) => { window.__file = t; }, JSON.stringify({ app: 'Bluetooth GNSS', kind: 'settings', version: 1, settings: SETTINGS }));
	await p.page.click('#settings_import');
	await p.page.waitForSelector('dialog #import_risky');
	await p.page.waitForTimeout(300);
	const risky = await look(p, '#import_risky'), title = await look(p, 'h2');
	if (!risky || !risky.long)
		fail('premise: the confirmation has a warning and is longer than the screen: ' + JSON.stringify(risky));
	else if (!risky.seen || !title.seen)
		fail(`the import question opens scrolled ${risky.down} px down: title in view ${title.seen}, the red warning in view ${risky.seen}`);
	else
		console.log('ok: the import question opens at its title and warning');
	await p.page.keyboard.press('Escape');
	await p.page.waitForFunction(() => !document.querySelector('dialog'));

	await p.go('#/about');
	await p.page.click('#about_lic');
	await p.page.waitForSelector('dialog pre');
	await p.page.waitForTimeout(300);
	const lic = await look(p, 'h2');
	if (!lic.long)
		fail('premise: the licence texts are longer than the screen');
	else if (!lic.seen)
		fail(`View licenses opens scrolled ${lic.down} px down, at the last licence's end`);
	else
		console.log('ok: View licenses opens at its top');
	await p.close();
} finally {
	await h.close();
}
