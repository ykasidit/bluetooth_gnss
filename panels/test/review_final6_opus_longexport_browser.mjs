// Final review round 6 (Opus), F1: a long recording cannot be shared as GPX. The shell refuses a file_write once the
// file would pass 64 MiB (shell_logic.WRITE_FILE_MAX, the figure is read from there); a GPX point takes about 2.5
// times its CSV row, so a 10 Hz recording of about 5 h, well inside what the app records by default (no size limit),
// runs through most of the export and ends as "Could not share. See Report a problem in the menu.". The free space check passed and
// the Dart export wrote to the file directly, without a cap. RINEX from a long raw file takes the same path.
// The fake shell makes the CSV on the fly and applies the shell's own rule.
// Run: node test/review_final6_opus_longexport_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import fs from 'node:fs';
import path from 'node:path';
import { WEB, harness } from './support/page_harness.mjs';

const java = fs.readFileSync(path.join(WEB, '..', 'android/app/src/main/java/com/clearevo/bluetooth_gnss/shell_logic.java'), 'utf8');
const cap = /WRITE_FILE_MAX = (\d+)L \* 1024 \* 1024;/.exec(java);
const CAP = cap ? Number(cap[1]) * 1024 * 1024 : Infinity; // no such rule any more: nothing is refused

const h = await harness();
const NAME = '2026-12-07_10-00-00_location.csv';
const HEADER = 'time,lat,lon,alt,gnss_time,hdop,vdop,accuracy,vaccuracy,n_sats,speed_m_s,bearing,segment\n';
const HOURS = 6, HZ = 10;

const answers = {
	files_list: (a) => (a.dir === 'log' ? [{ name: window.__name, bytes: window.__total, mtime_ms: Date.UTC(2026, 11, 7, 16) }]
		: Object.entries(window.__out).map(([name, bytes]) => ({ name, bytes, mtime_ms: 0 }))),
	file_read: (a) => {
		let s = '';
		for (let o = a.offset, end = Math.min(a.offset + a.len, window.__total); o < end;) {
			if (o < window.__header.length) {
				s += window.__header.slice(o);
				o = window.__header.length;
				continue;
			}
			const at = (o - window.__header.length) % window.__row.length;
			const piece = window.__row.slice(at, at + end - o);
			s += piece;
			o += piece.length;
		}
		return { b64: btoa(s), total: window.__total };
	},
	file_write: (a) => {
		const n = atob(a.b64).length;
		const after = (a.append ? window.__out[a.name] || 0 : 0) + n;
		if (after > window.__cap) { // shell_files.write: the file stays as it was
			window.__refused = after;
			throw new Error('too_big');
		}
		window.__out[a.name] = after;
		return { bytes: after };
	},
	file_delete: (a) => {
		delete window.__out[a.name];
		return true;
	},
	share_file: (a) => {
		window.__shared = { ...a, bytes: window.__out[a.name] };
		return { shared: true };
	},
	get_log_dir: '/storage/emulated/0/Android/data/com.clearevo.bluetooth_gnss/files',
	usable_bytes: 50000000000,
};

try {
	const p = await h.open({ answers });
	const csv = await p.page.evaluate(([name, header, n, capB]) => {
		window.__name = name;
		window.__header = header;
		window.__row = '2026-12-07 10:00:00.100,48.117301234,11.516712345,545.412,2026-12-07T10:00:00.100Z,0.92,1.21,3.012,5.123,18,2.512,84.42,1\n';
		window.__total = header.length + n * window.__row.length;
		window.__cap = capB === null ? Infinity : capB;
		window.__out = {};
		window.__shared = null;
		window.__refused = 0;
		return window.__total;
	}, [NAME, HEADER, HOURS * 3600 * HZ, CAP === Infinity ? null : CAP]);
	await p.go('#/recorded');
	await p.page.click(`.recrow[data-name="${NAME}"] button`);
	await p.page.click('dialog[open] .brow button:text-is("Share")');
	await p.page.click('dialog[open] .brow button:text-is("GPX 1.1")');
	await p.page.waitForFunction(() => window.__shared !== null || (document.getElementById('notice') && !document.getElementById('notice').hidden), null, { timeout: 180000 });
	const r = await p.page.evaluate(() => ({ shared: window.__shared, refused: window.__refused, notice: document.getElementById('notice')?.textContent }));
	if (r.shared === null) {
		console.log(`FAIL: F1 a ${HOURS} h recording at ${HZ} Hz (CSV ${(csv / 1e6).toFixed(0)} MB) is not shared as GPX: the shell refused the file at `
			+ `${(r.refused / 1048576).toFixed(1)} MiB (its cap is ${CAP / 1048576} MiB) and the person reads "${r.notice}"`);
		process.exitCode = 1;
	} else
		console.log(`ok: a ${HOURS} h recording at ${HZ} Hz is shared as GPX (${(r.shared.bytes / 1e6).toFixed(0)} MB)`);
	if (p.errors.length) {
		console.log('FAIL: page errors: ' + p.errors.join(' | '));
		process.exitCode = 1;
	}
	await p.close();
} finally {
	await h.close();
}
