// RINEX 3.04 observation file from the u-blox raw measurements in a recording's raw receiver data file (batray_merge
// phase 4; the port of lib/rinex.dart and the passes of lib/rinex_export.dart). Pure: bytes in, text out; the
// creation time is given. The page reads the file twice (the header needs every signal first) and writes the text.
//
// Sources (as the Dart file): RINEX 3.04 (IGS / RTCM-SC104, 23 Nov 2018) Appendix Tables A1-A3, section 5.1 and
// Tables 4-10, section 9.1; u-blox ZED-F9P Interface Description (UBX-18010854) UBX-RXM-RAWX (class 0x02, id 0x15),
// little-endian, Fletcher-8 checksum. Not written: a navigation file, the receiver clock offset, the position.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

export const UBX_SYNC1 = 0xB5, UBX_SYNC2 = 0x62;
export const RAWX_CLASS = 0x02, RAWX_ID = 0x15;
export const UBX_MAX_PAYLOAD = 16 + 32 * 255; // the largest RAWX; anything longer is not a frame start

/** Incremental UBX framer over a byte stream with other data between frames. The buffer holds at most one frame. */
export function ubxScan() {
	return { pending: new Uint8Array(0), badChecksum: 0, frames: 0 };
}

const u16 = (b, o) => b[o] | (b[o + 1] << 8);

/** Frames completed by chunk ({cls, id, payload}); bytes of a frame not yet complete wait in s.
 *  @param {ReturnType<typeof ubxScan>} s @param {Uint8Array} chunk */
export function ubxFeed(s, chunk) {
	const b = new Uint8Array(s.pending.length + chunk.length);
	b.set(s.pending, 0);
	b.set(chunk, s.pending.length);
	const out = [];
	let i = 0;
	while (i < b.length) {
		if (b[i] !== UBX_SYNC1) {
			i++;
			continue;
		}
		if (i + 6 > b.length)
			break; // the header is not complete yet
		if (b[i + 1] !== UBX_SYNC2) {
			i++;
			continue;
		}
		const len = u16(b, i + 4);
		if (len > UBX_MAX_PAYLOAD) {
			i++;
			continue;
		}
		if (i + 8 + len > b.length)
			break;
		let a = 0, c = 0;
		for (let k = i + 2; k < i + 6 + len; k++) {
			a = (a + b[k]) & 0xff;
			c = (c + a) & 0xff;
		}
		if (a !== b[i + 6 + len] || c !== b[i + 7 + len]) {
			s.badChecksum++;
			i++;
			continue;
		}
		out.push({ cls: b[i + 2], id: b[i + 3], payload: b.slice(i + 6, i + 6 + len) });
		s.frames++;
		i += 8 + len;
	}
	s.pending = b.slice(Math.min(i, b.length));
	return out;
}

/** The RAWX payload; null when its length does not match numMeas or the time is not usable. @param {Uint8Array} p */
export function rawxDecode(p) {
	if (p.length < 16)
		return null;
	const dv = new DataView(p.buffer, p.byteOffset, p.byteLength);
	const n = p[11];
	if (p.length !== 16 + 32 * n)
		return null;
	const tow = dv.getFloat64(0, true);
	const week = dv.getUint16(8, true);
	if (!Number.isFinite(tow) || tow < 0 || tow >= 604800 || week === 0)
		return null;
	const meas = [];
	for (let k = 0; k < n; k++) {
		const o = 16 + 32 * k;
		meas.push({ pr: dv.getFloat64(o, true), cp: dv.getFloat64(o + 8, true), dopp: dv.getFloat32(o + 16, true), gnssId: p[o + 20], svId: p[o + 21],
			sigId: p[o + 22], freqId: p[o + 23], lockMs: dv.getUint16(o + 24, true), cno: p[o + 26], trk: p[o + 30] });
	}
	return { tow, week, leapS: dv.getInt8(10), recStat: p[12], meas };
}

const prValid = (m) => (m.trk & 1) !== 0;
const cpValid = (m) => (m.trk & 2) !== 0;
const halfCycValid = (m) => (m.trk & 4) !== 0;

