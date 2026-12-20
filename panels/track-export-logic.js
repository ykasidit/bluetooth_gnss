// Recorded tracks (batray_merge phase 4; the port of lib/track_export.dart): the location CSV the service writes,
// read row by row, and written out as GPX 1.1, GPX 1.0 or KML 2.2. Streamed: a line is at most CSV_LINE_MAX bytes and
// the writer's text is taken out piece by piece (writerTake), so memory does not grow with the file. A torn or damaged
// row is skipped and counted, a value the receiver did not send (NaN, empty) is left out, never written as 0.
// Pure: bytes in, text out; the page reads and writes the files.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

/** A CSV line longer than this is damaged (a row is about 150 bytes). */
export const CSV_LINE_MAX = 1024;

/** The CSV header the service writes (bluetooth_gnss_service.CSV_HEADER); files before Dec 2026 have no segment. */
export const CSV_COLUMNS = ['time', 'lat', 'lon', 'alt', 'gnss_time', 'hdop', 'vdop', 'accuracy', 'vaccuracy', 'n_sats', 'speed_m_s', 'bearing', 'segment'];

const own = (o, k) => Object.prototype.hasOwnProperty.call(o, k);

/** Column positions from a header line; null when it lacks lat, lon or gnss_time. @param {string} line */
export function csvHeader(line) {
	const cols = line.trim().split(',');
	/** @type {Record<string, number>} */
	const m = {};
	cols.forEach((c, i) => {
		m[c.trim()] = i;
	});
	if (!own(m, 'lat') || !own(m, 'lon') || !own(m, 'gnss_time'))
		return null;
	m._n = cols.length;
	return m;
}

const UTC = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2}):(\d{2})(?:\.(\d{1,9}))?Z$/;

/** Dart's double.tryParse for a CSV field: a decimal or exponent number, "NaN", "Infinity"; anything else null. */
function dartDouble(s) {
	const t = s.trim();
	if (t === '')
		return null;
	if (/^[+-]?(NaN|Infinity)$/.test(t))
		return t.endsWith('NaN') ? NaN : (t.startsWith('-') ? -Infinity : Infinity);
	if (!/^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(t))
		return null;
	return Number(t);
}

const num = (c, h, k) => {
	if (!own(h, k))
		return null;
	const v = dartDouble(c[h[k]]);
	return v === null || !Number.isFinite(v) ? null : v;
};

/** The UTC time of "2026-12-08T00:52:05.123Z" in ms (digits past the millisecond cut, as Dart prints them), else
 *  null. @param {string} t */
export function utcMs(t) {
	const m = UTC.exec(t);
	if (!m)
		return null;
	const ms = m[7] ? Number((m[7] + '00').slice(0, 3)) : 0;
	const d = new Date(0);
	d.setUTCFullYear(Number(m[1]), Number(m[2]) - 1, Number(m[3])); // a year below 100 stays itself (Date.UTC adds 1900)
	d.setUTCHours(Number(m[4]), Number(m[5]), Number(m[6]), ms);
	const v = d.getTime();
	return Number.isFinite(v) ? v : null;
}

/** @typedef {{ time: number, lat: number, lon: number, alt: number|null, hdop: number|null, vdop: number|null,
 *  accH: number|null, accV: number|null, speed: number|null, course: number|null, sats: number|null, segment: number }} TrackPoint */

/** One row, or null when it is damaged (wrong field count, no time, position out of range).
 *  @param {string} line @param {Record<string, number>} h @returns {TrackPoint|null} */
export function csvRow(line, h) {
	const c = line.trim().split(',');
	if (c.length !== h._n)
		return null;
	const time = utcMs(c[h.gnss_time].trim());
	const lat = num(c, h, 'lat'), lon = num(c, h, 'lon');
	if (time === null || lat === null || lon === null || Math.abs(lat) > 90 || Math.abs(lon) > 180)
		return null;
	let seg = 1;
	if (own(h, 'segment')) {
		const t = c[h.segment].trim();
		const s = /^[+-]?\d+$/.test(t) ? Number(t) : null;
		if (s === null || s < 1)
			return null;
		seg = s;
	}
	const pos = (v) => (v !== null && v > 0 ? v : null);
	const speed = num(c, h, 'speed_m_s');
	const course = num(c, h, 'bearing');
	const sats = num(c, h, 'n_sats');
	return {
		time, lat, lon,
		alt: num(c, h, 'alt'),
		hdop: pos(num(c, h, 'hdop')),
		vdop: pos(num(c, h, 'vdop')),
		accH: pos(num(c, h, 'accuracy')),
		accV: pos(num(c, h, 'vaccuracy')),
		speed: speed !== null && speed >= 0 ? speed : null,
		course: course !== null && course >= 0 && course <= 360 ? course % 360 : null,
		sats: sats !== null && sats >= 1 && sats === Math.round(sats) ? sats : null, // 0 = none counted
		segment: seg,
	};
}

