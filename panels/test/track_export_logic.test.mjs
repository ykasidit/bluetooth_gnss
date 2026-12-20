// The location CSV reader and the GPX / KML writers (the port of test/track_log_test.dart's pure groups): damaged rows
// skipped and counted, unknown values left out, well-formed output, any chunking, bounded memory on a big file.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as T from '../track-export-logic.js';

export const HEADER = 'time,lat,lon,alt,gnss_time,hdop,vdop,accuracy,vaccuracy,n_sats,speed_m_s,bearing,segment';
const T0 = Date.UTC(2026, 11, 8, 0, 52, 5);

// as bluetooth_gnss_service.csv_line writes it
export function row(i, { seg = 1, alt = '545.4', speed = '2.5', course = '84.4', lat = 48.1173 } = {}) {
	const g = T.isoUtc(T0 + 100 * i);
	return `${g.slice(0, 10)} ${g.slice(11, 23)},${lat + i * 1e-6},11.5166667,${alt},${g},0.9,1.2,3.0,5.0,8,${speed},${course},${seg}`;
}

const enc = new TextEncoder();
function read(text, chunk = 7) {
	const b = enc.encode(text);
	const r = T.csvReader(), st = T.trackStats(), pts = [];
	for (let i = 0; i < b.length; i += chunk)
		pts.push(...T.csvFeed(r, st, b.subarray(i, Math.min(i + chunk, b.length))));
	pts.push(...T.csvEnd(r, st));
	return [pts, st];
}

function write(f, pts, { o = {}, name = 't' } = {}) {
	const w = T.trackWriter(f, o);
	T.writerBegin(w, name);
	T.writerStartTrack(w, name);
	for (const p of pts)
		T.writerPoint(w, p);
	T.writerEndTrack(w);
	T.writerEnd(w);
	return T.writerTake(w);
}

