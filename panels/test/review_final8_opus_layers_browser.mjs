// Final review round 8 (Opus), F1: Recorded files > Show selected on map with more than four recordings. The map page
// reads every asked layer at once (map.js mount: one addLayer per layer, not awaited), and the shell answers a fifth
// file_read in flight with "busy" at once (main_work.LIVE_MAX, shell_calls.live), which the page takes as "Could not
// read the file.": the layers past the first four are dropped, though the files are fine. The page allows 10 layers.
// (The real shell_calls on a PC, 8 file_reads of 1 MB in one go: 3 answered busy.)
// The fake shell below keeps Java's rule: at most LIVE_MAX (read from main_work.java) jobs in flight.
// Run: node test/review_final8_opus_layers_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import fs from 'node:fs';
import path from 'node:path';
import { WEB, harness } from './support/page_harness.mjs';

const JAVA = fs.readFileSync(path.join(WEB, '../android/app/src/main/java/com/clearevo/bluetooth_gnss/main_work.java'), 'utf8');
const LIVE_MAX = Number(/LIVE_MAX = (\d+);/.exec(JAVA)[1]);

const HEADER = 'time,lat,lon,alt,gnss_time,hdop,vdop,accuracy,vaccuracy,n_sats,speed_m_s,bearing,segment';
const row = (n, i) => `2026-12-07 10:00:0${i}.000,48.1${n}${i},11.5166667,545.4,2026-12-07T10:00:0${i}.000Z,0.9,1.2,3.0,5.0,8,2.5,84.4,1`;
const files = (n) => Object.fromEntries(Array.from({ length: n }, (_, k) => [`2026-12-0${k + 1}_10-00-00_location.csv`, `${HEADER}\n${row(k, 0)}\n${row(k, 1)}\n`]));

const answers = {
	files_list: (a) => (a.dir === 'log' ? Object.entries(window.__fs || {}).map(([name, b]) => ({ name, bytes: b.length, mtime_ms: Date.UTC(2026, 11, 7, 10) })) : []),
	file_read: (a) => {
		window.__live = (window.__live || 0) + 1;
		if (window.__live > window.__liveMax) {
			window.__live--;
			window.__busy = (window.__busy || 0) + 1;
			throw new Error('busy'); // shell_logic.E_BUSY
		}
		setTimeout(() => window.__live--, 4); // the job ends just before its answer (5 ms)
		const b = window.__fs[a.name];
		return { b64: btoa(b.slice(a.offset, a.offset + a.len)), total: b.length };
	},
};

const h = await harness();
try {
	for (const n of [LIVE_MAX, 8]) {
		const p = await h.open({ answers });
		await p.page.evaluate(([f, m]) => {
			window.__fs = f;
			window.__liveMax = m;
		}, [files(n), LIVE_MAX]);
		await p.go('#/recorded');
		await p.page.waitForFunction((k) => document.querySelectorAll('.recrow').length === k, n);
		await p.page.click('#rec_selall');
		await p.page.click('#rec_selmap');
		await p.page.waitForFunction((k) => new Set(window.__calls.filter((c) => c.method === 'file_read').map((c) => c.args.name)).size === k, n);
		await p.page.waitForTimeout(1500);
		await p.page.evaluate(() => document.querySelector('#fmlayersbtn').click());
		await p.page.waitForTimeout(500);
		const on = await p.page.$$eval('[data-key^="layer_"] input', (l) => l.filter((x) => x.checked).length);
		const busy = await p.page.evaluate(() => window.__busy || 0);
		const said = (await p.page.locator('body').innerText()).includes('Could not read the file.');
		if (on === n)
			console.log(`ok: ${n} recordings selected, ${on} on the map`);
		else {
			console.log(`FAIL: F1 ${n} recordings selected for the map, only ${on} drawn (${busy} reads answered busy; "Could not read the file." shown: ${said})`);
			process.exitCode = 1;
		}
		await p.close();
	}
} finally {
	await h.close();
}
