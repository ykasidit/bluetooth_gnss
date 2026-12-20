// Septentrio receiver setup, pure (lib/septentrio.dart, WP17, experimental feature "septentrio"): the ASCII commands
// the page offers and how the receiver's replies are read. Sources (as the Dart header): Septentrio's open-source ROS
// driver (septentrio_gnss_driver, BSD-3: sdio, sno, spm; replies "$R:" / "$R!" accepted, "$R?" refused) and a
// published mosaic-X5 base setup guide (setPVTMode Static, setStaticPosGeodetic, setDataInOut, setRTCMv3Output, eccf).
// "$R;" is read as accepted too. A typed base position goes onto the screen and into the command only, never into a
// pref or the trace (septLogText names commands and results).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { EN, rxSendStatusText } from './rx-data-logic.js';
import { fieldNum } from './ublox-logic.js';

export const SEPT_PORTS = ['COM1', 'COM2', 'COM3', 'COM4', 'USB1', 'USB2'];
export const SEPT_INTERVALS = ['sec1', 'msec200', 'msec100'];
export const SEPT_NMEA_SENTENCES = 'GGA+RMC+GSA+GSV+GST';
export const SEPT_RTCM_MESSAGES = 'RTCM1006+RTCM1033+RTCM1074+RTCM1084+RTCM1094+RTCM1124+RTCM1230';
export const SEPT_REPLY_WAIT_MS = 3000;
export const SEPT_POLL_MS = 100;

const saveNote = (t) => t('Changes last until the receiver restarts unless you save them (Save the configuration).');
const port = (p) => SEPT_PORTS.includes(p);
const cmd = (name, text) => ({ name, text });

/** The bytes of one command: its ASCII text and a carriage return. */
export const septBytes = (c) => Uint8Array.from([...Array.from(c.text, (x) => x.charCodeAt(0) & 0x7f), 0x0d]);

export function septIntervalText(i, t = EN) {
	switch (i) {
	case 'sec1': return t('once a second');
	case 'msec200': return t('5 times a second');
	case 'msec100': return t('10 times a second');
	default: return i;
	}
}

export const septPlanRover = (t = EN) => ({ title: t('Rover mode'),
	detail: `${t('The receiver computes a moving position with every method it has (RTK when corrections arrive).')} ${saveNote(t)}`,
	cmds: [cmd('setPVTMode', 'spm, Rover, all, auto')] });

export function septPlanNmea(p, interval, t = EN) {
	if (!port(p) || !SEPT_INTERVALS.includes(interval))
		return null;
	return { title: t('NMEA output'),
		detail: `${t('Stream 1 sends {sentences} to {port}, {rate}.', { sentences: SEPT_NMEA_SENTENCES.replace(/\+/g, ', '), port: p, rate: septIntervalText(interval, t) })} ${saveNote(t)}`,
		cmds: [cmd('setNMEAOutput', `sno, Stream1, ${p}, ${SEPT_NMEA_SENTENCES}, ${interval}`)] };
}

export function septPlanCorrectionsIn(p, t = EN) {
	if (!port(p))
		return null;
	return { title: t('Corrections input'),
		detail: `${t("{port} takes RTCM 3 corrections in (the app's NTRIP client sends them on this link) and sends NMEA out.", { port: p })} ${saveNote(t)}`,
		cmds: [cmd('setDataInOut', `sdio, ${p}, RTCMv3, +NMEA`)] };
}

export function septPlanRtcmOut(p, t = EN) {
	if (!port(p))
		return null;
	return { title: t('RTCM output'),
		detail: `${t('{port} sends RTCM 3 ({messages}).', { port: p, messages: SEPT_RTCM_MESSAGES.replace(/\+/g, ', ') })} ${saveNote(t)}`,
		cmds: [cmd('setDataInOut', `setDataInOut, ${p}, auto, RTCMv3`), cmd('setRTCMv3Output', `setRTCMv3Output, ${p}, ${SEPT_RTCM_MESSAGES}`)] };
}