/** What a read found. */
export const trackStats = () => ({ points: 0, skipped: 0, segments: 0 });

/** The reader of one location CSV (readTrackPoints): feed it the file's bytes in any chunking. */
export function csvReader() {
	return { header: null, noHeader: false, parts: [], len: 0, overlong: false };
}

/** latin1 text of bytes (a CSV line, an NMEA line: ASCII in practice). @param {Uint8Array} b */
export function latin1(b) {
	let s = '';
	for (let i = 0; i < b.length; i += 8192)
		s += String.fromCharCode.apply(null, Array.from(b.subarray(i, Math.min(i + 8192, b.length))));
	return s;
}

function takeLine(r) {
	const b = new Uint8Array(r.len);
	let o = 0;
	for (const p of r.parts) {
		b.set(p, o);
		o += p.length;
	}
	r.parts = [];
	r.len = 0;
	return latin1(b);
}

function takeRow(r, st, s) {
	if (s.trim() === '')
		return null;
	if (r.header === null && !r.noHeader) {
		r.header = csvHeader(s);
		if (r.header === null) {
			r.noHeader = true; // not a location CSV: every row is damaged
			st.skipped++;
		}
		return null;
	}
	const p = r.noHeader ? null : csvRow(s, r.header);
	if (p === null)
		st.skipped++;
	return p;
}

/** The points a chunk completes, in file order; damaged rows (an over-long line, a file without the header) are
 *  counted in st. @param {ReturnType<typeof csvReader>} r @param {ReturnType<typeof trackStats>} st
 *  @param {Uint8Array} chunk @returns {TrackPoint[]} */
export function csvFeed(r, st, chunk) {
	const out = [];
	let start = 0;
	for (let i = 0; i < chunk.length; i++) {
		if (chunk[i] !== 10)
			continue;
		if (!r.overlong && r.len + i - start <= CSV_LINE_MAX) {
			r.parts.push(chunk.slice(start, i));
			r.len += i - start;
			const p = takeRow(r, st, takeLine(r));
			if (p)
				out.push(p);
		} else {
			r.parts = [];
			r.len = 0;
			st.skipped++;
		}
		r.overlong = false;
		start = i + 1;
	}
	if (start < chunk.length && !r.overlong) {
		if (r.len + chunk.length - start > CSV_LINE_MAX) {
			r.overlong = true;
			r.parts = [];
			r.len = 0;
		} else {
			r.parts.push(chunk.slice(start));
			r.len += chunk.length - start;
		}
	}
	return out;
}

/** The end of the file: a last line without its newline is read (written, or torn by a kill mid-write).
 *  @returns {TrackPoint[]} */
export function csvEnd(r, st) {
	if (r.overlong) {
		st.skipped++;
		r.overlong = false;
		return [];
	}
	if (r.len === 0)
		return [];
	const p = takeRow(r, st, takeLine(r));
	return p ? [p] : [];
}

export const GPX11 = 'gpx11', GPX10 = 'gpx10', KML = 'kml', CSV = 'csv';
/** The formats offered when sharing positions, in the Dart order (TrackFormat.values). */
export const TRACK_FORMATS = [GPX11, GPX10, KML, CSV];

export function trackFormatLabel(f) {
	return f === GPX11 ? 'GPX 1.1' : f === GPX10 ? 'GPX 1.0' : f === KML ? 'KML' : 'CSV (as recorded)';
}
export function trackFormatExt(f) {
	return f === GPX11 || f === GPX10 ? 'gpx' : f === KML ? 'kml' : 'csv';
}
export function trackFormatMime(f) {
	return f === GPX11 || f === GPX10 ? 'application/gpx+xml' : f === KML ? 'application/vnd.google-earth.kml+xml' : 'text/csv';
}

