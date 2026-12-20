// Offline maps on the web screen (phase 7), in headless Chromium over the fake Java shell (test/support/page_harness):
// the main screen's short line (saved count, the running download) and its saved maps as a base, the full-screen
// map's Offline maps panel: the saved list, the plan, the download request with the area the full map shows (no
// receiver needed: it opens where it was left), its progress and Cancel, Delete, and the Offline choice leaving
// both maps when the last map is deleted. Run: node test/offline_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import zlib from 'node:zlib';
import { harness } from './support/page_harness.mjs';
import { CONNECTED_ANSWERS, CONNECTED_PREFS } from './support/offline_page.mjs';

function fail(why) {
	console.error('FAIL: ' + why);
	process.exit(1);
}

// a 256x256 grey PNG, made here (no binary in the repo)
function png() {
	const crcT = Array.from({ length: 256 }, (_, n) => {
		let c = n;
		for (let k = 0; k < 8; k++)
			c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
		return c >>> 0;
	});
	const crc = (b) => {
		let c = 0xffffffff;
		for (const x of b)
			c = crcT[(c ^ x) & 0xff] ^ (c >>> 8);
		return (c ^ 0xffffffff) >>> 0;
	};
	const chunk = (t, d) => {
		const len = Buffer.alloc(4);
		len.writeUInt32BE(d.length);
		const td = Buffer.concat([Buffer.from(t), d]);
		const c = Buffer.alloc(4);
		c.writeUInt32BE(crc(td));
		return Buffer.concat([len, td, c]);
	};
	const ihdr = Buffer.alloc(13);
	ihdr.writeUInt32BE(256, 0);
	ihdr.writeUInt32BE(256, 4);
	ihdr[8] = 8;
	ihdr[9] = 0; // grey
	const raw = Buffer.alloc(257 * 256, 0x55);
	for (let y = 0; y < 256; y++)
		raw[y * 257] = 0;
	return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', ihdr), chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]);
}
const TILE = png();

