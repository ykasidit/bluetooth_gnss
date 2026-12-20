// u-blox receiver configuration, pure (lib/ublox_cfg.dart, lib/ublox_file.dart, lib/ublox_base.dart): the frames the
// "u-blox receiver" card sends and how their answers are read, u-center configuration files, and the base station
// part (TMODE3 / VALSET, RTCM / RAWX per port, NAV-SVIN, VALGET read-back). No IO, clock or channel: the card
// (ublox-card.js) sends through the Receiver data page's path (rx_send) and reads ACKs from its tap.
//
// Sources followed (as the Dart file headers): legacy (protocol < 27: u-blox 6, 7, 8 / M8): UBX-13003221 (CFG-RATE
// 0x06 0x08, CFG-MSG 0x06 0x01 3-byte form, CFG-CFG 0x06 0x09, ACK-ACK / ACK-NAK, CFG-TMODE3 0x06 0x71, NAV-SVIN
// 0x01 0x3B); Generation 9 (protocol >= 27): UBX-18010854 / UBX-22008968 (CFG-VALSET 0x06 0x8A, CFG-VALGET 0x06 0x8B,
// the CFG-RATE / CFG-MSGOUT / CFG-TMODE keys); u-center files: UBX-13005250 R30 9.4.2. Key ids and layouts checked
// against pyubx2 1.4.2 (BSD-3). A typed base position goes into the frame and onto the screen only, never into a
// pref or the trace (the log texts name messages and sizes).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { EN, hexText, rxSendStatusText, ubxChecksum, ubxFrame } from './rx-data-logic.js';

export const UBX_VALSET_PROTVER = 27; // the first protocol version with the configuration database
export const UBX_ACK_WAIT_MS = 2000; // how long one write waits for its ACK (u-blox answers within a second)
export const UBX_ACK_POLL_MS = 100;
export const UBX_VALSET_KEYS_MAX = 64;
export const UBX_RATES_HZ = [1, 5, 10];

export const GEN_LEGACY = 'legacy', GEN_VALSET = 'valset', GEN_UNKNOWN = 'unknown';
export const PORTS = ['uart1', 'uart2', 'usb'];
export const PORT_LABELS = { uart1: 'UART1', uart2: 'UART2', usb: 'USB' };

export const CLS_CFG = 0x06, ID_CFG_PRT = 0x00, ID_CFG_MSG = 0x01, ID_CFG_RST = 0x04, ID_CFG_RATE = 0x08, ID_CFG_CFG = 0x09;
export const ID_CFG_TMODE3 = 0x71, ID_CFG_VALSET = 0x8a, ID_CFG_VALGET = 0x8b;
export const CLS_ACK = 0x05, ID_ACK_NAK = 0x00, ID_ACK_ACK = 0x01;
export const CLS_MON = 0x0a, ID_MON_VER = 0x04;
export const CLS_NAV = 0x01, ID_NAV_SVIN = 0x3b;
export const CLS_RXM = 0x02, ID_RXM_RAWX = 0x15, ID_RXM_SFRBX = 0x13;
export const CLS_RTCM3 = 0xf5;

export const LAYER_RAM = 0x01, LAYER_BBR = 0x02, LAYER_FLASH = 0x04;
export const SAVE_DEV_LEGACY = 0x17; // BBR, flash, EEPROM, SPI flash
export const SAVE_DEV_GEN9 = 0x03; // BBR, flash
export const KEY_RATE_MEAS = 0x30210001, KEY_RATE_NAV = 0x30210002;

const RESULT = { accepted: 'accepted', refused: 'refused', noAnswer: 'noAnswer', notSent: 'notSent' };
export const UBX_RESULT = Object.freeze(RESULT);

/** The card is shown only for a receiver that answered MON-VER: the rx_* keys came from it. */
export const ubxCardVisible = (v) => ['rx_fw', 'rx_hw', 'rx_model', 'rx_protver'].some((k) => typeof v[k] === 'string' && v[k] !== '');

/** "27.31" -> [27, 31]; "18" -> [18, 0]; anything else null. */
export function ubxProtver(s) {
	if (typeof s !== 'string')
		return null;
	const m = /^\s*(\d{1,3})(?:\.(\d{1,3}))?\s*$/.exec(s);
	return m ? [Number(m[1]), m[2] === undefined ? 0 : Number(m[2])] : null;
}

/** The message set for a receiver: none reported = legacy (u-blox 6 / 7); not a number = unknown. */
export function ubxGenOf(protver) {
	if (protver === null || protver === undefined || (typeof protver === 'string' && protver.trim() === ''))
		return GEN_LEGACY;
	const p = ubxProtver(protver);
	if (!p)
		return GEN_UNKNOWN;
	return p[0] >= UBX_VALSET_PROTVER ? GEN_VALSET : GEN_LEGACY;
}

/** The receiver port a Gen 9 output key goes to by default: USB for a USB link, else UART1. */
export const ubxDefaultPort = (source) => (source === 'usb' ? 'usb' : 'uart1');

// ---- frames ----

/** UBX-CFG-RATE (legacy): one solution per measurement, GPS time. Null for a rate not offered. */
export function cfgRateLegacy(hz) {
	if (!UBX_RATES_HZ.includes(hz))
		return null;
	const ms = Math.trunc(1000 / hz);
	return ubxFrame(CLS_CFG, ID_CFG_RATE, [ms & 0xff, ms >> 8, 1, 0, 1, 0]);
}

const isByte = (v) => Number.isInteger(v) && v >= 0 && v <= 0xff;

/** UBX-CFG-MSG (legacy, 3-byte form): rate per epoch on the port this message arrives on. */
export const cfgMsgLegacy = (msgClass, msgId, rate) => (isByte(msgClass) && isByte(msgId) && isByte(rate) ? ubxFrame(CLS_CFG, ID_CFG_MSG, [msgClass, msgId, rate]) : null);

/** UBX-CFG-CFG save of every section (saveMask 0x1F1F) into deviceMask; clear and load masks 0. */
export function cfgCfgSave(deviceMask) {
	const save = 0x1f1f;
	return ubxFrame(CLS_CFG, ID_CFG_CFG, [0, 0, 0, 0, save & 0xff, save >> 8, 0, 0, 0, 0, 0, 0, deviceMask & 0xff]);
}

/** Bytes a key's value takes (bits 28-30: 1 = a bit in a byte, 2 = a byte, 3 = two, 4 = four, 5 = eight). */
export function ubxKeyBytes(key) {
	switch ((key >>> 28) & 0x7) {
	case 1: case 2: return 1;
	case 3: return 2;
	case 4: return 4;
	case 5: return 8;
	default: return null;
	}
}