/** @param {string} s */
export function xmlEscape(s) {
	return s.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;').replace(/'/g, '&apos;')
		// eslint-disable-next-line no-control-regex -- the characters XML 1.0 does not allow at all
		.replace(/[\x00-\x08\x0B\x0C\x0E-\x1F]/g, '');
}

/** A fixed-point decimal (xsd:decimal has no exponent: 1e-7 is not allowed), trailing zeros cut.
 *  @param {number} v @param {number} places */
export function dec(v, places) {
	let s = v.toFixed(places);
	if (s.includes('.')) {
		s = s.replace(/0+$/, '');
		if (s.endsWith('.'))
			s = s.slice(0, -1);
	}
	return s === '-0' ? '0' : s;
}

const two = (v) => String(v).padStart(2, '0');

/** ISO 8601 UTC with milliseconds: 2026-12-08T00:52:05.123Z @param {number} ms */
export function isoUtc(ms) {
	const u = new Date(ms);
	return `${String(u.getUTCFullYear()).padStart(4, '0')}-${two(u.getUTCMonth() + 1)}-${two(u.getUTCDate())}T${two(u.getUTCHours())}:${two(u.getUTCMinutes())}:${two(u.getUTCSeconds())}`
		+ `.${String(u.getUTCMilliseconds()).padStart(3, '0')}Z`;
}

const CREATOR = 'Bluetooth GNSS';
const BGNSS_NS = 'https://github.com/ykasidit/bluetooth_gnss';

/** One document from several tracks (one per recorded file), point by point: writerBegin once, then per track
 *  writerStartTrack, writerPoint, writerEndTrack; then writerEnd. writerTake gives the text so far.
 *  @param {string} format @param {{ speed?: boolean, accuracy?: boolean }} [opts] */
export function trackWriter(format, opts = {}) {
	return { format, speed: opts.speed !== false, accuracy: opts.accuracy !== false, out: [], size: 0, seg: -1, segOpen: false, runN: 0, first: '', runAlt: null };
}

function put(w, s) {
	w.out.push(s);
	w.size += s.length;
}

/** The text written since the last take. */
export function writerTake(w) {
	const s = w.out.join('');
	w.out = [];
	w.size = 0;
	return s;
}

export function writerBegin(w, name) {
	put(w, '<?xml version="1.0" encoding="UTF-8"?>\n');
	const n = xmlEscape(name);
	if (w.format === GPX11)
		put(w, `<gpx version="1.1" creator="${CREATOR}" xmlns="http://www.topografix.com/GPX/1/1"`
			+ ' xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"'
			+ ` xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v2" xmlns:bgnss="${BGNSS_NS}"`
			+ ' xsi:schemaLocation="http://www.topografix.com/GPX/1/1 http://www.topografix.com/GPX/1/1/gpx.xsd'
			+ ' http://www.garmin.com/xmlschemas/TrackPointExtension/v2 https://www8.garmin.com/xmlschemas/TrackPointExtensionv2.xsd">\n'
			+ `<metadata><name>${n}</name></metadata>\n`);
	else if (w.format === GPX10)
		put(w, `<gpx version="1.0" creator="${CREATOR}" xmlns="http://www.topografix.com/GPX/1/0"`
			+ ' xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"'
			+ ' xsi:schemaLocation="http://www.topografix.com/GPX/1/0 http://www.topografix.com/GPX/1/0/gpx.xsd">\n'
			+ `<name>${n}</name>\n`);
	else if (w.format === KML)
		put(w, `<kml xmlns="http://www.opengis.net/kml/2.2">\n<Document>\n<name>${n}</name>\n`
			+ '<Style id="track"><LineStyle><color>ff0000ff</color><width>3</width></LineStyle></Style>\n');
	else
		throw new Error('CSV is shared as recorded');
}

export function writerStartTrack(w, name) {
	const n = xmlEscape(name);
	w.seg = -1;
	if (w.format === KML)
		put(w, `<Placemark>\n<name>${n}</name>\n<styleUrl>#track</styleUrl>\n<MultiGeometry>\n`);
	else
		put(w, `<trk>\n<name>${n}</name>\n`);
}

