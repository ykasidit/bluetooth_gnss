// The u-blox card's logic and runners, ported from test/ublox_cfg_test.dart, test/ublox_file_test.dart and the
// u-blox base groups of test/wp17_test.dart. The byte vectors are the Dart tests' own (the wp17 references come
// from an independent encoder written from pyubx2's layouts): the frames stay byte-identical with the Flutter screen.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as U from '../ublox-logic.js';
import { rxLine, rxSendStatusText, ubxChecksum, ubxFrame } from '../rx-data-logic.js';
import { ubxReadbackRun, ubxRun, ubxSvinRun } from '../ublox-run.js';

const hx = (b) => U.ubxHex(b);
const h = (b) => Array.from(b, (c) => c.toString(16).padStart(2, '0')).join('');
const unhex = (s) => Uint8Array.from(s.match(/../g).map((x) => Number.parseInt(x, 16)));
const ubxLine = (frame) => rxLine('ubx', 'UBX', U.ubxHex(frame));
const ack = (cls, id, ok = true) => ubxFrame(U.CLS_ACK, ok ? U.ID_ACK_ACK : U.ID_ACK_NAK, [cls, id]);
const payloadOf = (f) => unhex(f).slice(6, unhex(f).length - 2);
const signal = new AbortController().signal;

/** A receiver behind the tap: reply answers each write (lines); calls records the order. */
function fakeIo({ reply = null, status = 'sent', calls = null, sent = null } = {}) {
	const pending = [];
	return {
		async open() {
			calls?.push('open');
			pending.length = 0;
		},
		async send(d) {
			calls?.push('send');
			if (status !== 'sent')
				return status;
			sent?.push(d);
			pending.push(...(reply ? reply(d) || [] : []));
			return 'sent';
		},
		async poll() {
			calls?.push('poll');
			const l = pending.splice(0);
			return [rxLine('nmea', 'GPGGA', '$GPGGA,1'), ...l];
		},
		async close() {
			calls?.push('close');
		},
	};
}
const ackIo = (o = {}, ok = () => true) => fakeIo({ ...o, reply: (d) => [ubxLine(ack(d[2], d[3], ok(d)))] });

// ---- ublox_cfg_test.dart ----

test('CFG-RATE matches the widely published u-center frames', () => {
	assert.equal(hx(U.cfgRateLegacy(1)), 'B5 62 06 08 06 00 E8 03 01 00 01 00 01 39');
	assert.equal(hx(U.cfgRateLegacy(5)), 'B5 62 06 08 06 00 C8 00 01 00 01 00 DE 6A');
	assert.equal(hx(U.cfgRateLegacy(10)), 'B5 62 06 08 06 00 64 00 01 00 01 00 7A 12');
	for (const bad of [0, -1, 2, 20, 100])
		assert.equal(U.cfgRateLegacy(bad), null, `${bad} Hz`);
});

test('CFG-MSG equals the frame the service sends at connect for PUBX,00', () => {
	assert.equal(hx(U.cfgMsgLegacy(0xf1, 0x00, 1)), 'B5 62 06 01 03 00 F1 00 01 FC 13');
	const gst = U.cfgMsgLegacy(0xf0, 0x07, 1);
	assert.equal(gst.length, 11);
	assert.deepEqual([...gst.slice(6, 9)], [0xf0, 0x07, 1]);
	assert.deepEqual([...U.cfgMsgLegacy(0xf0, 0x07, 0).slice(6, 9)], [0xf0, 0x07, 0]);
	assert.equal(U.cfgMsgLegacy(0x100, 0, 1), null);
	assert.equal(U.cfgMsgLegacy(0xf0, -1, 1), null);
	assert.equal(U.cfgMsgLegacy(0xf0, 0, 256), null);
});

test('CFG-CFG save: 13-byte payload, save mask 0x1F1F, device mask last', () => {
	const b = U.cfgCfgSave(U.SAVE_DEV_LEGACY);
	assert.equal(b.length, 8 + 13);
	assert.deepEqual([...b.slice(2, 6)], [0x06, 0x09, 13, 0]);
	assert.deepEqual([...b.slice(6, 19)], [0, 0, 0, 0, 0x1f, 0x1f, 0, 0, 0, 0, 0, 0, 0x17]);
	assert.equal(U.cfgCfgSave(U.SAVE_DEV_GEN9)[18], 0x03);
	assert.deepEqual([...b.slice(b.length - 2)], ubxChecksum(b.slice(2, b.length - 2)));
});

test('CFG-VALSET: header, little-endian keys, value sizes from the key', () => {
	const b = U.cfgValset(U.LAYER_RAM, [{ key: U.KEY_RATE_MEAS, value: 200 }, { key: U.KEY_RATE_NAV, value: 1 }]);
	assert.equal(hx(b).slice(0, 17), 'B5 62 06 8A 10 00');
	assert.deepEqual([...b.slice(6, 10)], [0, 1, 0, 0]);
	assert.deepEqual([...b.slice(10, 16)], [0x01, 0x00, 0x21, 0x30, 200, 0]);
	assert.deepEqual([...b.slice(16, 22)], [0x02, 0x00, 0x21, 0x30, 1, 0]);
	assert.deepEqual([...b.slice(b.length - 2)], ubxChecksum(b.slice(2, b.length - 2)));
	const g = U.cfgValset(U.LAYER_RAM | U.LAYER_BBR | U.LAYER_FLASH, [{ key: 0x209100d4, value: 1 }]);
	assert.deepEqual([...g.slice(4, 6)], [9, 0]);
	assert.deepEqual([...g.slice(6, 15)], [0, 7, 0, 0, 0xd4, 0x00, 0x91, 0x20, 1]);
	assert.equal(U.cfgValset(U.LAYER_RAM, [{ key: 0x10110013, value: 1 }]).length, 8 + 4 + 5);
	assert.equal(U.cfgValset(U.LAYER_RAM, [{ key: 0x50000001, value: 5 }]).length, 8 + 4 + 12);
	const x8 = U.cfgValset(U.LAYER_RAM, [{ key: 0x50000001, value: 2 ** 40 + 3 }]);
	assert.deepEqual([...x8.slice(14, 22)], [3, 0, 0, 0, 0, 1, 0, 0], 'an 8-byte value past 32 bits');
});

