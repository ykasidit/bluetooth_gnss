// Fields of a binary frame on the Receiver data page, decoded when the person taps its line (lib/rx_decode.dart,
// WP15). UBX: NAV-PVT, NAV-SAT, MON-VER, ACK-ACK / ACK-NAK; RTCM 3: the header, MSM satellite / signal / cell
// counts, 1005 / 1006 station coordinates. Field names are the protocols' own and stay as they are in every
// language. Pure: the line's hex text in, rows out; never throws on truncated or garbage input. What is decoded is
// shown on the screen only: never logged (it holds positions).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { EN } from './rx-data-logic.js';

/** Bytes of a hex line as rx_frames.hex writes it ("B5 62 01 07 ... (+44 bytes)"): [bytes shown, how many more the
 *  frame had (0 = whole)]. Null when the text is not hex. */
export function hexBytes(text) {
	let t = String(text).trim();
	let more = 0;
	const m = /\s*\.\.\.\s*\(\+(\d+) bytes\)\s*$/.exec(t);
	if (m) {
		more = Number.parseInt(m[1], 10) || 0;
		t = t.slice(0, m.index);
	}
	if (!t)
		return null;
	const out = [];
	for (const p of t.split(/\s+/)) {
		if (p.length !== 2 || !/^[0-9A-Fa-f]{2}$/.test(p))
			return null;
		out.push(Number.parseInt(p, 16));
	}
	return [out, more];
}

const u2 = (b, o) => b[o] | (b[o + 1] << 8);
const i1 = (b, o) => (b[o] >= 128 ? b[o] - 256 : b[o]);
const i2 = (b, o) => {
	const v = u2(b, o);
	return v >= 0x8000 ? v - 0x10000 : v;
};
const u4 = (b, o) => (b[o] | (b[o + 1] << 8) | (b[o + 2] << 16) | (b[o + 3] << 24)) >>> 0;
const i4 = (b, o) => b[o] | (b[o + 1] << 8) | (b[o + 2] << 16) | (b[o + 3] << 24);
const two = (v) => String(v).padStart(2, '0');
const h2 = (v) => v.toString(16).padStart(2, '0');

function chars(b, o, n) {
	let s = '';
	for (let k = o; k < o + n && k < b.length; k++) {
		const c = b[k];
		if (c === 0)
			break;
		s += String.fromCharCode(c >= 0x20 && c < 0x7f ? c : 0x3f);
	}
	return s.trim();
}

const GNSS_IDS = { 0: 'G', 1: 'S', 2: 'E', 3: 'C', 4: 'I', 5: 'J', 6: 'R', 7: 'N' }; // RINEX letters
const FIX_TYPES = ['0 no fix', '1 dead reckoning', '2 2D', '3 3D', '4 GNSS + dead reckoning', '5 time only'];
const fixType = (v) => FIX_TYPES[v] || String(v);
const carr = (flags) => ['0 none', '1 float', '2 fixed', '3'][(flags >> 6) & 3];