const byteAt = (v, i) => Math.floor(v / 2 ** (8 * i)) % 256; // little-endian byte i of a non-negative integer

function push32(p, v) {
	for (let i = 0; i < 4; i++)
		p.push((v >> (8 * i)) & 0xff); // two's complement of a signed value
}

/** UBX-CFG-VALSET of kv [{key, value}] into layers; null for a key without a valid size, a value that does not fit,
 *  no keys or more than 64, or no or unknown layers. */
export function cfgValset(layers, kv) {
	if (!kv.length || kv.length > UBX_VALSET_KEYS_MAX || !(layers > 0) || (layers & ~0x07) !== 0)
		return null;
	const p = [0, layers, 0, 0];
	for (const e of kv) {
		const n = ubxKeyBytes(e.key);
		if (n === null || !Number.isInteger(e.key) || e.key < 0 || e.key > 0xffffffff || !Number.isInteger(e.value) || e.value < 0)
			return null;
		if (n < 8 && e.value >= 2 ** (8 * n))
			return null;
		if (((e.key >>> 28) & 0x7) === 1 && e.value > 1)
			return null;
		for (let i = 0; i < 4; i++)
			p.push(byteAt(e.key, i));
		for (let i = 0; i < n; i++)
			p.push(byteAt(e.value, i));
	}
	return ubxFrame(CLS_CFG, ID_CFG_VALSET, p);
}

/** A message the card can turn on or off: its legacy class / id and its Gen 9 keys per port. */
export function ubxMsgs(t = EN) {
	return [
		{ id: 'gst', name: 'GST', what: t('accuracy estimate (sent to Android as the accuracy)'), cls: 0xf0, msgId: 0x07, keys: { uart1: 0x209100d4, uart2: 0x209100d5, usb: 0x209100d6 } },
		{ id: 'gsv', name: 'GSV', what: t('satellites in view (signal levels, sky view)'), cls: 0xf0, msgId: 0x03, keys: { uart1: 0x209100c5, uart2: 0x209100c6, usb: 0x209100c7 } },
		{ id: 'gsa', name: 'GSA', what: t('satellites used and DOP'), cls: 0xf0, msgId: 0x02, keys: { uart1: 0x209100c0, uart2: 0x209100c1, usb: 0x209100c2 } },
		{ id: 'pubx', name: 'PUBX,00', what: t('u-blox position with horizontal and vertical accuracy'), cls: 0xf1, msgId: 0x00, keys: { uart1: 0x209100ed, uart2: 0x209100ee, usb: 0x209100ef } },
	];
}

export const ubxMsgById = (id, t = EN) => ubxMsgs(t).find((m) => m.id === id) || null;

const cmd = (name, bytes, cls, id) => ({ name, bytes, cls, id });
const ramNote = (t) => t("The change is made in the receiver's working memory: it is lost at power off unless you save to the receiver's flash.");

/** What the person asked for, as the frames to send ({title, detail, cmds}); null when gen offers nothing. */
export function ubxPlanRate(gen, hz, t = EN) {
	if (!UBX_RATES_HZ.includes(hz))
		return null;
	const title = t('Output rate {hz} Hz', { hz });
	const ms = Math.trunc(1000 / hz);
	if (gen === GEN_LEGACY)
		return { title, detail: t('UBX-CFG-RATE: one position every {hz} ms. {ramNote}', { hz: ms, ramNote: ramNote(t) }), cmds: [cmd('CFG-RATE', cfgRateLegacy(hz), CLS_CFG, ID_CFG_RATE)] };
	if (gen === GEN_VALSET)
		return { title, detail: t('UBX-CFG-VALSET (RAM): CFG-RATE-MEAS {hz} ms, CFG-RATE-NAV 1. {ramNote}', { hz: ms, ramNote: ramNote(t) }),
			cmds: [cmd('CFG-VALSET', cfgValset(LAYER_RAM, [{ key: KEY_RATE_MEAS, value: ms }, { key: KEY_RATE_NAV, value: 1 }]), CLS_CFG, ID_CFG_VALSET)] };
	return null;
}

export function ubxPlanMsg(gen, msgId, on, port, t = EN) {
	const m = ubxMsgById(msgId, t);
	if (!m)
		return null;
	const title = on ? t('{name} on', { name: m.name }) : t('{name} off', { name: m.name });
	const off = on ? t('every position') : t('off');
	if (gen === GEN_LEGACY)
		return { title, detail: t('UBX-CFG-MSG: {name} ({what}) {off}, on the port the phone is connected to. {ramNote}', { name: m.name, what: m.what, off, ramNote: ramNote(t) }),
			cmds: [cmd('CFG-MSG', cfgMsgLegacy(m.cls, m.msgId, on ? 1 : 0), CLS_CFG, ID_CFG_MSG)] };
	if (gen === GEN_VALSET) {
		const key = m.keys[port];
		return { title, detail: t('UBX-CFG-VALSET (RAM): {name} ({what}) {off} on {port} (key 0x{padLeft}). {ramNote}',
			{ name: m.name, what: m.what, off, port: PORT_LABELS[port], padLeft: key.toString(16).toUpperCase().padStart(8, '0'), ramNote: ramNote(t) }),
		cmds: [cmd('CFG-VALSET', cfgValset(LAYER_RAM, [{ key, value: on ? 1 : 0 }]), CLS_CFG, ID_CFG_VALSET)] };
	}
	return null;
}

export function ubxPlanSave(gen, t = EN) {
	const dev = gen === GEN_LEGACY ? SAVE_DEV_LEGACY : gen === GEN_VALSET ? SAVE_DEV_GEN9 : null;
	if (dev === null)
		return null;
	return { title: t("Save to the receiver's flash"),
		detail: t("UBX-CFG-CFG: the receiver's whole current configuration is written to its battery-backed memory and flash, so it is kept after power off. That includes settings made by other apps. A receiver without flash keeps it only while its backup battery lasts, or refuses."),
		cmds: [cmd('CFG-CFG', cfgCfgSave(dev), CLS_CFG, ID_CFG_CFG)] };
}

/** Hex as the confirmation shows it. */
export const ubxHex = hexText;

// ---- answers ----

function hexLine(text) {
	const parts = String(text).trim().split(/\s+/);
	const b = [];
	for (const p of parts) {
		if (!/^[0-9A-Fa-f]{2}$/.test(p))
			return null;
		b.push(Number.parseInt(p, 16));
	}
	return b;
}