test('CFG-VALSET refuses what would be a wrong frame', () => {
	const k = (key, value) => [{ key, value }];
	assert.equal(U.cfgValset(U.LAYER_RAM, []), null);
	assert.equal(U.cfgValset(0, k(U.KEY_RATE_MEAS, 1)), null);
	assert.equal(U.cfgValset(0x08, k(U.KEY_RATE_MEAS, 1)), null);
	assert.equal(U.cfgValset(U.LAYER_RAM, k(0x00210001, 1)), null);
	assert.equal(U.cfgValset(U.LAYER_RAM, k(0x70210001, 1)), null);
	assert.equal(U.cfgValset(U.LAYER_RAM, k(U.KEY_RATE_MEAS, 0x10000)), null);
	assert.equal(U.cfgValset(U.LAYER_RAM, k(0x209100d4, 256)), null);
	assert.equal(U.cfgValset(U.LAYER_RAM, k(0x10110013, 2)), null);
	assert.equal(U.cfgValset(U.LAYER_RAM, k(U.KEY_RATE_MEAS, -1)), null);
	assert.equal(U.cfgValset(U.LAYER_RAM, Array.from({ length: 65 }, () => ({ key: U.KEY_RATE_NAV, value: 1 }))), null);
	assert.notEqual(U.cfgValset(U.LAYER_RAM, Array.from({ length: 64 }, () => ({ key: U.KEY_RATE_NAV, value: 1 }))), null);
});

test('every Gen 9 output key is a U1 in the CFG-MSGOUT group, one per port, none shared', () => {
	const all = new Set();
	for (const m of U.ubxMsgs()) {
		assert.deepEqual(Object.keys(m.keys).sort(), [...U.PORTS].sort());
		for (const key of Object.values(m.keys)) {
			assert.equal(key >>> 16, 0x2091);
			assert.equal(U.ubxKeyBytes(key), 1);
			assert.ok(!all.has(key), 'key used twice');
			all.add(key);
		}
	}
	assert.equal(U.ubxMsgById('gst').keys.uart1, 0x209100d4);
	assert.equal(U.ubxMsgById('gsv').keys.usb, 0x209100c7);
	assert.equal(U.ubxMsgById('gsa').keys.uart2, 0x209100c1);
	assert.equal(U.ubxMsgById('pubx').keys.uart1, 0x209100ed);
	assert.equal(U.ubxMsgById('gga'), null);
});

test('protocol version decides; none = legacy, junk = unknown', () => {
	for (const v of ['27.31', '32.01', '34.10', '27'])
		assert.equal(U.ubxGenOf(v), U.GEN_VALSET, v);
	for (const v of ['23.01', '18.00', null, undefined, '', '  '])
		assert.equal(U.ubxGenOf(v), U.GEN_LEGACY, String(v));
	for (const v of ['x27', '27.31.4', 27])
		assert.equal(U.ubxGenOf(v), U.GEN_UNKNOWN, String(v));
	assert.deepEqual(U.ubxProtver('27.31'), [27, 31]);
	assert.equal(U.ubxProtver('1234'), null);
});

test('the card shows only for a receiver that answered MON-VER', () => {
	assert.equal(U.ubxCardVisible({}), false);
	assert.equal(U.ubxCardVisible({ rx_fw: '' }), false);
	assert.equal(U.ubxCardVisible({ rx_fw: 5 }), false);
	assert.equal(U.ubxCardVisible({ rx_fw: 'ROM CORE 3.01' }), true);
	assert.equal(U.ubxCardVisible({ rx_hw: '00080000' }), true);
});

test('plans: unknown offers nothing; legacy and Gen 9 pick their messages', () => {
	assert.equal(U.ubxPlanRate(U.GEN_UNKNOWN, 5), null);
	assert.equal(U.ubxPlanMsg(U.GEN_UNKNOWN, 'gst', true, 'uart1'), null);
	assert.equal(U.ubxPlanSave(U.GEN_UNKNOWN), null);
	assert.equal(U.ubxPlanRate(U.GEN_LEGACY, 7), null);
	assert.equal(U.ubxPlanMsg(U.GEN_LEGACY, 'nope', true, 'uart1'), null);
	assert.equal(U.ubxPlanRate(U.GEN_LEGACY, 5).cmds[0].name, 'CFG-RATE');
	assert.equal(U.ubxPlanRate(U.GEN_VALSET, 5).cmds[0].name, 'CFG-VALSET');
	assert.deepEqual([...U.ubxPlanMsg(U.GEN_VALSET, 'gst', true, 'usb').cmds[0].bytes.slice(10, 15)], [0xd6, 0x00, 0x91, 0x20, 1]);
	assert.deepEqual([...U.ubxPlanMsg(U.GEN_LEGACY, 'gsv', false, 'usb').cmds[0].bytes.slice(6, 9)], [0xf0, 0x03, 0]);
	assert.equal(U.ubxPlanSave(U.GEN_VALSET).cmds[0].bytes[18], U.SAVE_DEV_GEN9);
	assert.equal(hx(U.ubxPlanMsg(U.GEN_LEGACY, 'gst', true, 'uart1').cmds[0].bytes), 'B5 62 06 01 03 00 F0 07 01 02 1E', 'GST on, current port');
	assert.equal(U.ubxPlanMsg(U.GEN_VALSET, 'gsv', true, 'usb').title, 'GSV on');
	assert.match(U.ubxPlanMsg(U.GEN_VALSET, 'gsv', true, 'usb').detail, /on USB \(key 0x209100C7\)/);
	assert.equal(U.ubxDefaultPort('usb'), 'usb');
	assert.equal(U.ubxDefaultPort('bt'), 'uart1');
	assert.equal(U.ubxDefaultPort('tcp'), 'uart1');
});

