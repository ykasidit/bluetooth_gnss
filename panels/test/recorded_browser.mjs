// Recordings on the web screen (WP-P4), in headless Chromium over the page harness with a fake file store: the
// recording card (Record, Pause, Resume, Stop through the service; every type off starts nothing), the Recorded files
// page (list with kind, size and date, the open file kept from Delete and Rename by the events and by session_info,
// delete one / a selection, share a CSV as GPX 1.1, cancel a long export, RINEX from RAWX, rename the recording, show
// on the map), English and Japanese, a 412 px phone and a 1280 px tablet.
// Run: node test/recorded_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
let fails = 0;
const fail = (m) => {
	console.log('FAIL: ' + m);
	fails++;
	process.exitCode = 1;
};
const ok = (cond, m) => {
	if (!cond)
		fail(m);
};

const HEADER = 'time,lat,lon,alt,gnss_time,hdop,vdop,accuracy,vaccuracy,n_sats,speed_m_s,bearing,segment';
const row = (i) => `2026-12-07 10:00:0${i}.000,48.11${i},11.5166667,545.4,2026-12-07T10:00:0${i}.000Z,0.9,1.2,3.0,5.0,8,2.5,84.4,1`;
const CSV_TEXT = `${HEADER}\n${row(0)}\n${row(1)}\n`;

// UBX RXM-RAWX frames for the RINEX case (u-blox UBX-18010854 layout)
function rawx(tow) {
	const p = new DataView(new ArrayBuffer(16 + 32));
	p.setFloat64(0, tow, true);
	p.setUint16(8, 2448, true);
	p.setUint8(11, 1);
	p.setFloat64(16, 21000000.123, true);
	p.setFloat64(24, 110000000.456, true);
	p.setUint8(16 + 21, 5);
	p.setUint16(16 + 24, 1000, true);
	p.setUint8(16 + 26, 42);
	p.setUint8(16 + 30, 7);
	const pl = new Uint8Array(p.buffer);
	const f = [0xB5, 0x62, 0x02, 0x15, pl.length & 0xff, pl.length >> 8, ...pl];
	let a = 0, c = 0;
	for (let k = 2; k < f.length; k++) {
		a = (a + f[k]) & 0xff;
		c = (c + a) & 0xff;
	}
	return String.fromCharCode(...f, a, c);
}
const RAW = Array.from({ length: 5 }, (_, i) => '$GNRMC,1*00\r\n' + rawx(208800 + i)).join('');

// the fake Java shell's file store: window.__fs[dir][name] = binary string
const answers = {
	files_list: (a) => Object.entries((window.__fs || {})[a.dir] || {}).map(([name, b]) => ({ name, bytes: b.length, mtime_ms: Date.UTC(2026, 11, 7, 10) })),
	file_read: (a) => {
		if ((window.__slow || []).includes(a.name) && a.offset > 0)
			return '__never__';
		const b = ((window.__fs || {})[a.dir] || {})[a.name];
		if (b === undefined)
			throw new Error('not_found');
		return { b64: btoa(b.slice(a.offset, a.offset + a.len)), total: b.length };
	},
	file_write: (a) => {
		const d = window.__fs[a.dir] = window.__fs[a.dir] || {};
		d[a.name] = (a.append ? d[a.name] || '' : '') + atob(a.b64);
		return { bytes: d[a.name].length };
	},
	file_delete: (a) => {
		delete window.__fs[a.dir][a.name];
		return true;
	},
	file_rename: (a) => {
		const d = window.__fs[a.dir];
		d[a.to] = d[a.from];
		delete d[a.from];
		return true;
	},
	share_file: (a) => {
		window.__shared = (window.__shared || []).concat([{ ...a, content: window.__fs[a.dir][a.name] }]);
		return { shared: true };
	},
	share_files: (a) => {
		window.__shared = (window.__shared || []).concat(a.files.map((f) => ({ ...f, content: window.__fs[f.dir][f.name] })));
		return { shared: true };
	},
	get_log_dir: '/storage/emulated/0/Android/data/com.clearevo.bluetooth_gnss/files/logs',
	usable_bytes: 5000000000,
	session_info: () => window.__session || null,
	rx_log_set: () => true,
	rec_pause: () => true,
	app_info: { version: 'x' },
};

