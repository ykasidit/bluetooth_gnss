// Settings file, link and managed configuration (WP19, WP20), pure: ports of test/settings_file_test.dart,
// test/settings_link_test.dart (which links, what the confirmation names), the review cases R12-B1/B2/B3/B5, R12-D1,
// R13-A7 (titles and values as Settings words them), R14-B1, R14-B2; and the pushes storeSettings makes (R13-B1).
// Run: node --test test/settings_file_logic.test.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { trIn } from '../i18n-logic.js';
import { JA_TEXT } from '../strings-ja.js';
import { APP_DEFAULTS, DEVICE_ONLY_SETTINGS, NO_SWITCH_SETTINGS, SECRET_SETTINGS, SETTING_SPECS } from '../settings-tables.js';
import {
	ACTIVE_KEY, CHANGES_SHOWN_MAX, MANAGED_KEYS, PROFILES_KEY, RISKY, RISKY_IMPORT_TEXT, SETTINGS_FILE_MAX_BYTES, SETTINGS_REASONS_MAX,
	SETTINGS_TEXT_MAX, SETTINGS_URL_MAX, SETTING_SHOWN_MAX, fetchFailText, importCountText, managedCheck, managedLogText, ntripSwitchFix,
	problemText, profileFixes, settingShown, settingValueError, settingsChanges, settingsCheck, settingsExport, settingsExportText,
	settingsFileName, settingsImport, settingsUrlError, settingsUrlOf, utf8Len,
} from '../settings-file-logic.js';
import { settingLabel, settingTitleEn, settingValueShown, SETTING_TITLES } from '../settings-labels-logic.js';
import { alarmArgs, expOnIds, liveArgs, mockOptArgs, pushesFor } from '../connect-args-logic.js';
import { EXP_SHOWN } from '../experimental-logic.js';

const t = (en, a) => trIn('en', en, a);
const tj = (en, a) => trIn('ja', en, a);
const fileOf = (settings, version = 1) => JSON.stringify({ app: 'Bluetooth GNSS', kind: 'settings', version, settings });
const getOf = (m) => (k) => (Object.prototype.hasOwnProperty.call(m, k) ? m[k] : null);

test('every default value passes its own spec; every spec key is a stored setting', () => {
	for (const [k, v] of Object.entries(APP_DEFAULTS)) {
		if (DEVICE_ONLY_SETTINGS.includes(k) || !(k in SETTING_SPECS))
			continue;
		assert.equal(settingValueError(k, v), null, `${k} = ${v}`);
	}
	for (const k of DEVICE_ONLY_SETTINGS)
		assert.ok(!(k in SETTING_SPECS), k);
});

test('values: positive and negative per kind', () => {
	const ok = { reconnect: true, reconnect_interval_secs: 30, source: 'usb', ntrip_port: '2101', device_cep: '2.5', mock_lat_offset_meters: '-12.5',
		mock_antenna_height_m: '1.8', ref_lat_lon: '13.7,100.5', ntrip_gga_pos: '', ntrip_host: 'caster.example',
		ntrip_profiles: '[{"id":1,"name":"A","host":"h","port":"2101"}]', ntrip_profile_active: 1, stored_points: '[]', usb_baud: '115200', alarm_acc_cm: 10 };
	for (const [k, v] of Object.entries(ok))
		assert.equal(settingValueError(k, v), null, `${k} = ${v}`);
	const bad = { reconnect: 'true', reconnect_interval_secs: 16, source: 'serial9', ntrip_port: '0x835', device_cep: '0', mock_lat_offset_meters: 'NaN',
		mock_antenna_height_m: '101', ref_lat_lon: '91,0', ntrip_gga_pos: '13.7', ntrip_host: 'a\u0000b', ntrip_profiles: '{"id":1}', ntrip_profile_active: 1.5,
		stored_points: 'x', usb_baud: 115200, alarm_acc_cm: 7, speed_unit: 'furlongs', usb_device_name: '/dev/bus/usb/001/002', no_such_setting: true };
	for (const [k, v] of Object.entries(bad))
		assert.notEqual(settingValueError(k, v), null, `${k} = ${v}`);
	assert.notEqual(settingValueError('ntrip_user', 'x'.repeat(SETTINGS_TEXT_MAX + 1)), null);
	const many = JSON.stringify(Array.from({ length: 60 }, (_, i) => ({ id: i + 1, name: `${i}`, host: 'h', port: '2101' })));
	assert.notEqual(settingValueError('ntrip_profiles', many), null, 'over profilesMax');
	assert.notEqual(settingValueError('ntrip_profiles', '[{"id":1},{"id":1}]'), null, 'a duplicate id would be dropped');
	assert.notEqual(settingValueError('ntrip_profiles', '[[1]]'), null, 'an entry that is not an object');
	assert.notEqual(settingValueError('stored_points', '[1]'), null);
	assert.equal(settingValueError('usb_device_name', 'x').why, 'only for the phone that wrote it');
	assert.equal(settingValueError('toString', 'x').why, 'not a setting of this app', 'an inherited name is no setting');
	assert.equal(problemText(settingValueError('reconnect_interval_secs', 7)), 'reconnect_interval_secs: must be one of 5, 15, 30, 60');
	assert.equal(problemText(settingValueError('device_cep', '0')), 'device_cep: must be a number from 0.001 to 10000');
});

