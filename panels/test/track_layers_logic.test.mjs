// The map layers' readers (the port of test/track_layers_test.dart): GPX, KML, GeoJSON, NMEA and our CSV (positive and
// damaged input), the even thinning under the point cap, the format by name or first bytes, bounded on hostile files,
// and a picked file's answer.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import * as L from '../track-layers-logic.js';

const enc = new TextEncoder();
function rd(text, f, { size = 7, cap = L.LAYER_POINTS_MAX } = {}) {
	const b = enc.encode(text);
	const r = L.layerReader(f, cap);
	for (let i = 0; i < b.length; i += size)
		L.layerFeed(r, b.subarray(i, Math.min(i + size, b.length)));
	return L.layerEnd(r);
}
const f9 = (v) => v.toFixed(9);
const lens = (d) => d.lines.map((l) => l.length / 2);

function javaGpx(segs) {
	let b = '<?xml version="1.0" encoding="UTF-8"?>\n<gpx version="1.1" creator="Bluetooth GNSS" '
		+ 'xmlns="http://www.topografix.com/GPX/1/1" xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v2">\n'
		+ '<metadata><name>t &amp; u</name></metadata>\n<trk>\n<name>t</name>\n';
	let k = 0;
	for (const n of segs) {
		b += '<trkseg>\n';
		for (let i = 0; i < n; i++, k++)
			b += `<trkpt lat="${f9(13.7 + k * 1e-5)}" lon="${f9(100.5 + k * 1e-5)}"><ele>5.000</ele>`
				+ `<time>2026-12-08T00:00:0${k % 10}.000Z</time><extensions><gpxtpx:TrackPointExtension><gpxtpx:speed>1.5`
				+ '</gpxtpx:speed></gpxtpx:TrackPointExtension></extensions></trkpt>\n';
		b += '</trkseg>\n';
	}
	return b + '</trk>\n</gpx>\n';
}

function javaGeojson(segs) {
	let b = '{"type":"FeatureCollection","name":"t \\"q\\" [x]","features":[\n';
	let k = 0;
	segs.forEach((n, s) => {
		b += `${s === 0 ? '' : ','}{"type":"Feature","properties":{"segment":${s + 1},"start":"2026-12-08T00:00:00.000Z"},"geometry":{"coordinates":[\n`;
		for (let i = 0; i < n; i++, k++)
			b += `${i === 0 ? '' : ','}[${f9(100.5 + k * 1e-5)},${f9(13.7 + k * 1e-5)},-1.250]\n`;
		b += `],"type":"${n >= 2 ? 'LineString' : 'MultiPoint'}"}}\n`;
	});
	return b + ']}\n';
}

function javaKml(segs) {
	let b = '<?xml version="1.0" encoding="UTF-8"?>\n<kml xmlns="http://www.opengis.net/kml/2.2">\n<Document>\n'
		+ '<name>t</name>\n<Style id="track"><LineStyle><color>ff0000ff</color><width>3</width></LineStyle></Style>\n';
	let k = 0;
	segs.forEach((n, s) => {
		b += `<Placemark>\n<name>Segment ${s + 1}</name>\n<TimeSpan><begin>2026-12-08T00:00:00.000Z</begin></TimeSpan>\n`
			+ '<styleUrl>#track</styleUrl>\n<LineString>\n<tessellate>1</tessellate>\n<coordinates>\n';
		for (let i = 0; i < n; i++, k++)
			b += `${f9(100.5 + k * 1e-5)},${f9(13.7 + k * 1e-5)}${k % 2 === 0 ? ',5.000' : ''}\n`;
		b += '</coordinates>\n</LineString>\n</Placemark>\n';
	});
	return b + '</Document>\n</kml>\n';
}