const SYS = { 0: 'G', 1: 'S', 2: 'E', 3: 'C', 5: 'J', 6: 'R', 7: 'I' };
/** The RINEX satellite system letter of a u-blox gnssId; null for IMES and unknown ids. */
export const rinexSys = (gnssId) => SYS[gnssId] || null;

const CODES = {
	'0,0': '1C', '0,3': '2L', '0,4': '2S', '0,6': '5I', '0,7': '5Q',
	'1,0': '1C',
	'2,0': '1C', '2,1': '1B', '2,3': '5I', '2,4': '5Q', '2,5': '7I', '2,6': '7Q', '2,8': '6B', '2,9': '6C',
	'3,0': '2I', '3,1': '2I', '3,2': '7I', '3,3': '7I', '3,4': '6I', '3,10': '6I', '3,5': '1P', '3,6': '1D', '3,7': '5P', '3,8': '5D',
	'5,0': '1C', '5,1': '1Z', '5,4': '2S', '5,5': '2L', '5,8': '5I', '5,9': '5Q',
	'6,0': '1C', '6,2': '2C',
	'7,0': '5A',
};
/** The RINEX 3.04 band + attribute of a u-blox signal; null when not known here. */
export const rinexCode = (gnssId, sigId) => CODES[`${gnssId},${sigId}`] || null;

/** "G05" and so on; null when the number does not fit a RINEX satellite number. */
export function rinexSat(gnssId, svId) {
	const s = rinexSys(gnssId);
	if (s === null)
		return null;
	const n = s === 'S' ? svId - 100 : svId; // SBAS PRN 120-158 = S20-S58
	if (n < 1 || n > 99)
		return null;
	return s + String(n).padStart(2, '0');
}

const SYS_ORDER = ['G', 'R', 'E', 'C', 'J', 'I', 'S'];

/** What the first pass learns; the header is written from it. */
export function rinexScan() {
	return { codes: new Map(), gloK: new Map(), first: null, last: null, epochs: 0, badEpochs: 0, unknownSignals: 0 };
}

const secs = (e) => e.week * 604800 + e.tow;

export function rinexScanEpoch(s, e) {
	let any = false;
	for (const m of e.meas) {
		const sat = rinexSat(m.gnssId, m.svId);
		const code = rinexCode(m.gnssId, m.sigId);
		if (sat === null || code === null) {
			s.unknownSignals++;
			continue;
		}
		any = true;
		if (!s.codes.has(sat[0]))
			s.codes.set(sat[0], new Set());
		s.codes.get(sat[0]).add(code);
		if (m.gnssId === 6 && m.freqId <= 13)
			s.gloK.set(m.svId, m.freqId - 7);
	}
	if (!any)
		return;
	if (s.last !== null && secs(e) <= secs(s.last))
		return; // the second pass skips it too
	if (s.first === null)
		s.first = e;
	s.last = e;
	s.epochs++;
}

const cmp = (a, b) => (a < b ? -1 : a > b ? 1 : 0);

/** The observation types of a system, in header order: per signal C, L, D, S. */
export function rinexTypes(s, sys) {
	const codes = [...(s.codes.get(sys) || [])].sort(cmp);
	const out = [];
	for (const c of codes)
		for (const t of ['C', 'L', 'D', 'S'])
			out.push(t + c);
	return out;
}

const line = (content, label) => content.padEnd(60).slice(0, 60) + label + '\n';
const pad = (v, w) => String(v).padStart(w);
const two = (v) => String(v).padStart(2, '0');

/** Calendar GPS time of an epoch: [y, mo, d, h, mi, whole seconds, 1e-7 s units]. */
export function rinexTime(week, tow) {
	let whole = Math.floor(tow);
	let frac = Math.round((tow - whole) * 1e7);
	if (frac >= 10000000) {
		whole += 1;
		frac -= 10000000;
	}
	const t = new Date(Date.UTC(1980, 0, 6) + (week * 604800 + whole) * 1000);
	return [t.getUTCFullYear(), t.getUTCMonth() + 1, t.getUTCDate(), t.getUTCHours(), t.getUTCMinutes(), t.getUTCSeconds(), frac];
}