test('export: private settings only when asked, this phone\'s own never; the file reads back whole', () => {
	const store = { ...APP_DEFAULTS, ntrip_user: 'jane', ntrip_pass: 's3cret', ntrip_host: 'caster.example', target_bdaddr: '00:11:22:33:44:55',
		usb_device_name: '/dev/bus/usb/001/002', demo_uri: 'content://x/1', map_base: 'usgs', device_cep: '3.0' };
	const plain = settingsExport(getOf(store), { priv: false }).settings;
	for (const k of SECRET_SETTINGS)
		assert.ok(!(k in plain), k);
	for (const k of DEVICE_ONLY_SETTINGS)
		assert.ok(!(k in plain), k);
	assert.equal(plain.map_base, 'usgs');
	const all = settingsExportText(getOf(store), { priv: true, appVersion: '2026.12.091+202612091' });
	const doc = JSON.parse(all);
	assert.equal(doc.private_included, true);
	assert.equal(doc.app_version, '2026.12.091+202612091');
	assert.deepEqual(Object.keys(doc), ['app', 'kind', 'version', 'app_version', 'private_included', 'settings']);
	assert.ok(all.includes('s3cret'));
	assert.ok(!all.includes('/dev/bus/usb'));
	const back = settingsImport(all);
	assert.ok(back.ok, JSON.stringify(back.refused));
	assert.equal(back.values.ntrip_pass, 's3cret');
	assert.equal(back.values.device_cep, '3.0');
	assert.equal(back.values.reconnect_interval_secs, 15);
	assert.equal(back.privateCount, 7, 'user, pass, host, address, the caster mountpoint and UDP host defaults');
	for (const [k, v] of Object.entries(back.values))
		assert.equal(store[k], v, k);
	const odd = settingsExport((k) => (k === 'speed_unit' ? 'furlongs' : store[k] ?? null), { priv: false }).settings;
	assert.ok(!('speed_unit' in odd), 'a value this version would refuse stays home');
});

test('import: refused whole, with reasons, for any problem; numbers typed in fields stored as text', () => {
	for (const [text, why] of [['not json', 'not a JSON file'], ['{"app":"Other","kind":"settings","version":1,"settings":{}}', 'not a settings file of this app'],
		['[1,2]', 'not a settings file of this app'], [fileOf({}, 2), 'made by a newer version of the app'], [fileOf({}, 0), 'not a settings file of this app'],
		[fileOf({}, 1.5), 'not a settings file of this app'], ['{"app":"Bluetooth GNSS","kind":"settings","version":1}', 'no settings in it'],
		['{"app":"Bluetooth GNSS","kind":"settings","version":1,"settings":[]}', 'no settings in it'], ['x'.repeat(SETTINGS_FILE_MAX_BYTES + 1), 'larger than 1 MB']]) {
		const r = settingsImport(text);
		assert.equal(r.ok, false);
		assert.equal(r.refused.length, 1);
		assert.equal(r.refused[0].why, why);
		assert.deepEqual(r.values, {});
	}
	const r = settingsImport(fileOf({ reconnect: true, speed_unit: 'mph', no_such: 1, reconnect_interval_secs: 7, demo_uri: 'x' }));
	assert.equal(r.ok, false);
	assert.deepEqual(r.values, {}, 'nothing half applied');
	assert.deepEqual(new Set(r.refused.map((p) => p.key)), new Set(['no_such', 'reconnect_interval_secs', 'demo_uri']));
	const many = settingsImport(fileOf(Object.fromEntries(Array.from({ length: 50 }, (_, i) => [`k${i}`, 1]))));
	assert.equal(many.refused.length, SETTINGS_REASONS_MAX);
	const n = settingsImport(fileOf({ device_cep: 2, mock_alt_offset_meters: -1.5 }));
	assert.ok(n.ok);
	assert.deepEqual(n.values, { device_cep: '2', mock_alt_offset_meters: '-1.5' });
	assert.ok(settingsImport(fileOf({})).ok, 'an empty file changes nothing and is fine');
});