test("ACK-ACK / ACK-NAK read from the tap's hex; anything else is not an answer", () => {
	assert.deepEqual(U.ubxAckOf(ubxLine(ack(0x06, 0x8a))), { ack: true, cls: 0x06, id: 0x8a });
	assert.deepEqual(U.ubxAckOf(ubxLine(ack(0x06, 0x01, false))), { ack: false, cls: 0x06, id: 0x01 });
	assert.equal(U.ubxAckOf(rxLine('ubx', 'UBX ACK-ACK', 'B5 62 05 01 02 00 06 8A 98 C1')).id, 0x8a);
	const good = ack(0x06, 0x08);
	assert.equal(U.ubxAckOf(rxLine('nmea', 'GPGGA', U.ubxHex(good))), null);
	const badCk = Uint8Array.from(good);
	badCk[9] ^= 1;
	assert.equal(U.ubxAckOf(ubxLine(badCk)), null);
	assert.equal(U.ubxAckOf(ubxLine(good.slice(0, 9))), null);
	assert.equal(U.ubxAckOf(ubxLine(ubxFrame(0x05, 0x02, [6, 8]))), null);
	assert.equal(U.ubxAckOf(ubxLine(ubxFrame(0x01, 0x07, [6, 8]))), null);
	assert.equal(U.ubxAckOf(rxLine('ubx', 'x', 'B5 62 05 01 02 00 06 08 GG 37')), null);
	assert.equal(U.ubxAckOf(rxLine('ubx', 'x', 'B5 62 05 01 02 00 06 08 0E ... (+3 bytes)')), null);
	assert.equal(U.ubxAckOf(rxLine('ubx', 'x', '')), null);
});

test("an answer must name the command's class and id", () => {
	const c = U.ubxPlanRate(U.GEN_LEGACY, 5).cmds[0];
	assert.equal(U.ubxAnswer([ubxLine(ack(0x06, 0x01))], c), null);
	assert.equal(U.ubxAnswer([rxLine('nmea', 'GPGGA', '$GPGGA')], c), null);
	assert.equal(U.ubxAnswer([ubxLine(ack(0x06, 0x01)), ubxLine(ack(0x06, 0x08, false))], c), 'refused');
	assert.equal(U.ubxAnswer([ubxLine(ack(0x06, 0x08))], c), 'accepted');
});

test('outcome texts and the trace line carry no bytes', () => {
	const p = U.ubxPlanRate(U.GEN_LEGACY, 5);
	assert.match(U.ubxOutcomeText(p.title, { result: 'accepted', sent: 1 }), /accepted/);
	assert.match(U.ubxOutcomeText(p.title, { result: 'refused', sent: 1 }), /refused/);
	assert.match(U.ubxOutcomeText(p.title, { result: 'noAnswer', sent: 1 }), /no answer within 2 s/);
	assert.match(U.ubxOutcomeText(p.title, { result: 'notSent', sent: 0, sendStatus: 'no_writes' }), /Bluetooth LE/);
	assert.equal(U.ubxOutcomeText(p.title, { result: 'accepted', sent: 1 }), 'Output rate 5 Hz: accepted by the receiver (ACK).');
	const l = U.ubxLogText(p, { result: 'accepted', sent: 1 });
	assert.equal(l, 'u-blox config: CFG-RATE (14 bytes): accepted');
	assert.equal(U.ubxLogText(U.ubxPlanSave(U.GEN_VALSET), { result: 'notSent', sent: 0, sendStatus: 'no_writes' }), 'u-blox config: CFG-CFG (21 bytes): not sent (no_writes)');
});

test('runner: accepted opens the tap first, waits for the ACK, closes', async () => {
	const sent = [], calls = [];
	const o = await ubxRun(U.ubxPlanRate(U.GEN_LEGACY, 5), ackIo({ sent, calls }), { pollMs: 1, signal });
	assert.equal(o.result, 'accepted');
	assert.equal(sent.length, 1);
	assert.equal(calls[0], 'open');
	assert.equal(calls[calls.length - 1], 'close');
	assert.ok(calls.indexOf('open') < calls.indexOf('send'));
});

test('runner: refused, no answer, an ACK for something else, not sent', async () => {
	const p = U.ubxPlanMsg(U.GEN_LEGACY, 'gst', true, 'uart1');
	assert.equal((await ubxRun(p, ackIo({}, () => false), { pollMs: 1, signal })).result, 'refused');
	const calls = [];
	assert.equal((await ubxRun(p, fakeIo({ calls }), { waitMs: 50, pollMs: 5, signal })).result, 'noAnswer');
	assert.equal(calls[calls.length - 1], 'close', 'the tap is closed after a timeout');
	assert.equal((await ubxRun(p, fakeIo({ reply: () => [ubxLine(ack(0x06, 0x08))] }), { waitMs: 50, pollMs: 5, signal })).result, 'noAnswer',
		'a CFG-RATE ACK does not answer a CFG-MSG');
	assert.deepEqual(await ubxRun(p, fakeIo({ status: 'no_writes' }), { pollMs: 1, signal }), { result: 'notSent', sent: 0, sendStatus: 'no_writes' });
});

test('runner: two frames go one after the other and stop at the first refusal; a stop aborts it', async () => {
	const p = { title: 'two', detail: '', cmds: [
		{ name: 'CFG-MSG', bytes: U.cfgMsgLegacy(0xf0, 7, 1), cls: U.CLS_CFG, id: U.ID_CFG_MSG },
		{ name: 'CFG-RATE', bytes: U.cfgRateLegacy(5), cls: U.CLS_CFG, id: U.ID_CFG_RATE },
	] };
	let sent = [];
	let o = await ubxRun(p, ackIo({ sent }), { pollMs: 1, signal });
	assert.deepEqual([o.result, o.sent, sent.length], ['accepted', 2, 2]);
	sent = [];
	o = await ubxRun(p, ackIo({ sent }, () => false), { pollMs: 1, signal });
	assert.deepEqual([o.result, o.sent, sent.length], ['refused', 1, 1]);
	const ac = new AbortController();
	const calls = [];
	const run = ubxRun(p, fakeIo({ calls }), { waitMs: 5000, pollMs: 5, signal: ac.signal });
	ac.abort();
	await assert.rejects(run, (e) => e.name === 'AbortError');
	assert.equal(calls[calls.length - 1], 'close', 'a stopped run closes the tap too');
});

// ---- ublox_file_test.dart ----

