// Recorded tracks as map layers (batray_merge phase 4; the port of lib/track_layers.dart): our own recordings
// (location CSV, GPX, GeoJSON, KML, the receiver's NMEA) and such files from other apps, read into lines for the map.
// Streamed and bounded: a layer keeps at most LAYER_POINTS_MAX points (beyond that every other point is dropped and
// the step doubled, so the kept points stay evenly spread over the whole file), an XML tag, JSON token or text line
// longer than its cap is damaged; damaged content is skipped and counted, never a crash. Pure: bytes in, lines out.
// The map page imports layerReader / layerFeed / layerEnd; layers are memory only and never logged.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { csvEnd, csvFeed, csvHeader, csvReader, latin1, trackStats } from './track-export-logic.js';

/** Points kept per layer: enough for a day at one fix every 5 s, a few MB of memory. */
export const LAYER_POINTS_MAX = 20000;
/** Layers on the map at once. */
export const LAYERS_MAX = 10;
/** An XML tag, a JSON string / number or an NMEA line longer than this is damaged. */
export const TOKEN_MAX = 4096;
/** JSON nesting deeper than this is not read (damaged). */
export const JSON_DEPTH_MAX = 64;
/** Numbers of one GeoJSON position (longitude, latitude, optional height and measure). */
export const JSON_POS_MAX = 4;

export const LAYER_FORMATS = ['csv', 'gpx', 'kml', 'geojson', 'nmea'];

export function layerFormatLabel(f) {
	return { csv: 'CSV', gpx: 'GPX', kml: 'KML', geojson: 'GeoJSON', nmea: 'NMEA' }[f] || '';
}

/** The format by the file name, else by its first bytes; null = not a track this app reads.
 *  @param {string} name @param {Uint8Array|number[]} head */
export function layerFormatOf(name, head) {
	const n = name.toLowerCase();
	if (n.endsWith('.gpx'))
		return 'gpx';
	if (n.endsWith('.kml'))
		return 'kml';
	if (n.endsWith('.geojson') || n.endsWith('.json'))
		return 'geojson';
	if (n.endsWith('.nmea') || n.endsWith('.nma'))
		return 'nmea';
	if (n.endsWith('.csv'))
		return 'csv';
	if (head.length >= 2 && head[0] === 0x50 && head[1] === 0x4B)
		return null; // a zip (KMZ): not read
	const b = Uint8Array.from(head.length > 1024 ? Array.prototype.slice.call(head, 0, 1024) : head);
	const s = latin1(b).trimStart();
	const t = s.startsWith('\uFEFF') ? s.slice(1) : s;
	if (t.includes('<gpx'))
		return 'gpx';
	if (t.includes('<kml'))
		return 'kml';
	if (t.startsWith('{'))
		return 'geojson';
	if (t.startsWith('$') || t.startsWith('#'))
		return 'nmea';
	if (csvHeader(t.split('\n')[0]) !== null)
		return 'csv';
	return null;
}

/** What a read keeps: points in runs (one run = one line on the map), thinned evenly. */
export function layerAcc(cap = LAYER_POINTS_MAX) {
	return { cap, stride: 1, seen: 0, skipped: 0, run: 0, runOpen: false, runs: [], index: [], lats: [], lons: [] };
}

function thin(a) {
	const s2 = a.stride * 2;
	let w = 0;
	for (let r = 0; r < a.index.length; r++)
		if (a.index[r] % s2 === 0) {
			a.runs[w] = a.runs[r];
			a.index[w] = a.index[r];
			a.lats[w] = a.lats[r];
			a.lons[w] = a.lons[r];
			w++;
		}
	a.runs.length = w;
	a.index.length = w;
	a.lats.length = w;
	a.lons.length = w;
	a.stride = s2;
}

/** A position: kept when it falls on the current step. */
export function accPoint(a, lat, lon) {
	if (!Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat) > 90 || Math.abs(lon) > 180) {
		a.skipped++;
		return;
	}
	if (!a.runOpen) {
		a.run++;
		a.runOpen = true;
	}
	const i = a.seen++;
	if (i % a.stride !== 0)
		return;
	a.runs.push(a.run);
	a.index.push(i);
	a.lats.push(lat);
	a.lons.push(lon);
	if (a.lats.length > a.cap)
		thin(a);
}

