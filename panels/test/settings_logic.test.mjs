// The Settings pages' pure rules (WP-P1a), ported from the Dart tests: test/mock_options_test.dart,
// test/alarm_test.dart, test/experimental_test.dart, test/connection_reach_test.dart, test/wp18_test.dart (datum,
// geoid, recording gate), review_r14a (R14-A11, R14-A12), review_r15b_saved (R15-B1), review_r12d (R12-D1: only a tick
// turns a feature on), plus the parity of the experimental registry with Dart and Java and of the settings titles
// with Dart. Run: node --test test/settings_logic.test.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { trIn } from '../i18n-logic.js';
import { JA_TEXT } from '../strings-ja.js';
import * as S from '../settings-logic.js';
import * as F from '../coord-format-logic.js';
import * as M from '../mock-options-logic.js';
import * as CA from '../connect-args-logic.js';
import * as D from '../datum-logic.js';
import * as A from '../alarm-logic.js';
import * as E from '../experimental-logic.js';
import * as L from '../settings-labels-logic.js';

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', '..');
const tr = (en, a) => trIn('en', en, a);
const trJa = (en, a) => trIn('ja', en, a);
const getter = (m) => (k) => (Object.prototype.hasOwnProperty.call(m, k) ? m[k] : null);

test('numbers: Dart int / double parsing and printing', () => {
	assert.equal(S.intOf(5), 5);
	assert.equal(S.intOf('60'), 60);
	assert.equal(S.intOf(' 7 '), 7);
	assert.equal(S.intOf(15.5), null);
	assert.equal(S.intOf('x'), null);
	assert.equal(S.intOf(null), null);
	assert.equal(S.dartDouble(1), '1.0');
	assert.equal(S.dartDouble(1.8), '1.8');
	assert.equal(S.dartDouble(-446.448), '-446.448');
	assert.equal(S.dartDoubleParse(' 1.5 '), 1.5);
	assert.equal(S.dartDoubleParse('1e3'), 1000);
	assert.ok(Number.isNaN(S.dartDoubleParse('NaN')));
	assert.equal(S.dartDoubleParse('0x10'), null);
	assert.equal(S.dartDoubleParse('1,5'), null);
	assert.equal(S.dartDoubleParse(''), null);
	assert.equal(S.validateDouble(tr, '-2.5'), null);
	assert.equal(S.validateDouble(tr, 'abc'), 'Numbers with fractions only');
	assert.equal(S.validateDoublePositive(tr, '0'), 'Greater than 0 only');
	assert.equal(S.validateDoublePositive(tr, '5.0'), null);
	assert.equal(S.validateDoublePositive(tr, ''), 'Numbers with fractions only');
	assert.equal(S.displayDir(tr, '/storage/emulated/0/Android/x'), 'Internal storage: Android/x');
});

test('reconnect interval and give-up: only the offered values, else 15 s / never', () => {
	assert.equal(S.reconnectSecsOf(null), 15);
	assert.equal(S.reconnectSecsOf(5), 5);
	assert.equal(S.reconnectSecsOf('60'), 60);
	for (const bad of [0, 7, -15, 'x', 3600])
		assert.equal(S.reconnectSecsOf(bad), 15, String(bad));
	assert.equal(S.giveUpOf(null), 0);
	assert.equal(S.giveUpOf(10), 10);
	assert.equal(S.giveUpOf(11), 0);
	assert.equal(S.giveUpOf('abc'), 0);
	assert.match(S.reconnectSubtitle(tr, 5, 0), /every 5 seconds until you disconnect/);
	assert.match(S.reconnectSubtitle(tr, 60, 3), /gives up after 3 tries/);
	assert.equal(S.giveUpLabel(tr, 0), 'Never');
	assert.equal(S.giveUpLabel(tr, 3), 'After 3 tries');
});

test('R42: the GSV families are on unless unticked; the reach args carry them and the app to open', () => {
	assert.equal(S.ASK_GSV_FAMILIES.length, 11);
	const java = fs.readFileSync(path.join(ROOT, 'android/app/src/main/java/com/clearevo/libbluetooth_gnss_service/gsv_ask.java'), 'utf8');
	for (const [id] of S.ASK_GSV_FAMILIES)
		assert.ok(java.includes(`"${id}"`), `gsv_ask.java names ${id}`);
	const a = CA.reachArgs(getter({ ask_gsv_mtk: false, open_app: ' com.x ' }));
	assert.equal(a.ask_gsv, true);
	assert.equal(a.ask_gsv_mtk, false);
	assert.equal(a.ask_gsv_ublox, true);
	assert.equal(a.open_app, 'com.x');
	assert.equal(a.reconnect_interval_secs, 15);
	assert.equal(CA.reachArgs(getter({})).open_app, undefined, 'no app: no key');
	assert.equal(S.askGsvFamiliesOn(getter({ ask_gsv_st: false, ask_gsv_sirf: 'no' })), 10, 'only a real false unticks');
	for (const [, , note] of S.ASK_GSV_FAMILIES)
		assert.ok(JA_TEXT[note], `Japanese for: ${note}`);
	assert.ok(JA_TEXT[S.ASK_GSV_NOTE]);
});