const secField = (sec, frac, width) => `${sec}.${String(frac).padStart(7, '0')}`.padStart(width);

/** The header, from the first pass; createdMs is the file's creation time (UTC ms). */
export function rinexHeader(s, createdMs) {
	const systems = SYS_ORDER.filter((y) => s.codes.has(y));
	let b = '';
	b += line(`${'3.04'.padStart(9)}${' '.repeat(11)}${'OBSERVATION DATA'.padEnd(20)}${systems.length === 1 ? systems[0] : 'M'}`, 'RINEX VERSION / TYPE');
	const c = new Date(createdMs);
	b += line(`${'Bluetooth GNSS'.padEnd(20)}${''.padEnd(20)}${c.getUTCFullYear()}${two(c.getUTCMonth() + 1)}${two(c.getUTCDate())} ${two(c.getUTCHours())}${two(c.getUTCMinutes())}${two(c.getUTCSeconds())} UTC`,
		'PGM / RUN BY / DATE');
	b += line('FROM UBX-RXM-RAWX IN THE RAW RECEIVER DATA FILE', 'COMMENT');
	b += line('MARKER TYPE NOT KNOWN: THE RECEIVER MAY HAVE BEEN MOVING', 'COMMENT');
	b += line('UNKNOWN', 'MARKER NAME');
	b += line('', 'OBSERVER / AGENCY');
	b += line('', 'REC # / TYPE / VERS');
	b += line('', 'ANT # / TYPE');
	b += line(`${'0.0000'.padStart(14)}${'0.0000'.padStart(14)}${'0.0000'.padStart(14)}`, 'ANTENNA: DELTA H/E/N');
	for (const y of systems) {
		const t = rinexTypes(s, y);
		for (let k = 0; k < t.length; k += 13) {
			const part = t.slice(k, Math.min(k + 13, t.length)).map((x) => ' ' + x).join('');
			b += line(k === 0 ? `${y}  ${pad(t.length, 3)}${part}` : `      ${part}`, 'SYS / # / OBS TYPES');
		}
	}
	b += line('DBHZ', 'SIGNAL STRENGTH UNIT');
	for (const [e, label] of [[s.first, 'TIME OF FIRST OBS'], [s.last, 'TIME OF LAST OBS']]) {
		if (e === null)
			continue;
		const [y, mo, d, h, mi, sec, frac] = rinexTime(e.week, e.tow);
		b += line(`${pad(y, 6)}${pad(mo, 6)}${pad(d, 6)}${pad(h, 6)}${pad(mi, 6)}${secField(sec, frac, 13)}     GPS`, label);
	}
	for (const y of systems)
		b += line(y, 'SYS / PHASE SHIFT'); // alignment not known: code and values left blank (9.1)
	const slots = [...s.gloK.keys()].sort((x, y) => x - y);
	if (slots.length === 0)
		b += line(pad(0, 3), 'GLONASS SLOT / FRQ #');
	for (let k = 0; k < slots.length; k += 8) {
		const part = slots.slice(k, Math.min(k + 8, slots.length)).map((n) => `R${two(n)} ${pad(s.gloK.get(n), 2)} `).join('');
		b += line(k === 0 ? `${pad(slots.length, 3)} ${part}` : `    ${part}`, 'GLONASS SLOT / FRQ #');
	}
	b += line('', 'GLONASS COD/PHS/BIS'); // not known: blank
	b += line('', 'END OF HEADER');
	return b;
}

/** What the second pass carries from one epoch to the next. */
export function rinexWrite() {
	return { lastLock: new Map(), last: null, epochs: 0, skipped: 0, phaseClipped: 0 };
}

function obs(v, lli, ssi) {
	if (v === null || !Number.isFinite(v) || Math.abs(v) >= 1e9)
		return ' '.repeat(16);
	return v.toFixed(3).padStart(14) + (lli === 0 ? ' ' : String(lli)) + (ssi === 0 ? ' ' : String(ssi));
}

