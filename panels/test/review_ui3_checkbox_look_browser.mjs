// UI review round 3 (reviewer Fable) R3-06: tick boxes and radio buttons wear the dark look. Switches, fields and
// choices are drawn in the app's colours, but a box that is not ticked (Recorded files' rows, "Include the password"
// on the corrections share page) and a radio button that is not chosen (the app chooser, every pick list) are the
// browser's light ones: white squares and circles, the brightest things on the navy screen, beside 4.5:1 grey text.
// In the dark look an empty box is dark with a light edge (Material; Android's own dark theme).
// Run: node test/review_ui3_checkbox_look_browser.mjs. Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PREFS } from './support/review_ui2.mjs';
import { harness } from './support/page_harness.mjs';
import zlib from 'node:zlib';

/** The mean brightness (0..255) of a PNG screenshot's pixels (8-bit RGB or RGBA, as Chromium writes them). */
function brightness(png) {
	const w = png.readUInt32BE(16), h = png.readUInt32BE(20), bpp = png[25] === 6 ? 4 : 3;
	const idat = [];
	for (let at = 8; at < png.length;) {
		const n = png.readUInt32BE(at);
		if (png.toString('latin1', at + 4, at + 8) === 'IDAT')
			idat.push(png.subarray(at + 8, at + 8 + n));
		at += 12 + n;
	}
	const raw = zlib.inflateSync(Buffer.concat(idat));
	const row = w * bpp, px = Buffer.alloc(h * row);
	for (let y = 0; y < h; y++) {
		const f = raw[y * (row + 1)];
		for (let x = 0; x < row; x++) {
			const v = raw[y * (row + 1) + 1 + x];
			const a = x >= bpp ? px[y * row + x - bpp] : 0, b = y > 0 ? px[(y - 1) * row + x] : 0, c = x >= bpp && y > 0 ? px[(y - 1) * row + x - bpp] : 0;
			const pa = Math.abs(b - c), pb = Math.abs(a - c), pc = Math.abs(a + b - 2 * c);
			const paeth = pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
			px[y * row + x] = (v + [0, a, b, (a + b) >> 1, paeth][f]) & 255;
		}
	}
	let sum = 0;
	for (let i = 0; i < px.length; i += bpp)
		sum += 0.2126 * px[i] + 0.7152 * px[i + 1] + 0.0722 * px[i + 2];
	return sum / (w * h);
}

let bad = 0;
const check = (c, m) => {
	console.log((c ? 'ok: ' : 'FAIL: ') + m);
	if (!c)
		bad++;
};
const h = await harness();
try {
	const p = await h.open({ prefs: { ...PREFS, app_theme: 'navy' }, viewport: { width: 360, height: 640 }, hash: '#/recorded', answers: { ...ANSWERS,
		files_list: (a) => (a.dir === 'log' ? [{ name: '2026-12-20_01-02-03_location.csv', bytes: 5400000, mtime_ms: 1797728523000 }] : []) } });
	const pg = p.page;
	const inside = async (loc) => {
		const b = await loc.boundingBox();
		return brightness(await pg.screenshot({ clip: { x: b.x + b.width / 2 - 4, y: b.y + b.height / 2 - 4, width: 8, height: 8 } }));
	};
	const box = pg.locator('#page main input[type=checkbox]').first();
	await box.waitFor();
	const card = await brightness(await pg.screenshot({ clip: { x: 20, y: 600, width: 8, height: 8 } }));
	const empty = await inside(box);
	check(card < 60, `premise: the dark look (the page is ${Math.round(card)} of 255 bright)`);
	check(empty < 128, `the inside of a box that is not ticked is dark in the dark look: ${Math.round(empty)} of 255 (the page ${Math.round(card)})`);
	await p.go('#/settings');
	await pg.waitForSelector('#page [data-key="open_app"] button');
	await pg.locator('#page [data-key="open_app"] button:not([aria-expanded])').click();
	await pg.waitForSelector('dialog[open] input[type=radio]');
	const radio = await inside(pg.locator('dialog[open] input[type=radio]').nth(3));
	check(radio < 128, `the inside of a radio button that is not chosen is dark in the dark look: ${Math.round(radio)} of 255`);
	await p.close();
} finally {
	await h.close();
}
process.exit(bad ? 1 : 0);
