// Septentrio setup commands and replies, and the runner (ported from the "Septentrio" group of test/wp17_test.dart).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as S from '../septentrio-logic.js';
import { rxLine } from '../rx-data-logic.js';
import { septRun } from '../ublox-run.js';

const signal = new AbortController().signal;
const str = (b) => String.fromCharCode(...b);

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
			pending.push(...(reply ? reply(d) : []));
			return 'sent';
		},
		async poll() {
			const l = pending.splice(0);
			return [rxLine('nmea', 'GPGGA', '$GPGGA,1'), ...l];
		},
		async close() {
			calls?.push('close');
		},
	};
}

test('commands: exact text, ended by a carriage return', () => {
	assert.equal(S.septPlanRover().cmds[0].text, 'spm, Rover, all, auto');
	assert.equal(S.septPlanNmea('COM2', 'msec200').cmds[0].text, 'sno, Stream1, COM2, GGA+RMC+GSA+GSV+GST, msec200');
	assert.equal(S.septPlanCorrectionsIn('COM1').cmds[0].text, 'sdio, COM1, RTCMv3, +NMEA');
	assert.deepEqual(S.septPlanRtcmOut('USB1').cmds.map((c) => c.text),
		['setDataInOut, USB1, auto, RTCMv3', 'setRTCMv3Output, USB1, RTCM1006+RTCM1033+RTCM1074+RTCM1084+RTCM1094+RTCM1124+RTCM1230']);
	assert.equal(S.septPlanBaseSurvey().cmds[0].text, 'setPVTMode, Static, , auto');
	const p = S.septPosOf('48.1173012347', '-11.5166987654', '545.1234');
	assert.deepEqual(S.septPlanBaseFixed(p).cmds.map((c) => c.text),
		['setStaticPosGeodetic, Geodetic1, 48.117301235, -11.516698765, 545.1234', 'setPVTMode, Static, , Geodetic1']);
	assert.equal(S.septPlanSave().cmds[0].text, 'eccf, Current, Boot');
	const b = S.septBytes({ name: 'x', text: 'spm, Rover, all, auto' });
	assert.equal(b[b.length - 1], 0x0d);
	assert.equal(str(b.slice(0, b.length - 1)), 'spm, Rover, all, auto');
	assert.match(S.septPlanNmea('COM1', 'sec1').detail, /^Stream 1 sends GGA, RMC, GSA, GSV, GST to COM1, once a second\. Changes last/);
});

test('refused: a port or rate not offered, a position out of range', () => {
	for (const port of ['COM5', 'com1', '', 'COM1, auto', 'USB3']) {
		assert.equal(S.septPlanNmea(port, 'sec1'), null, port);
		assert.equal(S.septPlanCorrectionsIn(port), null, port);
		assert.equal(S.septPlanRtcmOut(port), null, port);
	}
	for (const i of ['sec2', '', 'msec10', 'sec1, x'])
		assert.equal(S.septPlanNmea('COM1', i), null, i);
	for (const f of [['91', '0', '0'], ['0', '181', '0'], ['0', '0', '10001'], ['', '0', '0'], ['1e2', '0', '0'], ['0, 0', '0', '0'], ['0\u00a0', '0', '0'], ['0', '\u30000', '0']])
		assert.equal(S.septPosOf(...f), null, JSON.stringify(f));
});

test('replies: $R: $R; $R! accepted, $R? refused with its reason, others ignored', () => {
	assert.equal(S.septReplyOf('$R: spm, Rover, all, auto'), true);
	assert.equal(S.septReplyOf('$R; eccf, Current, Boot'), true);
	assert.equal(S.septReplyOf('$R! sno, Stream1'), true);
	assert.equal(S.septReplyOf("$R? spm: Argument 'Rovr' is invalid!"), false);
	for (const l of ['$GPGGA,1', '$R', 'R: x', '$Rx', '', 'COM1>'])
		assert.equal(S.septReplyOf(l), null, l);
	const lines = [rxLine('text', 'text', 'COM1>'), rxLine('nmea', '?', '$R? sno: Invalid command!')];
	assert.equal(S.septAnswer(lines), 'refused');
	assert.equal(S.septRefusalText(lines), 'sno: Invalid command!');
	assert.equal(S.septAnswer([rxLine('ubx', 'UBX', '$R: x')]), null, 'only text lines');
	assert.equal(S.septRefusalText([rxLine('nmea', '?', `$R? ${'x'.repeat(300)}`)]).length, 123);
});

test("runner: one command after the other's reply; stops at a refusal; times out; not sent", async () => {
	const sent = [], calls = [];
	const ok = await septRun(S.septPlanRtcmOut('COM1'), fakeIo({ sent, calls, reply: (d) => [rxLine('nmea', '?', `$R: ${str(d)}`)] }), { waitMs: 100, pollMs: 1, signal });
	assert.deepEqual([ok.result, ok.sent], ['accepted', 2]);
	assert.equal(sent.length, 2);
	assert.equal(calls[0], 'open');
	assert.equal(calls[calls.length - 1], 'close');
	const ref = await septRun(S.septPlanRtcmOut('COM1'), fakeIo({ reply: () => [rxLine('nmea', '?', '$R? setDataInOut: Invalid argument!')] }), { waitMs: 100, pollMs: 1, signal });
	assert.deepEqual([ref.result, ref.sent, ref.reason], ['refused', 1, 'setDataInOut: Invalid argument!']);
	assert.equal((await septRun(S.septPlanSave(), fakeIo(), { waitMs: 20, pollMs: 2, signal })).result, 'noAnswer');
	const off = await septRun(S.septPlanSave(), fakeIo({ status: 'exp_off' }), { waitMs: 20, pollMs: 2, signal });
	assert.deepEqual([off.result, off.sendStatus], ['notSent', 'exp_off']);
	assert.match(S.septOutcomeText('Save the configuration', 'notSent', { sendStatus: 'exp_off' }), /experimental feature/);
	assert.equal(S.septOutcomeText('Rover mode', 'accepted'), 'Rover mode: accepted by the receiver.');
	assert.equal(S.septOutcomeText('X', 'refused', { reason: 'bad' }), 'X: refused by the receiver: bad');
	assert.match(S.septOutcomeText('X', 'noAnswer'), /no answer within 3 s/);
});

test('the trace line names commands and the result, never the typed position', () => {
	const p = S.septPlanBaseFixed(S.septPosOf('48.1173012347', '-11.5166987654', '545.1234'));
	const t = S.septLogText(p, 'accepted', 2);
	assert.equal(t, 'septentrio: setStaticPosGeodetic+setPVTMode (2 of 2 sent): accepted');
	assert.ok(!/48\.|11\.5|545/.test(t));
	assert.equal(S.septLogText(S.septPlanSave(), 'noAnswer', 1), 'septentrio: exeCopyConfigFile (1 of 1 sent): no answer');
});