/** SSI from C/N0 in dBHz (RINEX 3.04 section 5.7: MIN(MAX(INT(sn/6),1),9)); 0 = not measured. */
export const rinexSsi = (cno) => (cno <= 0 ? 0 : Math.min(9, Math.max(1, Math.trunc(cno / 6))));

const satOrder = (a, b) => {
	const d = SYS_ORDER.indexOf(a[0]) - SYS_ORDER.indexOf(b[0]);
	return d !== 0 ? d : cmp(a, b);
};

/** One epoch's records; "" when it carries nothing known or is not after the last one written. */
export function rinexEpoch(w, s, e) {
	if (w.last !== null && secs(e) <= secs(w.last)) {
		w.skipped++;
		return '';
	}
	const bySat = new Map();
	for (const m of e.meas) {
		const sat = rinexSat(m.gnssId, m.svId);
		const code = rinexCode(m.gnssId, m.sigId);
		if (sat === null || code === null)
			continue;
		if (!bySat.has(sat))
			bySat.set(sat, new Map());
		bySat.get(sat).set(code, m);
	}
	if (bySat.size === 0)
		return '';
	w.last = e;
	w.epochs++;
	const sats = [...bySat.keys()].sort(satOrder);
	const [y, mo, d, h, mi, sec, frac] = rinexTime(e.week, e.tow);
	let b = `> ${y} ${two(mo)} ${two(d)} ${two(h)} ${two(mi)}${secField(sec, frac, 11)}  0${pad(sats.length, 3)}\n`;
	for (const sat of sats) {
		const ms = bySat.get(sat);
		let l = sat;
		for (const t of rinexTypes(s, sat[0])) {
			const m = ms.get(t.slice(1));
			if (!m) {
				l += ' '.repeat(16);
				continue;
			}
			const ssi = rinexSsi(m.cno);
			if (t[0] === 'C')
				l += obs(prValid(m) ? m.pr : null, 0, ssi);
			else if (t[0] === 'L') {
				let lli = 0;
				const key = `${sat} ${t.slice(1)}`;
				const prev = w.lastLock.get(key);
				if (cpValid(m)) {
					if (prev !== undefined && m.lockMs < prev)
						lli |= 1; // lock time went back: cycle slip possible
					if (!halfCycValid(m))
						lli |= 2;
					w.lastLock.set(key, m.lockMs);
				} else {
					w.lastLock.delete(key);
				}
				let v = cpValid(m) && Number.isFinite(m.cp) ? m.cp : null;
				if (v !== null && Math.abs(v) >= 1e9) {
					// Table A3: clip into the F14.3 range by adding or subtracting 10**9, set LLI bit 0
					v %= 1e9;
					lli |= 1;
					w.phaseClipped++;
				}
				l += obs(v, lli, ssi);
			} else if (t[0] === 'D')
				l += obs(m.dopp, 0, ssi);
			else
				l += obs(m.cno, 0, 0);
		}
		b += l.trimEnd() + '\n';
	}
	return b;
}

/** The counts of one export (RinexStats). */
export const rinexStats = () => ({ epochs: 0, skipped: 0, badChecksum: 0, badEpochs: 0, unknownSignals: 0, phaseClipped: 0 });

/** The RAWX epochs a chunk completes; damaged RAWX counted in st. */
export function rinexEpochsOf(scan, st, chunk) {
	const out = [];
	for (const f of ubxFeed(scan, chunk)) {
		if (f.cls !== RAWX_CLASS || f.id !== RAWX_ID)
			continue;
		const e = rawxDecode(f.payload);
		if (e === null) {
			st.badEpochs++;
			continue;
		}
		out.push(e);
	}
	return out;
}

/** The RINEX file's name: the recording's own name with ".obs". */
export const rinexName = (rawName) => rawName.replace(/_rx\.txt$/, '') + '.obs';

/** The result line for the trace (counts only). */
export const rinexResultCounts = (s) =>
	`${s.epochs} epochs, ${s.skipped} out of order, ${s.badChecksum} bad checksums, ${s.badEpochs} damaged RAWX, ${s.unknownSignals} unknown signals`;
