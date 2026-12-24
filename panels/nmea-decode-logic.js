// The fields of an NMEA sentence in words, for a tapped line of the Live data page. The meanings are the ones u-blox's
// receiver description gives (UBX-13003221 R28, 31.2). Pure; never throws on a short or damaged line.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

const QUALITY = ['No fix', 'Autonomous', 'DGNSS', 'PPS', 'RTK fixed', 'RTK float', 'Dead reckoning', 'Manual', 'Simulation'];
const SYSTEMS = { GP: 'GPS', GL: 'GLONASS', GA: 'Galileo', GB: 'BeiDou', BD: 'BeiDou', GQ: 'QZSS', QZ: 'QZSS', GI: 'NavIC', GN: 'Several systems' };
const SYS_ID = { 1: 'GPS', 2: 'GLONASS', 3: 'Galileo', 4: 'BeiDou', 5: 'QZSS', 6: 'NavIC' };

const time = (f) => (/^\d{6}(\.\d*)?$/.test(f) ? `${f.slice(0, 2)}:${f.slice(2, 4)}:${f.slice(4)}` : f);
const date = (f) => (/^\d{6}$/.test(f) ? `20${f.slice(4)}-${f.slice(2, 4)}-${f.slice(0, 2)}` : f);
/** ddmm.mmmm + hemisphere as degrees. */
function deg(f, h) {
	const m = /^(\d{1,3})(\d{2}(?:\.\d*)?)$/.exec(f);
	return m && h ? `${(Number(m[1]) + Number(m[2]) / 60).toFixed(7)}° ${h}` : '';
}
const unit = (f, u) => (f ? `${f} ${u}` : '');

const F = {
	time: ['Time (UTC)', (f) => time(f[0])], date: ['Date', (f) => date(f[0])],
	lat: ['Latitude', (f) => deg(f[0], f[1])], lon: ['Longitude', (f) => deg(f[0], f[1])],
};
/** id -> [title, [[first field, words, how it is shown], ...]] */
const TABLE = {
	GGA: ['Position, height and fix quality', [[1, ...F.time], [2, ...F.lat], [4, ...F.lon], [6, 'Fix quality', (f, t) => (f[0] ? `${f[0]} - ${t(QUALITY[Number(f[0])] ?? 'Unknown')}` : '')], [7, 'Satellites used'], [8, 'HDOP'],
		[9, 'Altitude above sea level', (f) => unit(f[0], 'm')], [11, 'Geoid separation', (f) => unit(f[0], 'm')], [13, 'Age of corrections', (f) => unit(f[0], 's')], [14, 'Base station']]],
	RMC: ['Position, speed, course and date', [[1, ...F.time], [2, 'Status', (f, t) => (f[0] === 'A' ? `A - ${t('valid')}` : f[0] === 'V' ? `V - ${t('not valid')}` : f[0])], [3, ...F.lat], [5, ...F.lon],
		[7, 'Speed over ground', (f) => unit(f[0], 'kn')], [8, 'Course over ground', (f) => (f[0] ? f[0] + '°' : '')], [9, ...F.date], [12, 'Mode', (f, t) => mode(f[0], t)]]],
	GLL: ['Position', [[1, ...F.lat], [3, ...F.lon], [5, ...F.time], [6, 'Status', (f, t) => (f[0] === 'A' ? `A - ${t('valid')}` : f[0] === 'V' ? `V - ${t('not valid')}` : f[0])]]],
	GNS: ['Position and height, all systems', [[1, ...F.time], [2, ...F.lat], [4, ...F.lon], [6, 'Mode'], [7, 'Satellites used'], [8, 'HDOP'], [9, 'Altitude above sea level', (f) => unit(f[0], 'm')], [10, 'Geoid separation', (f) => unit(f[0], 'm')]]],
	VTG: ['Course and speed', [[1, 'Course over ground', (f) => (f[0] ? f[0] + '°' : '')], [5, 'Speed over ground', (f) => unit(f[0], 'kn')], [7, 'Speed over ground', (f) => unit(f[0], 'km/h')]]],
	GST: ['Estimated errors', [[1, ...F.time], [2, 'Range error (RMS)', (f) => unit(f[0], 'm')], [6, 'Latitude error (1 sigma)', (f) => unit(f[0], 'm')], [7, 'Longitude error (1 sigma)', (f) => unit(f[0], 'm')], [8, 'Altitude error (1 sigma)', (f) => unit(f[0], 'm')]]],
	ZDA: ['Time and date', [[1, ...F.time], [2, 'Date', (f) => (f[0] && f[1] && f[2] ? `${f[2]}-${f[1]}-${f[0]}` : '')]]],
	TXT: ['A message from the receiver', [[4, 'Text']]],
};
const MODES = { A: 'Autonomous', D: 'DGNSS', E: 'Dead reckoning', F: 'RTK float', R: 'RTK fixed', M: 'Manual', S: 'Simulation', P: 'PPS', N: 'No fix' };
const mode = (f, t) => (f ? `${f}${MODES[f] ? ` - ${t(MODES[f])}` : ''}` : '');

function gsa(f, t) {
	const sats = f.slice(3, 15).filter((x) => x !== '');
	return { title: t('Satellites used and DOP'), rows: [[t('Fix mode'), { 1: t('No fix'), 2: '2D', 3: '3D' }[f[2]] || f[2] || '-'], [t('Satellites used'), sats.length ? `${sats.length}: ${sats.join(' ')}` : '0'],
		['PDOP', f[15] || '-'], ['HDOP', f[16] || '-'], ['VDOP', f[17] || '-'], ...(SYS_ID[f[18]] ? [[t('System'), SYS_ID[f[18]]]] : [])] };
}
function gsv(f, t) {
	const rows = [[t('Page'), `${f[2] || '-'} / ${f[1] || '-'}`], [t('Satellites in view'), f[3] || '-']];
	for (let i = 4; i + 3 < f.length; i += 4)
		if (f[i] !== '')
			rows.push([t('Satellite {n}', { n: f[i] }), [f[i + 1] && t('elevation {d}°', { d: f[i + 1] }), f[i + 2] && t('azimuth {d}°', { d: f[i + 2] }), f[i + 3] ? `${f[i + 3]} dB-Hz` : t('not received')].filter(Boolean).join(', ')]);
	return { title: t('Satellites in view'), rows };
}

/** { title, rows: [words, value][] } of a sentence, or null for one that is not in the table. @param {string} line @param {(en: string, args?: any) => string} t */
export function nmeaDecode(line, t) {
	const m = /^\$([A-Z0-9]{2})([A-Z]{3}),/.exec(line);
	if (!m)
		return null;
	const f = line.replace(/\*[0-9A-Fa-f]*\s*$/, '').split(',');
	const sys = SYSTEMS[m[1]];
	const d = m[2] === 'GSA' ? gsa(f, t) : m[2] === 'GSV' ? gsv(f, t) : null;
	if (!d && !TABLE[m[2]])
		return null;
	const out = d ?? { title: t(TABLE[m[2]][0]), rows: TABLE[m[2]][1].map(([i, words, show]) => [t(words), (show ? show(f.slice(i).concat('', '', ''), t) : f[i]) || '-']) };
	if (sys)
		out.rows.push([t('From'), t(sys)]);
	return out;
}
