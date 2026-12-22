// Final review round 12 (reviewer Fable) F3: the map's layers sheet lists the recordings by file name only.
// lib/map_layers.dart LayerFilesSection gave every recording under "Recorded tracks" a line of its own:
//   subtitle: [recKindLabel(kind), localStamp(modified), if the session is writing it "recording now", the layer's
//   points once it is shown].join(", ")
// and the list followed the session (Listenable.merge([mapLayers, sessionRecFiles])). pages/map.js filesSection
// builds toggle(f.name, L ? layerInfoText(...) : null, ...): a row that is not yet on the map has no line at all,
// and no row says which file is the recording running now - the one whose layer is only what was written when it
// was read, beside the live session track - nor when a recording was last written (the name holds its start only).
// Run: node test/review_final12_fable_sheetrows_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, VIEW, review } from './support/review_final5_opus.mjs';

const NOW = '2026-12-07_10-00-00_track.gpx', OLD = '2026-12-01_09-00-00_location.csv';
const M_NOW = Date.UTC(2026, 11, 7, 11, 30), M_OLD = Date.UTC(2026, 11, 1, 12, 45);
const answers = { ...ANSWERS, session_info: { recording: true, rec_paused: false, rec_files: [NOW] }, view_track: { gen: 1, first_ms: 0, rows: [] },
	files_list: [{ name: NOW, bytes: 4000, mtime_ms: M_NOW }, { name: OLD, bytes: 300, mtime_ms: M_OLD }] };

await review(async ({ h, check }) => {
	const p = await h.open({ prefs: { map_base: 'osm', log_bt_rx: true }, answers, viewport: PHONE, hash: '#/fullmap' });
	await p.page.route(/^https:/, (r) => r.abort());
	await p.send(VIEW);
	await p.page.click('#fmlayersbtn');
	await p.page.waitForFunction((n) => document.querySelector(`.fmsheet [data-key="layer_${n}"]`), NOW);
	await p.page.waitForTimeout(2500); // one round of the session's word (the page asks session_info itself)
	const row = (n) => p.page.evaluate((x) => document.querySelector(`.fmsheet [data-key="layer_${x}"]`).textContent, n);
	const now = await row(NOW), old = await row(OLD);
	check(now.includes(NOW) && old.includes(OLD), 'both recordings are listed under Recorded tracks (premise)');
	check(now.includes('recording now'), `the file the running session writes is marked "recording now" (its row: "${now}")`);
	check(!old.includes('recording now'), 'and the closed one is not (premise)');
	check(now.includes('Track (GPX)') && old.includes('Positions (CSV)'), `each row names what the file is, as on the Recorded files page (rows: "${now}" / "${old}")`);
	const tz = await p.page.evaluate((ms) => { const l = new Date(ms), two = (v) => String(v).padStart(2, '0'); return `${l.getFullYear()}-${two(l.getMonth() + 1)}-${two(l.getDate())} ${two(l.getHours())}:${two(l.getMinutes())}`; }, M_OLD);
	check(old.includes(tz), `and when it was last written (${tz}); the name holds only the start (row: "${old}")`);
	await p.close();
});
