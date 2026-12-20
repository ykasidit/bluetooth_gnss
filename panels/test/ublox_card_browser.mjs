// The u-blox receiver card (panels/ublox-card.js mountUbloxCard) over a fake Java tap, as test/ublox_cfg_test.dart
// "card", test/ublox_file_test.dart "card" and the u-blox base part of test/wp17_test.dart: hidden without MON-VER,
// exact bytes shown before Send, sent as kind ublox / ublox_file / ublox_base, ACK / NAK / no answer / no writes,
// the Gen 9 port, the experimental gates, the trace lines; English and Japanese, 412 px and 1280 px.
// Run: node test/ublox_card_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
import { installUbx, rxAnswers, sleepMs, until } from './support/rx_fake.mjs';

const EXP = { exp_on: true, exp_ublox: true, exp_ublox_base: true };
const LEGACY = { rx_fw: 'ROM CORE 3.01 (107888)', rx_hw: '00080000', rx_protver: '18.00' };
const h = await harness();
let failed = 0;
const check = (cond, m) => {
	if (!cond) {
		failed++;
		console.log('FAIL: ' + m);
		process.exitCode = 1;
	}
};
// the main screen has its own u-blox card (main-connect.js): every id is looked up inside the test's host
const card = (p) => p.page.locator('#ubxhost').textContent();

async function open(o = {}) {
	const p = await h.open({ answers: rxAnswers, prefs: EXP, ...o });
	await installUbx(p.page);
	await p.page.evaluate(async () => {
		const m = await import('./ublox-card.js');
		const host = document.createElement('div');
		host.id = 'ubxhost';
		document.getElementById('page-main').append(host);
		window.__ubxAc = new AbortController();
		m.mountUbloxCard(host, window.__ubxAc.signal);
	});
	return p;
}
const ackAll = (p, ok = true) => p.page.evaluate((k) => {
	window.__reply = (d) => [window.__ack(d, k)];
}, ok);
const confirmSend = (p) => p.page.click('dialog button.main');
const lastDlog = (p, prefix) => p.page.evaluate((x) => (window.__dlog || []).filter((l) => l.startsWith(x)), prefix);

