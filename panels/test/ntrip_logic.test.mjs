// Corrections logic (ntrip-logic.js, rtk-logic.js): the Dart tests of WP1 / WP14 and the review rounds R10-B, R11-A,
// R11-B, R12-B, R14-A ported (test/ntrip_parity_test.dart, test/wp14_test.dart, review_r11a/r11b/r12b/r14a).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as N from '../ntrip-logic.js';
import * as R from '../rtk-logic.js';

const EN = 'en';
const ROWS = [
	'CAS;caster.example;2101;Example;None;0;THA;13.7;100.5;0.0.0.0;0;http://example',
	'NET;EX;Example;B;N;http://example;none;none;',
	'STR;BKK1;Bangkok;RTCM 3.2;1005(10),1077(1);2;GPS+GLO+GAL;SNIP;THA;13.75;100.50;1;0;sNTRIP;none;B;N;5000;',
	'STR;CHIBA;Chiba;RTCM 3.3;1005(10),1074(1);2;GPS+QZS;SNIP;JPN;35.60;140.10;1;0;sNTRIP;none;B;N;5000;',
	'STR;NOPOS;Somewhere;RTCM 3.2;1005(10);2;GPS;SNIP;DEU;;;1;0;sNTRIP;none;B;N;5000;',
	'STR;SHORT;x;y',
	'STR;;empty name;RTCM 3;;2;GPS;N;THA;1;1;',
];
const P = N.profile;
const getOf = (m) => (k) => (Object.prototype.hasOwnProperty.call(m, k) ? m[k] : null);

// ---- profiles

test('a profile survives storage; garbage, duplicates and too many are dropped, never thrown', () => {
	const p = P({ id: 3, name: 'Farm', host: 'caster.example', port: '2102', tls: true, version: '2', user: 'u', pass: 'p:w@x', mount: 'MP', gga: false, gga_src: 'fixed', gga_pos: '1,2', gga_every: 5 });
	assert.deepEqual(N.parseProfiles(N.encodeProfiles([p])), [p]);
	assert.deepEqual(N.parseProfiles(null), []);
	assert.deepEqual(N.parseProfiles('{not json'), []);
	assert.deepEqual(N.parseProfiles('{"id":1}'), []);
	const mixed = N.parseProfiles(JSON.stringify([
		{ id: 1, host: 'a', version: '9', gga_every: 7, type: 'x', gga_src: 'satellite' },
		{ id: 1, host: 'dup' },
		{ host: 'no id' },
		'text',
		{ id: 2, tls: 'yes', name: '  ' + 'n'.repeat(80) + '  ' },
		{ id: 2.5 },
	]));
	assert.deepEqual(mixed.map((e) => e.id), [1, 2]);
	assert.equal(mixed[0].version, 'auto');
	assert.equal(mixed[0].gga_every, 29);
	assert.equal(mixed[0].type, N.TYPE_NTRIP);
	assert.equal(mixed[0].gga_src, 'receiver');
	assert.equal(mixed[1].tls, false);
	assert.equal(mixed[1].name.length, N.NAME_MAX);
	const many = JSON.stringify(Array.from({ length: 79 }, (_, i) => ({ id: i + 1 })));
	assert.equal(N.parseProfiles(many).length, N.PROFILES_MAX);
});

test('the single caster set up before becomes profile 1, unchanged; never twice', () => {
	const prefs = { ntrip_host: 'caster.example', ntrip_port: '443', ntrip_mountpoint: 'MP', ntrip_user: 'u', ntrip_pass: 'p' };
	const m = N.migrateProfiles(getOf(prefs));
	const p1 = m.list[0];
	assert.equal(m.list.length, 1);
	assert.equal(m.active, 1);
	assert.equal(p1.host, 'caster.example');
	assert.equal(p1.tls, true, 'port 443 was TLS before');
	assert.equal(p1.version, '1', 'NTRIP 1.0 is what was sent before');
	assert.equal(p1.gga, true);
	assert.equal(p1.gga_src, 'receiver');
	assert.equal(p1.gga_every, 29);
	prefs[N.PROFILES_KEY] = N.encodeProfiles(m.list);
	assert.equal(N.migrateProfiles(getOf(prefs)), null);
	const back = N.profileFromPrefs(getOf(N.prefsOfProfile(p1)), { id: 1 });
	assert.ok(N.sameProfile(back, p1));
});

test('first start: a stream set up before keeps NTRIP 1.0, a new setup starts on Automatic; once only', () => {
	const had = N.ensurePlan(getOf({ ntrip_host: 'caster.example', ntrip_port: '2101', ntrip_mountpoint: 'MP' }));
	assert.equal(had.ntrip_version, '1');
	assert.equal(N.parseProfiles(had[N.PROFILES_KEY])[0].mount, 'MP');
	assert.equal(had[N.ACTIVE_KEY], 1);
	const fresh = N.ensurePlan(getOf({ ntrip_host: 'igs-ip.net', ntrip_port: '2101' }));
	assert.equal(fresh.ntrip_version, 'auto');
	assert.equal(N.ensurePlan(getOf({ ...fresh })), null);
	// a version stored before is kept
	assert.equal(N.ensurePlan(getOf({ ntrip_version: '2', ntrip_mountpoint: 'MP' })).ntrip_version, '2');
});

