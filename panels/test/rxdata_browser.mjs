// The Live data page over a fake of the service's live lines: one poll at a time, only the rows on the screen drawn,
// search, chips, a tapped line (paused, what it changed, who set each value), Resume, the whole 10 minutes of a 10 Hz
// receiver; text / hex / file sends, refusals, Save, copy, share, privacy of the trace; English and Japanese.
// Run: node test/rxdata_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
import { installLive, installUbx, liveAnswers, rxAnswers, sleepMs, until } from './support/rx_fake.mjs';

const GGA = '$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47';
const ANSWERS = { ...rxAnswers, ...liveAnswers };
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
const text = (p) => p.page.locator('#page').textContent();
const tc = (p, sel) => p.page.locator(sel).textContent();
const noOverflow = (p) => p.page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1);

async function open(o = {}) {
	const p = await h.open({ hash: '#/rxdata', answers: ANSWERS, ...o });
	await p.page.waitForSelector('#rx_list');
	await installUbx(p.page);
	await installLive(p.page);
	return p;
}

try {
	for (const vp of [{ width: 360, height: 640 }, { width: 412, height: 900 }, { width: 1280, height: 800 }]) {
		const w = vp.width;
		const p = await open({ viewport: vp });
		check((await text(p)).includes('No data from the receiver yet.'), `${w}: empty text`);
		await p.page.evaluate((r) => {
			for (let i = 0; i < 40; i++)
				window.__epoch(i);
			window.__bad = window.__line('rx', 'nmea', 'GNGGA', r, 'refused', 'checksum');
			window.__epoch(40);
		}, GGA);
		const before = await p.page.evaluate(() => window.__polls);
		await sleepMs(1050);
		const polls = (await p.page.evaluate(() => window.__polls)) - before;
		check(polls >= 3 && polls <= 5, `${w}: one poll per 250 ms, never stacked: ${polls}`);
		const drawn = await p.page.locator('#rx_list .lvr').count();
		check(drawn > 4 && drawn < 40, `${w}: only the rows on the screen are drawn: ${drawn}`);
		const end = () => p.page.evaluate(() => {
			const l = document.getElementById('rx_list');
			return l.scrollHeight - l.scrollTop - l.clientHeight;
		});
		check(await end() < 2, `${w}: the newest line is in sight: ${await end()}`);
		check((await tc(p, '.lvchips')).includes('GNGGA 42'), `${w}: a count per sentence`);
		check(await noOverflow(p), `${w}: nothing wider than the screen`);
		// search: a word for what changed, an id, refused; both words together
		await p.page.fill('#lv_find', 'refused');
		await sleepMs(300);
		check(await p.page.locator('#rx_list .lvr').count() === 1, `${w}: one refused line`);
		await p.page.fill('#lv_find', 'height gga');
		await sleepMs(300);
		const names = await p.page.locator('#rx_list .lvr .nm').allTextContents();
		check(names.length > 1 && names.every((n) => n === 'GNGGA'), `${w}: the GGAs that changed the height: ${names.slice(0, 5)}`);
		await p.page.click('#lv_nofind');
		await p.page.click('.lvchips button[data-word=GNGSA]');
		await sleepMs(300);
		check((await p.page.locator('#rx_list .lvr .nm').allTextContents()).every((n) => n === 'GNGSA'), `${w}: a chip shows its sentence only`);
		check((await p.page.inputValue('#lv_find')).toLowerCase().includes('gngsa'), `${w}: and writes its word into the box`);
		await p.page.click('.lvchips button[data-word=GNGSA]');
		await p.page.fill('#lv_find', 'nothinglikethis');
		await sleepMs(300);
		check((await tc(p, '#lv_empty')) === 'No line matches the search.', `${w}: nothing found is said`);
		await p.page.click('#lv_nofind');
		await sleepMs(300);
		// a tapped line: the view is paused, the bar changes its colour, what it changed
		const bar = () => p.page.evaluate(() => getComputedStyle(document.querySelector('#page .pagebar')).backgroundColor);
		const bar0 = await bar();
		await p.page.locator('#rx_list .lvr', { hasText: 'GNGGA' }).last().click();
		await p.page.waitForSelector('#lv_line:not([hidden])');
		await sleepMs(400);
		check(await bar() !== bar0, `${w}: the bar changes its colour while paused`);
		check(await p.page.locator('#lv_paused').isVisible(), `${w}: and says it is paused`);
		const lt = await tc(p, '#lv_line');
		check(lt.includes('GNGGA') && lt.includes('What it changed') && lt.includes('Altitude (MSL)') && lt.includes('Its fields'), `${w}: the line's story: ${lt.slice(0, 300)}`);
		check(await p.page.locator('[data-change=alt]').count() === 1, `${w}: old and new height`);
		const n0 = await p.page.evaluate(() => {
			for (let i = 41; i < 61; i++)
				window.__epoch(i);
			return document.getElementById('rx_list').scrollTop;
		});
		await sleepMs(700);
		check((await tc(p, '#lv_new')).includes('100'), `${w}: the lines that wait are counted: ${await tc(p, '#lv_new')}`);
		check(await p.page.evaluate(() => document.getElementById('rx_list').scrollTop) === n0, `${w}: a paused list does not move`);
		// every value then, and the line that set it
		await p.page.evaluate(() => {
			document.getElementById('lv_all').open = true;
		});
		await p.page.click('[data-value=lat]');
		await sleepMs(100);
		check((await tc(p, '#lv_line h2')).startsWith('GNRMC'), `${w}: a tapped value shows the line that set it: ${await tc(p, '#lv_line h2')}`);
		await p.page.click('#lv_line [data-step="1"]');
		check((await tc(p, '#lv_line h2')).startsWith('RTCM 1077'), `${w}: the next line`);
		check(await noOverflow(p), `${w}: the opened line fits`);
		await p.page.click('#lv_resume');
		await sleepMs(300);
		check(!(await p.page.locator('#lv_paused').isVisible()) && await end() < 2 && await bar() === bar0, `${w}: Resume goes on at the newest line`);
		check(!(await p.page.locator('#lv_line').isVisible()) && await p.page.locator('.lvr[aria-current]').count() === 0, `${w}: and closes the opened line`);
		// scrolled up = paused
		await p.page.evaluate(() => {
			document.getElementById('rx_list').scrollTop = 200;
		});
		await sleepMs(200);
		check(await p.page.locator('#lv_paused').isVisible(), `${w}: scrolling up pauses`);
		await p.page.click('#rx_pause');
		await sleepMs(200);
		check(!(await p.page.locator('#lv_paused').isVisible()), `${w}: the button in the tools resumes too`);
		// clear
		await p.page.click('#rx_clear');
		await sleepMs(300);
		check((await tc(p, '#lv_empty')) === 'No data from the receiver yet.' && await p.page.evaluate(() => window.__cleared) === 1, `${w}: Clear empties the list`);
		// leave the page: the polls stop, the bar's colour goes with it
		await p.page.click('#rx_pause');
		await p.go('#/');
		const after = await p.page.evaluate(() => window.__polls);
		await sleepMs(800);
		check((await p.page.evaluate(() => window.__polls)) === after, `${w}: no poll after the page closed`);
		check(!(await p.page.evaluate(() => document.documentElement.classList.contains('livepaused'))), `${w}: no colour left behind`);
		const dl = (await p.page.evaluate(() => window.__dlog || [])).join('\n');
		check(!/4807|18\.8|0990/.test(dl), `${w}: PRIVACY: no line reached the trace: ${dl}`);
		check(!p.errors.length, `${w}: page errors: ${p.errors.join(' | ')}`);
		await p.close();
	}

	// the last 10 minutes of a 10 Hz receiver, with new epochs all the while: whole, quick, still at the end
	{
		const p = await open();
		await p.page.evaluate(() => {
			for (let i = 0; i < 8000; i++)
				window.__epoch(i);
			let i = 8000;
			window.__ticker = setInterval(() => window.__epoch(i++), 100);
			window.__gaps = [];
			let last = performance.now();
			const f = () => {
				const n = performance.now();
				window.__gaps.push(n - last);
				last = n;
				requestAnimationFrame(f);
			};
			requestAnimationFrame(f);
		});
		await sleepMs(9000);
		const r = await p.page.evaluate(() => {
			const l = document.getElementById('rx_list'), g = window.__gaps.slice(5).sort((a, b) => a - b);
			return { rows: l.querySelector('.lvrows').clientHeight / 48, end: l.scrollHeight - l.scrollTop - l.clientHeight, nodes: l.querySelectorAll('.lvr').length, p99: g[Math.floor(g.length * 0.99)], max: g[g.length - 1] };
		});
		console.log('10 Hz, full list:', JSON.stringify(r));
		check(r.rows === 40000 && r.end < 2 && r.nodes < 50, `the whole 10 minutes, at the end: ${JSON.stringify(r)}`);
		check(r.p99 < 100, `frames keep coming: ${JSON.stringify(r)}`);
		const t0 = Date.now();
		await p.page.fill('#lv_find', 'height');
		await sleepMs(50);
		check(Date.now() - t0 < 1500, `a search of 40,000 lines: ${Date.now() - t0} ms`);
		await p.page.evaluate(() => {
			window.__gaps.length = 0;
		});
		await sleepMs(5000); // the search stays while the lines go on
		const sg = await p.page.evaluate(() => {
			const g = window.__gaps.slice(5).sort((a, b) => a - b);
			return { p50: g[Math.floor(g.length * 0.5)], p99: g[Math.floor(g.length * 0.99)], max: g[g.length - 1] };
		});
		console.log('10 Hz, full list, a search typed:', JSON.stringify(sg));
		check(sg.p99 < 100, `frames keep coming under a search: ${JSON.stringify(sg)}`);
		await p.page.click('#lv_nofind');
		// the finger meets the line it aimed at, at 10 Hz
		for (let k = 0; k < 5; k++) {
			await sleepMs(150);
			const b = await p.page.evaluate(() => {
				const l = document.getElementById('rx_list').getBoundingClientRect(), e = document.elementFromPoint(l.left + 60, l.top + l.height / 2).closest('.lvr');
				return { x: l.left + 60, y: l.top + l.height / 2, seq: e.dataset.seq };
			});
			await p.page.mouse.move(b.x, b.y);
			await p.page.mouse.down();
			const under = await p.page.evaluate((q) => document.elementFromPoint(q.x, q.y).closest('.lvr').dataset.seq, b);
			await sleepMs(300);
			await p.page.mouse.up();
			await sleepMs(50);
			const got = await p.page.evaluate(() => document.querySelector('.lvr[aria-current]')?.dataset.seq);
			check(got === under, `tap ${k}: the line under the finger: ${got} for ${under}`);
			await p.page.click('#lv_resume');
		}
		check(!p.errors.length, `10 Hz: page errors: ${p.errors.join(' | ')}`);
		await p.close();
	}

	// opened at a line from the main screen's card
	{
		const p = await h.open({ answers: ANSWERS });
		await installLive(p.page);
		await p.page.evaluate(() => {
			for (let i = 0; i < 100; i++)
				window.__epoch(i);
		});
		await p.go('#/rxdata?line=204');
		await p.page.waitForSelector('#lv_line:not([hidden])');
		check((await tc(p, '#lv_line h2')).startsWith('GNRMC') && await p.page.locator('.lvr[data-seq="204"][aria-current]').count() === 1, `a link to a line opens it paused: ${await tc(p, '#lv_line h2')}`);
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
		await p.page.evaluate(() => {
			window.__line('rx', 'nmea', 'GPTXT', window.__cs('GPTXT,01,01,02,13.7563000 N 100.5018000 E'));
			window.__line('tx', 'nmea', 'PQTM', '$PQTMCFGSVIN');
		});
		await sleepMs(400);
		await p.page.click('#rx_share');
		check((await p.text('dialog')).includes('They hold positions'), 'the share says what is in it');
		await p.page.click('dialog button.main');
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
		await p.page.evaluate(() => window.__epoch(1));
		await sleepMs(500);
		const t = await text(p);
		check(t.includes('ライブデータ'), `ja ${vp.width}: the title in Japanese`);
		check(!t.includes('Pause') && !t.includes('Save to a file'), `ja ${vp.width}: the status line in Japanese`);
		check(t.includes('GNGGA'), `ja ${vp.width}: the line is shown`);
		check(await noOverflow(p), `ja ${vp.width}: nothing wider than the screen`);
		await p.page.click('#rx_send_open');
		check(await noOverflow(p), `ja ${vp.width}: the send box fits`);
		check(!p.errors.length, `ja ${vp.width}: page errors: ${p.errors.join(' | ')}`);
		await p.close();
	}
	if (!failed)
		console.log('ok: Live data page (poll, search, pause, line, 10 Hz, sends, refusals, Save, decode, privacy; EN/JA, 412/1280 px)');
} finally {
	await h.close();
}