const nmea = (body) => {
	let x = 0;
	for (const c of body)
		x ^= c.charCodeAt(0);
	return `$${body}*${x.toString(16).toUpperCase().padStart(2, '0')}`;
};
const gga = (s, { q = 1, lat = '1342.0000', lon = '10030.0000' } = {}) => nmea(`GPGGA,0000${String(s).padStart(2, '0')}.00,${lat},N,${lon},E,${q},08,0.9,5.0,M,-30.0,M,,`);
const rmc = (s, st = 'A') => nmea(`GNRMC,0000${String(s).padStart(2, '0')}.00,${st},1342.0000,N,10030.0000,E,0.0,0.0,081226,,,A`);

for (const [name, f, doc] of [['GPX', 'gpx', javaGpx], ['GeoJSON', 'geojson', javaGeojson], ['KML', 'kml', javaKml]]) {
	test(`${name}: one line per segment, every point, nothing damaged`, () => {
		for (const size of [1, 3, 64, 1 << 20]) {
			const d = rd(doc([3, 1, 2]), f, { size });
			assert.deepEqual(lens(d), [3, 1, 2], 'chunk ' + size);
			assert.equal(d.points, 6);
			assert.equal(d.skipped, 0);
			assert.equal(d.thinned, false);
			assert.ok(Math.abs(d.lines[0][0] - 13.7) < 1e-9);
			assert.ok(Math.abs(d.lines[0][1] - 100.5) < 1e-9);
			assert.ok(Math.abs(d.lines[2][2] - (13.7 + 5e-5)) < 1e-9);
		}
	});
	test(`${name}: cut at every byte, never a throw, never a point that was not written`, () => {
		const whole = doc([2, 2]);
		let last = 0;
		for (let cut = 0; cut <= whole.length; cut++) {
			const d = rd(whole.slice(0, cut), f, { size: 5 });
			assert.ok(d.points <= 4);
			assert.ok(d.points >= last - 1, 'cut ' + cut);
			last = d.points;
			for (const l of d.lines)
				for (let i = 0; i < l.length; i += 2) {
					assert.ok(l[i] >= 13.69 && l[i] <= 13.71, 'cut ' + cut);
					assert.ok(l[i + 1] >= 100.49 && l[i + 1] <= 100.51, 'cut ' + cut);
				}
		}
		assert.equal(last, 4);
	});
	test(`${name}: the format from the name and from the first bytes`, () => {
		assert.equal(L.layerFormatOf(`x_track.${name.toLowerCase()}`, []), f);
		assert.equal(L.layerFormatOf('noname', enc.encode(doc([1]))), f);
	});
}

test('GPX from other apps: prefixes, routes, waypoints, self-closing points, comments', () => {
	const g = `<?xml version="1.0"?><!-- made > by hand --><g:gpx xmlns:g="http://www.topografix.com/GPX/1/0">
<g:wpt lat='13.1' lon='100.1'><g:name>a &lt; b</g:name></g:wpt>
<g:rte><g:rtept lat="13.2" lon="100.2"/><g:rtept lat="13.3" lon="100.3"/></g:rte>
<g:trk><g:trkseg><g:trkpt lon="100.4" lat="13.4"></g:trkpt><g:trkpt lat="x" lon="100"></g:trkpt><g:trkpt lat="91" lon="0"/>
<g:trkpt lat="13.5" lon="100.5"/></g:trkseg></g:trk></g:gpx>`;
	const d = rd(g, 'gpx');
	assert.deepEqual(lens(d), [1, 2, 2]);
	assert.equal(d.skipped, 2);
	assert.equal(d.lines[2][2], 13.5);
});

test('KML from other apps: gx:Track, MultiGeometry, a polygon, a tuple with too many values', () => {
	const k = `<kml xmlns:gx="http://www.google.com/kml/ext/2.2"><Document>
<Placemark><gx:Track><when>2026</when><gx:coord>100.1 13.1 5</gx:coord><gx:coord>100.2 13.2 5</gx:coord></gx:Track></Placemark>
<Placemark><MultiGeometry><LineString><coordinates>100.3,13.3 100.4,13.4,1,9</coordinates></LineString>
<Point><coordinates>100.6,13.6</coordinates></Point></MultiGeometry></Placemark>
<Placemark><Polygon><outerBoundaryIs><LinearRing><coordinates>
 1,1 2,1 2,2 1,1 </coordinates></LinearRing></outerBoundaryIs></Polygon></Placemark></Document></kml>`;
	const d = rd(k, 'kml', { size: 3 });
	assert.deepEqual(lens(d), [2, 1, 1, 4]);
	assert.equal(d.skipped, 1);
	assert.equal(d.lines[0][1], 100.1);
});