test('connect args: every key the service reads, for the active profile', () => {
	const p = N.prefsOfProfile(P({ id: 1, host: 'h', port: '2101', mount: 'M', version: '2', tls: true, gga_src: 'fixed', gga_pos: '1.5,2.5', gga_every: 10 }));
	const a = N.ntripArgs(getOf(p));
	assert.equal(a.ntrip_host, 'h');
	assert.equal(a.ntrip_mountpoint, 'M');
	assert.equal(a.ntrip_version, '2');
	assert.equal(a.ntrip_tls, 'true');
	assert.equal(a.ntrip_gga_src, 'fixed');
	assert.equal(a.ntrip_gga_pos, '1.5,2.5');
	assert.equal(a.ntrip_gga_every, '10');
	assert.equal(a.ntrip_type, 'ntrip');
	assert.equal(N.ntripArgs(getOf({ ntrip_gga_src: 'phone' })).ntrip_gga_src, 'phone');
	assert.equal(N.ntripArgs(getOf({ ntrip_gga_src: 'satellite' })).ntrip_gga_src, 'receiver');
});

test('add, copy, delete: ids unique, the last profile stays, the active one moves on', () => {
	const a = P({ id: 1, name: 'A', host: 'a' });
	const r1 = N.addProfile([a], P({ id: 0, host: 'b' }));
	assert.equal(r1.profile.id, 2);
	const r2 = N.copyProfile(r1.list, a, EN);
	assert.equal(r2.profile.id, 3);
	assert.equal(r2.profile.name, 'A (copy)');
	assert.equal(r2.profile.host, 'a');
	assert.equal(N.deleteProfile([a], 1, 1), null, 'the last one');
	assert.equal(N.deleteProfile(r2.list, 9, 1), null, 'not in the list');
	const r3 = N.deleteProfile(r2.list, 1, 1);
	assert.deepEqual(r3.list.map((e) => e.id), [2, 3]);
	assert.equal(r3.active.id, 2);
	const full = Array.from({ length: N.PROFILES_MAX }, (_, i) => P({ id: i + 1 }));
	assert.equal(N.addProfile(full, a), null);
	assert.equal(N.copyProfile(full, a, EN), null);
});

test('ready only with host, port in range and a stream (a TCP source needs no stream)', () => {
	assert.equal(N.profileReady(P({ id: 1, host: 'h', port: '2101', mount: 'M' })), true);
	assert.equal(N.profileReady(P({ id: 1, host: 'h', port: '2101' })), false);
	assert.equal(N.profileReady(P({ id: 1, host: 'h', port: '2101', type: N.TYPE_TCP })), true);
	assert.equal(N.profileReady(P({ id: 1, host: '', port: '2101', mount: 'M' })), false);
	for (const port of ['0', '70000', 'x'])
		assert.equal(N.profileReady(P({ id: 1, host: 'h', port, mount: 'M' })), false, port);
});

// R11-B1: what Java ntrip_cfg.port_of answers (Integer.parseInt of the trimmed text, 1..65535)
const JAVA_PORT_OK = { 2101: true, 1: true, 65535: true, ' 443 ': true, '+2101': true, '': false, 0: false, 65536: false, '-2101': false,
	'21 01': false, '2101.0': false, '2e3': false, '0x835': false, '0X835': false, '99999999999999999999': false };

test('R11-B1: a caster port is decimal digits only, as Java reads it', () => {
	for (const [k, ok] of Object.entries(JAVA_PORT_OK)) {
		assert.equal(N.ntripPortOf(k) !== null, ok, `port '${k}'`);
		assert.equal(N.profileReady(P({ id: 1, host: 'caster.example', port: k, mount: 'M' })), ok, `caster '${k}'`);
		assert.equal(N.profileReady(P({ id: 1, type: N.TYPE_TCP, host: 'base.example', port: k })), ok, `tcp '${k}'`);
	}
});

test('R11-B1: with a port the service cannot read the screen says "not set up", not "settings differ"', () => {
	const sess = N.sessionSource({ session_on: false });
	const prof = P({ id: 1, host: 'caster.example', port: '0x835', mount: 'M' });
	const ready = N.profileReady(prof);
	const line = N.correctionsLine({ on: sess.on || !ready, ready, connected: false }, EN);
	assert.match(line, /not set up/);
	assert.equal(N.sourceDiffers(sess, { on: ready, ...prof }), false);
	const live = { on: true, type: 'ntrip', host: 'caster.example', port: 2101, mount: 'M', tls: false };
	assert.equal(N.sourceDiffers(live, { on: true, type: 'ntrip', host: 'caster.example', port: '0x835', mount: 'M', tls: false }), true);
	assert.equal(N.sourceDiffers(live, { on: true, type: 'ntrip', host: 'caster.example', port: ' 2101 ', mount: 'M', tls: false }), false);
});

// Java ntrip_cfg.pos_of: split at ",", each part trimmed of code points <= U+0020 only, Double.parseDouble
function javaTakes(s) {
	const p = s.replace(/^[\x00-\x20]+|[\x00-\x20]+$/g, '').split(',');
	if (p.length !== 2)
		return false;
	const num = /^[\x00-\x20]*[+-]?(\d+\.?\d*([eE][+-]?\d+)?|\.\d+([eE][+-]?\d+)?)[\x00-\x20]*$/;
	return p.every((x) => num.test(x));
}