/** The ACK in one tap line (kind ubx, text = the frame in hex): {ack, cls, id}; null for any other line. */
export function ubxAckOf(l) {
	if (l.kind !== 'ubx')
		return null;
	const b = hexLine(l.text);
	if (!b || b.length !== 10)
		return null;
	if (b[0] !== 0xb5 || b[1] !== 0x62 || b[2] !== CLS_ACK || (b[3] !== ID_ACK_ACK && b[3] !== ID_ACK_NAK) || b[4] !== 2 || b[5] !== 0)
		return null;
	const ck = ubxChecksum(b.slice(2, 8));
	if (ck[0] !== b[8] || ck[1] !== b[9])
		return null;
	return { ack: b[3] === ID_ACK_ACK, cls: b[6], id: b[7] };
}

/** The answer to c among lines: the first ACK naming its class and id; null when none yet. */
export function ubxAnswer(lines, c) {
	for (const l of lines) {
		const a = ubxAckOf(l);
		if (a && a.cls === c.cls && a.id === c.id)
			return a.ack ? RESULT.accepted : RESULT.refused;
	}
	return null;
}

/** The card's result line. o: {result, sent, sendStatus}. */
export function ubxOutcomeText(title, o, t = EN) {
	switch (o.result) {
	case RESULT.accepted: return t('{title}: accepted by the receiver (ACK).', { title });
	case RESULT.refused: return t('{title}: refused by the receiver (NAK). It does not take this setting.', { title });
	case RESULT.noAnswer: return t('{title}: sent, no answer within {ubxAckWaitMs} s. The receiver may not take it.', { title, ubxAckWaitMs: UBX_ACK_WAIT_MS / 1000 });
	default: return `${title}: ${rxSendStatusText(o.sendStatus, 0, t)}`;
	}
}

const RESULT_LOG = { accepted: 'accepted', refused: 'refused', noAnswer: 'no answer' };

/** The trace line: message names and sizes only. */
export function ubxLogText(p, o) {
	const what = p.cmds.map((c) => c.name).join('+');
	const n = p.cmds.reduce((a, c) => a + c.bytes.length, 0);
	return `u-blox config: ${what} (${n} bytes): ${RESULT_LOG[o.result] || `not sent (${o.sendStatus})`}`;
}

// ---- u-center configuration files (lib/ublox_file.dart) ----

export const UBX_FILE_MAX_BYTES = 256 * 1024;
export const UBX_FILE_MAX_MSGS = 1000;
export const UBX_FILE_LINE_MAX = 8192;
export const UBX_FILE_PROBLEMS_MAX = 30;

/** CFG message ids by name (UBX-13003221 and the F9 interface descriptions). */
export const UBX_CFG_IDS = {
	'CFG-PRT': 0x00, 'CFG-MSG': 0x01, 'CFG-INF': 0x02, 'CFG-RST': 0x04, 'CFG-DAT': 0x06,
	'CFG-RATE': 0x08, 'CFG-CFG': 0x09, 'CFG-RXM': 0x11, 'CFG-ANT': 0x13, 'CFG-SBAS': 0x16,
	'CFG-NMEA': 0x17, 'CFG-USB': 0x1b, 'CFG-ODO': 0x1e, 'CFG-NAVX5': 0x23, 'CFG-NAV5': 0x24,
	'CFG-TP5': 0x31, 'CFG-RINV': 0x34, 'CFG-ITFM': 0x39, 'CFG-PM2': 0x3b, 'CFG-TMODE2': 0x3d,
	'CFG-GNSS': 0x3e, 'CFG-LOGFILTER': 0x47, 'CFG-TXSLOT': 0x53, 'CFG-PWR': 0x57, 'CFG-HNR': 0x5c,
	'CFG-ESRC': 0x60, 'CFG-DOSC': 0x61, 'CFG-SMGR': 0x62, 'CFG-GEOFENCE': 0x69, 'CFG-DGNSS': 0x70,
	'CFG-TMODE3': 0x71, 'CFG-PMS': 0x86, 'CFG-VALSET': 0x8a, 'CFG-VALGET': 0x8b, 'CFG-VALDEL': 0x8c,
	'CFG-SLAS': 0x8d, 'CFG-BATCH': 0x93,
};
const BAUD_KEYS = [0x40520001, 0x40530001]; // CFG-UART1-BAUDRATE, CFG-UART2-BAUDRATE

function cstr(b) {
	const end = b.indexOf(0);
	const s = end < 0 ? b : b.slice(0, end);
	return String.fromCharCode(...s.filter((c) => c >= 0x20 && c <= 0x7e)).trim();
}

/** The version a MON-VER payload names ("sw / hw"); null if short or empty. */
export function ubxMonVerText(payload) {
	if (payload.length < 40)
		return null;
	const sw = cstr(payload.slice(0, 30)), hw = cstr(payload.slice(30, 40));
	return !sw && !hw ? null : `${sw} / ${hw}`;
}

const key32 = (p, i) => (p[i] | (p[i + 1] << 8) | (p[i + 2] << 16) | (p[i + 3] << 24)) >>> 0;

/** Key + value pairs after a 4-byte VALSET / VALGET header: {n, baud}, or null when they do not add up. */
function keysOf(p) {
	let i = 4, n = 0, baud = false;
	while (i < p.length) {
		if (i + 4 > p.length)
			return null;
		const key = key32(p, i);
		const size = ubxKeyBytes(key);
		if (size === null || i + 4 + size > p.length)
			return null;
		baud = baud || BAUD_KEYS.includes(key);
		i += 4 + size;
		n++;
	}
	return { n, baud };
}

const h2u = (v) => v.toString(16).toUpperCase().padStart(2, '0');
const baudNote = (t) => t("Changes a port's settings: if it changes the speed of the port the phone uses, the receiver stops answering on this link (u-center user guide, 9.4.1).");
const layerName = (layer, t) => (layer === LAYER_RAM ? t('working memory (RAM)') : layer === LAYER_BBR ? t('battery-backed memory (BBR)') : t('flash'));

/** Reads a u-center configuration file: {msgs: [{line, name, cmd, note}], problems, moreProblems, madeFor, ok}.
 *  All or nothing: with a problem there are no messages. Blank and "#" lines are skipped. */