/** The line ends: the next point starts a new one. */
export function accBreak(a) {
	a.runOpen = false;
}

export function accDamaged(a) {
	a.skipped++;
}

/** The kept points: lines = Float64Array [lat0, lon0, lat1, lon1, ...] per line; points read, kept, damaged parts.
 *  @returns {{ lines: Float64Array[], points: number, kept: number, skipped: number, thinned: boolean }} */
export function accResult(a) {
	const lines = [];
	let i = 0;
	while (i < a.lats.length) {
		let j = i;
		while (j < a.lats.length && a.runs[j] === a.runs[i])
			j++;
		const l = new Float64Array((j - i) * 2);
		for (let k = i; k < j; k++) {
			l[(k - i) * 2] = a.lats[k];
			l[(k - i) * 2 + 1] = a.lons[k];
		}
		lines.push(l);
		i = j;
	}
	return { lines, points: a.seen, kept: a.lats.length, skipped: a.skipped, thinned: a.stride > 1 };
}

/** The extent of a layer's points [south, west, north, east]; null without any. */
export function layerBounds(d) {
	let s = Infinity, w = Infinity, n = -Infinity, e = -Infinity;
	for (const l of d.lines)
		for (let i = 0; i < l.length; i += 2) {
			s = Math.min(s, l[i]);
			n = Math.max(n, l[i]);
			w = Math.min(w, l[i + 1]);
			e = Math.max(e, l[i + 1]);
		}
	return s === Infinity ? null : [s, w, n, e];
}

// ---- Dart's double.tryParse / int.tryParse for the readers ----

function dartDouble(s) {
	const t = s.trim();
	if (/^[+-]?(NaN|Infinity)$/.test(t))
		return t.endsWith('NaN') ? NaN : (t.startsWith('-') ? -Infinity : Infinity);
	if (!/^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(t))
		return null;
	return Number(t);
}

function dartInt(s) {
	const t = s.trim();
	if (/^[+-]?\d+$/.test(t))
		return Number(t);
	if (/^[+-]?0[xX][0-9a-fA-F]+$/.test(t))
		return (t.startsWith('-') ? -1 : 1) * parseInt(t.replace(/^[+-]?0[xX]/, ''), 16);
	return null;
}

// ---- XML (GPX, KML): tags and the text of <coordinates> / <gx:coord> ----

export function xmlScan(kml) {
	return { kml, tag: '', text: '', inTag: false, tagLong: false, textMode: 0, textLong: false };
}

const ATTR_LAT = /\slat\s*=\s*["']([^"']*)["']/;
const ATTR_LON = /\slon\s*=\s*["']([^"']*)["']/;

function tagName(t) {
	const m = /^\/?\s*([A-Za-z_][\w.:-]*)/.exec(t);
	if (!m)
		return '';
	const n = m[1];
	const c = n.indexOf(':');
	// gx:coord / gx:Track keep their prefix; others are compared without it
	return n.startsWith('gx:') ? n : (c >= 0 ? n.slice(c + 1) : n);
}

function kmlToken(s, a) {
	if (s.textLong)
		accDamaged(a);
	else if (s.text.length) {
		const t = s.text;
		const parts = s.textMode === 2 ? t.trim().split(/\s+/) : t.split(',');
		const lon = parts.length ? dartDouble(parts[0]) : null;
		const lat = parts.length > 1 ? dartDouble(parts[1]) : null;
		if (lat === null || lon === null || parts.length > 3)
			accDamaged(a);
		else
			accPoint(a, lat, lon);
	}
	s.text = '';
	s.textLong = false;
}