/** A UBX frame (sync, class, id, length, payload, checksum) as bytes: {title, rows: [k, v][], notes}. */
export function decodeUbx(b, more, t = EN) {
	if (b.length < 6 || b[0] !== 0xb5 || b[1] !== 0x62)
		return null;
	const cls = b[2], id = b[3], len = u2(b, 4);
	const notes = [];
	const rows = [['class / id', `0x${h2(cls)} / 0x${h2(id)}`], ['length', String(len)]];
	if (more === 0 && b.length === len + 8) {
		let a = 0, c = 0;
		for (let k = 2; k < 6 + len; k++) {
			a = (a + b[k]) & 0xff;
			c = (c + a) & 0xff;
		}
		rows.push([t('Checksum'), a === b[6 + len] && c === b[7 + len] ? t('OK') : t('wrong')]);
	} else {
		notes.push(t('Only part of this frame was kept on the page: fields past it are not shown.'));
	}
	const p = b.slice(6, Math.min(b.length, 6 + len));
	const has = (n) => p.length >= n;
	let title = 'UBX';
	if (cls === 0x01 && id === 0x07) {
		title = 'UBX NAV-PVT';
		if (has(24))
			rows.push(['iTOW', `${u4(p, 0)} ms`], ['UTC', `${u2(p, 4)}-${two(p[6])}-${two(p[7])} ${two(p[8])}:${two(p[9])}:${two(p[10])}`],
				['valid', `0x${h2(p[11])}`], ['tAcc', `${u4(p, 12)} ns`], ['fixType', fixType(p[20])], ['gnssFixOK', String(p[21] & 1)],
				['diffSoln', String((p[21] >> 1) & 1)], ['carrSoln', carr(p[21])], ['numSV', String(p[23])]);
		if (has(48))
			rows.push(['lon', `${(i4(p, 24) / 1e7).toFixed(7)} deg`], ['lat', `${(i4(p, 28) / 1e7).toFixed(7)} deg`],
				['height', `${(i4(p, 32) / 1000).toFixed(3)} m`], ['hMSL', `${(i4(p, 36) / 1000).toFixed(3)} m`],
				['hAcc', `${(u4(p, 40) / 1000).toFixed(3)} m`], ['vAcc', `${(u4(p, 44) / 1000).toFixed(3)} m`]);
		if (has(78))
			rows.push(['gSpeed', `${(i4(p, 60) / 1000).toFixed(3)} m/s`], ['headMot', `${(i4(p, 64) / 1e5).toFixed(5)} deg`],
				['sAcc', `${(u4(p, 68) / 1000).toFixed(3)} m/s`], ['pDOP', (u2(p, 76) / 100).toFixed(2)]);
	} else if (cls === 0x01 && id === 0x35) {
		title = 'UBX NAV-SAT';
		if (has(8)) {
			const n = p[5];
			rows.push(['iTOW', `${u4(p, 0)} ms`], ['version', String(p[4])], ['numSvs', String(n)]);
			for (let k = 0; k < n && has(8 + 12 * k + 12); k++) {
				const o = 8 + 12 * k;
				const flags = u4(p, o + 8);
				const sv = `${GNSS_IDS[p[o]] ?? `gnssId ${p[o]} `}${two(p[o + 1])}`;
				rows.push([sv, `cno ${p[o + 2]}  elev ${i1(p, o + 3)}  azim ${i2(p, o + 4)}  prRes ${(i2(p, o + 6) / 10).toFixed(1)}  qualityInd ${flags & 7}  svUsed ${(flags >> 3) & 1}`]);
			}
		}
	} else if (cls === 0x0a && id === 0x04) {
		title = 'UBX MON-VER';
		if (has(40)) {
			rows.push(['swVersion', chars(p, 0, 30)], ['hwVersion', chars(p, 30, 10)]);
			for (let o = 40; o + 30 <= p.length; o += 30)
				rows.push(['extension', chars(p, o, 30)]);
		}
	} else if (cls === 0x05 && (id === 0x01 || id === 0x00)) {
		title = id === 1 ? 'UBX ACK-ACK' : 'UBX ACK-NAK';
		if (has(2))
			rows.push(['clsID / msgID', `0x${h2(p[0])} / 0x${h2(p[1])}`]);
	} else {
		notes.push(t('Fields of this message are not decoded here; its bytes are on the line.'));
	}
	return { title, rows, notes };
}

// ---- RTCM 3 (big-endian bits) ----

/** Bits [from, from + n) of b as an unsigned number (n <= 52); null past the end. */
function bits(b, from, n) {
	if (from + n > b.length * 8)
		return null;
	let v = 0;
	for (let k = from; k < from + n; k++)
		v = v * 2 + ((b[k >> 3] >> (7 - (k & 7))) & 1);
	return v;
}

function sbits(b, from, n) {
	const v = bits(b, from, n);
	if (v === null)
		return null;
	const half = 2 ** (n - 1);
	return v >= half ? v - 2 * half : v;
}

function crc24q(b, n) {
	let crc = 0;
	for (let i = 0; i < n; i++) {
		crc ^= b[i] << 16;
		for (let k = 0; k < 8; k++) {
			crc <<= 1;
			if (crc & 0x1000000)
				crc ^= 0x1864cfb;
		}
	}
	return crc & 0xffffff;
}

const MSM_SYS = ['GPS', 'GLONASS', 'Galileo', 'SBAS', 'QZSS', 'BeiDou', 'NavIC'];

/** The GNSS of an MSM message number (1071-1137) and its MSM kind 1-7: [sys, kind]; null otherwise. */
export function msmOf(type) {
	if (type < 1071 || type > 1137)
		return null;
	const kind = type % 10;
	if (kind < 1 || kind > 7)
		return null;
	const sys = MSM_SYS[Math.trunc((type - 1070) / 10)];
	return sys ? [sys, kind] : null;
}

function popcount(v) {
	let n = 0;
	for (let x = v; x > 0; x = Math.floor(x / 2))
		n += x % 2;
	return n;
}