function endRun(w) {
	if (w.runN === 1)
		put(w, `<Point><altitudeMode>${w.runAlt === true ? 'absolute' : 'clampToGround'}</altitudeMode><coordinates>${w.first}</coordinates></Point>\n`);
	else if (w.runN > 1)
		put(w, '</coordinates></LineString>\n');
	w.runN = 0;
	w.runAlt = null;
}

function kmlPoint(w, p) {
	const withAlt = p.alt !== null;
	if (p.segment !== w.seg || withAlt !== w.runAlt) {
		endRun(w);
		w.seg = p.segment;
		w.runAlt = withAlt;
	}
	const c = withAlt ? `${dec(p.lon, 9)},${dec(p.lat, 9)},${dec(p.alt, 3)}` : `${dec(p.lon, 9)},${dec(p.lat, 9)}`;
	if (w.runN === 0)
		w.first = c;
	else {
		if (w.runN === 1)
			put(w, `<LineString><altitudeMode>${withAlt ? 'absolute' : 'clampToGround'}</altitudeMode><coordinates>\n${w.first}\n`);
		put(w, `${c}\n`);
	}
	w.runN++;
}

/** @param {TrackPoint} p */
export function writerPoint(w, p) {
	if (w.format === KML) {
		kmlPoint(w, p);
		return;
	}
	if (p.segment !== w.seg) {
		if (w.segOpen)
			put(w, '</trkseg>\n');
		put(w, '<trkseg>\n');
		w.segOpen = true;
		w.seg = p.segment;
	}
	let b = `<trkpt lat="${dec(p.lat, 9)}" lon="${dec(p.lon, 9)}">`;
	if (p.alt !== null)
		b += `<ele>${dec(p.alt, 3)}</ele>`;
	b += `<time>${isoUtc(p.time)}</time>`;
	if (w.format === GPX10 && w.speed) {
		if (p.course !== null)
			b += `<course>${dec(p.course, 2)}</course>`;
		if (p.speed !== null)
			b += `<speed>${dec(p.speed, 3)}</speed>`;
	}
	if (w.accuracy) {
		if (p.sats !== null)
			b += `<sat>${p.sats}</sat>`;
		if (p.hdop !== null)
			b += `<hdop>${dec(p.hdop, 2)}</hdop>`;
		if (p.vdop !== null)
			b += `<vdop>${dec(p.vdop, 2)}</vdop>`;
	}
	if (w.format === GPX11) {
		const tpx = w.speed && (p.speed !== null || p.course !== null);
		const acc = w.accuracy && (p.accH !== null || p.accV !== null);
		if (tpx || acc) {
			b += '<extensions>';
			if (tpx) {
				b += '<gpxtpx:TrackPointExtension>';
				if (p.speed !== null)
					b += `<gpxtpx:speed>${dec(p.speed, 3)}</gpxtpx:speed>`;
				if (p.course !== null)
					b += `<gpxtpx:course>${dec(p.course, 2)}</gpxtpx:course>`;
				b += '</gpxtpx:TrackPointExtension>';
			}
			if (acc) {
				if (p.accH !== null)
					b += `<bgnss:hacc>${dec(p.accH, 3)}</bgnss:hacc>`;
				if (p.accV !== null)
					b += `<bgnss:vacc>${dec(p.accV, 3)}</bgnss:vacc>`;
			}
			b += '</extensions>';
		}
	}
	put(w, b + '</trkpt>\n');
}

export function writerEndTrack(w) {
	if (w.format === KML) {
		endRun(w);
		put(w, '</MultiGeometry>\n</Placemark>\n');
	} else {
		if (w.segOpen)
			put(w, '</trkseg>\n');
		w.segOpen = false;
		put(w, '</trk>\n');
	}
	w.seg = -1;
}

export function writerEnd(w) {
	put(w, w.format === KML ? '</Document>\n</kml>\n' : '</gpx>\n');
}

/** One whole export step: the points of a chunk into the writer, counted (exportTrack's loop). Returns the points.
 *  @param {{ w: any, st: any, r: any, last: number }} job @param {TrackPoint[]} pts */
export function exportPoints(job, pts) {
	for (const p of pts) {
		writerPoint(job.w, p);
		job.st.points++;
		if (p.segment !== job.last) {
			job.last = p.segment;
			job.st.segments++;
		}
	}
	return pts.length;
}