test('DEMO and the receiver row: named DEMO, a summary for every source', () => {
	assert.equal(S.sourceOf('demo'), 'demo');
	assert.equal(S.sourceOf('nonsense'), 'bt');
	assert.equal(S.demoName(tr, null, null), 'DEMO replay (bundled track)');
	assert.equal(S.demoName(tr, 'content://x/y', 'drive.nmea'), 'DEMO replay (drive.nmea)');
	assert.equal(S.demoName(tr, 'content://x/y', ''), 'DEMO replay (a file you chose)');
	assert.equal(S.receiverSummary(tr, getter({}), {}), 'None chosen');
	assert.equal(S.receiverSummary(tr, getter({ target_bdaddr: 'AA:BB:CC:DD:EE:FF' }), { 'AA:BB:CC:DD:EE:FF': 'GNSS X' }), 'GNSS X');
	assert.equal(S.receiverSummary(tr, getter({ target_bdaddr: 'AA:BB:CC:DD:EE:FF' }), {}), 'Receiver ...EE:FF (not paired)');
	assert.equal(S.receiverSummary(tr, getter({ target_bdaddr: 'AA:BB:CC:DD:EE:FF', ble_scan_addr: 'AA:BB:CC:DD:EE:FF', ble_scan_name: 'LE GNSS' }), {}), 'LE GNSS');
	assert.equal(S.receiverSummary(tr, getter({ source: 'tcp', tcp_host: '192.168.1.5', tcp_port: '5000' }), {}), '192.168.1.5:5000');
	assert.equal(S.receiverSummary(tr, getter({ source: 'tcp', tcp_host: 'h:1', tcp_port: '5000' }), {}), 'None chosen', 'host:port in the host');
	assert.equal(S.receiverSummary(tr, getter({ source: 'tcp', tcp_host: 'h', tcp_port: '0' }), {}), 'None chosen');
	assert.equal(S.receiverSummary(tr, getter({ source: 'usb', usb_device_name: '/dev/bus/usb/1' }), {}), 'USB receiver');
	assert.equal(S.receiverSummary(tr, getter({ source: 'serial', serial_path: '/dev/ttyS1' }), {}), '/dev/ttyS1');
	assert.equal(S.receiverSummary(tr, getter({ source: 'serial', serial_path: '/dev/../x' }), {}), 'None chosen');
	assert.match(S.receiverSummary(tr, getter({ source: 'demo' }), {}), /^DEMO/);
});

test('USB line: the chip by name and the port count', () => {
	assert.equal(S.usbDeviceSubtitle(tr, { chip: 'cdc', ports: 1 }), 'USB serial (standard CDC)');
	assert.equal(S.usbDeviceSubtitle(tr, { chip: 'cp210x', ports: 2 }), 'USB serial (Silicon Labs CP210x), 2 ports');
	assert.match(S.usbDeviceSubtitle(tr, { chip: 'generic', ports: 1 }), /may not work/);
	assert.match(S.usbDeviceSubtitle(tr, { chip: 'generic', ports: 0 }), /can drive/);
	assert.equal(S.usbDeviceSubtitle(tr, { cdc: true }), 'USB serial (standard CDC)');
});

test('USB radio: args only while the radio is the source; its label', () => {
	assert.deepEqual(CA.corrArgs(getter({})), {});
	assert.deepEqual(CA.corrArgs(getter({ corr_src: 'usb_radio', usb_radio_name: ' d ' })), { corr_src: 'usb_radio', usb_radio_name: 'd', usb_radio_vid: '', usb_radio_pid: '', usb_radio_baud: '9600', usb_radio_port: '0' });
	assert.equal(CA.radioChosen(getter({ corr_src: 'usb_radio' })), false, 'no device named');
	assert.equal(CA.radioChosen(getter({ corr_src: 'usb_radio', usb_radio_vid: '1027' })), true);
	assert.equal(S.radioLabel(tr, getter({})), '');
	assert.equal(S.radioLabel(tr, getter({ usb_radio_name: 'd' })), 'USB radio');
	assert.equal(S.radioLabel(tr, getter({ usb_radio_name: 'd', usb_radio_product: 'Radio X' })), 'Radio X');
});