const fhex = (b) => U.ubxHex(Uint8Array.from(b));
const rec = (name, cls, id, payload) => `${name} - ${fhex([cls, id, payload.length & 0xff, payload.length >> 8, ...payload])}`;
const ascii = (s, n) => [...Array.from(s, (c) => c.charCodeAt(0)), ...new Array(n - s.length).fill(0)];
const monVer = [...ascii('ROM CORE 3.01 (107888)', 30), ...ascii('00080000', 10), ...ascii('PROTVER=18.00', 30)];
const m8File = [
	rec('MON-VER', 0x0a, 0x04, monVer),
	'CFG-ANT - 06 13 04 00 1B 00 8B A9',
	'CFG-MSG - 06 01 08 00 F0 00 01 01 00 01 01 00',
	'CFG-PRT - 06 00 14 00 01 00 00 00 C0 08 00 00 80 25 00 00 07 00 03 00 00 00 00 00',
	'CFG-RATE - 06 08 06 00 E8 03 01 00 01 00',
	'',
].join('\r\n');
const valget = (layer, kv) => rec('CFG-VALGET', 0x06, 0x8b, [1, layer, 0, 0, ...kv]);
const kvRateMeas200 = [0x01, 0x00, 0x21, 0x30, 0xc8, 0x00];
const one = (text) => {
	const p = U.ubxFileRead(text).problems;
	assert.equal(p.length, 1, `${text}: ${JSON.stringify(p)}`);
	return p[0];
};

test('an M8 file: version line shown not sent, every CFG record a frame with its checksum', () => {
	const r = U.ubxFileRead(m8File);
	assert.deepEqual(r.problems, []);
	assert.equal(r.ok, true);
	assert.equal(r.madeFor, 'ROM CORE 3.01 (107888) / 00080000');
	assert.deepEqual(r.msgs.map((m) => [m.line, m.name]), [[2, 'CFG-ANT'], [3, 'CFG-MSG'], [4, 'CFG-PRT'], [5, 'CFG-RATE']]);
	assert.equal(hx(r.msgs[3].cmd.bytes), hx(U.cfgRateLegacy(1)));
	for (const m of r.msgs) {
		const b = m.cmd.bytes;
		assert.deepEqual([...b.slice(b.length - 2)], ubxChecksum(b.slice(2, b.length - 2)));
		assert.deepEqual([m.cmd.cls, m.cmd.id], [b[2], b[3]]);
	}
	assert.match(r.msgs[2].note, /stops answering/);
	assert.equal(r.msgs[0].note, '');
	assert.equal(U.ubxFileRead(m8File.replace(/\r\n/g, '\n')).msgs.length, 4);
});

test('comments, blank lines and spacing', () => {
	const r = U.ubxFileRead('# saved for the boat\n\n   \nCFG-RATE  -  06 08 06 00 c8 00 01 00 01 00   \n# end\n');
	assert.deepEqual(r.problems, []);
	assert.deepEqual([r.msgs[0].line, hx(r.msgs[0].cmd.bytes)], [4, hx(U.cfgRateLegacy(5))]);
	assert.equal(r.madeFor, null);
});

test('Gen 9 CFG-VALGET answers are sent as CFG-VALSET into their layer', () => {
	const r = U.ubxFileRead([rec('MON-VER', 0x0a, 0x04, monVer), valget(0, kvRateMeas200), valget(2, kvRateMeas200)].join('\n'));
	assert.deepEqual(r.problems, []);
	assert.equal(hx(r.msgs[0].cmd.bytes), hx(U.cfgValset(U.LAYER_RAM, [{ key: U.KEY_RATE_MEAS, value: 200 }])));
	assert.equal(hx(r.msgs[1].cmd.bytes), hx(U.cfgValset(U.LAYER_FLASH, [{ key: U.KEY_RATE_MEAS, value: 200 }])));
	assert.deepEqual([r.msgs[0].cmd.name, r.msgs[0].cmd.id], ['CFG-VALSET', U.ID_CFG_VALSET]);
	assert.match(r.msgs[0].note, /RAM/);
	assert.match(r.msgs[1].note, /flash/);
	const baud = U.ubxFileRead(valget(1, [0x01, 0x00, 0x52, 0x40, 0x00, 0xc2, 0x01, 0x00]));
	assert.match(baud.msgs[0].note, /stops answering/);
	assert.equal(hx(baud.msgs[0].cmd.bytes.slice(6, 10)), '00 02 00 00');
	const set = U.ubxFileRead(rec('CFG-VALSET', 0x06, 0x8a, [0, 1, 0, 0, ...kvRateMeas200]));
	assert.equal(hx(set.msgs[0].cmd.bytes), hx(U.cfgValset(U.LAYER_RAM, [{ key: U.KEY_RATE_MEAS, value: 200 }])));
});

test('Gen 9 records that cannot be written are refused', () => {
	assert.match(one(valget(7, kvRateMeas200)), /defaults/);
	assert.match(one(rec('CFG-VALGET', 0x06, 0x8b, [0, 0, 0, 0, 0x01, 0x00, 0x21, 0x30])), /question/);
	assert.match(one(valget(0, [0x01, 0x00, 0x21, 0x30, 0xc8])), /do not add up/);
	assert.match(one(valget(0, [0x01, 0x00, 0x21, 0x00, 0xc8, 0x00])), /do not add up/);
	assert.match(one(valget(0, [])), /0 keys/);
	const many = [];
	for (let i = 0; i < 65; i++)
		many.push(i, 0x00, 0x21, 0x20, 1);
	assert.match(one(valget(0, many)), /65 keys/);
	assert.match(one(rec('CFG-VALSET', 0x06, 0x8a, [0, 0, 0, 0, ...kvRateMeas200])), /layers/);
	assert.equal(U.ubxFileRead('[set]\n  RAM CFG-RATE-MEAS 0x64\n').problems.length, 2);
	assert.match(one('RAM CFG-RATE-MEAS 0x64'), /key name/);
});

test('bad hex, wrong lengths, short records, not a record', () => {
	const p = one('CFG-RATE - 06 08 06 00 E8 03 01 00 01 0G');
	assert.ok(p.includes('Line 1') && p.includes('"0G"'));
	assert.match(one('CFG-RATE - 06 08 06 00 E803 01 00 01 00'), /"E803"/);
	assert.match(one('CFG-RATE - 06 08 06 00 E8 03 01 00 01'), /the length bytes say 6, the line has 5/);
	assert.match(one('CFG-RATE - 06 08 06 00 E8 03 01 00 01 00 00'), /the length bytes say 6, the line has 7/);
	assert.match(one('CFG-RATE - 06 08 06'), /too short/);
	assert.match(one('hello world'), /not a u-center record/);
	assert.match(one('CFG-RATE 06 08 06 00 E8 03 01 00 01 00'), /not a u-center record/);
	assert.match(one('CFG-RATE - '), /not a u-center record/);
});