test('GeoJSON from other apps: Point, MultiLineString, Polygon, escapes, nulls', () => {
	const j = `{"type":"FeatureCollection","features":[
 {"type":"Feature","properties":{"n":"a \\" [1,2] \\u005b","coordinates":null,"b":true},"geometry":{"type":"Point","coordinates":[100.1,13.1]}},
 {"type":"Feature","properties":null,"geometry":{"type":"MultiLineString","coordinates":[[[100.2,13.2],[100.3,13.3]],[[100.4,13.4],[100.5,13.5,1e1]]]}},
 {"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[1,1],[2,1],[2,2],[1,1]]]}},
 {"type":"Feature","geometry":{"type":"MultiPoint","coordinates":[[3,3],[4,4]]}},
 {"type":"Feature","geometry":{"type":"LineString","coordinates":[[5,5],[6],[7,7,7,7,7],[8,"x"]]}}
]}`;
	const d = rd(j, 'geojson', { size: 4 });
	assert.deepEqual(lens(d), [1, 2, 2, 4, 1, 1, 1]);
	assert.equal(d.skipped, 3);
	assert.deepEqual(lens(rd('{"type":"LineString","coordinates":[[1,2],[3,4]]}', 'geojson')), [2]);
});

test('NMEA: one position per epoch, no-fix skipped, markers split lines, bad checksums counted', () => {
	const lines = [
		gga(1), rmc(1), gga(2, { q: 0 }), rmc(2, 'V'), gga(3), nmea('GPGSV,1,1,00'), '# Bluetooth GNSS: link lost 2026-12-08T00:00:04Z',
		rmc(5), `${gga(6).slice(0, 20)}XX*00`, gga(7, { lat: '13x2.0' }), gga(8), 'junk line', rmc(9).slice(0, 30),
	];
	const d = rd(lines.join('\r\n'), 'nmea', { size: 5 });
	assert.deepEqual(lens(d), [2, 2]);
	assert.equal(d.skipped, 3);
	assert.ok(Math.abs(d.lines[0][0] - 13.7) < 1e-9);
	assert.ok(Math.abs(d.lines[0][1] - 100.5) < 1e-9);
});

test('our CSV: segments are lines, damaged rows counted', () => {
	const h = 'time,lat,lon,alt,gnss_time,hdop,vdop,accuracy,vaccuracy,n_sats,speed_m_s,bearing,segment';
	const rows = [h,
		'2026-12-08 00:00:00.000,13.1,100.1,5,2026-12-08T00:00:00.000Z,,,,,,,,1',
		'2026-12-08 00:00:01.000,13.2,100.2,5,2026-12-08T00:00:01.000Z,,,,,,,,1',
		'garbage',
		'2026-12-08 00:00:02.000,13.3,100.3,5,2026-12-08T00:00:02.000Z,,,,,,,,2'];
	const d = rd(rows.join('\n'), 'csv');
	assert.deepEqual(lens(d), [2, 1]);
	assert.equal(d.skipped, 1);
	assert.equal(L.layerFormatOf('noname', enc.encode(rows.join('\n'))), 'csv');
});

test('not a track: a zip (KMZ), a picture, text', () => {
	assert.equal(L.layerFormatOf('a.kmz', [0x50, 0x4B, 3, 4]), null);
	assert.equal(L.layerFormatOf('a', [0x89, 0x50, 0x4E, 0x47]), null);
	assert.equal(L.layerFormatOf('notes.txt', enc.encode('hello')), null);
	assert.equal(L.layerFormatOf('a.json', []), 'geojson');
});