test('R11-B2: a typed GGA position the field accepts reaches the service in a form it reads', () => {
	const typed = ['13.7563, 100.5018', '13.7563,100.5018', ' -33.9 , +151.2 ', '13.7563,\u00a0100.5018', '13.7563,\u3000100.5018',
		'\u00a013.7563 ,100.5018\u00a0', '35.6812\u2009,139.7671'];
	for (const t of typed) {
		assert.notEqual(N.posOf(t), null, `premise: the field accepts '${t}'`);
		const sent = N.ntripArgs((k) => ({ ntrip_gga_pos: t, ntrip_gga_src: 'fixed' })[k] ?? null).ntrip_gga_pos;
		assert.ok(javaTakes(sent), `'${t}' sent as '${sent}'`);
		assert.deepEqual(N.posOf(sent), N.posOf(t));
	}
	for (const t of ['', 'abc', '13.7', '91,0', '0,181', '1,2,3', 'NaN,1', 'Infinity,1']) {
		assert.equal(N.posOf(t), null, t);
		assert.equal(N.ntripArgs((k) => (k === 'ntrip_gga_pos' ? t : null)).ntrip_gga_pos, t);
	}
});

test('R12-B2: saving the active profile never orphans or overwrites a saved caster', () => {
	const a = P({ id: 1, host: 'a.example', user: 'al', pass: 'pa' });
	const c = P({ id: 3, host: 'c.example', user: 'cat', pass: 'pc' });
	// an id the list does not have: one profile is made for it, once
	let store = { ...N.prefsOfProfile(a), [N.PROFILES_KEY]: N.encodeProfiles([a]), [N.ACTIVE_KEY]: 7, ntrip_port: '2105' };
	for (let i = 0; i < 4; i++)
		store = { ...store, ...N.saveActivePlan(getOf(store)).prefs };
	const l = N.parseProfiles(store[N.PROFILES_KEY]);
	assert.ok(l.length <= 2, JSON.stringify(l.map((x) => x.id)));
	assert.ok(l.some((x) => x.id === N.activeProfile(getOf(store)).id));
	// an id the list has for another caster: that one is the active profile now (the flat values are its edits)
	store = { ...N.prefsOfProfile(a), [N.PROFILES_KEY]: N.encodeProfiles([a, c]), [N.ACTIVE_KEY]: 1 };
	store = { ...store, ...N.saveActivePlan(getOf(store)).prefs };
	const l2 = N.parseProfiles(store[N.PROFILES_KEY]);
	assert.equal(l2.find((x) => x.id === 3).host, 'c.example');
	assert.equal(l2.find((x) => x.id === 3).pass, 'pc');
});

// ---- links

test('ntrip:// links: user, password, port, stream, our tls / version / name keys', () => {
	const p = N.parseNtripUrl('ntrip://jane%40farm:p%3Aw%2Fd@caster.example:2102/MOUNT_1?tls=1&version=2&name=Farm%20base');
	assert.equal(p.user, 'jane@farm');
	assert.equal(p.pass, 'p:w/d');
	assert.equal(p.host, 'caster.example');
	assert.equal(p.port, '2102');
	assert.equal(p.mount, 'MOUNT_1');
	assert.equal(p.tls, true);
	assert.equal(p.version, '2');
	assert.equal(p.name, 'Farm base');
	const d = N.parseNtripUrl(' NTRIP://caster.example/MP ');
	assert.equal(d.port, '2101');
	assert.equal(d.version, 'auto');
	assert.equal(d.user, '');
	assert.equal(N.parseNtripUrl('ntrip://caster.example:443/MP').tls, true);
	const t = N.parseNtripUrl('tcp://192.168.4.1:5000');
	assert.equal(t.type, N.TYPE_TCP);
	assert.equal(t.port, '5000');
	assert.equal(N.parseNtripUrl('ntrip://[2001:db8::1]:2101/MP').host, '2001:db8::1');
	assert.equal(N.parseNtripUrl('ntrip://Caster.Example/MP').host, 'caster.example', 'a host is case-insensitive');
	assert.equal(N.parseNtripUrl('ntrip://h/MP?name=Two+words').name, 'Two words');
});

test('links that are not corrections links are refused', () => {
	for (const s of ['', 'http://caster.example:2101/MP', 'ntrip://', 'ntrip://:2101/MP', 'ntrip://caster.example:0/MP', 'ntrip://caster.example:99999/MP',
		'tcp://host', 'tcp://host:5000/MP', 'ntrip://caster.example/' + 'x'.repeat(3000), 'not a link at all', 'ntrip://caster.example/%FF',
		'ntrip://caster.example/MP?name=%FF', 'ntrip://a b/MP', 'ntrip://host:12ab/MP', 'ntrip://[::1/MP', null, 42])
		assert.equal(N.parseNtripUrl(s), null, String(s));
});

test('export: the password only when asked; the link reads back as the same profile', () => {
	const p = P({ id: 1, name: 'Farm base', host: 'caster.example', port: '2101', tls: true, version: '2', user: 'jane@farm', pass: 's3cr:et', mount: 'MP' });
	const plain = N.ntripUrlOf(p);
	assert.ok(!plain.includes('s3cr'));
	assert.ok(plain.startsWith('ntrip://jane%40farm@caster.example:2101/MP?'), plain);
	const full = N.ntripUrlOf(p, true);
	assert.ok(full.includes('jane%40farm:s3cr%3Aet@'), full);
	assert.ok(N.sameProfile(N.parseNtripUrl(full), { ...p, id: 0 }));
	assert.equal(N.parseNtripUrl(plain).pass, '');
	assert.equal(N.ntripUrlOf(P({ id: 1, type: N.TYPE_TCP, host: 'h', port: '5000', user: 'u', pass: 'p' }), true), 'tcp://h:5000');
	assert.equal(N.ntripUrlOf(P({ id: 1, host: 'h', port: '2101', mount: 'M', user: "a!b'c(d)*" })), 'ntrip://a%21b%27c%28d%29%2A@h:2101/M', 'Dart encodeComponent');
});