function xmlTag(s, a, t) {
	if (t.startsWith('!') || t.startsWith('?'))
		return; // comment, CDATA, declaration
	const close = t.startsWith('/');
	const name = tagName(t);
	if (!s.kml) {
		if (name === 'trkpt' || name === 'rtept' || name === 'wpt') {
			if (close)
				return;
			const la = ATTR_LAT.exec(t), lo = ATTR_LON.exec(t);
			const lat = la === null ? null : dartDouble(la[1]);
			const lon = lo === null ? null : dartDouble(lo[1]);
			if (name === 'wpt')
				accBreak(a);
			if (lat === null || lon === null)
				accDamaged(a);
			else
				accPoint(a, lat, lon);
			if (name === 'wpt')
				accBreak(a);
		} else if (name === 'trkseg' || name === 'trk' || name === 'rte') {
			accBreak(a);
		}
		return;
	}
	if (name === 'coordinates' || name === 'gx:coord') {
		kmlToken(s, a); // text before the tag ends a token
		if (close) {
			if (name === 'coordinates')
				accBreak(a);
			s.textMode = 0;
		} else if (!t.endsWith('/')) {
			s.textMode = name === 'coordinates' ? 1 : 2;
			if (name === 'coordinates')
				accBreak(a);
		}
	} else if (name === 'Track' || name === 'gx:Track' || name === 'Placemark' || name === 'LineString') {
		accBreak(a);
	}
}

function addBounded(s, c) {
	if (s.tag.length >= TOKEN_MAX) {
		s.tagLong = true;
		s.tag = '';
	} else {
		s.tag += c;
	}
}

/** @param {string} chunk latin1 text */
export function xmlFeed(s, a, chunk) {
	for (let i = 0; i < chunk.length; i++) {
		const ch = chunk[i];
		if (s.inTag) {
			if (ch === '>') {
				// a comment can hold '>': it ends at "-->"
				if (s.tag.startsWith('!--') && !s.tag.endsWith('--')) {
					if (!s.tagLong)
						addBounded(s, ch);
					continue;
				}
				s.inTag = false;
				if (s.tagLong)
					accDamaged(a);
				else
					xmlTag(s, a, s.tag.trim());
				s.tag = '';
				s.tagLong = false;
			} else if (!s.tagLong) {
				addBounded(s, ch);
			}
			continue;
		}
		if (ch === '<') {
			s.inTag = true;
			continue;
		}
		if (s.textMode === 0)
			continue;
		const ws = ch === ' ' || ch === '\n' || ch === '\r' || ch === '\t';
		if (s.textMode === 1 && ws)
			kmlToken(s, a);
		else if (s.text.length >= 200)
			s.textLong = true;
		else
			s.text += ch;
	}
}

export function xmlEnd(s, a) {
	if (s.inTag || s.textMode !== 0)
		accDamaged(a); // the file ends inside a tag or a coordinates list: torn
}

// ---- GeoJSON: the numbers inside every "coordinates" value ----

export function jsonScan() {
	return { stack: [], expectKey: [], lastKey: [], objType: [], coordBase: -1, multiPoint: false, nums: [], holdsArrays: [],
		str: 0, strIsKey: false, sb: '', sbLong: false, num: '', tooDeep: 0 };
}

const inCoords = (s) => s.coordBase >= 0;
const top = (l) => l[l.length - 1];

function valueDone(s) {
	if (s.stack.length && top(s.stack) === 0)
		s.expectKey[s.expectKey.length - 1] = true;
}

function numEnd(s) {
	if (!s.num.length)
		return;
	const v = s.num.length > 40 ? null : dartDouble(s.num);
	s.num = '';
	if (inCoords(s) && s.nums.length && top(s.nums).length <= JSON_POS_MAX)
		top(s.nums).push(v === null ? NaN : v); // a damaged number damages its position once (R13-B2: the rest not kept)
	valueDone(s);
}

