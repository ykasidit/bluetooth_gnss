// The Receiver data page over a fake Java tap (as test/rx_data_test.dart "page" and the wp15 decode test): lines by
// a single-flight poll and the tap closed with the page, filter, pause, clear, the 2000-line cap, text / hex / file
// sends, refusals, Save, decoded fields, privacy of the trace; English and Japanese, 412 px and 1280 px.
// Run: node test/rxdata_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
import { installUbx, rxAnswers, sleepMs, until } from './support/rx_fake.mjs';
import { navPvt } from './support/rx_frames_samples.mjs';

const GGA = '$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47';
const RMC = '$GNRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W*7B';
const h = await harness();
let failed = 0;
const fail = (m) => {
	failed++;
	console.log('FAIL: ' + m);
	process.exitCode = 1;
};
const check = (cond, m) => {
	if (!cond)
		fail(m);
};
const queue = (p, lines) => p.page.evaluate((l) => {
	window.__rxq = [...(window.__rxq || []), ...l];
}, lines);
const text = (p) => p.page.locator('#page').textContent();
const tc = (p, sel) => p.page.locator(sel).textContent();
const noOverflow = (p) => p.page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1);

async function open(o = {}) {
	const p = await h.open({ hash: '#/rxdata', answers: rxAnswers, ...o });
	await p.page.waitForSelector('#rx_list');
	await installUbx(p.page);
	return p;
}