test('R11-A4: a shared link brings back the profile it was made from (TLS and name of a TCP stream, no TLS on 443)', () => {
	const back = (p) => ({ ...N.parseNtripUrl(N.ntripUrlOf(p, true)), id: p.id });
	const tcpTls = P({ id: 3, name: 'Base on the roof', type: N.TYPE_TCP, host: 'base.example', port: '9000', tls: true });
	assert.equal(back(tcpTls).tls, true);
	assert.equal(back(tcpTls).name, 'Base on the roof');
	const plain443 = P({ id: 4, host: 'caster.example', port: '443', tls: false, mount: 'MP', user: 'u', pass: 'p' });
	assert.equal(back(plain443).tls, false, N.ntripUrlOf(plain443));
	assert.equal(N.ntripUrlOf(P({ id: 5, type: N.TYPE_TCP, host: 'base.example', port: '9000' })), 'tcp://base.example:9000');
	assert.equal(N.parseNtripUrl('ntrip://caster.example:443/MP').tls, true);
	assert.equal(N.parseNtripUrl('tcp://base.example:9000/MP'), null);
	assert.equal(N.parseNtripUrl('tcp://base.example:9000?tls=1').tls, true);
	const full = P({ id: 6, name: 'VRS', host: 'caster.example', port: '2101', tls: true, version: '2', mount: 'A/B', user: 'j@x', pass: 'p:w' });
	assert.ok(N.sameProfile(back(full), full));
});

test('the import question shows what a link holds, the password only as "included"', () => {
	const l = N.importLines(N.parseNtripUrl('ntrip://jane:pw@new.example:2102/NEW?name=Farm'), EN).join('\n');
	assert.match(l, /Name: Farm/);
	assert.match(l, /Caster: new\.example:2102/);
	assert.match(l, /Stream: NEW/);
	assert.match(l, /User: jane/);
	assert.match(l, /Password: included/);
	assert.ok(!l.includes('pw'));
	assert.match(N.importLines(N.parseNtripUrl('ntrip://h:2101/'), EN).join('\n'), /Stream: \(choose later\)/);
	assert.match(N.importLines(N.parseNtripUrl('tcp://h:9?tls=1'), EN).join('\n'), /TCP stream: h:9 \(TLS\)/);
});

test('R14-A8: the profile row counts the active profile', () => {
	assert.equal(N.profileCountText(2, 2, EN), '  (2 of 2 saved)');
	assert.equal(N.profileCountText(0, 3, EN), '  (3 saved)');
	assert.equal(N.profileCountText(1, 1, EN), '');
	assert.equal(N.profileLabel(P({ id: 4 }), EN), 'Caster 4');
	assert.equal(N.profileLabel(P({ id: 4, host: 'h', mount: 'M' }), EN), 'h / M');
	assert.equal(N.profileLabel(P({ id: 4, host: 'h', port: '9', type: 'tcp' }), EN), 'h:9');
	assert.equal(N.profileLabel(P({ id: 4, name: 'N', host: 'h' }), EN), 'N');
});

test('R14-A9: a profile without a host has no link the import takes', () => {
	assert.equal(N.parseNtripUrl(N.ntripUrlOf(P({ id: 2, host: '', port: '2101' }))), null);
	assert.notEqual(N.parseNtripUrl(N.ntripUrlOf(P({ id: 2, host: 'h', port: '2101' }))), null);
});

// ---- stream list

test('streams: STR rows only, format and systems kept, distance whenever a position is known', () => {
	const rows = N.parseStreamRows(ROWS, [13.7, 100.5], false);
	assert.deepEqual(rows.map((r) => r.mount), ['BKK1', 'CHIBA', 'NOPOS']);
	assert.equal(rows[0].format, 'RTCM 3.2');
	assert.equal(rows[0].systems, 'GPS+GLO+GAL');
	assert.equal(rows[0].country, 'THA');
	assert.ok(rows[0].km < 10);
	assert.equal(rows[2].km, null);
	assert.ok(N.streamDetail(rows[0]).includes('RTCM 3.2 · GPS+GLO+GAL · THA · '), N.streamDetail(rows[0]));
	assert.deepEqual(N.parseStreamRows(ROWS, [35.6, 140.0]).map((r) => r.mount), ['CHIBA', 'BKK1', 'NOPOS']);
	assert.ok(N.parseStreamRows(ROWS).every((r) => r.km === null));
	assert.deepEqual(N.parseStreamRows([null, 42, 'STR;'], [0, 0]), []);
	assert.deepEqual(N.parseStreamRows('not a list'), []);
	assert.ok(N.streamDetail(rows[0], true).endsWith(' mi'));
});

test('stream search: every word, in name, place, format, systems or country', () => {
	const rows = N.parseStreamRows(ROWS);
	assert.equal(N.filterStreams(rows, '').length, 3);
	assert.deepEqual(N.filterStreams(rows, 'jpn').map((r) => r.mount), ['CHIBA']);
	assert.deepEqual(N.filterStreams(rows, 'gal 3.2').map((r) => r.mount), ['BKK1']);
	assert.equal(N.filterStreams(rows, 'GPS').length, 3);
	assert.deepEqual(N.filterStreams(rows, 'nowhere'), []);
});