/** Well-formed XML (tags balanced and nested, attributes quoted, no raw & or <); returns the element names. */
export function wellFormed(xml) {
	assert.ok(xml.startsWith('<?xml version="1.0" encoding="UTF-8"?>\n'));
	const body = xml.slice(xml.indexOf('?>') + 2);
	const stack = [], names = [];
	const tag = /<(\/?)([A-Za-z][\w:.-]*)((?:\s+[\w:.-]+="[^"<&]*")*)\s*(\/?)>/g;
	let pos = 0;
	for (const m of body.matchAll(tag)) {
		const text = body.slice(pos, m.index);
		assert.ok(!text.includes('<'), 'stray < before ' + m[0]);
		assert.ok(!/&(?!(amp|lt|gt|quot|apos);)/.test(text), 'raw & in ' + text);
		pos = m.index + m[0].length;
		if (m[1] === '/')
			assert.equal(stack.pop(), m[2], 'misnested at ' + m[0]);
		else {
			names.push(m[2]);
			if (m[4] !== '/')
				stack.push(m[2]);
		}
	}
	assert.equal(body.slice(pos).trim(), '');
	assert.deepEqual(stack, []);
	return names;
}

const h = T.csvHeader(HEADER);

test('CSV rows: a good row and its values', () => {
	const p = T.csvRow(row(0), h);
	assert.equal(p.time, T0);
	assert.equal(p.lat, 48.1173);
	assert.equal(p.alt, 545.4);
	assert.equal(p.sats, 8);
	assert.equal(p.speed, 2.5);
	assert.equal(p.course, 84.4);
	assert.equal(p.accH, 3.0);
	assert.equal(p.segment, 1);
});

test('CSV rows: unknown values stay unknown, never 0', () => {
	const p = T.csvRow(row(0, { alt: 'NaN', speed: 'NaN', course: 'NaN' }), h);
	assert.equal(p.alt, null);
	assert.equal(p.speed, null);
	assert.equal(p.course, null);
	const z = T.csvRow(row(0).replace(',0.9,1.2,3.0,5.0,8,', ',NaN,0.0,NaN,Infinity,0,'), h);
	assert.deepEqual([z.hdop, z.vdop, z.accH, z.accV, z.sats], [null, null, null, null, null]);
	assert.equal(T.csvRow(row(0, { course: '360.0' }), h).course, 0);
	assert.equal(T.csvRow(row(0, { course: '361' }), h).course, null);
	assert.equal(T.csvRow(row(0, { speed: '-1' }), h).speed, null);
});

test('CSV rows: damaged rows are refused', () => {
	const good = row(3);
	for (const bad of [
		good.slice(0, good.length - 10), `${good},1`, good.replace('2026-12-08T', '2026-12-08 '), good.replace(/\.\d{3}Z/, '.123'),
		good.replace('48.1173', '91.0'), good.replace('11.5166667', '-180.5'), good.replace('48.1173', 'abc'),
		good.replace(/,1$/, ',0'), good.replace(/,1$/, ',x'), '', ',,,,,,,,,,,,',
	])
		assert.equal(T.csvRow(bad, h), null, bad);
});

test('CSV rows: a file from before the segment column', () => {
	const old = T.csvHeader(HEADER.replace(',segment', ''));
	assert.equal(T.csvRow(row(0).replace(/,1$/, ''), old).segment, 1);
	assert.equal(T.csvHeader('a,b,c'), null);
});

test('reading: any chunking, torn last line skipped, a last line without newline kept', () => {
	const text = `${HEADER}\n${row(0)}\n${row(1)}\ngarbage\n${row(2, { seg: 2 })}\n${row(3, { seg: 2 }).slice(0, 30)}`;
	for (const c of [1, 2, 7, 64, 100000]) {
		const [pts, st] = read(text, c);
		assert.deepEqual(pts.map((p) => p.segment), [1, 1, 2], `chunk ${c}`);
		assert.equal(st.skipped, 2, `chunk ${c}`);
	}
	const [pts, st] = read(`${HEADER}\n${row(0)}`);
	assert.equal(pts.length, 1);
	assert.equal(st.skipped, 0);
});

test('reading: an over-long line is skipped whole, the next row read', () => {
	const long = 'x'.repeat(T.CSV_LINE_MAX * 3);
	for (const c of [5, 1000, 100000]) {
		const [pts, st] = read(`${HEADER}\n${long}\n${row(0)}\n${long}`, c);
		assert.equal(pts.length, 1, `chunk ${c}`);
		assert.equal(st.skipped, 2, `chunk ${c}`);
	}
});

test('reading: not a location CSV: nothing read, every line counted', () => {
	const [pts, st] = read('$GPRMC,123519,A,4807.038,N\nhello\n');
	assert.equal(pts.length, 0);
	assert.equal(st.skipped, 2);
	const [e, s2] = read('');
	assert.equal(e.length, 0);
	assert.equal(s2.skipped, 0);
});

const pts = [T.csvRow(row(0), h), T.csvRow(row(1, { alt: 'NaN', speed: 'NaN' }), h), T.csvRow(row(2, { seg: 2 }), h), T.csvRow(row(3, { seg: 2 }), h)];

test('GPX 1.1: segments, ele only when known, Garmin speed/course, escaped name', () => {
	const x = write(T.GPX11, pts, { name: 'a<b>&"c\'' });
	const names = wellFormed(x);
	assert.equal(names.filter((n) => n === 'trkseg').length, 2);
	assert.equal(names.filter((n) => n === 'trkpt').length, 4);
	assert.equal(names.filter((n) => n === 'ele').length, 3);
	assert.ok(x.includes('<name>a&lt;b&gt;&amp;&quot;c&apos;</name>'));
	assert.ok(x.includes('xmlns="http://www.topografix.com/GPX/1/1"'));
	assert.ok(x.includes('<trkpt lat="48.1173" lon="11.5166667"><ele>545.4</ele><time>2026-12-08T00:52:05.000Z</time><sat>8</sat>'
		+ '<hdop>0.9</hdop><vdop>1.2</vdop><extensions><gpxtpx:TrackPointExtension><gpxtpx:speed>2.5</gpxtpx:speed>'
		+ '<gpxtpx:course>84.4</gpxtpx:course></gpxtpx:TrackPointExtension><bgnss:hacc>3</bgnss:hacc><bgnss:vacc>5</bgnss:vacc>'
		+ '</extensions></trkpt>'));
	assert.ok(x.includes('<time>2026-12-08T00:52:05.100Z</time>'));
	assert.ok(!x.includes('NaN'));
	assert.ok(!x.includes('speed>0<'));
	const bare = write(T.GPX11, pts, { o: { speed: false, accuracy: false } });
	wellFormed(bare);
	assert.ok(!bare.includes('extensions'));
	assert.ok(!bare.includes('hdop'));
});

test('GPX 1.0: course and speed in the schema order', () => {
	const x = write(T.GPX10, pts);
	wellFormed(x);
	assert.ok(x.includes('version="1.0"'));
	assert.ok(x.includes('<ele>545.4</ele><time>2026-12-08T00:52:05.000Z</time><course>84.4</course><speed>2.5</speed><sat>8</sat>'));
	assert.ok(!x.includes('extensions'));
});

test('KML: a line per run, clampToGround without height, a single point as Point', () => {
	const x = write(T.KML, pts);
	const names = wellFormed(x);
	assert.equal(names.filter((n) => n === 'LineString').length, 1);
	assert.equal(names.filter((n) => n === 'Point').length, 2);
	assert.ok(x.includes('<altitudeMode>clampToGround</altitudeMode><coordinates>11.5166667,48.117301</coordinates>'));
	assert.ok(x.includes('11.5166667,48.117302,545.4\n11.5166667,48.117303,545.4\n</coordinates>'));
	assert.ok(!x.includes('NaN'));
});

test('no points: still a valid document; CSV is not written', () => {
	for (const f of [T.GPX11, T.GPX10, T.KML])
		wellFormed(write(f, []));
	assert.throws(() => T.writerBegin(T.trackWriter(T.CSV), 'x'));
});

test('numbers never in exponent form; ISO times with a 4-digit year', () => {
	assert.equal(T.dec(1e-7, 9), '0.0000001');
	assert.equal(T.dec(-0.0000000001, 9), '0');
	assert.equal(T.dec(12.5, 3), '12.5');
	assert.equal(T.dec(100.0, 3), '100');
	const d = new Date(0);
	d.setUTCFullYear(33, 0, 2);
	d.setUTCHours(3, 4, 5, 6);
	assert.equal(T.isoUtc(d.getTime()), '0033-01-02T03:04:05.006Z');
	assert.equal(T.utcMs('0033-01-02T03:04:05.006Z'), d.getTime());
	assert.equal(T.utcMs('2026-12-08T00:52:05.123456789Z'), T0 + 123);
	assert.equal(T.utcMs('2026-12-08T00:52:05'), null);
});

test('formats: labels, extensions and types as the Dart enum', () => {
	assert.deepEqual(T.TRACK_FORMATS.map(T.trackFormatLabel), ['GPX 1.1', 'GPX 1.0', 'KML', 'CSV (as recorded)']);
	assert.deepEqual(T.TRACK_FORMATS.map(T.trackFormatExt), ['gpx', 'gpx', 'kml', 'csv']);
	assert.equal(T.trackFormatMime(T.KML), 'application/vnd.google-earth.kml+xml');
});

test('several recordings, one track each; a big file streamed with bounded memory', () => {
	const w = T.trackWriter(T.GPX11);
	const job = { w, st: T.trackStats(), last: -1 };
	T.writerBegin(w, 'x');
	let out = 0;
	let maxHeld = 0;
	const files = [`${HEADER}\n${row(0)}\n${row(1)}\n`];
	const n = 300000;
	const parts = [HEADER + '\n'];
	for (let i = 0; i < n; i++)
		parts.push(row(i, { seg: 1 + Math.floor(i / 100000) }) + '\n');
	parts.push(row(n).slice(0, 20));
	files.push(parts.join(''));
	let tail = '';
	for (const text of files) {
		T.writerStartTrack(w, 'f');
		job.last = -1;
		const b = enc.encode(text);
		const r = T.csvReader();
		for (let i = 0; i < b.length; i += 1 << 20) {
			T.exportPoints(job, T.csvFeed(r, job.st, b.subarray(i, i + (1 << 20))));
			maxHeld = Math.max(maxHeld, w.size);
			const s = T.writerTake(w);
			out += s.length;
			tail = (tail + s).slice(-200);
		}
		T.exportPoints(job, T.csvEnd(r, job.st));
		T.writerEndTrack(w);
	}
	T.writerEnd(w);
	tail = (tail + T.writerTake(w)).slice(-200);
	assert.equal(job.st.points, n + 2);
	assert.equal(job.st.segments, 1 + 3);
	assert.equal(job.st.skipped, 1);
	assert.ok(maxHeld < 64 << 20, 'the writer held ' + maxHeld);
	assert.ok(out > files[1].length);
	assert.ok(tail.endsWith('</trkseg>\n</trk>\n</gpx>\n'));
});