function jOpen(s, a, kind) {
	const key = s.stack.length && top(s.stack) === 0 ? top(s.lastKey) : null;
	const parentType = s.stack.length && top(s.stack) === 0 ? top(s.objType) : null;
	if (s.tooDeep > 0 || s.stack.length >= JSON_DEPTH_MAX) {
		s.tooDeep++;
		if (s.tooDeep === 1)
			accDamaged(a);
		return;
	}
	if (inCoords(s) && s.holdsArrays.length)
		s.holdsArrays[s.holdsArrays.length - 1] = true;
	s.stack.push(kind);
	s.expectKey.push(kind === 0);
	s.lastKey.push(null);
	s.objType.push(null);
	if (kind === 1 && !inCoords(s) && key === 'coordinates') {
		s.coordBase = s.stack.length;
		s.multiPoint = parentType === 'MultiPoint';
		accBreak(a);
	}
	if (inCoords(s) && kind === 1) {
		s.nums.push([]);
		s.holdsArrays.push(false);
	}
}

function jClose(s, a, kind) {
	if (s.tooDeep > 0) {
		s.tooDeep--;
		return;
	}
	if (!s.stack.length || top(s.stack) !== kind) {
		accDamaged(a);
		return;
	}
	if (inCoords(s) && kind === 1) {
		const ns = s.nums.pop();
		const arrays = s.holdsArrays.pop();
		if (!arrays) {
			if (ns.length >= 2 && ns.length <= JSON_POS_MAX) {
				if (s.multiPoint)
					accBreak(a);
				accPoint(a, ns[1], ns[0]);
				if (s.multiPoint)
					accBreak(a);
			} else {
				accDamaged(a);
			}
			if (s.stack.length === s.coordBase)
				accBreak(a); // a Point
		} else {
			accBreak(a); // the end of a line or ring
		}
		if (s.stack.length === s.coordBase)
			s.coordBase = -1;
	}
	s.stack.pop();
	s.expectKey.pop();
	s.lastKey.pop();
	s.objType.pop();
	valueDone(s);
}

/** @param {string} chunk latin1 text */
export function jsonFeed(s, a, chunk) {
	for (let i = 0; i < chunk.length; i++) {
		const c = chunk.charCodeAt(i);
		if (s.str !== 0) {
			if (s.str >= 3) {
				s.str = s.str === 6 ? 1 : s.str + 1;
				continue;
			}
			if (s.str === 2) {
				s.str = c === 0x75 ? 3 : 1; // \uXXXX
				continue;
			}
			if (c === 0x5C) {
				s.str = 2;
			} else if (c === 0x22) {
				s.str = 0;
				const v = s.sbLong ? null : s.sb;
				s.sb = '';
				s.sbLong = false;
				if (s.strIsKey) {
					if (s.lastKey.length)
						s.lastKey[s.lastKey.length - 1] = v;
				} else {
					if (s.stack.length && top(s.stack) === 0 && top(s.lastKey) === 'type')
						s.objType[s.objType.length - 1] = v;
					valueDone(s);
				}
			} else if (s.sb.length < 64) {
				s.sb += chunk[i];
			} else {
				s.sbLong = true; // not a key or type we look for
			}
			continue;
		}
		if ((c >= 0x30 && c <= 0x39) || c === 0x2D || c === 0x2B || c === 0x2E || c === 0x65 || c === 0x45) {
			if (s.num.length <= 40)
				s.num += chunk[i];
			continue;
		}
		numEnd(s);
		if (c === 0x22) {
			s.str = 1;
			s.strIsKey = s.stack.length > 0 && top(s.stack) === 0 && top(s.expectKey);
		} else if (c === 0x7B)
			jOpen(s, a, 0);
		else if (c === 0x5B)
			jOpen(s, a, 1);
		else if (c === 0x7D)
			jClose(s, a, 0);
		else if (c === 0x5D)
			jClose(s, a, 1);
		else if (c === 0x3A) {
			if (s.expectKey.length)
				s.expectKey[s.expectKey.length - 1] = false;
		} else if (c === 0x2C) {
			if (s.stack.length && top(s.stack) === 0)
				s.expectKey[s.expectKey.length - 1] = true;
		}
		// whitespace and the letters of true / false / null: nothing
	}
}

export function jsonEnd(s, a) {
	numEnd(s);
	if (s.stack.length || s.str !== 0)
		accDamaged(a); // torn: the points read so far stay
}

// ---- NMEA: GGA / RMC / GLL / GNS positions, one per epoch ----