test('stream map: placed streams (0/0 is no position), at most STREAM_MAP_MAX, the first view', () => {
	const rows = N.parseStreamRows([...ROWS, 'STR;ZERO;z;RTCM 3;;2;GPS;N;XX;0.00;0.00;1;'], null);
	assert.deepEqual(N.placedStreams(rows).map((r) => r.mount), ['BKK1', 'CHIBA']);
	const many = Array.from({ length: 3500 }, (_, i) => ({ mount: 'M' + i, lat: 1 + (i % 80), lon: 2, km: null }));
	assert.equal(N.placedStreams(many).length, N.STREAM_MAP_MAX);
	assert.equal(N.streamBounds([], null), null);
	assert.deepEqual(N.streamBounds([], [13, 100]), [13, 100, 13, 100]);
	const placed = N.placedStreams(rows);
	assert.deepEqual(N.streamBounds(placed, null), [13.75, 100.5, 35.6, 140.1]);
	assert.deepEqual(N.streamBounds(placed, [13.7, 100.5], 1), [13.7, 100.5, 13.75, 100.5], 'the position and its nearest');
	assert.deepEqual(N.streamRef(null, '1.5, 2.5'), [1.5, 2.5]);
	assert.deepEqual(N.streamRef([3, 4], '1.5, 2.5'), [3, 4]);
	assert.equal(N.streamRef(null, 'x'), null);
});

test('R12-E: a station distance in miles under any feet unit', () => {
	assert.equal(N.kmText(42.4), '42 km');
	assert.equal(N.kmText(4.24), '4.2 km');
	assert.equal(N.kmText(16.09344, true), '10 mi');
	for (const u of ['feet', 'ft_in', 'us_ft'])
		assert.equal(N.isFeetUnit(u), true);
	assert.equal(N.isFeetUnit('metric'), false);
	assert.equal(N.isFeetUnit(null), false);
});

test('Test / Choose stream: refusals before asking, and the result line of an answer', () => {
	assert.match(N.listRefusal({ ntrip_type: 'tcp', ntrip_host: 'h', ntrip_port: '1' }, EN), /TCP stream has no stream list/);
	assert.match(N.listRefusal({ ntrip_type: 'ntrip', ntrip_host: '', ntrip_port: '2101' }, EN), /Enter the caster host/);
	assert.equal(N.listRefusal({ ntrip_type: 'ntrip', ntrip_host: 'h', ntrip_port: '2101' }, EN), null);
	assert.equal(N.listResultText(0, '', null, EN), 'Could not get the stream list: the caster sent no stream list');
	assert.equal(N.listResultText(0, 'no route', null, EN), 'Could not get the stream list: no route');
	assert.equal(N.listResultText(3, null, 0, EN), 'The caster answered but lists no streams');
	assert.equal(N.listResultText(3, null, 1, EN), 'OK, the caster lists 1 streams');
});

// ---- status

test('the status line: nothing when off or flowing, the reason when not connected', () => {
	assert.equal(N.correctionsLine({ on: false, ready: true, connected: false }, EN), null);
	assert.match(N.correctionsLine({ on: true, ready: false, connected: false }, EN), /not set up/);
	assert.equal(N.correctionsLine({ on: true, ready: true, connected: true, status: { last_data_s: 2 } }, EN), null);
	assert.equal(N.correctionsLine({ on: true, ready: true, connected: true, status: { last_data_s: 25 } }, EN), 'Corrections: connected, no data for 25 s');
	assert.equal(N.correctionsLine({ on: true, ready: true, connected: false, status: { reason: 'The caster refused the user name or password' } }, EN),
		'Corrections: not connected - The caster refused the user name or password');
	assert.equal(N.correctionsLine({ on: true, ready: true, connected: false, status: { reason: 42 } }, EN), 'Corrections: not connected yet');
});

test('UX10-1, R5-B: the status line follows the session; switched on but not set up is said', () => {
	const set = { use_ntrip: true, disable_ntrip: false, ntrip_host: 'c', ntrip_port: '2101', ntrip_mountpoint: 'M' };
	assert.equal(N.statusLineOf(getOf(set), {}, false, EN), 'Corrections: not connected yet');
	assert.equal(N.statusLineOf(getOf({ ...set, use_ntrip: false }), {}, false, EN), null);
	// the session says off: the settings no longer matter
	assert.equal(N.statusLineOf(getOf(set), { session_on: false }, false, EN), null);
	// on but not set up: the service runs none, the person is told
	assert.match(N.statusLineOf(getOf({ ...set, ntrip_mountpoint: '' }), { session_on: false }, false, EN), /not set up/);
	// a USB radio session is set up
	assert.equal(N.statusLineOf(getOf({ use_ntrip: false }), { corr_source: 'usb_radio' }, false, EN), 'Corrections: not connected yet');
});

test('rows: bytes, rate, time connected, last data; RTCM types named and counted', () => {
	assert.deepEqual(N.correctionsRows({ bytes: 123456, rate_bps: 410, up_s: 3725, last_data_s: 1 }, true, EN),
		[['Received', '120.6 KB'], ['Rate', '410 B/s'], ['Connected for', '1 h 2 min'], ['Last data', '1 s ago']]);
	assert.deepEqual(N.correctionsRows({ bytes: 5, rate_bps: 410, up_s: 9 }, false, EN)[1], ['Rate', '-']);
	assert.deepEqual(N.correctionsRows({}, true, EN).map((e) => e[1]), ['-', '-', '-', '-']);
	assert.deepEqual(N.rtcmTypeLines({ 1077: 120, 1005: 12, x: 1, 4072: 3, 1230: 'n' }), ['1005 Station position x12', '1077 GPS MSM7 x120', '4072 Proprietary x3']);
	assert.deepEqual(N.rtcmTypeLines(null), []);
	assert.deepEqual(N.rtcmTypeLines([1, 2]), []);
	assert.equal(N.rtcmName(1127), 'BeiDou MSM7');
	assert.equal(N.rtcmName(1097), 'Galileo MSM7');
	assert.equal(N.rtcmName(1), '');
	assert.equal(N.rtcmName(1075), 'GPS MSM5');
});

