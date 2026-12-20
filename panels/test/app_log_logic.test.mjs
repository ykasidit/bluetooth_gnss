// The web screen's trace lines (app-log-logic.js), ported from test/app_log_test.dart D4, review_log1 (L1-D1/D2,
// L1-D4), review_log3 (L3-D2), review_log10, review_log13, review_log21 (maskUrls).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import { OTHER_SETTINGS, errorLogText, errorState, maskUrls, settingLogText, stackLines, webErrorText } from '../app-log-logic.js';
import { SECRET_SETTINGS } from '../settings-tables.js';

test('D4 settings changes are logged, secrets masked', () => {
	assert.equal(settingLogText('reconnect', true), 'setting: reconnect = true');
	assert.equal(settingLogText('speed_unit', 'kmh'), 'setting: speed_unit = kmh');
	for (const k of ['ntrip_pass', 'ntrip_user', 'ref_lat_lon', 'tcp_host', 'target_bdaddr', 'log_bt_rx_log_uri', 'ntrip_host', 'ntrip_mountpoint']) {
		assert.equal(settingLogText(k, 'secret-13.7,100.5'), `setting: ${k} = (set)`);
		assert.equal(settingLogText(k, ''), `setting: ${k} = (empty)`);
		assert.equal(settingLogText(k, null), `setting: ${k} = (empty)`);
	}
	assert.equal(settingLogText('mock_lat_offset_meters', '12.5'), 'setting: mock_lat_offset_meters = 12.5');
	assert.equal(settingLogText('exp_usb', false), 'setting: exp_usb = false');
	assert.ok(!settingLogText('ntrip_host', 'somchai-base.dyndns.example').includes('somchai'));
	for (const k of SECRET_SETTINGS)
		assert.equal(settingLogText(k, 'x'), `setting: ${k} = (set)`, k);
	assert.ok(OTHER_SETTINGS.includes('ntrip_profiles') && OTHER_SETTINGS.includes('serial_path'));
});

test('L1-D1/D2 L3-D2 L10 a repeating error with changing numbers: one full report and counts at 10, 100...', () => {
	const s = errorState();
	let full = 0;
	let counted = 0;
	for (let i = 0; i < 864000; i++) {
		const t = errorLogText(s, `WEB UNCAUGHT: RangeError: index ${i % 7} of ${i + 8} at 0x${(i * 77).toString(16)}\n#0 frame\n#1 frame`);
		if (t === null)
			continue;
		if (t.includes('#0 frame')) {
			full++;
		} else {
			counted++;
			assert.ok(!t.includes('\n'), 'a counted line is one line');
		}
	}
	assert.equal(full, 1);
	assert.equal(counted, 5, '10, 100, 1000, 10000, 100000');
});

test('errorLogText: past 64 kinds the table starts again', () => {
	const s = errorState();
	for (let i = 0; i < 64; i++)
		errorLogText(s, `kind ${String.fromCharCode(65 + (i % 26))}${String.fromCharCode(97 + Math.floor(i / 26))} failed`);
	assert.equal(s.seen.size, 64);
	errorLogText(s, 'a new kind');
	assert.equal(s.seen.size, 1);
});

test('L21 maskUrls ends at the blank and leaves the rest of the line', () => {
	assert.equal(maskUrls('failed, https://tile.openstreetmap.org/15/17876/11362.png (image resource service)'), 'failed, (url) (image resource service)');
	assert.equal(maskUrls('uri=HTTPS://tile.openstreetmap.org/15/17876/11362.png?q=48.2082,16.3738'), 'uri=(url)');
	assert.equal(maskUrls('<a href="https://www.openstreetmap.org/#map=15/48.2082/16.3738">x</a>'), '<a href="(url)">x</a>');
	assert.equal(maskUrls('ntrip://user:pw@caster.example:2101/MOUNT and tcp://192.168.1.5:5015'), '(url) and (url)');
	const plain = 'hb: up 12:34:56, version 2026.12.031, statusCode: 403';
	assert.equal(maskUrls(plain), plain);
});

test('webErrorText: own files keep their name and line, other addresses are masked, 8 frames at most', () => {
	const own = 'https://appassets.androidplatform.net/assets/web/';
	const stack = ['TypeError: x', ...Array.from({ length: 12 }, (_, i) => `    at f${i} (${own}pages/log.js:${10 + i}:3)`)].join('\n');
	const t = webErrorText('WEB ERROR', 'TypeError: failed to load https://tiles.example/15/1/2.pbf', stack, own);
	assert.match(t, /^WEB ERROR: TypeError: failed to load \(url\)/);
	assert.match(t, /pages\/log\.js:10:3/);
	assert.ok(!t.includes('appassets'), t);
	assert.ok(!t.includes('tiles.example'));
	assert.equal(t.split('\n').length, 9);
	assert.equal(stackLines(null, 8), '');
	assert.equal(stackLines('a\n\nb\nc', 2), 'a\nb');
});