export function nmeaScan() {
	return { parts: [], len: 0, long: false, lastTime: '' };
}

function hex(c) {
	if (c >= 0x30 && c <= 0x39)
		return c - 0x30;
	if (c >= 0x41 && c <= 0x46)
		return c - 0x41 + 10;
	if (c >= 0x61 && c <= 0x66)
		return c - 0x61 + 10;
	return -1;
}

/** "$...*hh" with a matching checksum: the fields, else null. @param {string} l */
export function nmeaFields(l) {
	const t = l.trim();
	if (t.length < 9 || t.charCodeAt(0) !== 0x24 || t.charCodeAt(t.length - 3) !== 0x2A)
		return null;
	const h1 = hex(t.charCodeAt(t.length - 2)), h2 = hex(t.charCodeAt(t.length - 1));
	if (h1 < 0 || h2 < 0)
		return null;
	let x = 0;
	for (let i = 1; i < t.length - 3; i++)
		x ^= t.charCodeAt(i);
	if (x !== ((h1 << 4) | h2))
		return null;
	return t.slice(1, t.length - 3).split(',');
}

function deg(v, h, degDigits) {
	if (v.length < degDigits + 2 || !(h === 'N' || h === 'S' || h === 'E' || h === 'W'))
		return null;
	const d = dartInt(v.slice(0, degDigits));
	const m = dartDouble(v.slice(degDigits));
	if (d === null || m === null || !(m >= 0) || m >= 60)
		return null;
	const r = d + m / 60;
	return h === 'S' || h === 'W' ? -r : r;
}

function nmeaLine(s, a, l) {
	if (l.trim() === '')
		return;
	if (l.startsWith('# Bluetooth GNSS:')) {
		accBreak(a); // our marker: link lost / back, paused / resumed
		return;
	}
	const f = nmeaFields(l);
	if (f === null) {
		if (l.trimStart().startsWith('$'))
			accDamaged(a); // other lines (comments, binary): not ours to count
		return;
	}
	const id = f[0].length >= 3 ? f[0].slice(f[0].length - 3) : '';
	if (f.length < 7)
		return;
	let time, lat, lon;
	if (id === 'GGA') {
		if ((dartInt(f[6]) ?? 0) === 0)
			return; // no fix
		time = f[1];
		lat = deg(f[2], f[3], 2);
		lon = deg(f[4], f[5], 3);
	} else if (id === 'RMC') {
		if (f[2] !== 'A')
			return;
		time = f[1];
		lat = deg(f[3], f[4], 2);
		lon = deg(f[5], f[6], 3);
	} else if (id === 'GLL') {
		if (f[6] !== 'A')
			return;
		time = f[5];
		lat = deg(f[1], f[2], 2);
		lon = deg(f[3], f[4], 3);
	} else if (id === 'GNS') {
		if (f[6] === '' || [...f[6]].every((c) => c === 'N'))
			return;
		time = f[1];
		lat = deg(f[2], f[3], 2);
		lon = deg(f[4], f[5], 3);
	} else {
		return; // satellites, DOP, proprietary: no position
	}
	if (lat === null || lon === null) {
		accDamaged(a);
		return;
	}
	if (time !== '' && time === s.lastTime)
		return; // the same epoch from another sentence
	s.lastTime = time;
	accPoint(a, lat, lon);
}

function nmeaTake(s) {
	const b = new Uint8Array(s.len);
	let o = 0;
	for (const p of s.parts) {
		b.set(p, o);
		o += p.length;
	}
	s.parts = [];
	s.len = 0;
	return latin1(b);
}

/** @param {Uint8Array} chunk */
export function nmeaFeed(s, a, chunk) {
	let start = 0;
	for (let i = 0; i < chunk.length; i++) {
		if (chunk[i] !== 0x0A)
			continue;
		if (!s.long && s.len + i - start <= TOKEN_MAX) {
			s.parts.push(chunk.slice(start, i));
			s.len += i - start;
			nmeaLine(s, a, nmeaTake(s));
		} else {
			s.parts = [];
			s.len = 0;
			accDamaged(a);
		}
		s.long = false;
		start = i + 1;
	}
	if (start < chunk.length && !s.long) {
		if (s.len + chunk.length - start > TOKEN_MAX) {
			s.long = true;
			s.parts = [];
			s.len = 0;
		} else {
			s.parts.push(chunk.slice(start));
			s.len += chunk.length - start;
		}
	}
}