test('session rows: phone position reason, caster kept over a lost link, retry wait, file', () => {
	assert.deepEqual(N.correctionsLinkRows({ gga_reason: "Waiting for the phone's own position to send to the caster", kept_away_s: 42, dropped_away_bytes: 1500, retry_s: 20, rec_rtcm: true }, false, EN), [
		['Position to the caster', "Waiting for the phone's own position to send to the caster"],
		['Receiver link', 'lost 42 s ago; caster kept up to 10 min'],
		['Not sent meanwhile', '1.5 kB'],
		['Next try', '20 s after the last one'],
		['Saved to a file', 'Yes, with the recording'],
	]);
	assert.deepEqual(N.correctionsLinkRows({ retry_s: 20, kept_away_s: 'x', rec_rtcm: 'true', gga_reason: '' }, true, EN), []);
	assert.deepEqual(N.correctionsLinkRows({}, false, EN), []);
	assert.equal(N.correctionsLinkRows({ kept_away_s: 5, dropped_away_bytes: 0 }, true, EN).length, 1);
});

test('the section head: the session source when the settings differ, else the profile', () => {
	const set = { use_ntrip: true, disable_ntrip: false, ntrip_host: 'caster.example', ntrip_port: '2101', ntrip_mountpoint: 'MP' };
	const same = N.sectionHead(getOf(set), { session_on: true, type: 'ntrip', host: 'caster.example', port: 2101, mount: 'MP' }, true, 5, EN);
	assert.equal(same.differ, false);
	assert.deepEqual(same.rows.map((r) => r[1]), ['Connected, 5 packets received', 'caster.example / MP', 'caster.example:2101', 'MP', '5']);
	const other = N.sectionHead(getOf(set), { session_on: true, type: 'ntrip', host: 'other.example', port: 2102, mount: 'X', tls: true }, false, 0, EN);
	assert.equal(other.differ, true);
	assert.deepEqual(other.rows.map((r) => r[1]), ['Not connected', 'other.example:2102 (TLS)', 'X', '0']);
	const off = N.sectionHead(getOf({ ...set, disable_ntrip: true }), {}, false, 0, EN);
	assert.equal(off.rows[0][1], 'Off');
	const radio = N.sectionHead(getOf(set), { corr_source: 'usb_radio' }, false, 0, EN, 'CP2102');
	assert.deepEqual(radio.rows.map((r) => r[1]), ['Not connected', 'USB serial radio: CP2102', '0']);
	assert.equal(N.ntripLine({ configured: false, enabled: true, connected: false, packets: 0 }, EN), 'Not set up');
	assert.equal(N.ntripLine({ configured: true, enabled: true, connected: true, packets: 0 }, EN), 'Connected, waiting for data');
});

test('Japanese: the texts come from the Dart table', () => {
	assert.notEqual(N.correctionsLine({ on: true, ready: false, connected: false }, 'ja'), N.correctionsLine({ on: true, ready: false, connected: false }, EN));
	assert.notEqual(R.rtkHints({ on: true, connected: false }, 'ja')[0].cause, 'No corrections are arriving');
});

// ---- RTK check (wp14_test.dart)

const GPS_GAL = { GPS: { bands: ['L1', 'L2', 'L5'], msm: 7 }, Galileo: { bands: ['E1', 'E5b'], msm: 4 } };
const inp = ({ on = true, connected = true, up = 120, last = 1, sys = GPS_GAL, rx = ['GPS'], fix = 4, floatS = null, km = null, age = 1.0 } = {}) =>
	({ on, connected, upS: up, lastDataS: last, stream: R.streamSystems(sys), rxUsed: new Set(rx), fix, floatS, baseKm: km, rxAgeS: age });
const ids = (i) => R.rtkHints(i, EN).map((h) => h.id);

test('stream summary: systems in a fixed order, bands and MSM level; malformed entries skipped', () => {
	const s = R.streamSystems({ Galileo: { bands: ['E1'], msm: 4 }, GPS: { bands: ['L1', 'L2'], msm: 7 }, GLONASS: { bands: ['G1', 'G2'], msm: 0 }, BeiDou: 'garbage', Mars: { bands: ['X'], msm: 7 } });
	assert.deepEqual(s.map((x) => x.name), ['GPS', 'GLONASS', 'Galileo']);
	assert.equal(R.streamSystemLine(s[0], EN), 'GPS  L1, L2 (MSM7)');
	assert.equal(R.streamSystemLine(s[1], EN), 'GLONASS  G1, G2 (legacy messages)');
	assert.deepEqual(R.streamSystems(null), []);
	assert.deepEqual(R.streamSystems('x'), []);
	assert.equal(R.streamSystemLine(R.streamSystems({ GPS: { bands: 'L1', msm: '7' } })[0], EN), 'GPS  - (legacy messages)');
});