test('every problem template has Japanese with the same placeholders', () => {
	const whys = new Set(['not a JSON file', 'not a settings file of this app', 'made by a newer version of the app', 'no settings in it', 'larger than 1 MB', 'not offered to device managers']);
	for (const k of [...Object.keys(SETTING_SPECS), 'usb_device_name', 'x']) {
		const p = settingValueError(k, {});
		if (p)
			whys.add(p.why);
	}
	const ph = (s) => [...s.matchAll(/\{[a-z]+\}/g)].map((m) => m[0]).sort().join();
	for (const w of whys) {
		assert.ok(w in JA_TEXT, 'no Japanese for: ' + w);
		assert.equal(ph(JA_TEXT[w]), ph(w), w);
	}
});

test('managed configuration: whole or nothing; the log line names settings, never values', () => {
	assert.ok(!MANAGED_KEYS.includes('stored_points'));
	assert.ok(!MANAGED_KEYS.includes('ntrip_profiles'));
	assert.ok(MANAGED_KEYS.includes('ntrip_pass'), 'a fleet sets its caster login');
	const ok = managedCheck({ ntrip_host: 'fleet-caster.example', ntrip_pass: 'pw', reconnect: true, reconnect_interval_secs: 5 });
	assert.ok(ok.ok);
	assert.equal(managedLogText(ok), 'settings: device manager set 4 settings (2 private)');
	for (const b of [{ stored_points: '[]' }, { ntrip_profiles: '[]' }, { reconnect: ['Long'] }, { reconnect: 'true' }, { reconnect_interval_secs: 16, ntrip_pass: 'pw' },
		{ usb_device_name: '/dev/bus/usb/001/002' }]) {
		const r = managedCheck(b);
		assert.equal(r.ok, false, JSON.stringify(b));
		assert.deepEqual(r.values, {});
		const line = managedLogText(r);
		for (const leak of ['pw', '/dev', 'Long'])
			assert.ok(!line.includes(leak), line);
	}
	assert.match(managedLogText(managedCheck({ 'evil key with value': 1 })), /other/);
	assert.deepEqual(managedCheck(null).values, {});
});

test('R12-D1: a file or a device manager never turns an experimental switch on; off is taken', () => {
	const keys = ['exp_on', ...EXP_SHOWN.map((f) => `exp_${f.id}`)];
	for (const k of keys)
		assert.ok(k in SETTING_SPECS, k);
	const want = { ...Object.fromEntries(keys.map((k) => [k, true])), speed_unit: 'mph' };
	for (const r of [settingsImport(fileOf(want)), managedCheck(want)]) {
		assert.ok(r.ok);
		assert.deepEqual(r.values, { speed_unit: 'mph' });
		assert.deepEqual(new Set(r.expLeftOut), new Set(keys));
	}
	const off = settingsImport(fileOf({ exp_on: false, exp_ble: false, exp_usb: true }));
	assert.deepEqual(off.values, { exp_on: false, exp_ble: false });
	assert.deepEqual(off.expLeftOut, ['exp_usb']);
	assert.equal(settingsImport(fileOf({ exp_ble: 'yes' })).ok, false);
	assert.equal(settingsImport(fileOf({ exp_pointperfect: true })).ok, false, 'a reserved name is not a setting');
});