export function ubxFileRead(text, t = EN) {
	const problems = [];
	let more = 0;
	const bad = (p) => {
		if (problems.length < UBX_FILE_PROBLEMS_MAX)
			problems.push(p);
		else
			more++;
	};
	const done = (msgs, madeFor) => ({ msgs: problems.length ? [] : msgs, problems, moreProblems: more, madeFor, ok: problems.length === 0 && msgs.length > 0 });
	if (text.length > UBX_FILE_MAX_BYTES) {
		bad(t('The file is larger than {kb} KB.', { kb: UBX_FILE_MAX_BYTES / 1024 }));
		return done([], null);
	}
	const msgs = [];
	let madeFor = null;
	let records = 0;
	const lines = text.split('\n');
	for (let i = 0; i < lines.length; i++) {
		const no = i + 1;
		const l = lines[i].replace(/\r/g, '').trim();
		if (!l || l.startsWith('#'))
			continue;
		if (l.length > UBX_FILE_LINE_MAX) {
			bad(t('Line {no}: longer than {max} characters.', { no, max: UBX_FILE_LINE_MAX }));
			continue;
		}
		if (/^(\[|(RAM|BBR|Flash|Default)\s+CFG-)/i.test(l)) {
			bad(t("Line {no}: Generation 9 settings by key name are not read. Save the configuration with u-center's Tools > GNSS Configuration instead (one hex record per line).", { no }));
			continue;
		}
		const m = /^([A-Za-z0-9]+)-([A-Za-z0-9_]+)\s+-\s+(.*)$/.exec(l);
		if (!m) {
			bad(t('Line {no}: not a u-center record (NAME - hex bytes).', { no }));
			continue;
		}
		const grp = m[1].toUpperCase(), name = `${grp}-${m[2].toUpperCase()}`;
		const b = [];
		let notHex = null;
		for (const tok of m[3].trim().split(/\s+/)) {
			if (!/^[0-9A-Fa-f]{2}$/.test(tok)) {
				notHex = tok;
				break;
			}
			b.push(Number.parseInt(tok, 16));
		}
		if (notHex !== null) {
			bad(t('Line {no}: "{t}" is not a hex byte (two digits 0-9, A-F).', { no, t: notHex.length > 12 ? `${notHex.slice(0, 12)}...` : notHex }));
			continue;
		}
		if (b.length < 4) {
			bad(t('Line {no}: too short for a u-blox message (class, id and two length bytes).', { no }));
			continue;
		}
		const len = b[2] | (b[3] << 8);
		if (len !== b.length - 4) {
			bad(t('Line {no}: the length bytes say {len}, the line has {n} payload bytes.', { no, len, n: b.length - 4 }));
			continue;
		}
		const cls = b[0], id = b[1];
		const p = b.slice(4);
		records++;
		if (grp === 'MON') {
			if (cls !== CLS_MON)
				bad(t('Line {no}: {name} but the bytes are class 0x{cls}.', { no, name, cls: h2u(cls) }));
			else if (name === 'MON-VER' && id === ID_MON_VER)
				madeFor = madeFor ?? ubxMonVerText(p); // the version line: shown, never sent
			else
				bad(t('Line {no}: {name} is not a configuration message; only CFG messages are sent.', { no, name }));
			continue;
		}
		if (grp !== 'CFG') {
			bad(t('Line {no}: {name} is not a configuration message; only CFG messages are sent.', { no, name }));
			continue;
		}
		if (cls !== CLS_CFG) {
			bad(t('Line {no}: {name} but the bytes are class 0x{cls}.', { no, name, cls: h2u(cls) }));
			continue;
		}
		const known = Object.prototype.hasOwnProperty.call(UBX_CFG_IDS, name) ? UBX_CFG_IDS[name] : null;
		if (known !== null && known !== id) {
			bad(t('Line {no}: {name} is id 0x{want}, the bytes say 0x{id}.', { no, name, want: h2u(known), id: h2u(id) }));
			continue;
		}
		if (known === null) {
			const real = Object.keys(UBX_CFG_IDS).find((k) => UBX_CFG_IDS[k] === id);
			if (real) {
				bad(t('Line {no}: the bytes are {real}, the line names {name}.', { no, real, name }));
				continue;
			}
		}
		if (id === ID_CFG_RST) {
			bad(t('Line {no}: CFG-RST restarts the receiver and is not answered; it is not sent from a file.', { no }));
			continue;
		}
		if (!p.length) {
			bad(t('Line {no}: {name} without a payload is a question to the receiver, not a setting.', { no, name }));
			continue;
		}
		let note = known === null ? t("Name not in the app's list: only its class (CFG) was checked.") : '';
		let sendId = id;
		let payload = p;
		if (id === ID_CFG_VALGET && p[0] !== 1) {
			bad(t('Line {no}: a CFG-VALGET question, not an answer with values.', { no }));
			continue;
		}
		if (id === ID_CFG_VALGET || id === ID_CFG_VALSET) {
			const keys = keysOf(p);
			if (!keys) {
				bad(t('Line {no}: the key and value bytes do not add up.', { no }));
				continue;
			}
			if (keys.n === 0 || keys.n > UBX_VALSET_KEYS_MAX) {
				bad(t('Line {no}: {n} keys; a message takes 1 to {max}.', { no, n: keys.n, max: UBX_VALSET_KEYS_MAX }));
				continue;
			}
			if (id === ID_CFG_VALGET) {
				const layer = [LAYER_RAM, LAYER_BBR, LAYER_FLASH][p[1]] || 0;
				if (!layer) {
					bad(t("Line {no}: values of layer {l} (the receiver's defaults) cannot be written.", { no, l: p[1] }));
					continue;
				}
				payload = [0, layer, 0, 0, ...p.slice(4)];
				sendId = ID_CFG_VALSET;
				note = t('Sent as CFG-VALSET into {layer}: {n} keys.', { layer: layerName(layer, t), n: keys.n });
			} else if (p[0] > 1 || p[1] === 0 || (p[1] & ~0x07) !== 0) {
				bad(t('Line {no}: CFG-VALSET with a version or layers the receivers do not take.', { no }));
				continue;
			}
			if (keys.baud)
				note = note ? `${note} ${baudNote(t)}` : baudNote(t);
		} else if (id === ID_CFG_PRT) {
			note = note ? `${note} ${baudNote(t)}` : baudNote(t);
		}
		if (msgs.length >= UBX_FILE_MAX_MSGS) {
			bad(t('More than {max} messages.', { max: UBX_FILE_MAX_MSGS }));
			break;
		}
		msgs.push({ line: no, name, cmd: cmd(sendId === id ? name : 'CFG-VALSET', ubxFrame(CLS_CFG, sendId, payload), CLS_CFG, sendId), note });
	}
	if (records === 0 && !problems.length)
		bad(t('No u-center records in the file.'));
	else if (!msgs.length && !problems.length)
		bad(t('The file has no CFG messages to send.'));
	return done(msgs, madeFor);
}

/** The plan the card runs: one command per message, in file order. */
export const ubxFilePlan = (r, t = EN) => ({ title: t('Configuration file'), detail: '', cmds: r.msgs.map((m) => m.cmd) });

const clamp = (v, lo, hi) => Math.max(lo, Math.min(hi, v));

/** The card's result line, naming the file line where it stopped. */
export function ubxFileOutcomeText(r, o, t = EN) {
	const n = r.msgs.length;
	if (o.result === RESULT.accepted)
		return t('Configuration file: all {n} messages accepted by the receiver.', { n });
	if (o.result === RESULT.refused || o.result === RESULT.noAnswer) {
		const m = r.msgs[clamp(o.sent - 1, 0, n - 1)];
		const why = o.result === RESULT.refused ? t('refused by the receiver (NAK)') : t('no answer within {s} s', { s: UBX_ACK_WAIT_MS / 1000 });
		return t('Configuration file: line {line} ({name}) {why}. Stopped there: {ok} of {n} messages were accepted before it.', { line: m.line, name: m.name, why, ok: o.sent - 1, n });
	}
	const m = r.msgs[clamp(o.sent, 0, n - 1)];
	return t('Configuration file: line {line} not sent: {why}', { line: m.line, why: rxSendStatusText(o.sendStatus, 0, t) });
}

/** The trace line: counts and the line number, never bytes or names from the file. */
export function ubxFileLogText(r, o) {
	const n = r.msgs.length;
	const bytes = r.msgs.reduce((a, m) => a + m.cmd.bytes.length, 0);
	const at = o.result === RESULT.notSent ? o.sent : o.sent - 1;
	const line = n === 0 ? 0 : r.msgs[clamp(at, 0, n - 1)].line;
	const how = o.result === RESULT.accepted ? 'all accepted'
		: o.result === RESULT.refused ? `refused at line ${line} after ${o.sent - 1} accepted`
			: o.result === RESULT.noAnswer ? `no answer at line ${line} after ${o.sent - 1} accepted`
				: `not sent at line ${line} (${o.sendStatus})`;
	return `u-blox config file: ${n} messages (${bytes} bytes): ${how}`;
}

// ---- base station (lib/ublox_base.dart) ----

export const KEY_TMODE_MODE = 0x20030001, KEY_TMODE_POS_TYPE = 0x20030002;
export const KEY_TMODE_LAT = 0x40030009, KEY_TMODE_LON = 0x4003000a, KEY_TMODE_HEIGHT = 0x4003000b;
export const KEY_TMODE_LAT_HP = 0x2003000c, KEY_TMODE_LON_HP = 0x2003000d, KEY_TMODE_HEIGHT_HP = 0x2003000e;
export const KEY_TMODE_FIXED_POS_ACC = 0x4003000f, KEY_TMODE_SVIN_MIN_DUR = 0x40030010, KEY_TMODE_SVIN_ACC_LIMIT = 0x40030011;
export const TMODE_OFF = 0, TMODE_SURVEY_IN = 1, TMODE_FIXED = 2;

const ports = (uart1) => ({ uart1, uart2: uart1 + 1, usb: uart1 + 2 });
export const UBX_BASE_RTCM = [
	{ name: 'RTCM 1005', cls: CLS_RTCM3, msgId: 0x05, keys: ports(0x209102be) },
	{ name: 'RTCM 1074', cls: CLS_RTCM3, msgId: 0x4a, keys: ports(0x2091035f) },
	{ name: 'RTCM 1084', cls: CLS_RTCM3, msgId: 0x54, keys: ports(0x20910364) },
	{ name: 'RTCM 1094', cls: CLS_RTCM3, msgId: 0x5e, keys: ports(0x20910369) },
	{ name: 'RTCM 1124', cls: CLS_RTCM3, msgId: 0x7c, keys: ports(0x2091036e) },
	{ name: 'RTCM 1230', cls: CLS_RTCM3, msgId: 0xe6, keys: ports(0x20910304) },
];
export const UBX_RAW_OUT = [
	{ name: 'RXM-RAWX', cls: CLS_RXM, msgId: ID_RXM_RAWX, keys: ports(0x209102a5) },
	{ name: 'RXM-SFRBX', cls: CLS_RXM, msgId: ID_RXM_SFRBX, keys: ports(0x20910232) },
];

export const SVIN_MIN_DUR_MIN_S = 10, SVIN_MIN_DUR_MAX_S = 7 * 24 * 3600;
export const SVIN_ACC_MIN_M = 0.01, SVIN_ACC_MAX_M = 100;
export const FIXED_ACC_MIN_M = 0.0001, FIXED_ACC_MAX_M = 100;
export const HEIGHT_MIN_M = -1000, HEIGHT_MAX_M = 10000;

/** Dart's round(): half away from zero. */
const dround = (v) => (v < 0 ? -Math.round(-v) : Math.round(v));

/** Metres in 0.1 mm, or null outside min..max. */
function tenthMm(m, min, max) {
	if (typeof m !== 'number' || !Number.isFinite(m) || m < min || m > max)
		return null;
	return dround(m * 10000);
}

/** Degrees as 1e-7 degrees plus 1e-9 degrees (-99..99, the same sign): [main, hp]. */
export function degSplit(deg) {
	const e9 = dround(deg * 1e9);
	const main = Math.trunc(e9 / 100) + 0; // + 0: -0 is 0
	return [main, e9 - main * 100];
}

/** Metres as cm plus 0.1 mm (-99..99, the same sign): [cm, hp]. */
export function heightSplit(m) {
	const t = dround(m * 10000);
	const cm = Math.trunc(t / 100) + 0; // + 0: -0 is 0
	return [cm, t - cm * 100];
}

/** A number typed in a field: ASCII blanks around it only (a no-break or full-width space is refused). */
export function fieldNum(s) {
	const m = /^ *([+-]?[0-9]+(\.[0-9]+)?) *$/.exec(String(s));
	return m ? Number.parseFloat(m[1]) : null;
}

/** The Fixed position form ({lat, lon, heightM, accM}); null when a field is not a number in range. */
export function ubxBasePosOf(lat, lon, h, acc) {
	const la = fieldNum(lat), lo = fieldNum(lon), he = fieldNum(h), ac = fieldNum(acc);
	if (la === null || lo === null || he === null || ac === null)
		return null;
	if (la < -90 || la > 90 || lo < -180 || lo > 180 || he < HEIGHT_MIN_M || he > HEIGHT_MAX_M || ac < FIXED_ACC_MIN_M || ac > FIXED_ACC_MAX_M)
		return null;
	return { lat: la, lon: lo, heightM: he, accM: ac };
}

/** UBX-CFG-TMODE3 (legacy): mode with the LLA position (fixed) and the survey-in limits. */
export function cfgTmode3({ mode, pos = null, svinMinDurS = 0, svinAccM = 0 }) {
	if (!Number.isInteger(mode) || mode < TMODE_OFF || mode > TMODE_FIXED || (mode === TMODE_FIXED && !pos))
		return null;
	let acc = 0, limit = 0, dur = 0;
	if (mode === TMODE_SURVEY_IN) {
		const l = tenthMm(svinAccM, SVIN_ACC_MIN_M, SVIN_ACC_MAX_M);
		if (l === null || !(svinMinDurS >= SVIN_MIN_DUR_MIN_S && svinMinDurS <= SVIN_MIN_DUR_MAX_S))
			return null;
		limit = l;
		dur = svinMinDurS;
	}
	let lat = [0, 0], lon = [0, 0], hh = [0, 0];
	if (mode === TMODE_FIXED) {
		const a = tenthMm(pos.accM, FIXED_ACC_MIN_M, FIXED_ACC_MAX_M);
		if (a === null)
			return null;
		acc = a;
		lat = degSplit(pos.lat);
		lon = degSplit(pos.lon);
		hh = heightSplit(pos.heightM);
	}
	const flags = mode | (mode === TMODE_FIXED ? 0x100 : 0);
	const p = [0, 0, flags & 0xff, flags >> 8];
	push32(p, lat[0]);
	push32(p, lon[0]);
	push32(p, hh[0]);
	p.push(lat[1] & 0xff, lon[1] & 0xff, hh[1] & 0xff, 0);
	push32(p, acc);
	push32(p, dur);
	push32(p, limit);
	p.push(0, 0, 0, 0, 0, 0, 0, 0);
	return ubxFrame(CLS_CFG, ID_CFG_TMODE3, p);
}

/** The CFG-VALSET pairs of a base mode (Gen 9). Signed values as their two's complement. */
export function tmodeKeys({ mode, pos = null, svinMinDurS = 0, svinAccM = 0 }) {
	if (mode === TMODE_OFF)
		return [{ key: KEY_TMODE_MODE, value: TMODE_OFF }];
	if (mode === TMODE_SURVEY_IN) {
		const l = tenthMm(svinAccM, SVIN_ACC_MIN_M, SVIN_ACC_MAX_M);
		if (l === null || !(svinMinDurS >= SVIN_MIN_DUR_MIN_S && svinMinDurS <= SVIN_MIN_DUR_MAX_S))
			return null;
		return [{ key: KEY_TMODE_MODE, value: TMODE_SURVEY_IN }, { key: KEY_TMODE_SVIN_MIN_DUR, value: svinMinDurS }, { key: KEY_TMODE_SVIN_ACC_LIMIT, value: l }];
	}
	if (mode === TMODE_FIXED) {
		if (!pos)
			return null;
		const a = tenthMm(pos.accM, FIXED_ACC_MIN_M, FIXED_ACC_MAX_M);
		if (a === null)
			return null;
		const lat = degSplit(pos.lat), lon = degSplit(pos.lon), hh = heightSplit(pos.heightM);
		return [
			{ key: KEY_TMODE_MODE, value: TMODE_FIXED },
			{ key: KEY_TMODE_POS_TYPE, value: 1 }, // LLA
			{ key: KEY_TMODE_LAT, value: lat[0] >>> 0 },
			{ key: KEY_TMODE_LON, value: lon[0] >>> 0 },
			{ key: KEY_TMODE_HEIGHT, value: hh[0] >>> 0 },
			{ key: KEY_TMODE_LAT_HP, value: lat[1] & 0xff },
			{ key: KEY_TMODE_LON_HP, value: lon[1] & 0xff },
			{ key: KEY_TMODE_HEIGHT_HP, value: hh[1] & 0xff },
			{ key: KEY_TMODE_FIXED_POS_ACC, value: a },
		];
	}
	return null;
}

/** Dart's double toString for a typed number: 2.0 stays "2.0". */
const dnum = (v) => (Number.isInteger(v) ? v.toFixed(1) : String(v));

function basePlan(gen, title, detail, legacyFrame, keys) {
	if (gen === GEN_LEGACY) {
		const f = legacyFrame();
		return f ? { title, detail: `UBX-CFG-TMODE3: ${detail}`, cmds: [cmd('CFG-TMODE3', f, CLS_CFG, ID_CFG_TMODE3)] } : null;
	}
	if (gen === GEN_VALSET) {
		const k = keys();
		const f = k ? cfgValset(LAYER_RAM, k) : null;
		return f ? { title, detail: `UBX-CFG-VALSET (RAM): ${detail}`, cmds: [cmd('CFG-VALSET', f, CLS_CFG, ID_CFG_VALSET)] } : null;
	}
	return null;
}

/** Survey-in: the receiver averages its own position for at least minDurS and until within accM. */
export function ubxPlanSurveyIn(gen, minDurS, accM, t = EN) {
	const a = { mode: TMODE_SURVEY_IN, svinMinDurS: minDurS, svinAccM: accM };
	return basePlan(gen, t('Start survey-in'),
		t('The receiver averages its own position for at least {s} s and until it is within {m} m, then uses it as the base position. {ramNote}', { s: minDurS, m: dnum(accM), ramNote: ramNote(t) }),
		() => cfgTmode3(a), () => tmodeKeys(a));
}

/** Fixed base: the typed position is the base position. */
export function ubxPlanFixed(gen, pos, t = EN) {
	const a = { mode: TMODE_FIXED, pos };
	return basePlan(gen, t('Use the fixed position'),
		t('The receiver takes the typed position (latitude, longitude, height above the ellipsoid) as its own, with the stated accuracy, and sends corrections from it. A wrong position shifts every rover that uses these corrections by the same error. {ramNote}', { ramNote: ramNote(t) }),
		() => cfgTmode3(a), () => tmodeKeys(a));
}

/** Base mode off: the receiver is a rover again. */
export function ubxPlanBaseOff(gen, t = EN) {
	const a = { mode: TMODE_OFF };
	return basePlan(gen, t('Turn base mode off'), t('The receiver works as a rover again (time mode disabled). {ramNote}', { ramNote: ramNote(t) }), () => cfgTmode3(a), () => tmodeKeys(a));
}

function outPlan(gen, msgs, on, port, title, what, t) {
	const rate = on ? 1 : 0;
	const names = msgs.map((m) => m.name).join(', ');
	const state = on ? t('every position') : t('off');
	if (gen === GEN_LEGACY)
		return { title, detail: t('UBX-CFG-MSG: {names} {state}, on the port the phone is connected to. {what} {ramNote}', { names, state, what, ramNote: ramNote(t) }),
			cmds: msgs.map((m) => cmd(`CFG-MSG ${m.name}`, cfgMsgLegacy(m.cls, m.msgId, rate), CLS_CFG, ID_CFG_MSG)) };
	if (gen === GEN_VALSET)
		return { title, detail: t('UBX-CFG-VALSET (RAM): {names} {state} on {port}. {what} {ramNote}', { names, state, port: PORT_LABELS[port], what, ramNote: ramNote(t) }),
			cmds: [cmd('CFG-VALSET', cfgValset(LAYER_RAM, msgs.map((m) => ({ key: m.keys[port], value: rate }))), CLS_CFG, ID_CFG_VALSET)] };
	return null;
}

/** RTCM 3 base output on or off. */
export const ubxPlanRtcm = (gen, on, port, t = EN) => outPlan(gen, UBX_BASE_RTCM, on, port, on ? t('RTCM output on') : t('RTCM output off'),
	t('The receiver sends these corrections only while it is a base (survey-in done or a fixed position).'), t);

/** Raw measurements (RAWX) and navigation data (SFRBX) on or off. */
export const ubxPlanRaw = (gen, on, port, t = EN) => outPlan(gen, UBX_RAW_OUT, on, port, on ? t('Raw data on') : t('Raw data off'),
	t('For post-processing: saved in the raw receiver log when it is on.'), t);

/** A whole UBX frame read from one tap line: [class, id, payload]; null for any other line, a frame the tap cut at
 *  its 64 shown bytes, or a wrong length or checksum. */
export function ubxFrameOf(l) {
	if (l.kind !== 'ubx')
		return null;
	const b = hexLine(l.text); // "... (+N bytes)" of a cut frame is not hex
	if (!b || b.length < 8 || b[0] !== 0xb5 || b[1] !== 0x62)
		return null;
	const n = b[4] | (b[5] << 8);
	if (b.length !== n + 8)
		return null;
	const ck = ubxChecksum(b.slice(2, 6 + n));
	if (ck[0] !== b[6 + n] || ck[1] !== b[7 + n])
		return null;
	return [b[2], b[3], Uint8Array.from(b.slice(6, 6 + n))];
}

/** Gen 9 keys asked per CFG-VALGET: each answer fits the tap's 64 shown bytes. */
export const VALGET_KEYS_MAX = 6;

/** UBX-CFG-VALGET poll of keys in RAM (layer 0); null for none, too many or a bad key. */
export function cfgValgetPoll(keys) {
	if (!keys.length || keys.length > VALGET_KEYS_MAX)
		return null;
	const p = [0, 0, 0, 0];
	for (const k of keys) {
		if (!Number.isInteger(k) || k < 0 || k > 0xffffffff || ubxKeyBytes(k) === null)
			return null;
		for (let i = 0; i < 4; i++)
			p.push(byteAt(k, i));
	}
	return ubxFrame(CLS_CFG, ID_CFG_VALGET, p);
}

/** A CFG-VALGET answer: Map key -> value (unsigned, as sent); null when it is not one. */
export function decodeValget(p) {
	if (p.length < 4 || p[0] !== 1)
		return null;
	const out = new Map();
	let i = 4;
	while (i < p.length) {
		if (i + 4 > p.length)
			return null;
		const k = key32(p, i);
		const n = ubxKeyBytes(k);
		if (n === null || i + 4 + n > p.length)
			return null;
		let v = 0;
		for (let j = 0; j < n; j++)
			v += p[i + 4 + j] * 2 ** (8 * j);
		out.set(k, v);
		i += 4 + n;
	}
	return out;
}

function u(p, at, n) {
	let v = 0;
	for (let j = 0; j < n; j++)
		v += p[at + j] * 2 ** (8 * j);
	return v;
}

/** A legacy CFG-TMODE3 answer (the position is not kept: it is not shown). */
export function decodeTmode3(p) {
	if (p.length !== 40)
		return null;
	const flags = u(p, 2, 2);
	return { mode: flags & 0xff, lla: (flags & 0x100) !== 0, fixedPosAcc: u(p, 20, 4), svinMinDur: u(p, 24, 4), svinAccLimit: u(p, 28, 4) };
}

/** The survey-in progress (UBX-NAV-SVIN). */
export function decodeNavSvin(p) {
	if (p.length !== 40)
		return null;
	return { durS: u(p, 8, 4), meanAcc: u(p, 28, 4), obs: u(p, 32, 4), valid: p[36] === 1, active: p[37] === 1 };
}

/** A legacy CFG-MSG poll answer: [class, id, rate on port]. */
export function decodeCfgMsg(p, port) {
	if (p.length !== 8)
		return null;
	return [p[0], p[1], p[{ uart1: 3, uart2: 4, usb: 5 }[port]]];
}

/** A legacy CFG-RATE answer: [measurement period ms, navigation rate]. */
export const decodeCfgRate = (p) => (p.length === 6 ? [u(p, 0, 2), u(p, 2, 2)] : null);

/** A question to the receiver: {name, poll, cls, id, match(payload)}. */
const query = (name, poll, cls, id, match) => ({ name, poll, cls, id, match });

export const navSvinQuery = () => query('NAV-SVIN', ubxFrame(CLS_NAV, ID_NAV_SVIN, []), CLS_NAV, ID_NAV_SVIN, (p) => p.length === 40);

/** The questions that read the base settings back. Gen 9: CFG-VALGET in groups; legacy: CFG-RATE, CFG-TMODE3 and
 *  CFG-MSG of each output message. */
export function ubxReadbackQueries(gen, port) {
	if (gen === GEN_VALSET) {
		const groups = [
			[KEY_TMODE_MODE, KEY_TMODE_SVIN_MIN_DUR, KEY_TMODE_SVIN_ACC_LIMIT, KEY_TMODE_FIXED_POS_ACC, KEY_RATE_MEAS],
			UBX_BASE_RTCM.map((m) => m.keys[port]),
			UBX_RAW_OUT.map((m) => m.keys[port]),
		];
		return groups.map((g) => query('CFG-VALGET', cfgValgetPoll(g), CLS_CFG, ID_CFG_VALGET, (p) => {
			const m = decodeValget(p);
			return !!m && g.every((k) => m.has(k));
		}));
	}
	if (gen === GEN_LEGACY)
		return [
			query('CFG-RATE', ubxFrame(CLS_CFG, ID_CFG_RATE, []), CLS_CFG, ID_CFG_RATE, (p) => p.length === 6),
			query('CFG-TMODE3', ubxFrame(CLS_CFG, ID_CFG_TMODE3, []), CLS_CFG, ID_CFG_TMODE3, (p) => p.length === 40),
			...[...UBX_BASE_RTCM, ...UBX_RAW_OUT].map((m) => query(`CFG-MSG ${m.name}`, ubxFrame(CLS_CFG, ID_CFG_MSG, [m.cls, m.msgId]), CLS_CFG, ID_CFG_MSG,
				(p) => p.length === 8 && p[0] === m.cls && p[1] === m.msgId)),
		];
	return [];
}

/** The answer to q among lines: its payload, or "nak" when the receiver refused the poll; null when neither came. */
export function ubxQueryAnswer(lines, q) {
	for (const l of lines) {
		const f = ubxFrameOf(l);
		if (f && f[0] === q.cls && f[1] === q.id && q.match(f[2]))
			return f[2];
		const a = ubxAckOf(l);
		if (a && !a.ack && a.cls === q.cls && a.id === q.id)
			return 'nak';
	}
	return null;
}

export const readbackOf = () => ({ mode: null, svinMinDurS: null, svinAccLimit: null, fixedAcc: null, measRateMs: null, rates: {}, refused: 0, unanswered: 0 });

/** Puts one answer (from ubxQueryAnswer) of q into r. */
export function ubxReadbackAdd(r, gen, port, q, answer) {
	if (answer === 'nak') {
		r.refused++;
		return;
	}
	if (!(answer instanceof Uint8Array)) {
		r.unanswered++;
		return;
	}
	const outs = [...UBX_BASE_RTCM, ...UBX_RAW_OUT];
	if (gen === GEN_VALSET) {
		const m = decodeValget(answer) || new Map();
		const take = (k, old) => (m.has(k) ? m.get(k) : old);
		r.mode = take(KEY_TMODE_MODE, r.mode);
		r.svinMinDurS = take(KEY_TMODE_SVIN_MIN_DUR, r.svinMinDurS);
		r.svinAccLimit = take(KEY_TMODE_SVIN_ACC_LIMIT, r.svinAccLimit);
		r.fixedAcc = take(KEY_TMODE_FIXED_POS_ACC, r.fixedAcc);
		r.measRateMs = take(KEY_RATE_MEAS, r.measRateMs);
		for (const o of outs)
			if (m.has(o.keys[port]))
				r.rates[o.name] = m.get(o.keys[port]);
		return;
	}
	if (q.id === ID_CFG_RATE) {
		const d = decodeCfgRate(answer);
		r.measRateMs = d ? d[0] : null;
	} else if (q.id === ID_CFG_TMODE3) {
		const tm = decodeTmode3(answer);
		if (tm) {
			r.mode = tm.mode;
			r.svinMinDurS = tm.svinMinDur;
			r.svinAccLimit = tm.svinAccLimit;
			r.fixedAcc = tm.fixedPosAcc;
		}
	} else if (q.id === ID_CFG_MSG) {
		const d = decodeCfgMsg(answer, port);
		for (const o of outs)
			if (d && o.cls === d[0] && o.msgId === d[1])
				r.rates[o.name] = d[2];
	}
}

const metres = (tenth) => (tenth / 10000).toFixed(tenth < 1000 ? 4 : 2);

export function ubxModeText(mode, t = EN) {
	if (mode === null || mode === undefined)
		return '-';
	if (mode === TMODE_OFF)
		return t('rover (base mode off)');
	if (mode === TMODE_SURVEY_IN)
		return t('base, survey-in');
	if (mode === TMODE_FIXED)
		return t('base, fixed position');
	return t('unknown ({n})', { n: mode });
}

function rateText(n, t) {
	if (n === null || n === undefined)
		return '-';
	if (n === 0)
		return t('off');
	if (n === 1)
		return t('every position');
	return t('every {n} positions', { n });
}

/** The card's rows [label, value] for what was read back. */
export function ubxReadbackRows(r, t = EN) {
	const rows = [[t('Base mode'), ubxModeText(r.mode, t)]];
	if (r.mode === TMODE_SURVEY_IN)
		rows.push([t('Survey-in minimum'), r.svinMinDurS === null ? '-' : `${r.svinMinDurS} s`],
			[t('Survey-in accuracy limit'), r.svinAccLimit === null ? '-' : `${metres(r.svinAccLimit)} m`]);
	if (r.mode === TMODE_FIXED)
		rows.push([t('Fixed position accuracy'), r.fixedAcc === null ? '-' : `${metres(r.fixedAcc)} m`]);
	rows.push([t('Measurement period'), r.measRateMs === null ? '-' : `${r.measRateMs} ms`]);
	for (const o of [...UBX_BASE_RTCM, ...UBX_RAW_OUT])
		rows.push([o.name, rateText(Object.prototype.hasOwnProperty.call(r.rates, o.name) ? r.rates[o.name] : null, t)]);
	if (r.refused > 0)
		rows.push([t('Questions refused (NAK)'), String(r.refused)]);
	if (r.unanswered > 0)
		rows.push([t('Questions not answered'), String(r.unanswered)]);
	return rows;
}

/** The survey-in progress as one line. */
export function navSvinText(s, t = EN) {
	if (s.valid)
		return t('Survey-in done: {s} s, {n} observations, accuracy {m} m.', { s: s.durS, n: s.obs, m: metres(s.meanAcc) });
	if (s.active)
		return t('Survey-in running: {s} s, {n} observations, accuracy {m} m so far.', { s: s.durS, n: s.obs, m: metres(s.meanAcc) });
	return t('Survey-in is not running.');
}

/** The trace line of a read-back: counts only. */
export const ubxReadbackLogText = (asked, r) =>
	`u-blox base: read back ${asked} questions, ${asked - r.refused - r.unanswered} answered, ${r.refused} refused, ${r.unanswered} not answered`;