test('station, antenna and GLONASS bias messages by type', () => {
	assert.deepEqual(R.streamExtras({ 1005: 3, 1077: 9, 1033: 1, 1230: 2 }, true, EN), [['Station position', '1005'], ['Antenna description', '1033'], ['GLONASS biases', '1230']]);
	assert.deepEqual(R.streamExtras({ 1077: 9 }, false, EN), [['Station position', 'not sent'], ['Antenna description', 'not sent']]);
	assert.deepEqual(R.streamExtras(null, true, EN), []);
	assert.deepEqual(R.streamExtras({ x: 1 }, true, EN), []);
});

test('receiver systems from the satellites used; talkers unknown or unused are left out', () => {
	const sats = [{ sys: 'GP', used: true }, { sys: 'GA', used: true }, { sys: 'GL', used: false }, { sys: 'GX', used: true }, null, { sys: 3, used: true }];
	assert.deepEqual([...R.receiverSystemsUsed(sats)].sort(), ['GPS', 'Galileo']);
	assert.equal(R.receiverSystemsUsed([]).size, 0);
	assert.equal(R.receiverSystemsUsed('x').size, 0);
});

test('base distance only with both positions known and sane', () => {
	const s = { base_lat: 13.7563, base_lon: 100.5018 };
	assert.ok(Math.abs(R.baseDistanceKm(s, 13.7563, 100.5018)) < 1e-6);
	assert.ok(Math.abs(R.baseDistanceKm(s, 14.0, 100.5018) - 27.1) < 0.2);
	assert.equal(R.baseDistanceKm({}, 14, 100.5), null);
	assert.equal(R.baseDistanceKm(s, null, 100.5), null);
	assert.equal(R.baseDistanceKm(s, NaN, 100.5), null);
	assert.equal(R.baseDistanceKm(s, 91, 100.5), null);
	assert.equal(R.baseDistanceKm({ base_lat: '13', base_lon: 100 }, 14, 100), null);
});

test('float clock starts at float and stops at anything else; fix index of parser values', () => {
	let since = R.floatSinceStep(null, 5, 1000);
	assert.equal(since, 1000);
	since = R.floatSinceStep(since, 5, 61000);
	assert.equal(R.floatSeconds(since, 61000), 60);
	since = R.floatSinceStep(since, 4, 62000);
	assert.equal(since, null);
	assert.equal(R.floatSeconds(since, 62000), null);
	assert.equal(R.floatSinceStep(null, -1, 5), null);
	assert.equal(R.fixIndex(4), 4);
	assert.equal(R.fixIndex('5'), 5);
	assert.equal(R.fixIndex('FloatRtk'), 5);
	assert.equal(R.fixIndex(9), -1);
	assert.equal(R.fixIndex(''), -1);
	assert.equal(R.fixIndex(null), -1);
	assert.equal(R.fixQualityOf({ ANY_fix_quality: '', fix_quality: 2 }), 2);
	assert.equal(R.fixQualityOf({ ANY_fix_quality: 4, fix_quality: 2 }), 4);
});

test('RTK check rules', () => {
	assert.deepEqual(ids(inp({ on: false, connected: false })), []);
	assert.deepEqual(ids(inp()), []);
	assert.deepEqual(ids(inp({ connected: false })), ['none']);
	assert.deepEqual(ids(inp({ last: 9 })), []);
	assert.deepEqual(ids(inp({ last: 10 })), ['stale']);
	assert.equal(R.rtkHints(inp({ last: 75 }), EN)[0].cause, 'The caster sends nothing for 1 min 15 s');
	assert.deepEqual(ids(inp({ last: null })), [], 'unknown is not stale');
	assert.deepEqual(ids(inp({ fix: 5, age: 31 })), ['rx_old']);
	assert.deepEqual(ids(inp({ fix: 5, age: 30 })), []);
	assert.deepEqual(ids(inp({ fix: 5, age: 45, last: 20 })), ['stale']);
	assert.deepEqual(ids(inp({ fix: 1, rx: ['BeiDou'], age: null, up: 5 })), ['no_common']);
	assert.equal(R.rtkHints(inp({ fix: 1, rx: ['BeiDou', 'QZSS'], age: null, up: 5 }), EN)[0].cause, 'The stream has no data for the systems the receiver uses (QZSS, BeiDou)');
	assert.deepEqual(ids(inp({ fix: 5, rx: ['GPS', 'BeiDou'] })), ['missing']);
	assert.deepEqual(ids(inp({ fix: 4, rx: ['GPS', 'BeiDou'] })), []);
	assert.deepEqual(ids(inp({ fix: 5, rx: ['GPS', 'SBAS'] })), []);
	assert.deepEqual(ids(inp({ fix: 5, rx: [] })), []);
	assert.deepEqual(ids(inp({ fix: 5, rx: ['BeiDou'], sys: {} })), []);
	assert.deepEqual(ids(inp({ fix: 1, age: null, up: 60 })), ['not_used']);
	assert.deepEqual(ids(inp({ fix: 1, age: null, up: 59 })), []);
	assert.deepEqual(ids(inp({ fix: 1, age: 2, up: 600 })), []);
	assert.deepEqual(ids(inp({ fix: 2, age: null, up: 600 })), []);
	assert.deepEqual(ids(inp({ fix: 0, age: null, up: 600 })), []);
	assert.deepEqual(ids(inp({ fix: -1, age: null, up: 600 })), []);
	assert.deepEqual(ids(inp({ fix: 5, floatS: 299 })), []);
	assert.deepEqual(ids(inp({ fix: 5, floatS: 300 })), ['float']);
	assert.equal(R.rtkHints(inp({ fix: 5, floatS: 3700 }), EN)[0].cause, 'RTK float for 1 h 1 min');
	assert.deepEqual(ids(inp({ fix: 4, floatS: 900 })), []);
	assert.deepEqual(ids(inp({ fix: 5, km: 30 })), []);
	assert.deepEqual(ids(inp({ fix: 5, km: 42.4 })), ['far']);
	assert.equal(R.rtkHints(inp({ fix: 5, km: 42.4 }), EN)[0].cause, 'The base station is 42 km away');
	assert.equal(R.rtkHints({ ...inp({ fix: 5, km: 42.4 }), miles: true }, EN)[0].cause, 'The base station is 26 mi away');
	assert.deepEqual(ids(inp({ fix: 4, km: 80 })), []);
	assert.deepEqual(ids(inp({ fix: 5, rx: ['GPS', 'BeiDou'], floatS: 600, km: 50 })), ['missing', 'float', 'far']);
	assert.match(R.rtkHints({ on: true, connected: false, radio: true }, EN)[0].action, /radio is plugged in/);
	assert.match(R.rtkHints({ ...inp({ last: 12 }), radio: true }, EN)[0].cause, /The radio sends nothing/);
});