test('recording: offered values only; file types; the gate (wp18)', () => {
	const a = CA.recArgs(getter({ rec_interval_s: 5, rec_min_speed_kmh: 3, rec_gate_acc_cm: 50, rec_gate_fix: 'fixed', rec_gate_age_s: 10, track_speed: false }));
	assert.equal(a.rec_interval_s, 5);
	assert.equal(a.rec_min_speed_kmh, 0, 'not offered = off');
	assert.equal(a.rec_csv, true);
	assert.equal(a.rec_gpx, false);
	assert.equal(a.track_speed, false);
	assert.equal(a.track_accuracy, true);
	assert.deepEqual(CA.recGateArgs(getter({ rec_gate_acc_cm: 51, rec_gate_fix: 'rtk', rec_gate_age_s: 'x' })), { rec_gate_acc_cm: 0, rec_gate_fix: 'any', rec_gate_age_s: 0 });
	assert.equal(S.gateAccLabel(tr, 0), 'Off');
	assert.equal(S.gateAccLabel(tr, 2), '2 cm or better');
	assert.equal(S.gateAccLabel(tr, 200), '2 m or better');
	assert.equal(S.gateAccLabel(tr, 50, 'feet'), '1.6 ft or better');
	assert.equal(S.gateAccLabel(tr, 2, 'feet'), '0.07 ft or better');
	assert.equal(S.gateAccLabel(tr, 50, 'us_ft'), '1.6 ftUS or better');
	assert.equal(S.gateAccLabel(tr, 50, 'ft_in'), '1\' 8" or better');
	assert.equal(S.gateAccLabel(tr, 10, 'ft_in'), '0\' 3.9" or better');
	assert.equal(S.gateFixLabel(tr, 'fixed'), 'RTK fixed only');
	assert.equal(S.gateFixLabel(tr, 'nonsense'), 'Any fix');
	assert.equal(S.gateAgeLabel(tr, 5), '5 s or newer');
	assert.equal(S.spaceLabel(tr, 2000), '2 GB, oldest deleted first');
	assert.equal(S.spaceLabel(tr, 500), '500 MB, oldest deleted first');
	assert.equal(S.intervalLabel(tr, 0), 'Every fix');
	const none = { rec_csv: false, rec_raw: false, rec_gpx: false, rec_geojson: false, rec_kml: false, rec_nmea: false };
	assert.match(S.recTypesWarning(tr, none, true), /nothing would be saved/);
	assert.match(S.recTypesWarning(tr, none, false), /recording would save nothing/);
	assert.match(S.recTypesWarning(tr, { ...none, rec_raw: true }, true), /To share a recording as GPX or KML/);
	assert.equal(S.recTypesWarning(tr, { ...none, rec_csv: true }, true), null);
});

test('look: unknown theme / font / unit / language are the defaults; the screen-on rule', () => {
	assert.equal(S.themeOf('light'), 'light');
	assert.equal(S.themeOf('teal'), 'navy');
	assert.equal(S.fontOf('plex'), 'plex');
	assert.equal(S.fontOf(null), 'b612');
	assert.equal(F.lenUnitOf('ft_in'), 'ft_in');
	assert.equal(F.lenUnitOf('yards'), 'metric');
	assert.equal(S.langPrefOf('ja'), 'ja');
	assert.equal(S.langPrefOf('fr'), 'auto');
	assert.equal(S.screenOnWanted(true, null), true, 'on while connected by default');
	assert.equal(S.screenOnWanted(true, false), false);
	assert.equal(S.screenOnWanted(false, true), false);
	assert.equal(F.feetInchesText(1.6, 2), '5\' 3.0"');
	for (const l of [S.coordFormatLabels(trJa), S.lenUnitLabels(trJa), S.themeLabels(trJa), S.speedLabels(trJa)])
		for (const v of Object.values(l))
			assert.ok(/[^\x20-\x7e]/.test(v) || ['UTC', 'km/h', 'mph'].includes(v), `Japanese for ${v}`);
});

test('mock options: absent prefs are the old behaviour, garbage is the default (mock_options_test)', () => {
	assert.deepEqual(CA.mockOptArgs(() => null), {
		mock_send: true, mock_alt_ref: 'ellipsoidal', mock_antenna_height_m: 0, mock_hold_kmh: 0, mock_compass_bearing: false,
		mock_timestamp_use_system_time: true, mock_datum: 'off', mock_datum_custom: '', mock_course_filter: 0,
	});
	const a = CA.mockOptArgs(getter({ mock_send: false, mock_alt_ref: 'msl', mock_antenna_height_m: '1.8', mock_hold_kmh: 3, mock_compass_bearing: true, mock_timestamp_use_system_time: false }));
	assert.equal(a.mock_send, false);
	assert.equal(a.mock_alt_ref, 'msl');
	assert.equal(a.mock_antenna_height_m, 1.8);
	assert.equal(a.mock_hold_kmh, 3);
	assert.equal(a.mock_compass_bearing, true);
	assert.equal(a.mock_timestamp_use_system_time, false);
	const b = CA.mockOptArgs(getter({ mock_send: 'false', mock_alt_ref: 'geoid', mock_antenna_height_m: '-2', mock_hold_kmh: 4, mock_compass_bearing: 'true', mock_timestamp_use_system_time: 'no' }));
	assert.equal(b.mock_send, true, 'only a real false turns sending off');
	assert.equal(b.mock_alt_ref, 'ellipsoidal');
	assert.equal(b.mock_antenna_height_m, 0);
	assert.equal(b.mock_hold_kmh, 0);
	assert.equal(b.mock_compass_bearing, false);
	assert.equal(b.mock_timestamp_use_system_time, true);
	for (const v of [null, '', 'x', '1,8', NaN, Infinity, 101, -0.1])
		assert.equal(M.antennaHOf(v), 0, String(v));
	assert.equal(M.antennaHOf(100), 100);
	assert.equal(M.antennaHOf(' 2.5 '), 2.5);
	assert.equal(M.antennaStored('1.80'), '1.8');
	assert.equal(M.antennaStored('2'), '2.0');
	assert.equal(M.antennaStored(''), '0.0');
	assert.equal(M.courseFilterOf('3'), 3);
	assert.equal(M.courseFilterOf(6), 0);
	assert.equal(M.courseFilterOf(2.5), 0);
});

