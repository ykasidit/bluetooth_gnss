// The Septentrio receiver page over a fake Java tap (as test/wp17_test.dart "Septentrio page"): off = every button
// greyed with the way to turn it on; on = the exact text before Send, kind septentrio, the reply, a refusal, the
// number check; the trace names commands only; visible() follows the switches. English and Japanese, 412 / 1280 px.
// Run: node test/septentrio_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';
import { rxAnswers, sleepMs, until } from './support/rx_fake.mjs';

const h = await harness();
let failed = 0;
const check = (cond, m) => {
	if (!cond) {
		failed++;
		console.log('FAIL: ' + m);
		process.exitCode = 1;
	}
};
const ON = { exp_on: true, exp_septentrio: true };

async function open(o = {}) {
	const p = await h.open({ hash: '#/septentrio', answers: rxAnswers, ...o });
	await p.page.waitForSelector('[data-key=sept_rover]');
	return p;
}

try {
	for (const vp of [{ width: 412, height: 900 }, { width: 1280, height: 800 }]) {
		const w = vp.width;
		const p = await open({ viewport: vp });
		check((await p.page.locator('#exp_septentrio_off').count()) === 1, `${w}: off says how to turn it on`);
		check(await p.page.locator('[data-key=sept_rover]').isDisabled(), `${w}: off greys the buttons`);
		check(!(await p.page.evaluate(async () => (await import('./pages/septentrio.js')).page.visible())), `${w}: not in the menu while off`);
		await p.page.evaluate(async () => {
			const { setPref } = await import('./prefs.js');
			await setPref('exp_on', true);
			await setPref('exp_septentrio', true);
		});
		await sleepMs(100);
		check(!(await p.page.locator('[data-key=sept_rover]').isDisabled()), `${w}: on enables them`);
		check(await p.page.evaluate(async () => (await import('./pages/septentrio.js')).page.visible()), `${w}: in the menu while on`);
		await p.page.evaluate(() => {
			window.__reply = (d) => [{ k: 'nmea', id: '?', t: `$R: ${String.fromCharCode(...d).trim()}` }];
		});
		await p.page.click('[data-key=sept_rover]');
		await p.page.waitForSelector('dialog');
		check((await p.page.locator('dialog').textContent()).includes('spm, Rover, all, auto'), `${w}: the exact text first`);
		await p.page.click('dialog button.main');
		await until(p.page, () => /accepted/.test(document.getElementById('sept_result').textContent));
		check((await p.text('#sept_result')) === 'Rover mode: accepted by the receiver.', `${w}: result: ${await p.text('#sept_result')}`);
		const s = await p.page.evaluate(() => window.__sent);
		check(s.length === 1 && s[0].kind === 'septentrio' && s[0].text === 'spm, Rover, all, auto\r', `${w}: sent: ${JSON.stringify(s)}`);
		check(await p.page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1), `${w}: fits the screen`);
		check(!p.errors.length, `${w}: page errors: ${p.errors.join(' | ')}`);
		await p.close();
	}
	{
		const p = await open({ prefs: ON });
		// a port and an interval chosen go into the command
		await p.page.selectOption('#sept_port', 'USB1');
		await p.page.selectOption('#sept_interval', 'msec200');
		await p.page.click('[data-key=sept_nmea]');
		await p.page.waitForSelector('dialog');
		check((await p.page.locator('dialog').textContent()).includes('sno, Stream1, USB1, GGA+RMC+GSA+GSV+GST, msec200'), 'port and interval in the command');
		await p.page.click('dialog button:text-is("Cancel")');
		// a refusal with its reason
		await p.page.evaluate(() => {
			window.__reply = () => [{ k: 'nmea', id: '?', t: '$R? setDataInOut: Invalid argument!' }];
		});
		await p.page.click('[data-key=sept_rtcm]');
		await p.page.click('dialog button.main');
		await until(p.page, () => /refused/.test(document.getElementById('sept_result').textContent));
		check((await p.text('#sept_result')) === 'RTCM output: refused by the receiver: setDataInOut: Invalid argument!', `refusal: ${await p.text('#sept_result')}`);
		check((await p.page.evaluate(() => window.__sent.length)) === 1, 'nothing after the refusal');
		// the typed position: checked, then into the command only
		await p.page.fill('#nf_sept_lat', '91');
		await p.page.click('[data-key=sept_base_fixed]');
		await sleepMs(100);
		check((await p.text('#sept_result')) === 'Check the numbers: one is empty or out of range.', 'a bad position says so');
		await p.page.fill('#nf_sept_lat', '48.1173012347');
		await p.page.fill('#nf_sept_lon', '-11.5166987654');
		await p.page.fill('#nf_sept_h', '545.1234');
		await p.page.evaluate(() => {
			window.__reply = (d) => [{ k: 'nmea', id: '?', t: `$R: ${String.fromCharCode(...d).trim()}` }];
		});
		await p.page.click('[data-key=sept_base_fixed]');
		await p.page.waitForSelector('dialog');
		check((await p.page.locator('dialog').textContent()).includes('setStaticPosGeodetic, Geodetic1, 48.117301235, -11.516698765, 545.1234'), 'the fixed position command');
		await p.page.click('dialog button.main');
		await until(p.page, () => /accepted/.test(document.getElementById('sept_result').textContent));
		const dl = await p.page.evaluate(() => window.__dlog || []);
		check(dl.includes('septentrio: setStaticPosGeodetic+setPVTMode (2 of 2 sent): accepted'), `trace: ${dl}`);
		check(!/48\.|11\.5|545/.test(dl.join()), 'PRIVACY: no typed position in the trace');
		// not connected
		await p.page.evaluate(() => {
			window.__sendStatus = 'not_connected';
		});
		await p.page.click('[data-key=sept_save]');
		await p.page.click('dialog button.main');
		await until(p.page, () => /not connected/.test(document.getElementById('sept_result').textContent));
		check((await p.text('#sept_result')) === 'Save the configuration: Not sent: the receiver is not connected.', 'not connected');
		check(!p.errors.length, `page errors: ${p.errors.join(' | ')}`);
		await p.close();
	}
	for (const vp of [{ width: 412, height: 900 }, { width: 1280, height: 800 }]) {
		const p = await open({ prefs: { ...ON, app_lang: 'ja' }, viewport: vp });
		const t = await p.page.locator('#page').textContent();
		check(t.includes('Septentrio 受信機') && !t.includes('Setup commands for a Septentrio receiver'), `ja ${vp.width}: Japanese page`);
		check(await p.page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth + 1), `ja ${vp.width}: fits`);
		check(!p.errors.length, `ja: page errors: ${p.errors.join(' | ')}`);
		await p.close();
	}
	if (!failed)
		console.log('ok: Septentrio page (gate, exact text before Send, reply, refusal, number check, privacy, visible(); EN/JA, 412/1280 px)');
} finally {
	await h.close();
}