test('names checked against the bytes; unknown CFG names taken on their class with a note', () => {
	assert.match(one('CFG-RATE - 06 01 03 00 F0 07 01'), /CFG-RATE is id 0x08, the bytes say 0x01/);
	assert.match(one('CFG-FOO - 06 08 06 00 E8 03 01 00 01 00'), /the bytes are CFG-RATE, the line names CFG-FOO/);
	assert.match(one('CFG-RATE - 0A 08 06 00 E8 03 01 00 01 00'), /class 0x0A/);
	assert.match(one('NAV-PVT - 01 07 00 00'), /only CFG messages/);
	assert.match(one('MON-HW - 0A 09 00 00'), /only CFG messages/);
	assert.match(one('MON-VER - 06 04 00 00'), /class 0x06/);
	assert.match(one('CFG-RST - 06 04 04 00 FF FF 00 00'), /restarts the receiver/);
	assert.match(one('CFG-RATE - 06 08 00 00'), /question/);
	const unk = U.ubxFileRead('CFG-NEWTHING - 06 77 02 00 01 02');
	assert.deepEqual(unk.problems, []);
	assert.match(unk.msgs[0].note, /only its class/);
	assert.deepEqual([...unk.msgs[0].cmd.bytes.slice(2, 4)], [0x06, 0x77]);
});

test('all or nothing: one bad line sends nothing', () => {
	const r = U.ubxFileRead(`${m8File}\nCFG-RATE - 06 08 06 00 E8 03 01 00 01`);
	assert.equal(r.ok, false);
	assert.deepEqual(r.msgs, []);
	assert.equal(r.problems.length, 1);
	assert.ok(r.problems[0].startsWith('Line 7:'));
});

test('caps: file size, message count, line length, problems listed', () => {
	assert.match(one(`#${'x'.repeat(U.UBX_FILE_MAX_BYTES)}`), /256 KB/);
	const line = 'CFG-NEWTHING - 06 77 01 00 01';
	const full = U.ubxFileRead(new Array(U.UBX_FILE_MAX_MSGS).fill(line).join('\n'));
	assert.deepEqual([full.ok, full.msgs.length], [true, U.UBX_FILE_MAX_MSGS]);
	const over = U.ubxFileRead(new Array(U.UBX_FILE_MAX_MSGS + 1).fill(line).join('\n'));
	assert.equal(over.ok, false);
	assert.match(over.problems[0], /More than 1000 messages/);
	assert.match(one(`CFG-RATE - ${'00 '.repeat(3000)}`), /longer than 8192/);
	const junk = U.ubxFileRead(new Array(100).fill('junk').join('\n'));
	assert.deepEqual([junk.problems.length, junk.moreProblems], [U.UBX_FILE_PROBLEMS_MAX, 100 - U.UBX_FILE_PROBLEMS_MAX]);
});

test('empty, comments only, version only', () => {
	assert.match(one(''), /No u-center records/);
	assert.match(one('# nothing\n\n'), /No u-center records/);
	assert.match(one(rec('MON-VER', 0x0a, 0x04, monVer)), /no CFG messages/);
	assert.equal(U.ubxMonVerText(monVer.slice(0, 39)), null);
});

test('random text and mutated files never throw', () => {
	const alphabet = 'CFGMONV- 0123456789ABCDEFabcdefxz#[]\r\n\t';
	let seed = 20;
	const rnd = (n) => {
		seed = (seed * 1103515245 + 12345) % 2147483648;
		return seed % n;
	};
	for (let i = 0; i < 2000; i++) {
		const s = Array.from({ length: rnd(200) }, () => alphabet[rnd(alphabet.length)]).join('');
		const r = U.ubxFileRead(s);
		assert.ok(r.ok || r.problems.length > 0);
	}
	for (let i = 0; i < 500; i++) {
		const c = m8File.split('');
		c[rnd(c.length)] = alphabet[rnd(alphabet.length)];
		U.ubxFileRead(c.join(''));
	}
});

test('file runner: stops at the first NAK and names its file line; the trace has counts only', async () => {
	const r = U.ubxFileRead(m8File);
	const sent = [];
	let n = 0;
	const io = (okAt) => fakeIo({ sent, reply: (d) => [ubxLine(ack(d[2], d[3], okAt(++n)))] });
	const o = await ubxRun(U.ubxFilePlan(r), io((k) => k !== 3), { pollMs: 1, signal });
	assert.deepEqual([o.result, o.sent, sent.length], ['refused', 3, 3]);
	const txt = U.ubxFileOutcomeText(r, o);
	assert.ok(txt.includes('line 4 (CFG-PRT)') && txt.includes('refused') && txt.includes('2 of 4'), txt);
	const bytes = r.msgs.reduce((a, m) => a + m.cmd.bytes.length, 0);
	const log = U.ubxFileLogText(r, o);
	assert.equal(log, `u-blox config file: 4 messages (${bytes} bytes): refused at line 4 after 2 accepted`);
	assert.ok(!log.includes('06 00') && !log.includes('CFG-'));
	n = 0;
	const all = await ubxRun(U.ubxFilePlan(r), io(() => true), { pollMs: 1, signal });
	assert.match(U.ubxFileOutcomeText(r, all), /all 4 messages accepted/);
	assert.ok(U.ubxFileLogText(r, all).endsWith('all accepted'));
	const ns = await ubxRun(U.ubxFilePlan(r), fakeIo({ status: 'no_writes' }), { pollMs: 1, signal });
	assert.ok(U.ubxFileOutcomeText(r, ns).includes('line 2') && U.ubxFileOutcomeText(r, ns).includes('Bluetooth LE'));
	assert.ok(U.ubxFileLogText(r, ns).endsWith('not sent at line 2 (no_writes)'));
	const na = await ubxRun(U.ubxFilePlan(r), fakeIo(), { waitMs: 20, pollMs: 5, signal });
	const nt = U.ubxFileOutcomeText(r, na);
	assert.ok(nt.includes('line 2 (CFG-ANT)') && nt.includes('no answer') && nt.includes('0 of 4'), nt);
});

