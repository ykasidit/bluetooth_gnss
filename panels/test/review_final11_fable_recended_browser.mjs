// Final review round 11 (Fable), F1: the Recorded files page keeps the recording that just ended as "recording now".
// The page learns the open files from the position events' logfile_* keys (kept in st.keep) and from session_info.
// When the session ends while the page is open (Disconnect in the title bar, which is on every page; the
// notification's Disconnect; a link lost with auto-reconnect off) no further position event comes, so the kept keys
// are never cleared: the files of the recording that was just closed stay "recording now", their More menu has no
// Rename and no Delete, and Delete selected answers "A file being recorded cannot be deleted. Stop recording
// first." until the page is left and opened again. The Dart screen read paramMap, which mockStatusReset emptied at
// Disconnect. Java itself would take the delete: rec_files_open() is empty after close().
// Run: node test/review_final11_fable_recended_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
let fails = 0;
const ok = (cond, m) => {
	if (cond)
		return;
	console.log('FAIL: ' + m);
	fails++;
	process.exitCode = 1;
};

const STAMP = '2026-12-08_00-52-05';
const CSV = `${STAMP}_location.csv`, RAW = `${STAMP}_rx.txt`;
const answers = {
	files_list: (a) => Object.entries((window.__fs || {})[a.dir] || {}).map(([name, b]) => ({ name, bytes: b.length, mtime_ms: Date.UTC(2026, 11, 8, 1) })),
	file_delete: (a) => {
		delete window.__fs[a.dir][a.name];
		return true;
	},
	get_log_dir: '/storage/emulated/0/Android/data/com.clearevo.bluetooth_gnss/files/logs',
	usable_bytes: 5000000000,
	session_info: () => window.__session || null,
	app_info: { version: 'x' },
};

try {
	const p = await h.open({ answers });
	await p.page.evaluate(([csv, raw]) => {
		window.__fs = { log: { [csv]: 'time,lat\n1,2\n', [raw]: 'A'.repeat(900) } };
		window.__session = { recording: true, rec_paused: false, rec_files: [raw, csv] };
	}, [CSV, RAW]);
	await p.go('#/recorded');
	await p.page.waitForSelector('.recrow');
	// connected and recording: each position carries the open files (bluetooth_gnss_service.put_log_files)
	await p.event('engine', { lat: 13.7, lon: 100.5, logfile_location: CSV, logfile_location_n_bytes: 14, logfile_rx: RAW, logfile_rx_n_bytes: 900,
		logfile_files: [RAW, CSV], logfile_files_n_bytes: [900, 14], logfile_paused: false });
	await p.page.waitForFunction(() => document.querySelectorAll('.recrow').length === 2
		&& [...document.querySelectorAll('.recrow')].every((r) => r.textContent.includes('recording now')), null, { timeout: 5000 });

	// the person's Disconnect (the title bar's button is on this page too): close() closes the recording, the
	// service says so in session_info, and no position event follows
	await p.page.evaluate(() => {
		window.__session = { recording: false, rec_paused: false, rec_files: [] };
	});
	await p.page.waitForTimeout(5000); // two of the page's 2 s session_info rounds
	const asked = (await p.calls('session_info')).length;
	ok(asked >= 3, 'premise: the page asked session_info after the session ended (' + asked + ' asks)');
	const rowTexts = await p.page.$$eval('.recrow', (l) => l.map((e) => e.textContent));
	ok(rowTexts.every((t) => !t.includes('recording now')),
		'after the session ended the closed recording is still shown as "recording now": ' + JSON.stringify(rowTexts));
	await p.page.click(`.recrow[data-name="${CSV}"] button`);
	await p.page.waitForSelector('dialog[open]');
	const labels = await p.page.$$eval('dialog[open] .brow button', (l) => l.map((b) => b.textContent));
	ok(labels.includes('Delete') && labels.includes('Rename'),
		'the closed recording\'s More menu has no Rename / Delete (the page still takes it as being written): ' + JSON.stringify(labels));
	ok(!p.errors.length, 'page errors: ' + p.errors.join(' | '));
	await p.close();
} finally {
	await h.close();
}
console.log(fails ? `${fails} failed` : 'ok');