try {
	for (const vp of [{ width: 412, height: 900 }, { width: 1280, height: 800 }]) {
		const w = vp.width;
		const p = await open({ viewport: vp });
		check((await card(p)) === '', `${w}: hidden without MON-VER`);
		await p.event('engine', { rx_model: 'ZED-F9P', rx_fw: 'HPG 1.32', rx_protver: '27.31' });
		await sleepMs(100);
		let t = await card(p);
		check(t.includes('u-blox receiver') && t.includes('CFG-VALSET') && t.includes('UART1'), `${w}: shown with MON-VER: ${t.slice(0, 120)}`);
		check(await p.page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1), `${w}: the card fits the screen`);
		// a fix event without the MON-VER keys: unknown, the card goes
		await p.event('engine', { lat: 1, lon: 2 });
		await sleepMs(100);
		check((await card(p)) === '', `${w}: a fix event that leaves them out hides it (absent is unknown)`);
		// legacy 5 Hz: exact bytes, kind ublox, ACK, trace without bytes, tap closed after
		await p.event('engine', LEGACY);
		await ackAll(p);
		await p.page.click('#ubxhost button:text-is("5 Hz")');
		await p.page.waitForSelector('dialog');
		check((await p.page.locator('dialog').textContent()).includes('CFG-RATE: B5 62 06 08 06 00 C8 00 01 00 01 00 DE 6A'), `${w}: the exact bytes first`);
		await confirmSend(p);
		await until(p.page, () => document.querySelector('#ubxhost #ubx_result') && /accepted by the receiver/.test(document.querySelector('#ubxhost #ubx_result').textContent));
		const sent = await p.page.evaluate(() => window.__sent);
		check(sent.length === 1 && sent[0].kind === 'ublox' && sent[0].hex === 'B5 62 06 08 06 00 C8 00 01 00 01 00 DE 6A', `${w}: sent: ${JSON.stringify(sent)}`);
		check((await p.text('#ubxhost #ubx_result')).startsWith('Output rate 5 Hz: accepted by the receiver'), `${w}: the result line`);
		await sleepMs(100);
		check((await p.page.evaluate(() => window.__tapOpen)) === false, `${w}: the tap closed after the answer`);
		const lg = await lastDlog(p, 'u-blox config:');
		check(lg.length === 1 && lg[0] === 'u-blox config: CFG-RATE (14 bytes): accepted', `${w}: trace line: ${lg}`);
		check(!(await p.page.evaluate(() => (window.__dlog || []).join()))?.includes('C8 00'), `${w}: no bytes in the trace`);
		// Cancel sends nothing; a NAK is refused
		await p.page.click('#ubxhost [data-msg=gst] button:text-is("On")');
		await p.page.waitForSelector('dialog');
		check((await p.page.locator('dialog').textContent()).includes('CFG-MSG: B5 62 06 01 03 00 F0 07 01 02 1E'), `${w}: GST on, current port`);
		await p.page.click('dialog button:text-is("Cancel")');
		await sleepMs(100);
		check((await p.page.evaluate(() => window.__sent.length)) === 1, `${w}: Cancel sends nothing`);
		await ackAll(p, false);
		await p.page.click('#ubxhost [data-msg=gst] button:text-is("On")');
		await confirmSend(p);
		await until(p.page, () => /refused by the receiver/.test(document.querySelector('#ubxhost #ubx_result').textContent));
		check((await p.text('#ubxhost #ubx_result')).startsWith('GST on: refused by the receiver'), `${w}: NAK`);
		// a Bluetooth LE link takes no writes
		await p.page.evaluate(() => {
			window.__sendStatus = 'no_writes';
		});
		await p.page.click('#ubxhost button:text-is("Save to flash")');
		await confirmSend(p);
		await until(p.page, () => /Bluetooth LE/.test(document.querySelector('#ubxhost #ubx_result').textContent));
		check((await p.text('#ubxhost #ubx_result')).includes('only reads from a Bluetooth LE receiver'), `${w}: no writes says why`);
		const lg2 = await lastDlog(p, 'u-blox config:');
		check(lg2[lg2.length - 1] === 'u-blox config: CFG-CFG (21 bytes): not sent (no_writes)', `${w}: ${lg2}`);
		check(!p.errors.length, `${w}: page errors: ${p.errors.join(' | ')}`);
		await p.close();
	}

	// Gen 9: the port choice changes the key; no answer is reported
	{
		const p = await open();
		await p.event('engine', { rx_model: 'NEO-M9N', rx_protver: '32.01' });
		await sleepMs(100);
		await p.page.click('#ubxhost button[data-port=usb]');
		check((await p.page.getAttribute('#ubxhost button[data-port=usb]', 'aria-pressed')) === 'true', 'USB chosen');
		await p.page.click('#ubxhost [data-msg=gsv] button:text-is("On")');
		await confirmSend(p);
		await until(p.page, () => /no answer/.test((document.querySelector('#ubxhost #ubx_result') || {}).textContent || ''), null, 6000);
		const s = await p.page.evaluate(() => window.__sent[0].hex);
		check(s.split(' ').slice(10, 15).join(' ') === 'C7 00 91 20 01', `the USB key: ${s}`);
		check((await p.text('#ubxhost #ubx_result')).startsWith('GSV on: sent, no answer'), 'no answer');
		// an unknown protocol version offers nothing
		await p.event('engine', { rx_fw: 'X', rx_protver: 'abc' });
		await sleepMs(100);
		const t = await card(p);
		check(t.includes('offers no settings') && !t.includes('5 Hz'), 'unknown protocol');
		await p.close();
	}

	// the u-center file: every message shown with its bytes, sent one at a time as ublox_file
	{
		const p = await open();
		await p.event('engine', LEGACY);
		const mon = [...Array.from('ROM CORE 3.01 (107888)', (c) => c.charCodeAt(0)), ...new Array(8).fill(0), ...Array.from('00080000', (c) => c.charCodeAt(0)), 0, 0];
		const hx = (b) => b.map((x) => x.toString(16).toUpperCase().padStart(2, '0')).join(' ');
		const m8 = [`MON-VER - ${hx([0x0a, 0x04, mon.length, 0, ...mon])}`, 'CFG-ANT - 06 13 04 00 1B 00 8B A9', 'CFG-MSG - 06 01 08 00 F0 00 01 01 00 01 01 00',
			'CFG-PRT - 06 00 14 00 01 00 00 00 C0 08 00 00 80 25 00 00 07 00 03 00 00 00 00 00', 'CFG-RATE - 06 08 06 00 E8 03 01 00 01 00', ''].join('\r\n');
		await p.page.evaluate((f) => {
			window.__settingsPick = { text: f };
		}, m8);
		await ackAll(p);
		await p.page.click('#ubxhost [data-key=ubx_file_send]');
		await p.page.waitForSelector('dialog');
		const d = await p.page.locator('dialog').textContent();
		check(d.includes('Send 4 messages from the file?') && d.includes('ROM CORE 3.01 (107888) / 00080000') && d.includes('CFG-RATE: B5 62 06 08 06 00 E8 03 01 00 01 00 01 39')
			&& d.includes('Line 5: CFG-RATE'), `file confirmation: ${d.slice(0, 300)}`);
		await confirmSend(p);
		await until(p.page, () => /all 4 messages accepted/.test((document.querySelector('#ubxhost #ubx_result') || {}).textContent || ''));
		const kinds = await p.page.evaluate(() => [...new Set(window.__sent.map((x) => x.kind))]);
		check(kinds.length === 1 && kinds[0] === 'ublox_file' && (await p.page.evaluate(() => window.__sent.length)) === 4, `file sends: ${kinds}`);
		const lg = await lastDlog(p, 'u-blox config file:');
		check(lg.length === 1 && lg[0].endsWith('all accepted') && !lg[0].includes('E8 03'), `file trace: ${lg}`);
		// a file with problems lists them and sends nothing; too big
		await p.page.evaluate(() => {
			window.__sent = [];
			window.__settingsPick = { text: 'CFG-RATE - 06 08 06 00 E8 03 01 00 01\nNAV-PVT - 01 07 00 00' };
		});
		await p.page.click('#ubxhost [data-key=ubx_file_send]');
		await p.page.waitForSelector('dialog');
		check((await p.page.locator('dialog .ubx_file_problem').count()) === 2, 'two problems listed');
		await p.page.click('dialog button:text-is("OK")');
		await sleepMs(100);
		check((await p.page.evaluate(() => window.__sent.length)) === 0, 'a bad file sends nothing');
		check((await lastDlog(p, 'u-blox config file: refused, 2 problems')).length === 1, 'refused file trace line');
		await p.page.evaluate(() => {
			window.__settingsPick = { error: 'too_big' };
		});
		await p.page.click('#ubxhost [data-key=ubx_file_send]');
		await sleepMs(200);
		check((await p.text('#ubxhost #ubx_result')).includes('larger than 1 MB'), 'too big file');
		// base: survey-in shows the exact bytes, then goes as ublox_base
		await p.event('engine', { rx_model: 'ZED-F9P', rx_protver: '27.31' });
		await sleepMs(100);
		await p.page.click('#ubxhost [data-key=svin_start]');
		await p.page.waitForSelector('dialog');
		check((await p.page.locator('dialog').textContent()).includes('B5 62 06 8A'), 'base: the exact bytes first');
		await confirmSend(p);
		await until(p.page, () => /accepted/.test((document.querySelector('#ubxhost #ubx_base_result') || {}).textContent || ''));
		const b = await p.page.evaluate(() => window.__sent[0]);
		check(b.kind === 'ublox_base' && b.hex.startsWith('B5 62 06 8A'), `base send: ${JSON.stringify(b)}`);
		await p.page.fill('#ubxhost #nf_fix_lat', '91');
		await p.page.click('#ubxhost [data-key=fix_send]');
		await sleepMs(100);
		check((await p.text('#ubxhost #ubx_base_result')) === 'Check the numbers: one is empty or out of range.', 'a bad position says so');
		check((await p.page.locator('dialog').count()) === 0, 'and asks nothing');
		check(!p.errors.length, `page errors: ${p.errors.join(' | ')}`);
		await p.close();
	}

	// experimental gates: off = the hints, no writes
	{
		const p = await open({ prefs: {} });
		await p.event('engine', LEGACY);
		await sleepMs(100);
		check((await p.page.locator('#ubxhost #exp_ublox_off').count()) === 1 && (await p.page.locator('[data-key=ubx_file_send]').count()) === 0, 'u-blox writes off');
		check((await p.page.locator('#ubxhost #exp_ublox_base_off').count()) === 1 && (await p.page.locator('[data-key=svin_start]').count()) === 0, 'base off');
		await p.page.evaluate(() => window.__ubxAc.abort());
		check((await card(p)) === '', 'the signal ends the card');
		await p.close();
	}

	// Japanese
	for (const vp of [{ width: 412, height: 900 }, { width: 1280, height: 800 }]) {
		const p = await open({ prefs: { ...EXP, app_lang: 'ja' }, viewport: vp });
		await p.event('engine', LEGACY);
		await sleepMs(100);
		const t = await card(p);
		check(t.includes('u-blox 受信機') && !t.includes('Output rate'), `ja ${vp.width}: Japanese card`);
		check(await p.page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1), `ja ${vp.width}: fits`);
		check(!p.errors.length, `ja: page errors: ${p.errors.join(' | ')}`);
		await p.close();
	}
	if (!failed)
		console.log('ok: u-blox card (MON-VER gate, bytes before Send, ACK / NAK / no answer / no writes, port, u-center file, base, gates; EN/JA, 412/1280 px)');
} finally {
	await h.close();
}