test('R14-B1: a setting without a switch is not exported, not managed, and only false is taken', () => {
	for (const k of NO_SWITCH_SETTINGS) {
		const on = settingsImport(fileOf({ [k]: true, reconnect: true }));
		assert.equal(on.ok, false, k);
		assert.deepEqual(on.values, {});
		assert.equal(managedCheck({ [k]: true }).ok, false);
		assert.ok(!MANAGED_KEYS.includes(k));
		const off = settingsImport(fileOf({ [k]: false }));
		assert.ok(off.ok);
		assert.equal(off.values[k], false);
		for (const bad of ['true', 1, null, []])
			assert.equal(settingsImport(fileOf({ [k]: bad })).ok, false, `${k} = ${bad}`);
	}
	const out = settingsExport(getOf({ ble_gap_scan_mode: true, check_settings_location: true, reconnect: false }), { priv: true }).settings;
	for (const k of NO_SWITCH_SETTINGS)
		assert.ok(!(k in out), k);
	assert.equal(out.reconnect, false);
});

test('R14-B2: use_ntrip and disable_ntrip from a file never disagree', () => {
	for (const use of [true, false]) {
		const r = settingsImport(fileOf({ disable_ntrip: use, use_ntrip: use }));
		assert.equal(r.values.use_ntrip, use);
		assert.equal(r.values.disable_ntrip, !use);
	}
	assert.equal(managedCheck({ use_ntrip: true, disable_ntrip: true }).values.disable_ntrip, false);
	assert.deepEqual(ntripSwitchFix(settingsImport(fileOf({ disable_ntrip: true })).values), { use_ntrip: false });
	assert.deepEqual(ntripSwitchFix(settingsImport(fileOf({ use_ntrip: true })).values), { disable_ntrip: false });
	const same = settingsImport(fileOf({ use_ntrip: false, disable_ntrip: true }));
	assert.deepEqual([same.values.use_ntrip, same.values.disable_ntrip], [false, true]);
	assert.deepEqual(ntripSwitchFix(same.values), {});
});

const A = { id: 1, name: 'A', host: 'a.example', port: '2101', user: 'al', pass: 'pa', mount: 'MA' };
const C = { id: 3, name: 'C', host: 'c.example', port: '2101', user: 'cat', pass: 'pc', mount: 'MC' };

test('R12-B2: an active profile id from a file never orphans or overwrites a saved caster', () => {
	const pub = settingsExport(getOf({ [PROFILES_KEY]: JSON.stringify([A, C]), [ACTIVE_KEY]: 3 }), { priv: false }).settings;
	assert.ok(!(ACTIVE_KEY in pub), 'the id means nothing without the list');
	const priv = settingsExport(getOf({ [PROFILES_KEY]: JSON.stringify([A, C]), [ACTIVE_KEY]: 3 }), { priv: true }).settings;
	assert.equal(priv[ACTIVE_KEY], 3);
	// an id without the list: the id before stays
	assert.deepEqual(profileFixes({ [ACTIVE_KEY]: 7 }, getOf({ [ACTIVE_KEY]: 7 }), 1), { [ACTIVE_KEY]: 1 });
	assert.deepEqual(profileFixes({ [ACTIVE_KEY]: 7 }, getOf({}), null), {}, 'no id before: nothing to put back');
	// a list with an id but without the flat values: the flat values follow the list's profile
	const list = JSON.stringify([A, C]);
	const fixes = profileFixes({ [PROFILES_KEY]: list, [ACTIVE_KEY]: 3 }, getOf({ [PROFILES_KEY]: list, [ACTIVE_KEY]: 3 }), 1);
	assert.equal(fixes.ntrip_host, 'c.example');
	assert.equal(fixes.ntrip_user, 'cat');
	assert.equal(fixes.ntrip_mountpoint, 'MC');
	assert.equal(fixes.ntrip_gga_every, '29');
	// the file's own flat values are kept
	const own = profileFixes({ [PROFILES_KEY]: list, [ACTIVE_KEY]: 3, ntrip_host: 'file.example' }, getOf({ [PROFILES_KEY]: list, [ACTIVE_KEY]: 3 }), 1);
	assert.ok(!('ntrip_host' in own));
	assert.deepEqual(profileFixes({ autostart: true }, getOf({}), 1), {});
	assert.deepEqual(profileFixes({ [PROFILES_KEY]: list }, getOf({ [PROFILES_KEY]: list, [ACTIVE_KEY]: 9 }), 1), {}, 'an id the list lacks gives no values');
});