const STAMP_A = '2026-12-07_10-00-00', STAMP_B = '2026-12-08_00-52-05';
async function setFs(p, fs, session = null) {
	await p.page.evaluate(([f, s]) => {
		window.__fs = f;
		window.__session = s;
		window.__shared = [];
	}, [fs, session]);
}
const fsBase = () => ({
	log: {
		[`${STAMP_A}_location.csv`]: CSV_TEXT,
		[`${STAMP_A}_rx.txt`]: 'A'.repeat(2500),
		[`${STAMP_B}_location.csv`]: HEADER + '\n',
		'app_trace.txt': 'trace',
	},
	share_tmp: {},
});
const rows = (p) => p.page.$$eval('.recrow', (l) => l.map((e) => e.getAttribute('data-name')));
const text = (p) => p.page.locator("body").innerText();
const waitText = async (p, s) => {
	try {
		await p.page.waitForFunction((x) => document.body.innerText.includes(x), s, { timeout: 5000 });
	} catch (e) {
		throw new Error(`no "${s}" in: ${(await text(p)).slice(0, 800)} errors: ${p.errors.join(" | ")}`);
	}
};
async function menu(p, name, action) {
	await p.page.click(`.recrow[data-name="${name}"] button`);
	await p.page.waitForSelector('dialog[open]');
	const labels = await p.page.$$eval('dialog[open] .brow button', (l) => l.map((b) => b.textContent));
	if (action)
		await p.page.click(`dialog[open] .brow button:text-is("${action}")`);
	return labels;
}
const dlgClick = (p, label) => p.page.click(`dialog[open] .brow button:text-is("${label}")`);
const dlgGone = (p) => p.page.waitForFunction(() => !document.querySelector('dialog[open]'), null, { timeout: 5000 });