export const septPlanBaseSurvey = (t = EN) => ({ title: t('Base, own position'),
	detail: `${t('The receiver becomes a static base and finds its position itself (auto).')} ${saveNote(t)}`,
	cmds: [cmd('setPVTMode', 'setPVTMode, Static, , auto')] });

/** A typed base position ({lat, lon, h}), checked; null when a field is not a number in range. */
export function septPosOf(lat, lon, h) {
	const la = fieldNum(lat), lo = fieldNum(lon), he = fieldNum(h);
	if (la === null || lo === null || he === null || la < -90 || la > 90 || lo < -180 || lo > 180 || he < -1000 || he > 10000)
		return null;
	return { lat: la, lon: lo, h: he };
}

export const septPlanBaseFixed = (p, t = EN) => ({ title: t('Base, fixed position'),
	detail: `${t('The receiver becomes a static base at the typed position (latitude, longitude, height above the ellipsoid). A wrong position shifts every rover that uses its corrections by the same error.')} ${saveNote(t)}`,
	cmds: [cmd('setStaticPosGeodetic', `setStaticPosGeodetic, Geodetic1, ${p.lat.toFixed(9)}, ${p.lon.toFixed(9)}, ${p.h.toFixed(4)}`),
		cmd('setPVTMode', 'setPVTMode, Static, , Geodetic1')] });

export const septPlanSave = (t = EN) => ({ title: t('Save the configuration'),
	detail: t("Copies the receiver's current configuration to the one it starts with (exeCopyConfigFile Current to Boot). That includes settings made by other apps."),
	cmds: [cmd('exeCopyConfigFile', 'eccf, Current, Boot')] });

// ---- replies ----

export const SEPT_RESULT = Object.freeze({ accepted: 'accepted', refused: 'refused', noAnswer: 'noAnswer', notSent: 'notSent' });

/** A reply line: true = accepted ("$R:", "$R;", "$R!"), false = refused ("$R?"); null for every other line. */
export function septReplyOf(line) {
	const t = String(line).trimStart();
	if (t.length < 3 || !t.startsWith('$R'))
		return null;
	if (t[2] === ':' || t[2] === ';' || t[2] === '!')
		return true;
	return t[2] === '?' ? false : null;
}

/** The reply to the command just sent among lines (text lines of the tap); null when none yet. */
export function septAnswer(lines) {
	for (const l of lines) {
		if (l.kind !== 'nmea' && l.kind !== 'text')
			continue;
		const r = septReplyOf(l.text);
		if (r !== null)
			return r ? SEPT_RESULT.accepted : SEPT_RESULT.refused;
	}
	return null;
}

/** The refusal's reason as the receiver wrote it (after "$R? "), cut to 120 characters, for the screen only. */
export function septRefusalText(lines) {
	for (const l of lines) {
		const t = String(l.text).trimStart();
		if (septReplyOf(t) === false) {
			const s = t.slice(3).trim();
			return s.length > 120 ? `${s.slice(0, 120)}...` : s;
		}
	}
	return null;
}

/** The page's result line. */
export function septOutcomeText(title, r, { sendStatus = 'sent', reason = null } = {}, t = EN) {
	switch (r) {
	case SEPT_RESULT.accepted: return t('{title}: accepted by the receiver.', { title });
	case SEPT_RESULT.refused: return t('{title}: refused by the receiver: {reason}', { title, reason: reason ?? '-' });
	case SEPT_RESULT.noAnswer: return t('{title}: sent, no answer within {s} s. The receiver may not be a Septentrio, or this port does not take commands.', { title, s: SEPT_REPLY_WAIT_MS / 1000 });
	default: return `${title}: ${rxSendStatusText(sendStatus, 0, t)}`;
	}
}

const LOG = { accepted: 'accepted', refused: 'refused', noAnswer: 'no answer', notSent: 'not sent' };

/** The trace line: command names and the result, never the text (a position may be in it). */
export const septLogText = (p, r, sent) => `septentrio: ${p.cmds.map((c) => c.name).join('+')} (${sent} of ${p.cmds.length} sent): ${LOG[r]}`;