test('mock options: the typed antenna height, banners, words', () => {
	assert.equal(M.antennaHError(tr, ''), null);
	assert.equal(M.antennaHError(tr, null), null);
	assert.equal(M.antennaHError(tr, '1.83'), null);
	assert.match(M.antennaHError(tr, 'abc'), /number/);
	assert.match(M.antennaHError(tr, '-1'), /Between/);
	assert.match(M.antennaHError(tr, '250'), /Between/);
	assert.match(M.antennaHError(tr, 'NaN'), /number/);
	assert.deepEqual(M.mockShiftNotices(tr, () => null), []);
	assert.deepEqual(M.mockShiftNotices(tr, getter({ mock_compass_bearing: true })), [], 'the compass moves no position');
	assert.deepEqual(M.mockShiftNotices(tr, getter({ mock_send: false })), [], 'the status block says off');
	const l = M.mockShiftNotices(tr, getter({ mock_antenna_height_m: '1.8', mock_hold_kmh: 2 }));
	assert.equal(l.length, 2);
	assert.match(l[0], /1\.80 m/);
	assert.match(l[1], /slower than 2 km\/h/);
	assert.match(M.mockShiftNotices(tr, getter({ mock_antenna_height_m: '1.8' }), { demo: 'local' })[0], /DEMO replay shown here only/);
	assert.match(M.mockShiftNotices(tr, getter({ mock_antenna_height_m: '1.8', mock_send: false }))[0], /shown and recorded here/);
	assert.equal(M.altSentText(tr, 'ellipsoidal', 'ellipsoidal'), 'Ellipsoidal (WGS84)');
	assert.equal(M.altSentText(tr, 'orthometric', 'msl'), 'Mean sea level');
	assert.match(M.altSentText(tr, 'orthometric', 'ellipsoidal'), /no geoid separation/);
	assert.equal(M.altSentText(tr, '', 'ellipsoidal'), '-');
	assert.match(M.altRefHelp(tr, 'msl'), /WGS84 ellipsoidal/);
	assert.equal(M.bearingSrcText(tr, 'none'), '-');
	assert.match(M.heldText(tr, 2), /below 2 km\/h/);
	assert.doesNotMatch(M.heldText(tr, 7), /km\/h/, 'not an offered speed: no number made up');
	// R14-A11: with sending off the hint does not speak of other apps
	assert.match(M.testOffsetsHint(tr, false), /shown and recorded here/);
	assert.match(M.testOffsetsHint(tr, true), /sent to other apps/);
	assert.match(M.testOffsetsHint(tr, null), /sent to other apps/);
});

test('live args: the options and the four offsets as numbers; an offset Dart cannot parse sends nothing', () => {
	const a = CA.liveArgs(getter({ mock_lat_offset_meters: '-2.5', mock_timestamp_offset_secs: '1e1' }));
	assert.equal(a.mock_lat_offset_meters, -2.5);
	assert.equal(a.mock_timestamp_offset_secs, 10);
	assert.equal(a.mock_lon_offset_meters, 0);
	assert.equal(a.mock_send, true);
	assert.throws(() => CA.liveArgs(getter({ mock_alt_offset_meters: 'x' })));
});

