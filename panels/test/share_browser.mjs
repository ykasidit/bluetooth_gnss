// Share live page (phase 6) over the fake Java shell: the warning must be ticked before anything is stored or
// started, the link and its QR show only while sharing, Stop and Withdraw call Java, Japanese words, phone and
// tablet widths. Run: node test/share_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const LINK = 'https://www.clearevo.com/btgnss/?view=rRrRrRrRrRrRrRrRrRrRr1#k=AAECAwQFBgcICQoLDA0ODw';
const h = await harness();
const fail = (m) => {
	console.log('FAIL: ' + m);
	process.exitCode = 1;
};
// the fake Java: one share at a time, consent kept in the page's window (the answer functions run there)
const answers = {
	share_status: () => {
		const w = /** @type {any} */ (window);
		return w.__share ? { state: 'live', viewers: 2, consent: true, dropped: w.__dropped || 0, link: 'https://www.clearevo.com/btgnss/?view=rRrRrRrRrRrRrRrRrRrRr1#k=AAECAwQFBgcICQoLDA0ODw', name: 'Van' }
			: { state: 'off', viewers: 0, consent: !!w.__consent, name: 'Bluetooth GNSS' };
	},
	share_consent: (a) => {
		/** @type {any} */ (window).__consent = a.agree === true;
		return true;
	},
	share_start: () => {
		const w = /** @type {any} */ (window);
		if (!w.__consent)
			return { started: 'no_consent' };
		w.__share = true;
		return { started: 'started' };
	},
	share_stop: () => {
		/** @type {any} */ (window).__share = false;
		return true;
	},
	share_forget: true,
};
try {
	for (const viewport of [{ width: 412, height: 900 }, { width: 1280, height: 800 }]) {
		const p = await h.open({ answers, hash: '#/share', viewport });
		await p.page.waitForSelector('#share_start:not([hidden])');
		if (!(await p.page.locator('#share_linkbox').isHidden()))
			fail('a link box before any share');
		// Agree without the tick: nothing stored, nothing started
		await p.page.click('#share_start');
		await p.page.waitForSelector('dialog[open]');
		const dt = await p.page.locator('dialog').innerText();
		for (const w of ['anyone who has the link', 'cannot read it', 'no time limit', 'every line the receiver sends', 'corrections', 'before every share', 'log'])
			if (!dt.includes(w))
				fail(`the warning lacks "${w}"`);
		await p.page.click('dialog button.main');
		await p.page.waitForSelector('dialog', { state: 'detached' });
		await p.page.waitForTimeout(100);
		if ((await p.calls('share_consent')).length || (await p.calls('share_start')).length)
			fail('Agree without the tick stored a consent or started a share');
		// ... and says why (P46-O-d)
		await p.page.waitForFunction(() => /tick the box|チェックボックス/.test((document.getElementById('notice') || {}).textContent || ''), null, { timeout: 3000 })
			.catch(() => fail('Agree without the tick says nothing'));
		// Cancel with the tick: nothing either
		await p.page.click('#share_start');
		await p.page.check('#share_tick');
		await p.page.click('dialog button:not(.main)');
		await p.page.waitForTimeout(100);
		if ((await p.calls('share_consent')).length)
			fail('Cancel stored a consent');
		// the tick and Agree
		await p.page.fill('#share_name', '  Field van ');
		await p.page.click('#share_start');
		await p.page.check('#share_tick');
		await p.page.click('dialog button.main');
		await p.page.waitForSelector('#share_linkbox:not([hidden])');
		const c = await p.calls('share_consent');
		if (c.length !== 1 || c[0].args.agree !== true)
			fail('consent call: ' + JSON.stringify(c));
		const s = await p.calls('share_start');
		if (s.length !== 1 || s[0].args.name !== 'Field van')
			fail('start call: ' + JSON.stringify(s));
		if ((await p.text('#share_link')) !== LINK)
			fail('the link is not shown');
		if (await p.page.locator('#share_qr').isHidden())
			fail('no QR code');
		const st = await p.text('#share_state');
		if (!st.includes('2 viewers'))
			fail('viewer count: ' + st);
		// P46-O-b: updates too big to share are counted by Java and said here
		if (!(await p.page.locator('#share_dropped').isHidden()))
			fail('a dropped line with nothing dropped');
		await p.page.evaluate(() => { /** @type {any} */ (window).__dropped = 3; });
		await p.page.waitForFunction(() => /3 updates were too big/.test(document.getElementById('share_dropped').textContent), null, { timeout: 5000 })
			.catch(() => fail('3 dropped updates are not shown'));
		await p.page.evaluate(() => { /** @type {any} */ (window).__dropped = 0; });
		// every start asks again (owner, 2026-12-24), Agree and the tick each time
		await p.page.click('#share_stop');
		await p.page.waitForSelector('#share_linkbox', { state: 'hidden' });
		await p.page.click('#share_start');
		await p.page.waitForSelector('dialog[open]');
		if (await p.page.locator('#share_tick').isChecked())
			fail('the box is ticked before the person ticks it');
		if ((await p.calls('share_start')).length !== 1)
			fail('a second share started before the warning was accepted');
		await p.page.check('#share_tick');
		await p.page.click('dialog button.main');
		await p.page.waitForSelector('#share_linkbox:not([hidden])');
		if ((await p.calls('share_consent')).length !== 2 || (await p.calls('share_start')).length !== 2)
			fail('the second start: ' + JSON.stringify([await p.calls('share_consent'), await p.calls('share_start')]));
		const sz = await p.page.evaluate(() => document.documentElement.scrollWidth <= window.innerWidth);
		if (!sz)
			fail(`horizontal scroll at ${viewport.width}px`);
		if (p.errors.length)
			fail('page errors: ' + p.errors.join(' | '));
		await p.close();
	}
	const j = await h.open({ prefs: { app_lang: 'ja' }, answers, hash: '#/share' });
	await j.page.waitForSelector('#share_start:not([hidden])');
	const t = await j.text('#page');
	for (const w of ['ライブ共有', '共有を開始', '共有していません'])
		if (!t.includes(w))
			fail('Japanese: no ' + w);
	await j.close();
	// a running share is never unseen: the main screen says so and leads to the page; gone when it is off
	const m = await h.open({ answers: { ...answers, is_bt_connected: false, get_last_end: { reason: '', ts: 0 },
		share_status: () => ({ state: window.__off ? 'off' : 'live', viewers: 0, consent: true, name: 'x', link: null }) } });
	await m.page.waitForSelector('[data-banner=sharing]', { timeout: 8000 });
	await m.page.click('[data-banner=sharing] button');
	await m.page.waitForSelector('#share_stop', { state: 'attached' });
	await m.page.evaluate(() => { window.__off = true; location.hash = '#/'; });
	await m.page.waitForSelector('[data-banner=sharing]', { state: 'detached', timeout: 8000 }).catch(() => fail('the sharing banner stays after the share ended'));
	await m.close();
	if (!process.exitCode)
		console.log('ok: share page - warning and tick, link, QR, stop, the warning again, EN/JA, phone and tablet');
} finally {
	await h.close();
}