test('R12-B3: the confirmation lists risky changes first, never cut; a file without one has none', () => {
	const stored = { demo_mock: false, nmea_out_lan: false, caster_lan: false, mock_hold_kmh: 0, mock_datum: 'off', mock_lat_offset_meters: '0.0', mock_antenna_height_m: '0.0', mock_send: true };
	const settings = {};
	for (const [k, s] of Object.entries(SETTING_SPECS))
		if (s.kind === 'boolean' && /^(alarm_|track_|nmea_out_s_|rec_)/.test(k))
			settings[k] = !(APP_DEFAULTS[k] === true);
	Object.assign(settings, { alarm_nofix_s: 30, alarm_pdop: 4, app_theme: 'light', autostart: true, coord_format: 'dms', demo_mock: true, nmea_out_lan: true,
		caster_lan: true, mock_hold_kmh: 5, mock_datum: 'osgb36', mock_lat_offset_meters: '250', mock_antenna_height_m: '2.0', mock_send: false, exp_on: true });
	const r = settingsImport(fileOf(settings));
	assert.ok(r.ok, JSON.stringify(r.refused));
	const get = (k) => (k in stored ? stored[k] : (k in APP_DEFAULTS ? APP_DEFAULTS[k] : null));
	const c = settingsChanges(r, get);
	assert.ok(c.length > CHANGES_SHOWN_MAX, 'premise');
	const risky = c.filter((x) => RISKY.has(x.key)).map((x) => x.key);
	assert.deepEqual(c.slice(0, risky.length).map((x) => x.key), risky, 'risky ones first');
	for (const k of ['demo_mock', 'nmea_out_lan', 'caster_lan', 'mock_hold_kmh', 'mock_datum', 'mock_lat_offset_meters', 'mock_antenna_height_m', 'mock_send'])
		assert.ok(risky.includes(k), k);
	assert.ok(!c.some((x) => x.key === 'exp_on'), 'an import never turns experimental switches on');
	assert.ok(RISKY_IMPORT_TEXT in JA_TEXT);
	for (const k of RISKY)
		assert.ok(k in SETTING_SPECS, k);
});

test('R12-B5: a text setting from a file is one line', () => {
	assert.equal(settingsImport(fileOf({ ntrip_host: 'a\nb' })).ok, false);
	assert.equal(settingsImport(fileOf({ map_custom_credit: '\u007f' })).ok, false);
	assert.ok(settingsImport(fileOf({ map_custom_credit: '\u00a9 OSM' })).ok);
});

test('what the confirmation names: only values that differ, private ones without their value', () => {
	const stored = { speed_unit: 'auto', ntrip_pass: 'old', reconnect: true, mock_lat_offset_meters: '1.5' };
	const r = settingsImport(fileOf({ speed_unit: 'mph', ntrip_pass: 'new', reconnect: true, mock_lat_offset_meters: 1.5 }));
	const c = settingsChanges(r, getOf(stored));
	assert.deepEqual(c.map((x) => x.key), ['ntrip_pass', 'speed_unit'], 'same bool and the same number typed as text are no change');
	assert.equal(c[0].priv, true);
	assert.equal(c[0].now, '');
	assert.equal(c[0].then, '');
	assert.equal(c[1].now, 'auto');
	assert.equal(c[1].then, 'mph');
	assert.equal(settingsChanges(settingsImport(fileOf({ speed_unit: 'auto' })), () => null)[0].now, '-');
	assert.equal(settingShown('x'.repeat(100)), 'x'.repeat(SETTING_SHOWN_MAX) + '...');
	assert.equal(importCountText(2, 1, t), '2 settings, 1 of them private. They replace the ones on this phone.');
	assert.equal(importCountText(1, 1, t), '1 setting, a private one. It replaces the one on this phone.');
	assert.equal(importCountText(1, 0, t), '1 setting, not a private one. It replaces the one on this phone.');
	assert.equal(settingsFileName(new Date(2026, 0, 5, 7, 9)), 'bluetooth_gnss_settings_20260105-0709.json');
});