const tiles = [];
const h = await harness({
	route: (u, r) => {
		if (!/^\/offline\/(\d+)\/(\d+)\/(\d+)\/(\d+)$/.test(u))
			return false;
		tiles.push(u);
		r.writeHead(200, { 'content-type': 'image/png' });
		r.end(TILE);
		return true;
	},
	args: ['--use-gl=swiftshader', '--enable-unsafe-swiftshader', '--ignore-gpu-blocklist'],
});
const view = (marker) => ({
	view_v: 1,
	send: { state: 'sending', age_s: 0.4, live: true, values_live: true, fix_word_live: true, pvt_off: '' },
	mock_line: { kind: 'sent', ago_s: 0.4, expired: false, held: false }, held_kmh: 0, position_live: marker !== null,
	sats: { list: [], stale: false, used_prns: [], no_gsv: false },
	pos: { marker, antenna: marker, by_sys: {} },
	params: marker ? { lat: marker[0], lon: marker[1] } : {},
	track: { n: 1, segments: 1, last: null }, trip: { distance_m: 0 }, samples: { n: 1 },
});
const ANSWERS = CONNECTED_ANSWERS; // the main screen's map is one of the connected sections (final 3 F3)
try {
	// the full map was left over Bangkok at zoom 12 and shows the saved maps (its layers sheet's "Offline" base)
	const p = await h.open({ prefs: { ...CONNECTED_PREFS, map_base: 'offline', map_last_view: '13.756300,100.501800,12.0' }, answers: ANSWERS, viewport: { width: 500, height: 900 } });
	const page = p.page;
	await page.waitForSelector('#status', { state: 'visible', timeout: 8000 });
	const posted = (k) => page.evaluate((kk) => window.__posted.filter((m) => m.k === kk), k);
	await p.send({ k: 'view', link: 'connected', view: view([13.7563, 100.5018]) });
	const files = [{ id: 2, tile_type: 2, min_zoom: 0, max_zoom: 18, bounds: [100, 13, 101, 14], bytes: 123456 }];
	await p.send({ k: 'offline', files, running: false });
	if ((await page.textContent('#offsum')) !== 'Saved offline maps: 1')
		fail('the main screen\'s line: ' + await page.textContent('#offsum'));
	if (await page.evaluate(() => document.getElementById('map').hidden))
		fail('no map in this Chromium (WebGL): the check needs one');
	for (let i = 0; i < 4 && !(await page.textContent('#style')).includes('Offline'); i++)
		await page.click('#style');
	if (!(await page.textContent('#style')).includes('Map: Offline'))
		fail('no Offline choice on the main map: ' + await page.textContent('#style'));
	for (let i = 0; i < 100 && tiles.length === 0; i++)
		await page.waitForTimeout(100);
	if (!tiles.some((t) => t.startsWith('/offline/2/')))
		fail('the main map\'s Offline choice asked for no tile of map 2');
	// no receiver any more: the area is the person's to choose on the full map
	await p.send({ k: 'view', link: 'idle', view: view(null) });
	tiles.length = 0;
	await page.click('#offopen');
	await page.waitForSelector('#fmoff:not([hidden])', { timeout: 8000 }).catch(() => fail('"Choose the area on the full map" did not open the panel'));
	if (!/^#\/fullmap\?offline=1$/.test(await page.evaluate(() => location.hash)))
		fail('the address: ' + await page.evaluate(() => location.hash));
	const list = await page.textContent('#offlist');
	if (!list.includes('Map 2: 121 KB, image'))
		fail('the saved map is not listed on the full map: ' + list);
	for (let i = 0; i < 100 && !tiles.some((t) => t.startsWith('/offline/2/')); i++)
		await page.waitForTimeout(100);
	if (!tiles.some((t) => t.startsWith('/offline/2/')))
		fail('the full map\'s Offline base asked for no tile of map 2');
	// the plan line and the download request: the full map's own area, from where it was left
	await page.waitForFunction(() => /^Zoom 12 to 15, at most \d+ tiles\.$/.test(document.getElementById('offplan').textContent), null, { timeout: 8000 })
		.catch(async () => fail('plan line: ' + await page.textContent('#offplan')));
	await page.fill('#offurl', ' https://example.org/m.pmtiles ');
	await page.selectOption('#offzoom', '2');
	await page.waitForFunction(() => /^Zoom 12 to 14,/.test(document.getElementById('offplan').textContent));
	await page.click('#offget');
	const get = (await posted('offline_get'))[0];
	if (!get || get.url !== 'https://example.org/m.pmtiles' || !get.region || get.region.min_zoom !== 12 || get.region.max_zoom !== 14
		|| !(get.region.min_lon < 100.5018 && 100.5018 < get.region.max_lon && get.region.min_lat < 13.7563 && 13.7563 < get.region.max_lat))
		fail('the download request is not the full map\'s area: ' + JSON.stringify(get));
	await p.send({ k: 'offline_job', job: { phase: 'tiles', done: 1024 * 1024, total: 4 * 1024 * 1024, tiles: 0 } });
	if (await page.isHidden('#offcancel') || await page.isHidden('#offprog') || !(await page.isDisabled('#offget')))
		fail('a running download shows no Cancel / progress, or Download is not disabled');
	if (await page.evaluate(() => document.getElementById('offprog').value) !== 0.25)
		fail('progress is not a quarter');
	// the main screen's line follows the same download (one owner of the state)
	const main = await page.evaluate(() => ({ t: document.getElementById('offmainjob').textContent, bar: !document.getElementById('offmainprog').hidden,
		v: document.getElementById('offmainprog').value }));
	if (main.t !== 'Downloading: 1.0 MB of 4.0 MB' || !main.bar || main.v !== 0.25)
		fail('the main screen\'s line does not show the download: ' + JSON.stringify(main));
	await page.click('#offcancel');
	if ((await posted('offline_cancel')).length !== 1)
		fail('Cancel posted nothing');
	await p.send({ k: 'offline', files, running: false, job: { phase: 'cancelled' } });
	if (!(await page.isHidden('#offcancel')) || (await page.textContent('#offjob')) !== 'Download cancelled.')
		fail('after the cancel: ' + await page.textContent('#offjob'));
	// delete: the button posts, and when the app says none is left both maps leave Offline
	await page.click('#offlist button');
	const del = (await posted('offline_delete'))[0];
	if (!del || del.id !== 2)
		fail('Delete posted ' + JSON.stringify(del));
	await p.send({ k: 'offline', files: [], running: false });
	if ((await page.textContent('#offlist')).trim() !== '')
		fail('the list still shows a map');
	await page.waitForFunction(() => !document.getElementById('style').textContent.includes('Offline'));
	if ((await page.textContent('#offsum')) !== 'Saved offline maps: 0')
		fail('the main screen\'s line after the delete: ' + await page.textContent('#offsum'));
	// the full map from its menu entry: the panel is closed, its button opens it
	await p.go('#/');
	await p.go('#/fullmap');
	await page.waitForSelector('#fmoffbtn');
	if (!(await page.isHidden('#fmoff')))
		fail('the panel is open without being asked for');
	await page.click('#fmoffbtn');
	if (await page.isHidden('#fmoff') || (await page.getAttribute('#fmoffbtn', 'aria-pressed')) !== 'true')
		fail('the Offline maps button does not open the panel');
	const errs = p.errors.filter((e) => !/Failed to load resource|ERR_|AJAXError|Failed to fetch/.test(e));
	if (errs.length)
		fail('page errors: ' + errs.join(' | '));
	console.log('ok: offline maps listed, drawn from /offline/ on both maps, downloaded by the full map\'s area, cancelled and deleted');
} finally {
	await h.close();
}
