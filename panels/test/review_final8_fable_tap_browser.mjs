// Final review round 8 (reviewer Fable) F4: a u-center configuration file being sent from the main screen's u-blox card
// stops half way when the person opens Receiver data to watch it. The card (ublox-run.js ubxRun) and the Receiver data
// page (pages/rxdata.js pollRun) read the one Java tap (rx_tap: a poll hands over the lines and empties it, an open
// drains it): the page's rx_tap_open throws away what waits and each of its 250 ms polls takes the lines of that
// moment, so sooner or later the card never sees one ACK, says "no answer within 2 s" and stops - with the messages
// before it already in the receiver (a half applied configuration). The fake tap below is Java's: one queue, emptied
// by whoever polls. The receiver answers every message with ACK-ACK at once.
// Run: node test/review_final8_fable_tap_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, VIEW, review } from './support/review_final5_opus.mjs';
import { installUbx, rxAnswers } from './support/rx_fake.mjs';

const N = 40;
await review(async ({ h, check }) => {
	const p = await h.open({ prefs: { exp_on: true, exp_ublox: true }, answers: { ...ANSWERS, ...rxAnswers }, viewport: PHONE });
	await installUbx(p.page);
	await p.send(VIEW);
	await p.event('engine', { lat: 35.68, lon: 139.76, rx_fw: 'ROM CORE 3.01 (107888)', rx_hw: '00080000', rx_protver: '18.00' });
	await p.page.waitForSelector('#ubloxcard [data-key=ubx_file_send]', { state: 'visible' });
	await p.page.evaluate((n) => {
		const lines = [];
		for (let i = 0; i < n; i++)
			lines.push(`CFG-RATE - 06 08 06 00 ${(100 + i).toString(16).toUpperCase().padStart(2, '0')} 00 01 00 01 00`);
		window.__settingsPick = { text: lines.join('\r\n') + '\r\n' };
		window.__reply = (d) => [window.__ack(d, true)]; // the receiver accepts every message
	}, N);
	await p.page.click('#ubloxcard [data-key=ubx_file_send]');
	await p.page.waitForSelector('dialog button.main');
	check((await p.page.locator('dialog').textContent()).includes(`Send ${N} messages from the file?`), `the file's ${N} messages are offered (premise)`);
	await p.page.click('dialog button.main');
	await p.page.waitForFunction(() => (window.__sent || []).length >= 3); // the file is on its way
	await p.go('#/rxdata'); // the person opens Receiver data to watch
	await p.page.waitForSelector('#rx_copy');
	await p.page.waitForFunction(() => (window.__dlog || []).some((l) => l.startsWith('u-blox config file:')), null, { timeout: 40000 });
	const line = await p.page.evaluate(() => window.__dlog.find((l) => l.startsWith('u-blox config file:')));
	const sent = await p.page.evaluate(() => window.__sent.filter((s) => s.kind === 'ublox_file').length);
	check(sent === N && / all accepted$/.test(line), `every message of the file reaches a receiver that accepts each one, also with Receiver data open: ${sent} of ${N} sent, "${line}"`);
	await p.close();
});