test('which links are loaded: https only, checked whole', () => {
	assert.equal(settingsUrlError('https://example.com/s.json'), null);
	assert.equal(settingsUrlError('  https://example.com:8443/a?b=c \n'), null, 'ASCII blanks around are trimmed');
	assert.equal(settingsUrlOf(' https://example.com/x '), 'https://example.com/x');
	assert.equal(settingsUrlError('HTTPS://EXAMPLE.com/x'), null);
	assert.equal(settingsUrlError('https://[fe80::1]:8443/x'), null);
	for (const bad of ['', '   ', 'http://example.com/s.json', 'ftp://example.com/s.json', 'file:///sdcard/s.json', 'content://x/y', 'example.com/s.json',
		'https:///nohost', 'https://user:pass@example.com/s.json', 'https://example.com/a b', 'https://example.com/a\u00a0b', '\u00a0https://example.com/',
		'https://example.com/\nx', 'https://example.com:99999/', 'https://example.com:0/', `https://${'a'.repeat(SETTINGS_URL_MAX)}.com/`, 'https://ex:ab/',
		'javascript:alert(1)', 'https://[fe80::1/']) {
		assert.notEqual(settingsUrlError(bad), null, JSON.stringify(bad));
		assert.equal(settingsUrlOf(bad), null, JSON.stringify(bad));
	}
	assert.equal(settingsUrlError('http://x/'), 'Only https links are loaded.');
	assert.equal(settingsUrlError('https://a@x/'), 'A link with a name or password in it is not loaded.');
	assert.equal(settingsUrlError(''), 'Enter a link.');
	for (const s of ['Enter a link.', 'The link is too long.', 'Not a link: it has a space or a control character in it.', 'Not a link.', 'Only https links are loaded.',
		'A link with a name or password in it is not loaded.'])
		assert.ok(s in JA_TEXT, s);
	for (const k of ['timeout', 'tls', 'redirects', 'redirect to non-https', 'http', 'too big', 'not utf-8', 'network'])
		assert.ok(fetchFailText(k, 404)[0] in JA_TEXT, k);
	assert.equal(t(...fetchFailText('http', 404)), 'Not loaded: the server answered 404.');
	assert.equal(t(...fetchFailText('timeout')), 'Not loaded: no answer within 20 s.');
	assert.equal(utf8Len('a\u00e9\u3042\u{1f600}'), 1 + 2 + 3 + 4);
});

test('R13-A7: every setting that travels has a Settings title; values as Settings words them', () => {
	for (const k of Object.keys(SETTING_SPECS)) {
		const x = settingTitleEn(k);
		if (NO_SWITCH_SETTINGS.includes(k)) {
			assert.equal(x, null, k);
			continue;
		}
		assert.ok(x, `${k}: no title`);
		for (const en of x) {
			if (!en)
				continue;
			const same = /^[A-Z0-9 .]+$/.test(en) || ['Bluetooth', 'GeoJSON', 'GPX 1.1', 'KML 2.2', 'u-blox', 'Hemisphere', 'Quectel', 'Unicore', 'MediaTek (MTK)', 'SiRF', 'Garmin',
				'Airoha', 'SkyTraq', 'CASIC (Hangzhou Zhongke)', 'ST Teseo'].includes(en);
			assert.ok(same || en in JA_TEXT, `${k}: "${en}" has no Japanese`);
		}
		assert.ok(!settingLabel(k, t).includes(k), `${k}: the stored key is not shown`);
	}
	for (const k of Object.keys(SETTING_TITLES))
		assert.ok(k in SETTING_SPECS, `${k} is not a setting that travels`);
	const get = (k) => (k === 'len_unit' ? 'metric' : null);
	const ln = (id) => (id === 'ja' ? '日本語' : id === 'en' ? 'English' : 'Automatic');
	const v = (k, x, g = get, tt = t) => settingValueShown(k, x, g, tt, ln);
	assert.equal(v('mock_send', true), 'On');
	assert.equal(v('disable_ntrip', true), 'Off', 'the service\'s inverted switch');
	assert.equal(v('corr_src', 'usb_radio'), 'On');
	assert.equal(v('corr_src', 'ntrip'), 'Off');
	assert.equal(v('reconnect_max_tries', 0), 'Never');
	assert.equal(v('reconnect_max_tries', 3), 'After 3 tries');
	assert.equal(v('rec_interval_s', 0), 'Every fix');
	assert.equal(v('alarm_acc_cm', 50), '50 cm');
	assert.equal(v('alarm_acc_cm', 150), '1.5 m');
	assert.equal(v('alarm_acc_cm', 200), '2 m');
	assert.match(v('alarm_acc_cm', 50, () => 'feet'), /ft/);
	assert.equal(v('alarm_acc_cm', 50, () => 'ft_in'), '1\' 7.7"');
	assert.equal(v('rec_gate_acc_cm', 200), '2 m or better');
	assert.equal(v('alarm_nofix_s', 120), '2 min');
	assert.equal(v('rec_space_mb', 2000), '2 GB, oldest deleted first');
	assert.equal(v('source', 'demo'), 'DEMO');
	assert.equal(v('source', 'tcp'), 'Network');
	assert.equal(v('app_lang', 'ja'), '日本語');
	assert.equal(v('speed_unit', 'warp'), 'warp');
	assert.equal(v('speed_unit', 'auto'), 'Automatic');
	assert.equal(v('tcp_port', '2101'), '2101');
	assert.equal(v('speed_unit', null), '-');
	assert.equal(v('map_base', 'osm'), 'OpenStreetMap');
	assert.equal(v('rec_gate_fix', 'any'), 'Any fix');
	assert.equal(v('mock_datum', 'osgb36'), 'OSGB36 (Great Britain, Helmert only)');
	assert.equal(settingLabel('exp_usb', t), 'Experimental features > USB receivers');
	assert.equal(settingLabel('ntrip_pass', t), 'Corrections (RTK / NTRIP) > Password');
	assert.equal(settingLabel('speed_unit', t), 'Speed unit');
	assert.equal(settingLabel('ble_uart_mode', t), 'Setting without a page (ble_uart_mode)');
	assert.equal(v('mock_send', false, get, tj), 'オフ');
	assert.equal(settingLabel('exp_usb', tj), '試験的な機能 > USB 受信機');
});