test('datum: what Java\'s datum.custom refuses is refused; an invalid custom is sent as off (wp18)', () => {
	const ok = D.datumCustomOf('-446.448,125.157,-542.060,-0.1502,-0.2470,-0.8421,20.4894,pv,airy');
	assert.deepEqual(ok.t, [-446.448, 125.157, -542.06]);
	assert.equal(ok.coordinateFrame, false);
	assert.equal(D.datumCustomOf(D.datumCustomText(ok)).s, 20.4894);
	assert.equal(D.datumCustomText({ t: [1, 0, 0], r: [0, 0, 0], s: 0, coordinateFrame: true, ellipsoid: 'grs80' }), '1.0,0.0,0.0,0.0,0.0,0.0,0.0,cf,grs80');
	assert.equal(D.datumCustomOf(' 1 , +2 , .5 , 1. ,0,0,1e2, cf , grs80 ').coordinateFrame, true);
	for (const bad of [null, 7, '', '1,2,3,4,5,6,7,pv', '1,2,3,4,5,6,7,pv,airy,x', 'a,2,3,4,5,6,7,pv,airy', 'NaN,0,0,0,0,0,0,pv,wgs84',
		'Infinity,0,0,0,0,0,0,pv,wgs84', '0x10,0,0,0,0,0,0,pv,wgs84', '1,2,3,4,5,6,7,xx,airy', '1,2,3,4,5,6,7,pv,mars', '10001,0,0,0,0,0,0,pv,wgs84',
		'0,0,0,101,0,0,0,pv,wgs84', '0,0,0,0,0,0,1001,pv,wgs84', '1\u00a0,0,0,0,0,0,0,pv,wgs84', '\uff11,0,0,0,0,0,0,pv,wgs84'])
		assert.equal(D.datumCustomOf(bad), null, String(bad));
	assert.equal(D.datumNumber('1e400'), null);
	assert.deepEqual(D.datumArgs(getter({})), { mock_datum: 'off', mock_datum_custom: '' });
	assert.equal(D.datumArgs(getter({ mock_datum: 'etrf2014' })).mock_datum, 'etrf2014');
	assert.equal(D.datumArgs(getter({ mock_datum: 'nad83' })).mock_datum, 'off');
	assert.equal(D.datumArgs(getter({ mock_datum: 'custom', mock_datum_custom: '1,2' })).mock_datum, 'off');
	assert.equal(D.datumArgs(getter({ mock_datum: 'custom', mock_datum_custom: '1,2,3,0,0,0,0,pv,wgs84' })).mock_datum, 'custom');
	assert.equal(D.datumNotice(getter({}), { send: true }, tr), null);
	assert.match(D.datumNotice(getter({ mock_datum: 'etrf2020' }), { send: true }, tr), /transformed to ETRF2020: it is not WGS84/);
	assert.match(D.datumNotice(getter({ mock_datum: 'etrf2020' }), { send: false }, tr), /Nothing is sent/);
	assert.match(D.datumNotice(getter({ mock_datum: 'osgb36' }), { send: true, demo: 'local' }, tr), /not transformed/);
	assert.ok(M.mockShiftNotices(tr, getter({ mock_datum: 'etrf2020', mock_send: true })).some((n) => n.includes('ETRF2020')));
});

