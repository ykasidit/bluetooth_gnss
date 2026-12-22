// Final review round 10 (Fable), F1: the full-screen map with the base "Offline maps saved on this phone"
// (pages/map.js creditText -> map-logic.js baseCredit). The full map draws no MapLibre attribution control
// (attributionControl: false); its own credit line is all the credit there is, and for the offline base it is always
// "Tiles: your map file":
//   F1a a saved map whose data carries its own credit ("(c) OpenStreetMap contributors" in the PMTiles metadata; the
//       shell's list gives it since R10-W1 and the main screen's small map shows it) is drawn on the full map without
//       that credit, at every open;
//   F1b with no map saved the base is the OpenFreeMap street map (the sheet says "the street map is shown") and the
//       credit still says "Tiles: your map file": the street map's own credit is missing and the words are untrue.
// Run: node test/review_final10_fable_offcredit_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
import { OFFLINE_ANSWERS } from './support/offline_page.mjs';

const SAVED = { k: 'offline', seq: 1, files: [{ id: 1, bytes: 9000000, tile_type: 2, min_zoom: 0, max_zoom: 13, attribution: '(c) OpenStreetMap contributors', bounds: [100, 13, 101, 14] }], broken: [] };
const fail = (m) => {
	console.log('FAIL: ' + m);
	process.exitCode = 1;
};
const h = await harness({ args: ['--use-gl=angle', '--use-angle=swiftshader', '--enable-unsafe-swiftshader'] });
async function open() {
	const p = await h.open({ hash: '#/fullmap', prefs: { map_base: 'offline' }, answers: OFFLINE_ANSWERS, viewport: { width: 360, height: 640 } });
	await p.page.route(/^https:/, (r) => r.abort());
	await p.page.waitForSelector('.fm .fmcredit');
	return p;
}
const credit = (p) => p.page.evaluate(() => /** @type {HTMLElement} */ (document.querySelector('.fm .fmcredit')).innerText + ' | '
	+ [...document.querySelectorAll('.fm .maplibregl-ctrl-attrib')].map((e) => /** @type {HTMLElement} */ (e).innerText).join(' '));
try {
	{
		const p = await open();
		await p.send(SAVED);
		await p.page.waitForFunction(() => /** @type {HTMLElement} */ (document.querySelector('.fm .fmcredit')).innerText.trim() !== '');
		await p.page.waitForTimeout(1500); // the style of the saved map is in
		const c = await credit(p);
		// premise: this very list is credited on the main screen's map (offline-logic.js offlineStyle)
		const mod = await p.page.evaluate(async () => {
			const m = await import('./offline-logic.js');
			return m.offlineStyle([{ id: 1, tile_type: 2, attribution: '(c) OpenStreetMap contributors' }], 'o').sources.m1.attribution;
		});
		if (!mod.includes('OpenStreetMap'))
			fail('F1a premise: the saved maps\' style carries no credit: ' + mod);
		else if (!c.includes('OpenStreetMap'))
			fail(`F1a the full map draws a saved map whose data is "(c) OpenStreetMap contributors" and shows only "${c}"`);
		else
			console.log('ok: F1a a saved map\'s own credit is on the full map');
		await p.close();
	}
	{
		const p = await open();
		await p.send({ k: 'offline', seq: 1, files: [], broken: [] });
		await p.page.waitForFunction(() => /** @type {HTMLElement} */ (document.querySelector('.fm .fmcredit')).innerText.trim() !== '');
		await p.page.waitForTimeout(500);
		const c = await credit(p);
		await p.page.click('#fmlayersbtn');
		await p.page.waitForSelector('[data-base="offline"]');
		const says = await p.page.evaluate(() => /** @type {HTMLElement} */ (document.querySelector('.fmsheet')).innerText.includes('No offline map is saved yet: the street map is shown.'));
		if (!says)
			fail('F1b premise: the sheet does not say the street map is shown');
		else if (/your map file/.test(c) || !/OpenStreetMap/.test(c))
			fail(`F1b no map saved, the street map is shown, and the map's credit is "${c}" (no OpenStreetMap / OpenFreeMap credit)`);
		else
			console.log('ok: F1b the street map shown in place of a saved map has its own credit');
		await p.close();
	}
} finally {
	await h.close();
}