// ---- wp17_test.dart: u-blox base ----

const refTmode3Svin = 'b5620671280000000100000000000000000000000000000000000000000078000000204e000000000000000000008613';
const refTmode3Fixed = 'b5620671280000000201141eae1cf5b022f9f0d4000023bf2200c800000000000000000000000000000000000000ee60';
const refTmode3Off = 'b56206712800000000000000000000000000000000000000000000000000000000000000000000000000000000009f93';
const refValsetSvin = 'b562068a1900000100000100032001100003407800000011000340204e00005c6e';
const refValsetFixed = 'b562068a3d00000100000100032002020003200109000340141eae1c0a000340f5b022f90b000340f0d400000c000320230d000320bf0e000320220f000340c80000002f34';
const refValsetOff = 'b562068a0900000100000100032000be7f';
const refValsetRtcmUsbOn = 'b562068a220000010000c002912001610391200166039120016b0391200170039120010603912001585d';
const refValsetRawUart2Off = 'b562068a0e0000010000a6029120003302912000de73';
const refValgetG1 = 'b562068b1800000000000100032010000340110003400f0003400100213018ff';
const refCfgMsg1005On = 'b56206010300f505010529';
const refCfgMsgPoll1005 = 'b56206010200f5050320';
const refNavSvinPoll = 'b562013b00003cb5';
const refValgetAns = 'b562068b2700010000000100032001100003407800000011000340204e00000f000340c800000001002130e803c252';
const refNavSvinAns = 'b562013b280000000000e80300002c01000001000000020000000300000000000000983a00002201000001000000788e';
const refCfgRateAns = 'b56206080600c80001000100de6a';
const refCfgMsgAns1005 = 'b56206010800f5050001000200000c79';
const fixedPos = { lat: 48.1173012347, lon: -11.5166987654, heightM: 545.1234, accM: 0.02 };
const refLine = (f) => ubxLine(unhex(f));

test('split of degrees and heights keeps the sign in both parts', () => {
	assert.deepEqual(U.degSplit(48.1173012347), [481173012, 35]);
	assert.deepEqual(U.degSplit(-11.5166987654), [-115166987, -65]);
	assert.deepEqual(U.heightSplit(545.1234), [54512, 34]);
	assert.deepEqual(U.heightSplit(-0.0049), [0, -49]);
});

test('legacy CFG-TMODE3 and Gen 9 CFG-VALSET (RAM): byte-exact', () => {
	assert.equal(h(U.cfgTmode3({ mode: U.TMODE_SURVEY_IN, svinMinDurS: 120, svinAccM: 2.0 })), refTmode3Svin);
	assert.equal(h(U.cfgTmode3({ mode: U.TMODE_FIXED, pos: fixedPos })), refTmode3Fixed);
	assert.equal(h(U.cfgTmode3({ mode: U.TMODE_OFF })), refTmode3Off);
	assert.equal(h(U.cfgValset(U.LAYER_RAM, U.tmodeKeys({ mode: U.TMODE_SURVEY_IN, svinMinDurS: 120, svinAccM: 2.0 }))), refValsetSvin);
	assert.equal(h(U.cfgValset(U.LAYER_RAM, U.tmodeKeys({ mode: U.TMODE_FIXED, pos: fixedPos }))), refValsetFixed);
	assert.equal(h(U.cfgValset(U.LAYER_RAM, U.tmodeKeys({ mode: U.TMODE_OFF }))), refValsetOff);
	assert.equal(h(U.ubxPlanRtcm(U.GEN_VALSET, true, 'usb').cmds[0].bytes), refValsetRtcmUsbOn);
	assert.equal(h(U.ubxPlanRaw(U.GEN_VALSET, false, 'uart2').cmds[0].bytes), refValsetRawUart2Off);
});

test('base plans: one frame per message on legacy, one VALSET on Gen 9, none for unknown', () => {
	const legacy = U.ubxPlanRtcm(U.GEN_LEGACY, true, 'uart1');
	assert.equal(legacy.cmds.length, 6);
	assert.equal(h(legacy.cmds[0].bytes), refCfgMsg1005On);
	assert.equal(U.ubxPlanRaw(U.GEN_LEGACY, true, 'uart1').cmds.length, 2);
	assert.equal(h(U.ubxPlanSurveyIn(U.GEN_LEGACY, 120, 2.0).cmds[0].bytes), refTmode3Svin);
	assert.equal(h(U.ubxPlanFixed(U.GEN_VALSET, fixedPos).cmds[0].bytes), refValsetFixed);
	assert.equal(h(U.ubxPlanBaseOff(U.GEN_LEGACY).cmds[0].bytes), refTmode3Off);
	for (const p of [U.ubxPlanSurveyIn(U.GEN_UNKNOWN, 120, 2), U.ubxPlanFixed(U.GEN_UNKNOWN, fixedPos), U.ubxPlanBaseOff(U.GEN_UNKNOWN),
		U.ubxPlanRtcm(U.GEN_UNKNOWN, true, 'uart1'), U.ubxPlanRaw(U.GEN_UNKNOWN, true, 'uart1')])
		assert.equal(p, null);
	assert.match(U.ubxPlanFixed(U.GEN_VALSET, fixedPos).detail, /UBX-CFG-VALSET \(RAM\)/);
	assert.match(U.ubxPlanFixed(U.GEN_LEGACY, fixedPos).detail, /A wrong position shifts every rover/);
	assert.match(U.ubxPlanSurveyIn(U.GEN_VALSET, 300, 2).detail, /at least 300 s and until it is within 2\.0 m/, "Dart's double text");
});

