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

/** The tap's next lines (rx_tap_poll), or [] on any failure. @param {AbortSignal} [signal] */
export async function tapPoll(signal) {
	const p = rxPollFrom(await callOr('rx_tap_poll', null, null, { signal }));
	return p ? p.lines : [];
}

/** @param {AbortSignal} [signal] */
export async function tapOpen(signal) {
	await callOr('rx_tap_open', null, null, { signal });
}

/** The tap closes itself 10 s after the last poll, so a close that fails is harmless. */
export async function tapClose() {
	await callOr('rx_tap_close', null, null);
}

/** The io of the runners, with sends of `kind` (the service checks the experimental feature a kind needs). */
export const tapIoFor = (kind) => ({ open: tapOpen, send: (d, s) => rxSend(d, kind, s), poll: tapPoll, close: tapClose });

/** A trace line (Java's Log.scrub runs on it too): never a position, a line or a file name. @param {string} msg */
export function dlog(msg) {
	void callOr('dlog', { msg }, null);
}