export function nmeaEnd(s, a) {
	if (s.long)
		accDamaged(a);
	else if (s.len)
		nmeaLine(s, a, nmeaTake(s)); // a torn last line fails its checksum
}

// ---- one reader over any format (readLayer) ----

/** A reader of one file as a layer: layerFeed each chunk of its bytes, then layerEnd for the result.
 *  @param {string} format one of LAYER_FORMATS @param {number} [cap] */
export function layerReader(format, cap = LAYER_POINTS_MAX) {
	const a = layerAcc(cap);
	if (format === 'csv')
		return { format, a, csv: csvReader(), st: trackStats(), seg: -1 };
	if (format === 'gpx' || format === 'kml')
		return { format, a, xml: xmlScan(format === 'kml') };
	if (format === 'geojson')
		return { format, a, json: jsonScan() };
	return { format, a, nmea: nmeaScan() };
}

function csvPoints(r, pts) {
	for (const p of pts) {
		if (p.segment !== r.seg) {
			accBreak(r.a);
			r.seg = p.segment;
		}
		accPoint(r.a, p.lat, p.lon);
	}
}

/** @param {ReturnType<typeof layerReader>} r @param {Uint8Array} chunk */
export function layerFeed(r, chunk) {
	if (r.format === 'csv')
		csvPoints(r, csvFeed(r.csv, r.st, chunk));
	else if (r.xml)
		xmlFeed(r.xml, r.a, latin1(chunk));
	else if (r.json)
		jsonFeed(r.json, r.a, latin1(chunk));
	else
		nmeaFeed(r.nmea, r.a, chunk);
}

/** The layer read so far, with the file's end applied (a torn end counted). */
export function layerEnd(r) {
	if (r.format === 'csv') {
		csvPoints(r, csvEnd(r.csv, r.st));
		r.a.skipped += r.st.skipped;
	} else if (r.xml)
		xmlEnd(r.xml, r.a);
	else if (r.json)
		jsonEnd(r.json, r.a);
	else
		nmeaEnd(r.nmea, r.a);
	return accResult(r.a);
}

/** Why a picked file was not added (map_layers.dart addPicked / layerRefusalText): the English text, or null.
 *  r: pick_track_file's / take_track_import's answer ({path, name}, {error}, or null). */
export function pickedRefusal(r) {
	if (!r || typeof r !== 'object')
		return null;
	if (r.error === 'no_space')
		return 'Not enough free space on this device.';
	if (r.error === 'too_big')
		return 'The file is larger than 200 MB.';
	if (typeof r.path !== 'string' || pickedName(r) === null)
		return 'Could not read the file.';
	return null;
}

/** The file name of a picked file inside the track_layers folder: the base name of the path Java copied it to
 *  (track_import.dest: "<ms>_<safe_name>", which keeps letters of any script), or null when it has a control
 *  character or is not a name. */
export function pickedName(r) {
	if (!r || typeof r.path !== 'string')
		return null;
	const n = r.path.slice(r.path.lastIndexOf('/') + 1);
	// eslint-disable-next-line no-control-regex -- a name with a control character is refused
	return n !== '' && n !== '.' && n !== '..' && !/[\x00-\x1f\x7f\\]/.test(n) ? n : null;
}

/** The English text for a layer that was read (layerInfoText); the caller translates it with tr(text, args). */
export function layerInfo(d, format, recorded) {
	const fmt = format === null || recorded ? '' : layerFormatLabel(format) + ', ';
	const pts = d.thinned
		? ['{points} points, {kept} shown (thinned evenly)', { points: d.points, kept: d.kept }]
		: ['{points} points', { points: d.points }];
	const bad = d.skipped > 0 ? ['; {n} damaged parts skipped', { n: d.skipped }] : null;
	return { fmt, pts, bad };
}