test('the point cap thins evenly over the whole file', () => {
	const n = 100003, cap = 1000;
	const a = L.layerAcc(cap);
	for (let i = 0; i < n; i++) {
		if (i === 50000)
			L.accBreak(a);
		L.accPoint(a, i / n, 0);
	}
	const d = L.accResult(a);
	assert.equal(d.points, n);
	assert.ok(d.kept >= cap / 2 && d.kept <= cap);
	assert.equal(d.thinned, true);
	assert.equal(d.lines.length, 2);
	const all = d.lines.flatMap((l) => Array.from(l).filter((_, i) => i % 2 === 0));
	const steps = new Set(all.slice(1).map((v, i) => Math.round((v - all[i]) * n)));
	assert.equal(steps.size, 1);
	assert.equal(all[0], 0);
	assert.ok(all[all.length - 1] > (n - [...steps][0]) / n - 1e-9);
	const b = L.layerAcc(cap);
	for (let i = 0; i < cap; i++)
		L.accPoint(b, 0, i / 10);
	assert.equal(L.accResult(b).kept, cap);
	assert.deepEqual(L.layerBounds(d), [0, 0, all[all.length - 1], 0]);
	assert.equal(L.layerBounds(L.accResult(L.layerAcc())), null);
});

test('hostile files stay bounded: a 2 MB tag, a 2 MB line, a 2 MB number, deep nesting', () => {
	const big = 'a'.repeat(2 << 20);
	const g = rd(`<gpx><trkpt lat="1" lon="1" x="${big}"/><trkpt lat="2" lon="2"/></gpx>`, 'gpx', { size: 65536 });
	assert.deepEqual(lens(g), [1]);
	assert.equal(g.skipped, 1);
	const k = rd(`<kml><coordinates>1,1 ${'9'.repeat(2 << 20)},1 2,2</coordinates></kml>`, 'kml', { size: 65536 });
	assert.deepEqual(lens(k), [2]);
	assert.equal(k.skipped, 1);
	const n = rd(`${big}\n${gga(1)}\n`, 'nmea', { size: 65536 });
	assert.deepEqual(lens(n), [1]);
	assert.equal(n.skipped, 1);
	const j = rd(`{"coordinates":[[1,1],[${'9'.repeat(2 << 20)},1]],"x":${'['.repeat(100000)}${']'.repeat(100000)}}`, 'geojson', { size: 65536 });
	assert.deepEqual(lens(j), [1]);
	assert.equal(j.skipped, 2);
	const t = rd('{"coordinates":[[1,1],[2,2]', 'geojson');
	assert.deepEqual(lens(t), [2]);
	assert.equal(t.skipped, 1);
});

test('a picked file: its name in track_layers, refusals by kind', () => {
	assert.equal(L.pickedRefusal(null), null);
	assert.equal(L.pickedRefusal({ error: 'too_big' }), 'The file is larger than 200 MB.');
	assert.equal(L.pickedRefusal({ error: 'unreadable' }), 'Could not read the file.');
	assert.equal(L.pickedRefusal({ path: '/data/x/cache/track_layers/1734_a.gpx', name: 'a.gpx' }), null);
	assert.equal(L.pickedName({ path: '/data/x/cache/track_layers/1734_a.gpx' }), '1734_a.gpx');
	assert.equal(L.pickedName({ path: '/data/x/cache/track_layers/1734_北の畑.gpx' }), '1734_北の畑.gpx');
	assert.equal(L.pickedName({ path: '/x/a\nb' }), null);
	assert.equal(L.pickedRefusal({ path: '/x/..' }), 'Could not read the file.');
	const info = L.layerInfo({ points: 10, kept: 5, skipped: 2, thinned: true }, 'gpx', false);
	assert.equal(info.fmt, 'GPX, ');
	assert.equal(info.pts[0], '{points} points, {kept} shown (thinned evenly)');
	assert.equal(L.layerInfo({ points: 3, kept: 3, skipped: 0, thinned: false }, 'gpx', true).fmt, '');
});