test('Dart number parsing where the service reads the same text', () => {
	assert.equal(N.dartDouble(' 1.5 '), 1.5);
	assert.equal(N.dartDouble('\u00a01.5'), 1.5);
	assert.equal(N.dartDouble('.5'), 0.5);
	assert.equal(N.dartDouble('5.'), 5);
	assert.equal(N.dartDouble('1e3'), 1000);
	assert.equal(N.dartDouble('0x10'), null);
	assert.equal(N.dartDouble(''), null);
	assert.equal(N.dartDouble('1,5'), null);
	assert.equal(N.dartInt('0x1d'), 29);
	assert.equal(N.dartInt(' 5 '), 5);
	assert.equal(N.dartInt('5.0'), null);
	assert.equal(N.everyOf('5'), 5);
	assert.equal(N.everyOf(7), 29);
	assert.equal(N.everyOf(null), 29);
	assert.equal(N.cutName('  a \u00a0  b  '), 'a b');
});

test('the USB radio label, the RTK inputs from the session and the view, the receiver rows', () => {
	assert.equal(N.radioLabel(getOf({}), EN), '');
	assert.equal(N.radioLabel(getOf({ usb_radio_name: '/dev/bus/usb/1/2' }), EN), 'USB radio');
	assert.equal(N.radioLabel(getOf({ usb_radio_vid: '4292', usb_radio_product: ' CP2102 ' }), EN), 'CP2102');
	const st = { session_on: true, host: 'h', port: 2101, up_s: 30.4, last_data_s: 12.7, systems: GPS_GAL, base_lat: 13.7563, base_lon: 100.5018 };
	const i = R.rtkInputsOf(getOf({ use_ntrip: false, len_unit: 'feet' }), st, { connected: true, params: { lat: 14, lon: 100.5018, diff_age_s: 2.5 }, sats: [{ sys: 'GP', used: true }], live: true, floatS: null, fix: 5 });
	assert.equal(i.on, true, 'the session says on');
	assert.equal(i.upS, 30);
	assert.equal(i.lastDataS, 12);
	assert.equal(i.miles, true);
	assert.ok(Math.abs(i.baseKm - 27.1) < 0.2);
	assert.equal(i.rxAgeS, 2.5);
	const old = R.rtkInputsOf(getOf({ use_ntrip: true }), {}, { connected: false, params: { lat: 14, lon: 100, diff_age_s: 2.5 }, sats: [], live: false, floatS: null, fix: -1 });
	assert.equal(old.on, true, 'no session: the settings');
	assert.equal(old.baseKm, null, 'not live: no receiver values');
	assert.equal(old.rxAgeS, null);
	assert.equal(R.rtkInputsOf(getOf({ use_ntrip: true, disable_ntrip: true }), {}, { connected: false, params: {}, sats: [], live: false, floatS: null, fix: -1 }).on, false);
	assert.deepEqual(R.receiverCorrRows({ diff_age_s: 1.25, diff_station: 12 }, EN), [['Age of corrections (receiver)', '1.3', 's'], ['Reference station (receiver)', '12', '']]);
	assert.deepEqual(R.receiverCorrRows({ diff_age_s: 'x', diff_station: '' }, EN).map((r) => r[1]), ['-', '-']);
});

test('migrateNtripSwitch: on only with a stream set and corrections not disabled; once (lib/main.dart)', () => {
	assert.deepEqual(N.ntripSwitchPlan(getOf({ ntrip_mountpoint: 'MP' })), { use_ntrip: true, disable_ntrip: false });
	assert.deepEqual(N.ntripSwitchPlan(getOf({ ntrip_mountpoint: 'MP', disable_ntrip: true })), { use_ntrip: false, disable_ntrip: true });
	assert.deepEqual(N.ntripSwitchPlan(getOf({})), { use_ntrip: false, disable_ntrip: true }, 'nothing set: off');
	assert.deepEqual(N.ntripSwitchPlan(getOf({ ntrip_mountpoint: '' })), { use_ntrip: false, disable_ntrip: true });
	assert.equal(N.ntripSwitchPlan(getOf({ use_ntrip: false, ntrip_mountpoint: 'MP' })), null, 'already chosen: never again');
	assert.equal(N.ntripSwitchPlan(getOf({ use_ntrip: true })), null);
});