test('geoid texts and the altitude choice (wp18)', () => {
	assert.equal(D.geoidInfoText(null, tr), 'No geoid model imported.');
	assert.equal(D.geoidInfoText({ rows: 721, cols: 1440, dlat: 0.25, dlon: 0.25, global: true }, tr), '721 x 1440 points, 15.0\' x 15.0\' spacing, whole Earth');
	assert.equal(D.geoidInfoText({ rows: '721' }, tr), 'No geoid model imported.');
	assert.equal(D.geoidErrorText('larger than 1 GB', tr), 'The file is larger than 1 GB.');
	assert.match(D.geoidErrorText('not a GTX header', tr), /not a GTX/);
	assert.equal(D.geoidErrorText('anything', tr), 'The file could not be read.');
	assert.equal(M.altSentText(tr, 'orthometric', 'geoid_model', 'geoid_model'), 'From the imported geoid model');
	assert.match(M.altSentText(tr, 'orthometric', 'geoid_model', 'msl'), /^Mean sea level \(no geoid model/);
});

test('alarms: defaults off, metres to the service, garbage off (alarm_test)', () => {
	const a = A.alarmArgs(getter(A.ALARM_DEFAULTS));
	assert.equal(A.alarmsOn(a), 0);
	assert.equal(a.alarm_acc_m, 0);
	assert.equal(a.alarm_sound, true);
	assert.equal(a.alarm_repeat, false);
	assert.equal('alarm_acc_cm' in a, false, 'the service reads metres');
	assert.equal(a.alarm_feet, false);
	assert.equal(a.alarm_len_unit, 'metric');
	const b = A.alarmArgs(getter({ alarm_link: true, alarm_nofix_s: 10, alarm_acc_cm: 5, alarm_pdop: '4', alarm_sats_min: 6, len_unit: 'us_ft' }));
	assert.equal(b.alarm_acc_m, 0.05);
	assert.equal(b.alarm_pdop, 4, 'a number stored as text is read');
	assert.equal(A.alarmsOn(b), 5);
	assert.equal(b.alarm_feet, true);
	assert.equal(b.alarm_len_unit, 'us_ft');
	const c = A.alarmArgs(getter({ alarm_link: 'yes', alarm_nofix_s: -5, alarm_rtk_notfixed_s: 7, alarm_ntrip_down_s: 'abc', alarm_corr_age_s: 1e9, alarm_acc_cm: 3, alarm_pdop: null, alarm_sats_min: 99, alarm_sound: 1 }));
	assert.equal(A.alarmsOn(c), 0);
	assert.equal(c.alarm_sound, true, 'not a bool: the default');
	assert.equal(A.alarmsOnText(tr, 0), 'No alarm is on.');
	assert.equal(A.alarmsOnText(tr, 1), '1 alarm is on.');
	assert.equal(A.alarmsOnText(tr, 3), '3 alarms are on.');
});

test('alarm presets: each matches itself, a hand change matches none, sound stays; details in the unit (R14-A12)', () => {
	for (const p of A.alarmPresetsFor(tr)) {
		const prefs = { ...A.ALARM_DEFAULTS, alarm_sound: false, ...p.values };
		assert.equal(A.presetMatching(getter(prefs)), p.id, p.id);
		assert.equal(A.alarmArgs(getter(prefs)).alarm_sound, false);
		for (const k of Object.keys(p.values))
			assert.ok(k in A.ALARM_DEFAULTS, `${p.id} sets an unknown key ${k}`);
	}
	assert.equal(A.presetMatching(getter({ ...A.ALARM_DEFAULTS, alarm_pdop: 6 })), null);
	const nav = A.alarmPresetsFor(tr).find((p) => p.id === 'nav');
	assert.equal(A.alarmsOn(A.alarmArgs(getter({ ...A.ALARM_DEFAULTS, ...nav.values }))), 1);
	const sub = (u) => A.alarmPresetsFor(tr, u).find((p) => p.id === 'submetre').detail;
	assert.match(sub('metric'), /worse than 1 m/);
	assert.match(sub('feet'), /worse than 3\.3 ft/);
	assert.doesNotMatch(sub('feet'), /1 m/);
	assert.match(A.alarmPresetsFor(tr, 'feet').find((p) => p.id === 'rtk').detail, /0\.16 ft/);
});

test('alarm labels and the status from the service', () => {
	assert.equal(A.secsLabel(tr, 0), 'Off');
	assert.equal(A.secsLabel(tr, 30), '30 s');
	assert.equal(A.secsLabel(tr, 120), '2 min');
	assert.equal(A.accLabel(tr, 5), '5 cm');
	assert.equal(A.accLabel(tr, 100), '1 m');
	assert.equal(A.accLabel(tr, 500), '5 m');
	assert.equal(A.accLabel(tr, 100, 'feet'), '3.3 ft');
	assert.equal(A.accLabel(tr, 5, 'feet'), '0.16 ft');
	assert.equal(A.countLabel(tr, 0), 'Off');
	const st = A.parseAlarmStatus({ active: [
		{ id: 'link', text: 'Receiver link lost', since_ms: 1000, flaps: 0, flapping: false },
		{ id: 'nofix', text: 5, since_ms: 1000 }, 'junk', { id: 'pdop', text: 'PDOP above 4', since_ms: 'x' },
		{ id: 'sats', text: 'Fewer than 6 satellites used', since_ms: 2000, flaps: 3, flapping: true },
	], silenced: true });
	assert.deepEqual(st.active.map((x) => x.id), ['link', 'sats']);
	assert.equal(st.silenced, true);
	assert.deepEqual(A.parseAlarmStatus(null), { active: [], silenced: false });
	assert.deepEqual(A.parseAlarmStatus({ active: 'x', silenced: true }), { active: [], silenced: false });
	assert.equal(A.parseAlarmStatus({ active: Array.from({ length: 40 }, (_, i) => ({ id: `a${i}`, text: 't', since_ms: i })) }).active.length, 16);
	const since = Date.UTC(2026, 11, 8, 14, 3, 10);
	assert.equal(A.sinceText(tr, since, since + 125000, 'utc'), 'since 14:03:10 UTC (2 min 5 s)');
	assert.equal(A.sinceText(tr, since, since + 4000, 'utc'), 'since 14:03:10 UTC (4 s)');
	assert.equal(A.sinceText(tr, since, since + 3 * 3600000 + 60000, 'utc'), 'since 14:03:10 UTC (3 h 1 min)');
	assert.equal(A.sinceText(tr, since, since - 5000, 'utc'), 'since 14:03:10 UTC (0 s)', 'a clock behind is not negative');
	assert.match(A.alarmDetail(tr, { sinceMs: 0, flaps: 4, flapping: true }, 0, 'utc'), /comes and goes \(4 times\)/);
});

const dartEntries = () => [...fs.readFileSync(path.join(ROOT, 'lib/experimental.dart'), 'utf8')
	.matchAll(/ExpFeature\("([^"]+)", "([^"]+)", "((?:[^"\\]|\\.)*)", tested: (\w+), built: (\w+)\)/g)].map((m) => [m[1], m[2], m[3].replace(/\\'/g, '\''), m[4] === 'true', m[5] === 'true']);
const javaEntries = () => [...fs.readFileSync(path.join(ROOT, 'android/app/src/main/java/com/clearevo/libbluetooth_gnss_service/experimental.java'), 'utf8')
	.matchAll(/new feature\("([^"]+)", "([^"]+)", "((?:[^"\\]|\\.)*)", (\w+), (\w+)\)/g)].map((m) => [m[1], m[2], m[3], m[4] === 'true', m[5] === 'true']);

test('experimental: the registry is the same here, in Dart and in Java (a promotion flips all three)', () => {
	const js = E.EXP_FEATURES.map((f) => [f.id, f.name, f.why, f.tested, f.built]);
	assert.ok(js.length >= 10);
	assert.deepEqual(dartEntries(), js);
	assert.deepEqual(javaEntries(), js);
	assert.deepEqual(E.EXP_SHOWN.map((f) => f.id), ['ble', 'usb', 'tcp', 'ublox', 'racebox', 'ubx_only', 'usb_radio', 'serial_port', 'out_udp_bt', 'ntrip_server', 'ublox_base', 'septentrio']);
	assert.equal(E.expFeature('pointperfect').built, false);
	assert.deepEqual(E.EXP_PREF_KEYS.slice(0, 3), ['exp_on', 'exp_ble', 'exp_usb']);
	for (const f of E.EXP_SHOWN) {
		assert.ok(JA_TEXT[f.name], f.name);
		assert.ok(JA_TEXT[f.why], f.why);
		assert.ok(JA_TEXT[E.expRefusalText(f.id)], E.expRefusalText(f.id));
		assert.match(f.why, /Not yet tested by the developer/);
	}
	assert.equal(E.expRefusalText('usb'), 'Not connected: this receiver needs an experimental feature that is turned off (USB receivers). Turn it on in Settings > Experimental features.');
});

test('experimental: allowed only with the master and its own switch on; only a real true counts (R12-D1)', () => {
	assert.equal(E.expAllowedOf('usb', true, true), true);
	assert.equal(E.expAllowedOf('usb', null, null), false, 'never set: off');
	assert.equal(E.expAllowedOf('usb', false, true), false);
	assert.equal(E.expAllowedOf('usb', true, false), false);
	assert.equal(E.expAllowedOf('usb', 'true', 1), false);
	assert.equal(E.expAllowedOf('bt_classic', null, null), true, 'not experimental');
	const prefs = { exp_usb: true, exp_ble: false, exp_tcp: true, exp_racebox: true, exp_pointperfect: true };
	assert.deepEqual(E.expOnIds(true, getter(prefs)), ['usb', 'tcp', 'racebox'], 'reserved ids never go out');
	assert.deepEqual(E.expOnIds(false, getter(prefs)), []);
	assert.deepEqual(E.expTell(getter({ exp_on: true, exp_usb: true })), { on: true, ids: ['usb'] });
	assert.deepEqual(E.expTell(getter({ exp_on: 'true', exp_usb: true })), { on: false, ids: [] });
	assert.equal(E.expFeatureOfSource('usb'), 'usb');
	assert.equal(E.expFeatureOfSource('serial'), 'serial_port');
	assert.equal(E.expFeatureOfSource('bt'), null);
	assert.equal(E.expFeatureOfSource('bt', true), 'ble');
	assert.equal(E.expLogLine(true, ['usb']), 'experimental: on, features on: usb');
	assert.equal(E.expLogLine(false, []), 'experimental: off, features on: none');
});

test('R15-B1: the settings part of the connect args; a radio not allowed is said as NTRIP', () => {
	const get = getter({ autostart: true, reconnect: true, log_bt_rx: true, rec_gpx: true, rec_interval_s: 5, device_cep: '2.5', secure: false, reconnect_max_tries: 10, open_app: 'com.x', corr_src: 'usb_radio', usb_radio_name: 'd' });
	const s = CA.settingsConnectArgs(get, '/logs');
	assert.equal(s.autostart, true);
	assert.equal(s.log_bt_rx_log_uri, '/logs');
	assert.equal(s.rec_gpx, true);
	assert.equal(s.rec_interval_s, 5);
	assert.equal(s.device_cep, '2.5');
	assert.equal(s.secure, false);
	assert.equal(s.reconnect_max_tries, 10);
	assert.equal(s.corr_src, 'ntrip', 'the radio\'s experimental switch is off');
	assert.equal('open_app' in s, false, 'the person\'s own start only');
	assert.equal(CA.settingsConnectArgs((k) => (k === 'exp_on' || k === 'exp_usb_radio' ? true : get(k)), '/logs').corr_src, 'usb_radio');
	const d = CA.settingsConnectArgs(getter({}), '/logs');
	assert.equal(d.secure, true);
	assert.equal(d.device_cep, '5.0');
	assert.equal(d.log_bt_rx_log_uri, '');
	assert.equal(d.demo_mock, false);
});

// names that are the same in every language (makers, formats)
const SAME = new Set(['Bluetooth', 'USB', 'GPX 1.1', 'GeoJSON', 'KML 2.2', ...S.ASK_GSV_FAMILIES.map((f) => f[1])]);

test('settings labels: the same titles as Dart, each with its Japanese; values worded as Settings shows them', () => {
	const dart = fs.readFileSync(path.join(ROOT, 'lib/settings_labels.dart'), 'utf8');
	const n = (dart.slice(dart.indexOf('settingTitles = {'), dart.indexOf('};', dart.indexOf('settingTitles = {'))).match(/'\w+': \(/g) || []).length;
	assert.equal(Object.keys(L.SETTING_TITLES).length, n);
	for (const [k, [part, title]] of Object.entries(L.SETTING_TITLES)) {
		assert.ok(dart.includes(`'${k}':`), k);
		for (const t of [part, title])
			if (t !== '' && !SAME.has(t))
				assert.ok(JA_TEXT[t], `Japanese for ${k}: ${t}`);
	}
	assert.equal(L.settingLabel('alarm_pdop', tr), 'Alarms > PDOP above');
	assert.equal(L.settingLabel('reconnect', tr), 'Reconnect if the link drops');
	assert.equal(L.settingLabel('exp_usb', tr), 'Experimental features > USB receivers');
	assert.equal(L.settingLabel('zzz', tr), 'Setting without a page (zzz)');
	const g = getter({ len_unit: 'feet' });
	assert.equal(L.settingValueShown('disable_ntrip', true, g, tr, (id) => ({ auto: 'Automatic (phone language)', en: 'English', ja: '日本語' })[id] || id), 'Off');
	assert.equal(L.settingValueShown('corr_src', 'usb_radio', g, tr, (id) => ({ auto: 'Automatic (phone language)', en: 'English', ja: '日本語' })[id] || id), 'On');
	assert.equal(L.settingValueShown('alarm_acc_cm', 100, g, tr, (id) => ({ auto: 'Automatic (phone language)', en: 'English', ja: '日本語' })[id] || id), '3.3 ft');
	assert.equal(L.settingValueShown('reconnect_interval_secs', 30, g, tr, (id) => ({ auto: 'Automatic (phone language)', en: 'English', ja: '日本語' })[id] || id), '30 seconds');
	assert.equal(L.settingValueShown('mock_hold_kmh', 2, g, tr, (id) => ({ auto: 'Automatic (phone language)', en: 'English', ja: '日本語' })[id] || id), 'Below 2 km/h');
	assert.equal(L.settingValueShown('source', 'demo', g, tr, (id) => ({ auto: 'Automatic (phone language)', en: 'English', ja: '日本語' })[id] || id), 'DEMO');
	assert.equal(L.settingValueShown('app_theme', 'light', g, tr, (id) => ({ auto: 'Automatic (phone language)', en: 'English', ja: '日本語' })[id] || id), 'Light');
	assert.equal(L.settingValueShown('app_lang', 'ja', g, tr, (id) => ({ auto: 'Automatic (phone language)', en: 'English', ja: '日本語' })[id] || id), '日本語');
	// the web screen's own base map list (map-logic.js baseLabel): an unknown id is its default, the street map
	assert.equal(L.settingValueShown('map_base', 'nonsense', g, tr, (id) => ({ auto: 'Automatic (phone language)', en: 'English', ja: '日本語' })[id] || id), 'Street map (OpenFreeMap)');
	assert.equal(L.settingValueShown('map_base', 'osm', g, tr, (id) => ({ auto: 'Automatic (phone language)', en: 'English', ja: '日本語' })[id] || id), 'OpenStreetMap');
	assert.equal(L.settingValueShown('ntrip_type', 'tcp', g, tr, (id) => ({ auto: 'Automatic (phone language)', en: 'English', ja: '日本語' })[id] || id), 'TCP stream (no login)');
	assert.equal(L.settingValueShown('mock_datum', 'etrf2020', g, tr, (id) => ({ auto: 'Automatic (phone language)', en: 'English', ja: '日本語' })[id] || id), 'ETRF2020');
	assert.equal(L.settingValueShown('x', null, g, tr, (id) => ({ auto: 'Automatic (phone language)', en: 'English', ja: '日本語' })[id] || id), '-');
});

test('l10n: every text the Settings pages pass to tr() / phraseText() has its Japanese (l10n_test)', () => {
	const files = ['pages/settings.js', 'pages/settings-ui.js', 'pages/settings-look.js', 'pages/settings-mock.js', 'pages/settings-alarms.js',
		'pages/settings-experimental.js', 'pages/settings-recording.js', 'settings-logic.js', 'mock-options-logic.js', 'alarm-logic.js',
		'experimental-logic.js', 'settings-labels-logic.js', 'pages/position_out.js'];
	const missing = [];
	let n = 0;
	for (const f of files) {
		const src = fs.readFileSync(path.join(ROOT, 'panels', f), 'utf8');
		for (const m of src.matchAll(/\b(?:tr|trJa|phraseText|linkCard)\(\s*'((?:[^'\\]|\\.)*)'/g)) {
			const en = m[1].replace(/\\'/g, '\'').replace(/\\"/g, '"').replace(/\\u([0-9a-fA-F]{4})/g, (x, h) => String.fromCharCode(parseInt(h, 16)));
			n++;
			if (!JA_TEXT[en])
				missing.push(`${f}: ${en}`);
		}
	}
	assert.ok(n > 300, `premise: the texts were found (${n})`);
	assert.deepEqual(missing, []);
});