test('R13-B1: what storeSettings tells Java, with the Dart screen\'s keys and types', () => {
	assert.deepEqual(pushesFor(['mock_send']), { live: true, alarms: false, exp: false, lang: false });
	assert.deepEqual(pushesFor(['len_unit', 'exp_on', 'app_lang']), { live: false, alarms: true, exp: true, lang: true });
	assert.deepEqual(pushesFor(['autostart']), { live: false, alarms: false, exp: false, lang: false });
	const l = liveArgs(getOf({ mock_lat_offset_meters: '2.5', mock_datum: 'custom', mock_datum_custom: 'bad', mock_hold_kmh: 4 }));
	assert.equal(l.mock_lat_offset_meters, 2.5);
	assert.equal(l.mock_lon_offset_meters, 0);
	assert.equal(l.mock_datum, 'off', 'an invalid custom is sent as off');
	assert.equal(l.mock_hold_kmh, 0, 'a speed not offered is off');
	assert.equal(l.mock_send, true);
	assert.equal(l.mock_timestamp_use_system_time, true);
	assert.throws(() => liveArgs(getOf({ mock_alt_offset_meters: 'x' })), /FormatException/, 'Dart\'s double.parse threw: nothing sent');
	assert.deepEqual(Object.keys(mockOptArgs(getOf({}))).sort(), ['mock_alt_ref', 'mock_antenna_height_m', 'mock_compass_bearing', 'mock_course_filter', 'mock_datum',
		'mock_datum_custom', 'mock_hold_kmh', 'mock_send', 'mock_timestamp_use_system_time']);
	const a = alarmArgs(getOf({ alarm_acc_cm: 50, len_unit: 'us_ft', alarm_nofix_s: 7 }));
	assert.equal(a.alarm_acc_m, 0.5);
	assert.equal(a.alarm_feet, true);
	assert.equal(a.alarm_len_unit, 'us_ft');
	assert.equal(a.alarm_nofix_s, 0, 'not offered = off');
	assert.equal(a.alarm_sound, true);
	assert.deepEqual(expOnIds(getOf({ exp_on: false, exp_ble: true })), []);
	assert.deepEqual(expOnIds(getOf({ exp_on: true, exp_ble: true, exp_usb: false, exp_septentrio: true })), ['ble', 'septentrio']);
});

test('the settings file check runs on a plain object only', () => {
	assert.ok(settingsCheck({}).ok);
	assert.equal(settingsCheck({ __proto__: null, x: 1 }).ok, false);
});

test('every base map the web screen can store passes the settings file check', async () => {
	const { BASE_IDS } = await import('../map-logic.js');
	assert.deepEqual([...SETTING_SPECS.map_base.choices].sort(), [...BASE_IDS].sort());
});