test('refused: survey-in limits, a missing or bad position, a bad accuracy', () => {
	for (const [d, a] of [[9, 2.0], [7 * 24 * 3600 + 1, 2.0], [120, 0.0], [120, 100.5], [120, NaN], [120, Infinity]]) {
		assert.equal(U.cfgTmode3({ mode: U.TMODE_SURVEY_IN, svinMinDurS: d, svinAccM: a }), null, `${d} s ${a} m`);
		assert.equal(U.tmodeKeys({ mode: U.TMODE_SURVEY_IN, svinMinDurS: d, svinAccM: a }), null, `${d} s ${a} m`);
	}
	assert.equal(U.cfgTmode3({ mode: U.TMODE_FIXED }), null);
	assert.equal(U.tmodeKeys({ mode: U.TMODE_FIXED }), null);
	assert.equal(U.cfgTmode3({ mode: 3 }), null);
	assert.equal(U.tmodeKeys({ mode: -1 }), null);
	assert.equal(U.cfgTmode3({ mode: U.TMODE_FIXED, pos: { lat: 1, lon: 2, heightM: 3, accM: 0 } }), null);
	assert.equal(U.ubxPlanSurveyIn(U.GEN_LEGACY, 9, 2), null);
});

test('the typed position form: numbers in range only', () => {
	assert.deepEqual(U.ubxBasePosOf(' 48.1 ', '-11.5', '545', '0.02'), { lat: 48.1, lon: -11.5, heightM: 545, accM: 0.02 });
	for (const f of [['', '1', '1', '1'], ['91', '1', '1', '1'], ['1', '-181', '1', '1'], ['1', '1', '10001', '1'], ['1', '1', '1', '0'], ['1', '1', '1', '101'],
		['1e1', '1', '1', '1'], ['NaN', '1', '1', '1'], ['0x10', '1', '1', '1'], ['1,5', '1', '1', '1'], ['1\u00a0', '1', '1', '1'], ['1', '\u30001', '1', '1']])
		assert.equal(U.ubxBasePosOf(...f), null, JSON.stringify(f));
	assert.notEqual(U.ubxBasePosOf(' 1', '1 ', '1', '1'), null);
});

test('polls: VALGET of at most 6 keys, CFG-MSG, NAV-SVIN', () => {
	assert.equal(h(U.cfgValgetPoll([U.KEY_TMODE_MODE, U.KEY_TMODE_SVIN_MIN_DUR, U.KEY_TMODE_SVIN_ACC_LIMIT, U.KEY_TMODE_FIXED_POS_ACC, U.KEY_RATE_MEAS])), refValgetG1);
	assert.equal(U.cfgValgetPoll([]), null);
	assert.equal(U.cfgValgetPoll(new Array(7).fill(U.KEY_TMODE_MODE)), null);
	assert.equal(U.cfgValgetPoll([0x00030001]), null);
	assert.equal(U.cfgValgetPoll([-1]), null);
	assert.equal(h(U.navSvinQuery().poll), refNavSvinPoll);
	const legacy = U.ubxReadbackQueries(U.GEN_LEGACY, 'uart1');
	assert.deepEqual(legacy.slice(0, 3).map((q) => q.name), ['CFG-RATE', 'CFG-TMODE3', 'CFG-MSG RTCM 1005']);
	assert.equal(h(legacy[2].poll), refCfgMsgPoll1005);
	assert.equal(legacy.length, 2 + 6 + 2);
	const gen9 = U.ubxReadbackQueries(U.GEN_VALSET, 'usb');
	assert.equal(gen9.length, 3);
	assert.equal(h(gen9[0].poll), refValgetG1);
	assert.deepEqual(U.ubxReadbackQueries(U.GEN_UNKNOWN, 'uart1'), []);
});

test("every answer the read-back asks for fits the tap's 64 shown bytes", () => {
	for (const q of [...U.ubxReadbackQueries(U.GEN_VALSET, 'uart1'), ...U.ubxReadbackQueries(U.GEN_VALSET, 'usb')]) {
		let answer = 8 + 4;
		for (let i = 10; i + 4 <= q.poll.length - 2; i += 4)
			answer += 4 + U.ubxKeyBytes((q.poll[i] | (q.poll[i + 1] << 8) | (q.poll[i + 2] << 16) | (q.poll[i + 3] << 24)) >>> 0);
		assert.ok(answer <= 64, q.name);
	}
});

test('VALGET, TMODE3, NAV-SVIN, CFG-RATE, CFG-MSG decode; refusals', () => {
	assert.deepEqual(U.decodeValget(payloadOf(refValgetAns)), new Map([[U.KEY_TMODE_MODE, 1], [U.KEY_TMODE_SVIN_MIN_DUR, 120], [U.KEY_TMODE_SVIN_ACC_LIMIT, 20000],
		[U.KEY_TMODE_FIXED_POS_ACC, 200], [U.KEY_RATE_MEAS, 1000]]));
	const t = U.decodeTmode3(payloadOf(refTmode3Svin));
	assert.deepEqual([t.mode, t.lla, t.svinMinDur, t.svinAccLimit], [1, false, 120, 20000]);
	const f = U.decodeTmode3(payloadOf(refTmode3Fixed));
	assert.deepEqual([f.mode, f.lla, f.fixedPosAcc], [2, true, 200]);
	const s = U.decodeNavSvin(payloadOf(refNavSvinAns));
	assert.deepEqual([s.durS, s.meanAcc, s.obs, s.valid, s.active], [300, 15000, 290, true, false]);
	assert.equal(U.navSvinText(s), 'Survey-in done: 300 s, 290 observations, accuracy 1.50 m.');
	assert.equal(U.navSvinText({ durS: 10, meanAcc: 500, obs: 9, valid: false, active: true }), 'Survey-in running: 10 s, 9 observations, accuracy 0.0500 m so far.');
	assert.equal(U.navSvinText({ durS: 0, meanAcc: 0, obs: 0, valid: false, active: false }), 'Survey-in is not running.');
	assert.deepEqual(U.decodeCfgRate(payloadOf(refCfgRateAns)), [200, 1]);
	assert.deepEqual(U.decodeCfgMsg(payloadOf(refCfgMsgAns1005), 'uart1'), [0xf5, 0x05, 1]);
	assert.deepEqual(U.decodeCfgMsg(payloadOf(refCfgMsgAns1005), 'usb'), [0xf5, 0x05, 2]);
	const p = payloadOf(refValgetAns);
	assert.equal(U.decodeValget(p.slice(0, p.length - 1)), null);
	assert.equal(U.decodeValget(Uint8Array.from([0, 0, 0, 0])), null);
	assert.equal(U.decodeValget(Uint8Array.from([1, 0, 0, 0, 1, 0, 3, 0, 5])), null);
	assert.equal(U.decodeValget(Uint8Array.from([1, 0, 0])), null);
	assert.equal(U.decodeTmode3(new Uint8Array(39)), null);
	assert.equal(U.decodeNavSvin(new Uint8Array(41)), null);
	assert.equal(U.decodeCfgRate(new Uint8Array(5)), null);
	assert.equal(U.decodeCfgMsg(new Uint8Array(3), 'uart1'), null);
});