export function decodeRtcm(b, more, t = EN) {
	if (b.length < 3 || b[0] !== 0xd3)
		return null;
	const len = ((b[1] & 3) << 8) | b[2];
	const rows = [['length', String(len)]];
	const notes = [];
	if (more === 0 && b.length === len + 6) {
		const got = (b[3 + len] << 16) | (b[4 + len] << 8) | b[5 + len];
		rows.push(['CRC-24Q', crc24q(b, 3 + len) === got ? t('OK') : t('wrong')]);
	} else {
		notes.push(t('Only part of this frame was kept on the page: fields past it are not shown.'));
	}
	const type = bits(b, 24, 12);
	if (type === null || len < 2)
		return { title: 'RTCM3', rows, notes };
	const pb = b.slice(0, Math.min(b.length, 3 + len)); // the payload ends at its length (a frame's CRC is not payload)
	rows.push(['DF002 message number', String(type)]);
	const station = bits(pb, 36, 12);
	const msm = msmOf(type);
	if (msm) {
		const [sys, kind] = msm;
		if (station !== null)
			rows.push(['DF003 reference station ID', String(station)]);
		const epoch = sys === 'GLONASS' ? bits(pb, 51, 27) : bits(pb, 48, 30);
		if (epoch !== null)
			rows.push([sys === 'GLONASS' ? 'DF034 epoch time' : 'epoch time', `${epoch} ms`]);
		const multi = bits(pb, 78, 1);
		if (multi !== null)
			rows.push(['DF393 multiple message', String(multi)]);
		const satHi = bits(pb, 97, 32), satLo = bits(pb, 129, 32);
		const sigMask = bits(pb, 161, 32);
		if (satHi !== null && satLo !== null) {
			const bit = (v, i) => Math.floor(v / 2 ** (31 - i)) % 2 === 1;
			const sats = [];
			for (let i = 0; i < 32; i++)
				if (bit(satHi, i))
					sats.push(i + 1);
			for (let i = 0; i < 32; i++)
				if (bit(satLo, i))
					sats.push(i + 33);
			rows.push([`MSM${kind} ${sys}`, t('{n} satellites', { n: sats.length })], ['DF394 satellites', sats.join(' ')]);
			if (sigMask !== null) {
				const sigs = [];
				for (let i = 0; i < 32; i++)
					if (bit(sigMask, i))
						sigs.push(i + 1);
				rows.push(['DF395 signals', `${sigs.length}: ${sigs.join(' ')}`]);
				const nCell = sats.length * sigs.length;
				if (nCell <= 64) {
					let cells = 0, ok = true;
					for (let k = 0; k < nCell; k += 32) {
						const v = bits(pb, 193 + k, Math.min(32, nCell - k));
						if (v === null) {
							ok = false;
							break;
						}
						cells += popcount(v);
					}
					if (ok)
						rows.push(['DF396 cells', String(cells)]);
				}
			}
		}
	} else if (type === 1005 || type === 1006) {
		if (station !== null)
			rows.push(['DF003 reference station ID', String(station)]);
		const itrf = bits(pb, 48, 6);
		const x = sbits(pb, 58, 38), y = sbits(pb, 98, 38), z = sbits(pb, 138, 38);
		if (itrf !== null)
			rows.push(['DF021 ITRF realization year', String(itrf)]);
		if (x !== null && y !== null && z !== null)
			rows.push(['DF025 ECEF X', `${(x / 1e4).toFixed(4)} m`], ['DF026 ECEF Y', `${(y / 1e4).toFixed(4)} m`], ['DF027 ECEF Z', `${(z / 1e4).toFixed(4)} m`]);
		if (type === 1006) {
			const hh = bits(pb, 176, 16);
			if (hh !== null)
				rows.push(['DF028 antenna height', `${(hh / 1e4).toFixed(4)} m`]);
		}
	} else if ((type >= 1001 && type <= 1013) || type === 1033 || type === 1230) {
		if (station !== null)
			rows.push(['DF003 reference station ID', String(station)]);
	} else {
		notes.push(t('Fields of this message are not decoded here; its bytes are on the line.'));
	}
	return { title: msm ? `RTCM3 ${type} (MSM${msm[1]} ${msm[0]})` : `RTCM3 ${type}`, rows, notes };
}

/** The decoded fields of a ubx / rtcm line; null for other kinds or text that is not a frame. */
export function rxDecode(kind, text, t = EN) {
	if (kind !== 'ubx' && kind !== 'rtcm')
		return null;
	const hb = hexBytes(text);
	if (!hb)
		return null;
	return kind === 'ubx' ? decodeUbx(hb[0], hb[1], t) : decodeRtcm(hb[0], hb[1], t);
}