try {
	// ---- the card ----
	for (const width of [412, 1280]) {
		const p = await h.open({ answers, viewport: { width, height: 900 } });
		await p.page.evaluate(async () => {
			const host = document.createElement('section');
			host.id = 'rec_host';
			document.getElementById('page-main').prepend(host);
			const m = await import('./recording-card.js');
			window.__cardAc = new AbortController();
			void m.mountRecordingCard(host, window.__cardAc.signal);
		});
		const card = () => p.page.locator('#rec_host').innerText();
		await p.page.waitForFunction(() => document.getElementById('rec_host').innerText.includes('Not recording'));
		await p.page.click('#rec_record');
		await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'rx_log_set'));
		const set = (await p.calls('rx_log_set'))[0].args;
		ok(set.on === true && set.types.rec_csv === true && set.types.rec_raw === true && set.types.rec_gpx === false, 'Record sends the types: ' + JSON.stringify(set));
		ok((await p.prefs()).log_bt_rx === true, 'Record stores log_bt_rx');
		await p.event('engine', { lat: 1, logfile_rx: `${STAMP_B}_rx.txt`, logfile_rx_n_bytes: 123456, logfile_location: `${STAMP_B}_location.csv`, logfile_location_n_bytes: 45678 });
		await p.page.waitForFunction(() => document.getElementById('rec_host').innerText.includes('Positions 46 kB, receiver data 123 kB'));
		ok((await card()).includes('Recording'), 'the card says Recording');
		await p.page.click('#rec_pause');
		await p.page.waitForFunction(() => document.getElementById('rec_host').innerText.includes('Recording paused'));
		ok((await p.calls('rec_pause'))[0].args.on === true, 'Pause asks rec_pause on');
		ok((await card()).includes('Nothing is saved until you resume.'), 'paused detail');
		await p.page.click('#rec_pause');
		await p.page.waitForFunction(() => !document.getElementById('rec_host').innerText.includes('paused'));
		await p.page.click('#rec_stop');
		await p.page.waitForFunction(() => document.getElementById('rec_host').innerText.includes('Not recording'));
		const stops = await p.calls('rx_log_set');
		ok(stops[stops.length - 1].args.on === false && (await p.prefs()).log_bt_rx === false, 'Stop through the service');
		await p.event('engine', { lat: 1 }); // the service stopped: a fix without the file keys keeps it off
		await p.page.waitForTimeout(100);
		ok((await card()).includes('Not recording'), 'a fix without the keys keeps it off');
		// the session's word with no position yet (R5-A5)
		await p.page.evaluate(() => { window.__session = { recording: true, rec_paused: true }; });
		await p.page.waitForFunction(() => document.getElementById('rec_host').innerText.includes('Recording paused'), null, { timeout: 5000 });
		await p.page.evaluate(() => { window.__session = null; });
		// every type off: nothing started
		for (const k of ['rec_csv', 'rec_raw'])
			await p.page.evaluate(async (key) => (await import('./prefs.js')).setPref(key, false), k);
		await p.page.waitForFunction(() => document.getElementById('rec_host').innerText.includes('Not recording'), null, { timeout: 5000 });
		const before = (await p.calls('rx_log_set')).length;
		await p.page.click('#rec_record');
		await p.page.waitForFunction(() => document.getElementById('notice') && !document.getElementById('notice').hidden);
		ok((await p.text('#notice')).includes('Every file type is off'), 'every type off is said');
		ok((await p.calls('rx_log_set')).length === before, 'every type off starts nothing');
		const box = await p.page.locator('#rec_host').boundingBox();
		ok(box && box.width <= width, `the card fits ${width} px`);
		ok(!p.errors.length, 'card page errors: ' + p.errors.join(' | '));
		await p.close();
	}

	// ---- Recorded files, English, phone ----
	{
		const p = await h.open({ answers });
		await setFs(p, fsBase());
		await p.event('engine', { lat: 1, logfile_location: `${STAMP_B}_location.csv` }); // the page is not open yet: it must take it from the next events
		await p.go('#/recorded');
		await p.page.waitForSelector('.recrow');
		await p.event('engine', { lat: 1, logfile_location: `${STAMP_B}_location.csv` });
		await waitText(p, 'recording now');
		const names = await rows(p);
		ok(JSON.stringify(names) === JSON.stringify([`${STAMP_B}_location.csv`, `${STAMP_A}_rx.txt`, `${STAMP_A}_location.csv`]), 'newest first, no trace: ' + names);
		const t = await text(p);
		ok(t.includes('Receiver data (raw), 2.5 kB'), 'kind and size');
		ok(t.includes('3 files') && t.includes('Internal storage: Android/data'), 'the total and the folder: ' + t.slice(0, 300));
		ok(t.includes('Free on this device: 5.00 GB'), 'free space');
		// the open file has no Rename / Delete
		const open = await menu(p, `${STAMP_B}_location.csv`);
		ok(!open.includes('Delete') && !open.includes('Rename') && open.includes('Share'), 'open file menu: ' + open);
		await dlgClick(p, 'Cancel');
		await dlgGone(p);
		const rawMenu = await menu(p, `${STAMP_A}_rx.txt`);
		ok(rawMenu.includes('Make a RINEX file') && !rawMenu.includes('Show on map'), 'raw menu: ' + rawMenu);
		await dlgClick(p, 'Delete');
		await waitText(p, 'Delete this file?');
		await dlgClick(p, 'Delete');
		await p.page.waitForFunction(() => !document.querySelector(`.recrow[data-name$="_rx.txt"]`));
		ok(!(await p.page.evaluate(() => '2026-12-07_10-00-00_rx.txt' in window.__fs.log)), 'the raw file is deleted');
		// select all, delete: the open file stays
		await p.page.click('#rec_selall');
		await waitText(p, '2 selected');
		await p.page.click('#rec_seldel');
		await waitText(p, 'The file being recorded is kept.');
		await dlgClick(p, 'Delete');
		await p.page.waitForFunction(() => document.querySelectorAll('.recrow').length === 1);
		const left = await p.page.evaluate(() => Object.keys(window.__fs.log).sort());
		ok(JSON.stringify(left) === JSON.stringify([`${STAMP_B}_location.csv`, 'app_trace.txt']), 'the open file and the trace stay: ' + left);
		ok(!p.errors.length, 'page errors: ' + p.errors.join(' | '));
		await p.close();
	}

	// ---- share as GPX 1.1, RINEX, rename, map, session_info (R6-B2), cancel ----
	{
		const p = await h.open({ answers });
		const fs = fsBase();
		fs.log[`${STAMP_A}_rx.txt`] = RAW;
		await setFs(p, fs, { recording: true, rec_files: [`${STAMP_B}_location.csv`] }); // over a lost link: no position event
		await p.go('#/recorded');
		await waitText(p, 'recording now');
		const m = await menu(p, `${STAMP_B}_location.csv`);
		ok(!m.includes('Delete'), 'R6-B2: the file session_info names cannot be deleted: ' + m);
		await dlgClick(p, 'Cancel');
		await dlgGone(p);
		await p.page.evaluate(() => { window.__session = null; });

		await menu(p, `${STAMP_A}_location.csv`, 'Share');
		await waitText(p, 'Share the positions as');
		ok((await text(p)).includes('CSV (as recorded)'), 'every format offered');
		await dlgClick(p, 'GPX 1.1');
		await p.page.waitForFunction(() => window.__shared.length === 1, null, { timeout: 5000 });
		const sh = (await p.page.evaluate(() => window.__shared))[0];
		ok(sh.dir === 'share_tmp' && sh.name === `${STAMP_A}.gpx` && sh.mime === 'application/gpx+xml', 'shared the GPX: ' + JSON.stringify({ ...sh, content: '' }));
		ok(sh.content.includes('<trkpt lat="48.11" lon="11.5166667"><ele>545.4</ele><time>2026-12-07T10:00:00.000Z</time>') && sh.content.endsWith('</gpx>\n'), 'the GPX: ' + sh.content.slice(0, 600));
		await p.page.waitForFunction(() => document.getElementById('notice') && document.getElementById('notice').innerText.includes('Shared: 2 points in 1 segment'), null, { timeout: 5000 });
		ok(Object.keys(await p.page.evaluate(() => window.__fs.share_tmp)).join() === `${STAMP_A}.gpx`, 'the shared GPX stays for the app the person picks (P46-F5)');

		await menu(p, `${STAMP_A}_rx.txt`, 'Make a RINEX file');
		await waitText(p, 'Make a RINEX file?');
		await dlgClick(p, 'Make');
		await p.page.waitForFunction(() => window.__shared.length === 2, null, { timeout: 5000 });
		const rx = (await p.page.evaluate(() => window.__shared))[1];
		ok(rx.name === `${STAMP_A}.obs` && rx.content.includes('END OF HEADER') && rx.content.split('\n>').length - 1 === 5 && !rx.content.includes('GNRMC'), 'the RINEX file: ' + rx.content.slice(0, 200));
		await p.page.waitForFunction(() => document.getElementById('notice').innerText.includes('Shared: 5 epochs'), null, { timeout: 5000 });
		// a raw file without RAWX
		await p.page.evaluate(() => { window.__fs.log['2026-12-06_10-00-00_rx.txt'] = 'no raw here'; });
		await p.page.click('#rec_refresh');
		await p.page.waitForSelector('.recrow[data-name="2026-12-06_10-00-00_rx.txt"]');
		await menu(p, '2026-12-06_10-00-00_rx.txt', 'Make a RINEX file');
		await dlgClick(p, 'Make');
		await p.page.waitForFunction(() => document.getElementById('notice').innerText.includes('No raw measurements'), null, { timeout: 5000 });

		// rename: a bad name is refused in the dialog, a good one moves every file of the recording
		await menu(p, `${STAMP_A}_location.csv`, 'Rename');
		await p.page.waitForSelector('#rec_rename_field');
		await p.page.fill('#rec_rename_field', 'a/b');
		await dlgClick(p, 'Rename');
		await waitText(p, 'Letters, digits, space, dot, dash and underscore only.');
		await p.page.fill('#rec_rename_field', 'Field 3');
		await dlgClick(p, 'Rename');
		await p.page.waitForSelector(`.recrow[data-name="${STAMP_A}_Field 3_location.csv"]`);
		const ren = (await p.calls('file_rename')).map((c) => c.args.to).sort();
		ok(JSON.stringify(ren) === JSON.stringify([`${STAMP_A}_Field 3_location.csv`, `${STAMP_A}_Field 3_rx.txt`]), 'rename moves the recording: ' + ren);

		// show on the map
		await p.page.evaluate(() => window.addEventListener('hashchange', (e) => {
			window.__maphash = new URL(e.newURL).hash;
		}, { once: true }));
		await menu(p, `${STAMP_A}_Field 3_location.csv`, 'Show on map');
		// caught as it changes: the map takes the layer off its address at once
		await p.page.waitForFunction(() => window.__maphash);
		const hash = await p.page.evaluate(() => decodeURIComponent(window.__maphash));
		ok(hash.includes(`layers=log:${STAMP_A}_Field 3_location.csv`), 'the map gets the layer: ' + hash);
		await p.go('#/recorded');
		await p.page.waitForSelector('.recrow');

		// a long export: Cancel ends it, nothing shared, nothing left in share_tmp
		await p.page.evaluate(() => {
			const name = '2026-12-05_10-00-00_location.csv';
			window.__fs.log[name] = 'x'.repeat(3 << 20);
			window.__slow = [name];
		});
		await p.page.click('#rec_refresh');
		await p.page.waitForSelector('.recrow[data-name="2026-12-05_10-00-00_location.csv"]');
		const n0 = await p.page.evaluate(() => window.__shared.length);
		await menu(p, '2026-12-05_10-00-00_location.csv', 'Share');
		await waitText(p, 'Share the positions as');
		await dlgClick(p, 'KML');
		await waitText(p, 'Making the KML file');
		ok((await text(p)).includes('of 3.1 MB read'), 'the progress line');
		await dlgClick(p, 'Cancel');
		await dlgGone(p);
		await p.page.waitForTimeout(200);
		ok((await p.page.evaluate(() => window.__shared.length)) === n0, 'a cancelled export shares nothing');
		ok((await p.page.evaluate(() => Object.keys(window.__fs.share_tmp).length)) === 0, 'a cancelled export leaves nothing');
		ok(!p.errors.length, 'page errors: ' + p.errors.join(' | '));
		await p.close();
	}

	// ---- the import side for the map: a picked file, a file opened with the app, read into a layer ----
	{
		const gpx = '<gpx><trk><trkseg><trkpt lat="13.1" lon="100.1"/><trkpt lat="13.2" lon="100.2"/></trkseg></trk></gpx>';
		const p = await h.open({ answers: { ...answers,
			pick_track_file: () => ({ path: '/data/user/0/x/cache/track_layers/1734_trip.gpx', name: 'trip.gpx' }),
			take_track_import: () => ({ error: 'too_big' }) } });
		await setFs(p, { log: {}, track_layers: { '1734_trip.gpx': gpx, '1735_a.kmz': 'PK\x03\x04' } });
		const r = await p.page.evaluate(async () => {
			const m = await import('./track-files.js');
			const s = new AbortController().signal;
			const pick = await m.pickTrackFile(s);
			const layer = await m.readLayerFile(pick.dir, pick.name, s);
			const kmz = await m.readLayerFile('track_layers', '1735_a.kmz', s);
			const missing = await m.readLayerFile('track_layers', 'gone.gpx', s);
			const imp = await m.takeTrackImport(s);
			return { pick, lens: layer.data.lines.map((l) => l.length / 2), format: layer.format, kmz, missing, imp };
		});
		ok(r.pick.dir === 'track_layers' && r.pick.name === '1734_trip.gpx' && r.pick.title === 'trip.gpx', 'the picked file: ' + JSON.stringify(r.pick));
		ok(JSON.stringify(r.lens) === '[2]' && r.format === 'gpx', 'the layer: ' + JSON.stringify(r));
		ok(r.kmz.refusal.startsWith('Not a track file') && r.missing.refusal === 'Could not read the file.', 'refusals: ' + JSON.stringify(r));
		ok(r.imp.refusal === 'The file is larger than 200 MB.', 'a file too big: ' + JSON.stringify(r.imp));
		ok(!p.errors.length, 'page errors: ' + p.errors.join(' | '));
		await p.close();
	}

	// ---- Japanese, tablet; Japanese, phone ----
	for (const width of [1280, 412]) {
		const p = await h.open({ answers, prefs: { app_lang: 'ja' }, viewport: { width, height: 800 } });
		await setFs(p, fsBase());
		await p.go('#/recorded');
		await p.page.waitForSelector('.recrow');
		const t = await text(p);
		ok(t.includes('記録したファイル'), 'the Japanese title');
		ok(!t.includes('Receiver data (raw)') && !t.includes('Select all') && !t.includes('Saved in'), `no English left (${width}): ` + t.slice(0, 400));
		const over = await p.page.evaluate(() => document.documentElement.scrollWidth > window.innerWidth);
		ok(!over, `nothing wider than ${width} px`);
		const small = await p.page.$$eval('#page button', (l) => l.filter((b) => b.getBoundingClientRect().height < 48 && b.offsetParent).length);
		ok(small === 0, 'every button is 48 px high');
		ok(!p.errors.length, 'page errors: ' + p.errors.join(' | '));
		await p.close();
	}
	if (!fails)
		console.log('ok: recording card, Recorded files (list, open file kept, delete, select, share GPX, RINEX, rename, map, cancel), EN + JA, 412 + 1280 px; track files picked and read as layers');
} finally {
	await h.close();
}