try {
	for (const vp of [{ width: 412, height: 900 }, { width: 1280, height: 800 }]) {
		const w = vp.width;
		// lines arrive by a poll, one at a time; the tap closes with the page
		const p = await open({ viewport: vp });
		await until(p.page, () => window.__tapOpen === true);
		check((await text(p)).includes('No data from the receiver yet.'), `${w}: empty text`);
		await queue(p, [{ k: 'nmea', id: 'GPGGA', t: GGA, cs: 1, ts: Date.now() }, { k: 'ubx', id: 'UBX ACK-ACK', t: 'B5 62 05 01 02 00 06 01 0F 38', i: 'accepted: CFG-MSG' }]);
		const before = await p.page.evaluate(() => window.__polls);
		await sleepMs(1050);
		const polls = (await p.page.evaluate(() => window.__polls)) - before;
		check(polls >= 3 && polls <= 5, `${w}: one poll per 250 ms, never stacked: ${polls}`);
		let t = await text(p);
		check(t.includes('4807.038'), `${w}: the NMEA line is shown`);
		check(t.includes('accepted: CFG-MSG'), `${w}: the frame's info line is shown`);
		check(t.includes('GPGGA  1  '), `${w}: the per-sentence count chip`);
		check(t.includes('Connected. Tap a UBX or RTCM line'), `${w}: the status line`);
		check(await noOverflow(p), `${w}: nothing wider than the screen`);
		// filter
		await p.page.click('.chips button:text-is("GPGGA  1  0.0/s"), .chips button:has-text("GPGGA  1")');
		await queue(p, [{ k: 'nmea', id: 'GNRMC', t: RMC, cs: 1 }]);
		await sleepMs(400);
		t = await p.text('#rx_list');
		check(!t.includes('$GNRMC'), `${w}: the filter hides other sentences`);
		await p.page.click('.chips button:has-text("GPGGA")');
		await sleepMs(300);
		check((await p.text('#rx_list')).includes('$GNRMC'), `${w}: tap again shows all`);
		// pause
		await p.page.click('#rx_pause');
		await queue(p, [{ k: 'text', id: 'text', t: 'NEW LINE WHILE PAUSED' }]);
		await sleepMs(600);
		check(!(await p.text('#rx_list')).includes('NEW LINE WHILE PAUSED'), `${w}: a paused list shows no new line`);
		check((await p.text('#rx_follow')) === 'Show new lines (1)', `${w}: the follow button counts it: ${await p.text('#rx_follow')}`);
		await p.page.click('#rx_follow');
		await sleepMs(300);
		check((await p.text('#rx_list')).includes('NEW LINE WHILE PAUSED'), `${w}: Show new lines shows it`);
		// decoded fields of a tapped frame
		await queue(p, [{ k: 'ubx', id: 'UBX NAV-PVT', t: navPvt }]);
		await sleepMs(500);
		check((await p.text('#rx_list')).includes('(+36 bytes)'), `${w}: the frame line shows 64 bytes`);
		await p.page.click('#rx_list button.ln:has-text("(+36 bytes)")');
		await p.page.waitForSelector('dialog .rxdec');
		const dt = await tc(p, 'dialog');
		check(dt.includes('UBX NAV-PVT') && dt.includes('lat  32.0658325 deg') && dt.includes('Checksum  OK'), `${w}: the decoded fields: ${dt.slice(0, 200)}`);
		await p.page.click('dialog button:has-text("Close")');
		await sleepMs(100);
		check(await p.page.locator('dialog').count() === 0, `${w}: Close closes the dialog`);
		// clear
		await p.page.click('#rx_clear');
		await sleepMs(300);
		check((await p.text('#rx_list')).includes('No data from the receiver yet.'), `${w}: Clear empties the list`);
		check(!(await p.text('.chips')).includes('GPGGA'), `${w}: Clear empties the counts`);
		// the cap
		await p.page.evaluate((g) => {
			for (let r = 0; r < 6; r++)
				window.__rxq.push(...Array.from({ length: 1000 }, () => ({ k: 'nmea', id: 'GPGGA', t: g, cs: 1 })));
		}, GGA);
		await sleepMs(800);
		const n = await p.page.locator('#rx_list .ln').count();
		check(n === 2000, `${w}: at most 2000 lines kept: ${n}`);
		check((await tc(p, '.chips')).includes('GPGGA  6000'), `${w}: the count keeps every line`);
		// leave the page: the tap closes, the polls stop
		await p.go('#/');
		await until(p.page, () => window.__tapOpen === false);
		const after = await p.page.evaluate(() => window.__polls);
		await sleepMs(800);
		check((await p.page.evaluate(() => window.__polls)) === after, `${w}: no poll after the page closed`);
		const dl = (await p.page.evaluate(() => window.__dlog || [])).join('\n');
		check(!/4807|01131|32\.065|GPGGA,/.test(dl), `${w}: PRIVACY: no line reached the trace: ${dl}`);
		check(!p.errors.length, `${w}: page errors: ${p.errors.join(' | ')}`);
		await p.close();
	}

	// sends: text with checksum and CR LF, hex with the u-blox checksum
	{
		const p = await open();
		await p.page.click('#rx_send_open');
		await p.page.fill('#rx_input', '$PQTMCFGSVIN,W,2,0,0,-1234567.8901,5432109.8765,1234567.1234');
		check((await p.text('#rx_preview')).startsWith('Sends: $PQTMCFGSVIN'), 'the exact bytes are shown before sending');
		await sleepMs(300);
		await p.page.click('#rx_send');
		await until(p.page, () => (window.__sent || []).length === 1);
		const s = await p.page.evaluate(() => window.__sent[0]);
		check(s.kind === 'text' && s.text.startsWith('$PQTMCFGSVIN,W,2') && /\*[0-9A-F]{2}\r\n$/.test(s.text), `text send: ${JSON.stringify(s)}`);
		await sleepMs(100);
		check((await p.text('#rx_note')) === `Sent ${s.text.length} bytes.`, `the result: ${await p.text('#rx_note')}`);
		await p.page.click('button[data-mode=hex]');
		await p.page.click('#rx_ubxcs');
		await p.page.fill('#rx_input', 'B5 62 0A 04 00 00');
		await p.page.click('#rx_send');
		await until(p.page, () => window.__sent.length === 2);
		const x = await p.page.evaluate(() => window.__sent[1]);
		check(x.kind === 'hex' && x.hex === 'B5 62 0A 04 00 00 0E 34', `hex send: ${JSON.stringify(x)}`);
		await p.page.fill('#rx_input', 'B5 6');
		check((await p.text('#rx_preview')).includes('two digits'), 'a bad hex says why');
		// Send a file: confirmed first, in parts, one trace line without the name
		const file = 'CFG-RATE - 06 08 06 00 E8 03 01 00 01 00\nCFG-RATE - 06 08 06 00 C8 00 01 00 01 00\n';
		await p.page.evaluate((f) => {
			window.__pick = { name: 'my_base_4807N.txt', data: { $b64: btoa(f) } };
		}, file);
		await p.page.click('#rx_send_file');
		await p.page.waitForSelector('dialog');
		const d = await p.text('dialog');
		check(d.includes('Send my_base_4807N.txt?') && d.includes('2 u-blox CFG messages'), `file confirmation: ${d}`);
		await p.page.click('dialog button.main');
		await until(p.page, () => window.__sent.length === 4);
		await sleepMs(200);
		const fs = await p.page.evaluate(() => window.__sent.slice(2));
		check(fs.every((e) => e.kind === 'file') && fs[0].hex === 'B5 62 06 08 06 00 E8 03 01 00 01 00 01 39', `file parts: ${JSON.stringify(fs)}`);
		check((await p.text('#rx_note')).startsWith('Sent the file: 2 parts'), `file result: ${await p.text('#rx_note')}`);
		let dl = await p.page.evaluate(() => window.__dlog || []);
		check(dl.includes('receiver data: sent a file to the receiver (2 parts, 28 bytes)'), `one trace line: ${dl}`);
		check(!dl.join().includes('4807N') && !dl.join().includes('PQTM') && !dl.join().includes('1234567'), 'PRIVACY: no name or command in the trace');
		await p.page.evaluate(() => {
			window.__pick = null;
		});
		await p.page.click('#rx_send_file');
		await sleepMs(300);
		check(await p.page.locator('dialog').count() === 0, 'a cancelled pick opens nothing');
		await p.page.evaluate(() => {
			window.__pick = { error: 'too_big' };
		});
		await p.page.click('#rx_send_file');
		await sleepMs(300);
		check((await p.text('#rx_note')).includes('larger than 64 KB'), 'a too big file says so');
		check((await p.page.evaluate(() => window.__sent.length)) === 4, 'nothing more was sent');
		// no link that takes writes: refused and said why
		await p.page.evaluate(() => {
			window.__conn = false;
		});
		await sleepMs(400);
		check((await p.text('#rx_send_why')) === 'Connect the receiver to send to it.', 'not connected says why');
		check(await p.page.locator('#rx_send').isDisabled(), 'no Send while not connected');
		await p.page.evaluate(() => {
			window.__conn = true;
			window.__wr = false;
		});
		await sleepMs(400);
		check((await p.text('#rx_send_why')).includes('does not write to a Bluetooth LE receiver'), 'a BLE link says why');
		check(await p.page.locator('#rx_send').isDisabled(), 'no Send on a link that takes no writes');
		await p.page.evaluate(() => {
			window.__wr = true;
		});
		await sleepMs(400);
		check(!(await p.page.locator('#rx_send').isDisabled()), 'Send again once writes are taken');
		// Save: the receiver log for this session and the next ones
		check((await p.text('#rx_save')) === 'Off: nothing is saved.', 'Save off');
		await p.page.click('[data-key=log_bt_rx] input');
		await until(p.page, () => window.__rxLog && window.__rxLog.on === true);
		check((await p.prefs()).log_bt_rx === true, 'Save stored');
		const types = await p.page.evaluate(() => window.__rxLog.types);
		check(types && types.rec_csv === true && types.rec_gpx === false, `rx_log_set types: ${JSON.stringify(types)}`);
		await p.event('engine', { logfile_rx: '2026-12-08_10-00-00_rx.txt', logfile_rx_n_bytes: 52000 });
		await sleepMs(100);
		check((await p.text('#rx_save')).startsWith('Saving to 2026-12-08_10-00-00_rx.txt (52 kB) in Internal storage: Android/data/'), `Saving: ${await p.text('#rx_save')}`);
		await p.event('engine', { logfile_paused: true });
		await sleepMs(100);
		check((await p.text('#rx_save')).startsWith('Paused: nothing is saved to 2026-12-08_10-00-00_rx.txt'), `Paused: ${await p.text('#rx_save')}`);
		await p.page.click('[data-key=log_bt_rx] input');
		await until(p.page, () => window.__rxLog.on === false);
		check((await p.prefs()).log_bt_rx === false, 'Save off stored');
		// copy and share run their real paths; nothing of them reaches the trace
		await queue(p, [{ k: 'decoded', id: 'NAV-PVT', t: '3D, 11 sats, 13.7563000 N 100.5018000 E' }]);
		await sleepMs(400);
		await p.page.click('#rx_share');
		await until(p.page, () => !!window.__shared);
		const sh = await p.page.evaluate(() => [window.__written, window.__shared]);
		check(sh[0].dir === 'share_tmp' && /^receiver_data_\d{8}-\d{4}\.txt$/.test(sh[0].name) && sh[1].mime === 'text/plain', `share: ${JSON.stringify(sh[1])}`);
		check(atob(sh[0].b64).includes('13.7563000'), 'the shared file holds the lines');
		dl = await p.page.evaluate(() => window.__dlog || []);
		check(!/13\.756|100\.501/.test(dl.join()), 'PRIVACY: the shared lines are not in the trace');
		check(!p.errors.length, `page errors: ${p.errors.join(' | ')}`);
		await p.close();
	}

	// Japanese, 412 and 1280
	for (const vp of [{ width: 412, height: 900 }, { width: 1280, height: 800 }]) {
		const p = await open({ prefs: { app_lang: 'ja' }, viewport: vp });
		await queue(p, [{ k: 'nmea', id: 'GPGGA', t: GGA, cs: -1 }]);
		await sleepMs(500);
		const t = await text(p);
		check(t.includes('受信機のデータ'), `ja ${vp.width}: the title in Japanese`);
		check(!t.includes('Tap a UBX or RTCM line'), `ja ${vp.width}: the status line in Japanese`);
		check(t.includes('4807.038'), `ja ${vp.width}: the line is shown`);
		check(await noOverflow(p), `ja ${vp.width}: nothing wider than the screen`);
		await p.page.click('#rx_send_open');
		check(await noOverflow(p), `ja ${vp.width}: the send box fits`);
		check(!p.errors.length, `ja ${vp.width}: page errors: ${p.errors.join(' | ')}`);
		await p.close();
	}
	if (!failed)
		console.log('ok: Receiver data page (poll, filter, pause, clear, cap, sends, refusals, Save, decode, privacy; EN/JA, 412/1280 px)');
} finally {
	await h.close();
}