test('a tap line is a frame only whole, with its checksum; the answer names its own class and id or its NAK', () => {
	assert.equal(U.ubxFrameOf(refLine(refNavSvinAns))[2].length, 40);
	assert.equal(U.ubxFrameOf(refLine(`${refNavSvinAns.slice(0, -2)}00`)), null);
	const long = ubxFrame(U.CLS_CFG, U.ID_CFG_VALGET, new Array(62).fill(0));
	assert.equal(U.ubxFrameOf(rxLine('ubx', 'UBX', `${U.ubxHex(long.slice(0, 64))} (+6 bytes)`)), null);
	assert.equal(U.ubxFrameOf(rxLine('nmea', 'GPGGA', '$GPGGA')), null);
	assert.equal(U.ubxFrameOf(rxLine('ubx', 'UBX', 'B5 62 01')), null);
	const q = U.navSvinQuery();
	assert.equal(U.ubxQueryAnswer([refLine(refCfgRateAns)], q), null);
	assert.ok(U.ubxQueryAnswer([refLine(refCfgRateAns), refLine(refNavSvinAns)], q) instanceof Uint8Array);
	assert.equal(U.ubxQueryAnswer([ubxLine(ubxFrame(U.CLS_ACK, U.ID_ACK_NAK, [U.CLS_NAV, U.ID_NAV_SVIN]))], q), 'nak');
	assert.equal(U.ubxQueryAnswer([ubxLine(ubxFrame(U.CLS_ACK, U.ID_ACK_NAK, [U.CLS_CFG, U.ID_CFG_RATE]))], q), null);
});

test('read-back rows and the trace line (counts only)', () => {
	const r = U.readbackOf();
	const g = U.ubxReadbackQueries(U.GEN_VALSET, 'uart1');
	U.ubxReadbackAdd(r, U.GEN_VALSET, 'uart1', g[0], payloadOf(refValgetAns));
	U.ubxReadbackAdd(r, U.GEN_VALSET, 'uart1', g[1], 'nak');
	U.ubxReadbackAdd(r, U.GEN_VALSET, 'uart1', g[2], null);
	const rows = Object.fromEntries(U.ubxReadbackRows(r));
	assert.equal(rows['Base mode'], 'base, survey-in');
	assert.equal(rows['Survey-in minimum'], '120 s');
	assert.equal(rows['Survey-in accuracy limit'], '2.00 m');
	assert.equal(rows['Measurement period'], '1000 ms');
	assert.equal(rows['RTCM 1005'], '-');
	assert.equal(rows['Questions refused (NAK)'], '1');
	assert.equal(rows['Questions not answered'], '1');
	assert.equal(U.ubxReadbackLogText(3, r), 'u-blox base: read back 3 questions, 1 answered, 1 refused, 1 not answered');
	assert.equal(U.ubxModeText(7), 'unknown (7)');
});

test('legacy read-back asks every question in turn and fills the rates', async () => {
	const calls = [], sent = [];
	const io = fakeIo({ calls, sent, reply: (d) => {
		if (d[2] === U.CLS_CFG && d[3] === U.ID_CFG_RATE)
			return [refLine(refCfgRateAns)];
		if (d[2] === U.CLS_CFG && d[3] === U.ID_CFG_TMODE3)
			return [refLine(refTmode3Svin)];
		if (d[2] === U.CLS_CFG && d[3] === U.ID_CFG_MSG)
			return [ubxLine(ubxFrame(U.CLS_CFG, U.ID_CFG_MSG, [d[6], d[7], 0, d[7] === 0x05 ? 1 : 0, 0, 0, 0, 0]))];
		return null;
	} });
	const [r, st] = await ubxReadbackRun(U.GEN_LEGACY, 'uart1', io, { waitMs: 200, pollMs: 1, signal });
	assert.equal(st, 'sent');
	assert.equal(sent.length, 10);
	assert.equal(calls[0], 'open');
	assert.equal(calls[calls.length - 1], 'close');
	assert.equal(r.measRateMs, 200);
	assert.equal(r.mode, U.TMODE_SURVEY_IN);
	assert.equal(r.rates['RTCM 1005'], 1);
	assert.equal(r.rates['RTCM 1074'], 0);
	assert.equal(r.unanswered, 0);
});

test('read-back stops at a refused send, closes the tap; NAV-SVIN progress, NAK, no answer, not sent', async () => {
	const calls = [];
	const [r, st] = await ubxReadbackRun(U.GEN_VALSET, 'uart1', fakeIo({ status: 'exp_off', calls }), { waitMs: 50, pollMs: 1, signal });
	assert.equal(st, 'exp_off');
	assert.equal(r.unanswered, 0);
	assert.equal(calls[calls.length - 1], 'close');
	assert.match(rxSendStatusText('exp_off', 0), /experimental feature/);
	const ok = await ubxSvinRun(fakeIo({ reply: () => [refLine(refNavSvinAns)] }), { waitMs: 100, pollMs: 1, signal });
	assert.equal(ok[0].valid, true);
	const nak = await ubxSvinRun(fakeIo({ reply: () => [ubxLine(ubxFrame(U.CLS_ACK, U.ID_ACK_NAK, [U.CLS_NAV, U.ID_NAV_SVIN]))] }), { waitMs: 100, pollMs: 1, signal });
	assert.equal(nak[0], null);
	assert.match(nak[1], /does not answer NAV-SVIN/);
	assert.match((await ubxSvinRun(fakeIo(), { waitMs: 20, pollMs: 2, signal }))[1], /No answer to NAV-SVIN/);
	assert.equal((await ubxSvinRun(fakeIo({ status: 'not_connected' }), { waitMs: 20, pollMs: 2, signal }))[1], 'Not sent: the receiver is not connected.');
});
