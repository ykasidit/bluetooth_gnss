// The Receiver data tap through the Java shell (lib/rx_data_screen.dart rxSend, lib/ublox_card.dart ubxTapIoFor):
// rx_send of bytes as one base64 string ({"$b64": ...}, the bridge's byte[] form: never a list of bytes), the tap's open / poll /
// close, and the io object the runners (ublox-run.js) take. Only the kind and the length of a send reach the trace
// (Java's rx_tap logs them); the bytes and the lines never do.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { call, callOr } from './bridge.js';
import { isAbort } from './sync.js';
import { b64Of, rxPollFrom } from './rx-data-logic.js';

/** One send through the receiver link's write queue; returns the rx_tap status ("sent", "not_connected",
 *  "no_writes", "bad_size", "exp_off"). kind: text, hex, file, preset, ublox, ublox_file, ublox_base, septentrio.
 *  @param {Uint8Array} bytes @param {string} kind @param {AbortSignal} [signal] */
export async function rxSend(bytes, kind, signal) {
	try {
		const r = await call('rx_send', { data: { $b64: b64Of(bytes) }, kind }, { signal });
		return typeof r === 'string' ? r : 'not_connected';
	} catch (e) {
		if (isAbort(e))
			throw e;
		return 'not_connected';
	}
}

// Java has one tap and a poll empties it: the Receiver data page and a runner that waits for its ACK read it at the same
// time (final 8 F4), so what a poll brings goes to every reader here. A reader's own list is bounded.
const READER_LINES = 4000;
/** @type {Set<{ lines: any[], bytes: number, dropped: number }>} */
const readers = new Set();

function handOut(p, but) {
	for (const r of readers) {
		if (r === but)
			continue;
		r.lines.push(...p.lines);
		r.bytes += p.droppedBytes;
		r.dropped += p.droppedLines;
		if (r.lines.length > READER_LINES)
			r.dropped += r.lines.splice(0, r.lines.length - READER_LINES).length;
	}
}

/** A reader of the tap, for tapOpen / tapPoll / tapClose. */
export const tapReader = () => ({ lines: /** @type {any[]} */ ([]), bytes: 0, dropped: 0 });

/** The tap is opened (and drained) by the first reader; a later one hands what waited to the others, so it starts with
 *  nothing old. @param {ReturnType<typeof tapReader>} me @param {AbortSignal} [signal] */
export async function tapOpen(me, signal) {
	if (readers.size === 0) {
		await callOr('rx_tap_open', null, null, { signal });
	} else {
		const p = rxPollFrom(await callOr('rx_tap_poll', null, null, { signal }));
		if (p)
			handOut(p, null);
	}
	readers.add(me);
}

/** rxPollFrom's answer with what other readers' polls brought before it, or null on any failure.
 *  @param {ReturnType<typeof tapReader>} me @param {AbortSignal} [signal] */
export async function tapPoll(me, signal) {
	const p = rxPollFrom(await callOr('rx_tap_poll', null, null, { signal }));
	if (!p)
		return null;
	handOut(p, me);
	const r = { ...p, lines: me.lines.concat(p.lines), droppedBytes: me.bytes + p.droppedBytes, droppedLines: me.dropped + p.droppedLines };
	me.lines = [];
	me.bytes = 0;
	me.dropped = 0;
	return r;
}

/** Closed by the last reader. The tap closes itself 10 s after the last poll, so a close that fails is harmless.
 *  @param {ReturnType<typeof tapReader>} me */
export async function tapClose(me) {
	readers.delete(me);
	if (readers.size === 0)
		await callOr('rx_tap_close', null, null);
}

async function pollLines(me, signal) {
	const p = await tapPoll(me, signal);
	return p ? p.lines : [];
}

/** The io of the runners, with sends of `kind` (the service checks the experimental feature a kind needs). */
export function tapIoFor(kind) {
	const me = tapReader();
	return { open: (s) => tapOpen(me, s), send: (d, s) => rxSend(d, kind, s), poll: (s) => pollLines(me, s), close: () => tapClose(me) };
}

/** A trace line (Java's Log.scrub runs on it too): never a position, a line or a file name. @param {string} msg */
export function dlog(msg) {
	void callOr('dlog', { msg }, null);
}
