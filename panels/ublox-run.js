// The send-and-wait runners of the u-blox card and the Septentrio page (ubxRun / ubxAsk / ubxReadbackRun /
// ubxSvinRun of lib/ublox_card.dart and lib/ublox_base_view.dart, septRun of lib/septentrio_view.dart): one frame at
// a time, each after the previous one's answer read from the Receiver data tap. The tap is `io` = { open(s),
// send(bytes, s) -> rx_send status, poll(s) -> lines, close() } (rx-tap.js for the app, a fake in the tests). Every
// io call is bounded (IO_MS) and takes the stop signal; the answer wait is bounded by polls and by a deadline.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { deadline, select, sleep } from './sync.js';
import { EN, rxSendStatusText } from './rx-data-logic.js';
import { UBX_ACK_POLL_MS, UBX_ACK_WAIT_MS, UBX_RESULT, decodeNavSvin, navSvinQuery, navSvinText, readbackOf, ubxAnswer, ubxQueryAnswer,
	ubxReadbackAdd, ubxReadbackQueries } from './ublox-logic.js';
import { SEPT_POLL_MS, SEPT_REPLY_WAIT_MS, SEPT_RESULT, septAnswer, septBytes, septRefusalText } from './septentrio-logic.js';

const IO_MS = 25000; // longer than the bridge's own 20 s: an io call that never answers ends here
const LINES_KEPT = 2000; // a chatty receiver within one wait

async function ioStep(signal, f) {
	const r = await select(signal, { v: (s) => f(s), t: (s) => sleep(IO_MS, s) });
	return r.key === 'v' ? r.value : null;
}

const linesOf = (v) => (Array.isArray(v) ? v : []);

/** Sends plan's frames one by one, each after the previous one's ACK; stops at the first not sent, refused or
 *  unanswered within waitMs. Returns {result, sent, sendStatus}. */
export async function ubxRun(plan, io, { waitMs = UBX_ACK_WAIT_MS, pollMs = UBX_ACK_POLL_MS, signal }) {
	await ioStep(signal, (s) => io.open(s)); // drains what waited: an old ACK cannot answer this write
	try {
		let sent = 0;
		for (const c of plan.cmds) {
			const st = await ioStep(signal, (s) => io.send(c.bytes, s));
			if (st !== 'sent')
				return { result: UBX_RESULT.notSent, sent, sendStatus: typeof st === 'string' ? st : 'not_connected' };
			sent++;
			const dl = deadline(waitMs);
			let r = null;
			for (let k = 0; r === null && k * pollMs < waitMs && dl.left() > 0; k++) {
				await sleep(pollMs, signal);
				r = ubxAnswer(linesOf(await ioStep(signal, (s) => io.poll(s))), c);
			}
			if (r !== UBX_RESULT.accepted)
				return { result: r ?? UBX_RESULT.noAnswer, sent, sendStatus: 'sent' };
		}
		return { result: UBX_RESULT.accepted, sent, sendStatus: 'sent' };
	} finally {
		void io.close();
	}
}

/** Asks q on an open tap and waits up to waitMs: the payload, "nak", null (no answer) or "send:<status>". */
export async function ubxAsk(q, io, { waitMs = UBX_ACK_WAIT_MS, pollMs = UBX_ACK_POLL_MS, signal }) {
	const st = await ioStep(signal, (s) => io.send(q.poll, s));
	if (st !== 'sent')
		return `send:${typeof st === 'string' ? st : 'not_connected'}`;
	let lines = [];
	const dl = deadline(waitMs);
	for (let k = 0; k * pollMs < waitMs && dl.left() > 0; k++) {
		await sleep(pollMs, signal);
		lines.push(...linesOf(await ioStep(signal, (s) => io.poll(s))));
		const a = ubxQueryAnswer(lines, q);
		if (a !== null)
			return a;
		if (lines.length > LINES_KEPT)
			lines = lines.slice(-LINES_KEPT / 2);
	}
	return null;
}

/** Reads the base settings back, one question at a time: [readback, the send status that stopped it or "sent"]. */
export async function ubxReadbackRun(gen, port, io, { waitMs = UBX_ACK_WAIT_MS, pollMs = UBX_ACK_POLL_MS, signal }) {
	const r = readbackOf();
	await ioStep(signal, (s) => io.open(s));
	try {
		for (const q of ubxReadbackQueries(gen, port)) {
			const a = await ubxAsk(q, io, { waitMs, pollMs, signal });
			if (typeof a === 'string' && a.startsWith('send:'))
				return [r, a.slice(5)];
			ubxReadbackAdd(r, gen, port, q, a);
		}
		return [r, 'sent'];
	} finally {
		void io.close();
	}
}

/** One NAV-SVIN question: [progress or null, the line to show]. */
export async function ubxSvinRun(io, { waitMs = UBX_ACK_WAIT_MS, pollMs = UBX_ACK_POLL_MS, signal }, t = EN) {
	await ioStep(signal, (s) => io.open(s));
	try {
		const a = await ubxAsk(navSvinQuery(), io, { waitMs, pollMs, signal });
		if (a instanceof Uint8Array) {
			const sv = decodeNavSvin(a);
			return [sv, sv ? navSvinText(sv, t) : '-'];
		}
		if (a === 'nak')
			return [null, t('The receiver does not answer NAV-SVIN (not a base-capable receiver).')];
		if (typeof a === 'string' && a.startsWith('send:'))
			return [null, rxSendStatusText(a.slice(5), 0, t)];
		return [null, t('No answer to NAV-SVIN within {s} s.', { s: UBX_ACK_WAIT_MS / 1000 })];
	} finally {
		void io.close();
	}
}

/** Sends a Septentrio plan's commands one by one, each after the previous one's reply; stops at the first not sent,
 *  refused or unanswered. Returns {result, sent, sendStatus, reason}. */
export async function septRun(plan, io, { waitMs = SEPT_REPLY_WAIT_MS, pollMs = SEPT_POLL_MS, signal }) {
	await ioStep(signal, (s) => io.open(s)); // drains what waited: an old reply cannot answer this command
	try {
		let sent = 0;
		for (const c of plan.cmds) {
			const st = await ioStep(signal, (s) => io.send(septBytes(c), s));
			if (st !== 'sent')
				return { result: SEPT_RESULT.notSent, sent, sendStatus: typeof st === 'string' ? st : 'not_connected', reason: null };
			sent++;
			let lines = [];
			const dl = deadline(waitMs);
			let r = null;
			for (let k = 0; r === null && k * pollMs < waitMs && dl.left() > 0; k++) {
				await sleep(pollMs, signal);
				lines.push(...linesOf(await ioStep(signal, (s) => io.poll(s))));
				if (lines.length > LINES_KEPT)
					lines = lines.slice(-LINES_KEPT / 2);
				r = septAnswer(lines);
			}
			if (r !== SEPT_RESULT.accepted)
				return { result: r ?? SEPT_RESULT.noAnswer, sent, sendStatus: 'sent', reason: r === SEPT_RESULT.refused ? septRefusalText(lines) : null };
		}
		return { result: SEPT_RESULT.accepted, sent, sendStatus: 'sent', reason: null };
	} finally {
		void io.close();
	}
}
