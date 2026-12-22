// Final review round 7 (reviewer Opus) O4: the receiver picker's Bluetooth list, answered after the person went on to
// another source, replaces that source's form. pages/picker.js btPart awaits get_bd_list and then fills the shared body
// without asking whether Bluetooth is still the source: Network stays pressed, the typed address is gone and the
// Bluetooth devices stand under it.
// Run: node test/review_final7_opus_picker_late_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, review } from './support/review_final5_opus.mjs';

await review(async ({ h, check }) => {
	const p = await h.open({ prefs: { exp_on: true, exp_tcp: true }, answers: { ...ANSWERS, get_bd_list: '__never__' }, viewport: PHONE, hash: '#/picker' });
	await p.page.waitForFunction(() => window.__calls.some((c) => c.method === 'get_bd_list'));
	await p.page.click('[data-source="tcp"]');
	await p.page.fill('#tcphost', '192.168.1.7');
	await p.page.evaluate(() => { // Java's list comes now
		for (const m of window.__posted.filter((x) => x.method === 'get_bd_list'))
			window.btgnss.onmessage({ data: JSON.stringify({ k: 'answer', id: m.id, ok: true, value: [] }) });
	});
	await p.page.waitForTimeout(400);
	const r = await p.page.evaluate(() => ({ pressed: document.querySelector('[data-source="tcp"]').getAttribute('aria-pressed'),
		host: document.querySelector('#tcphost')?.value ?? null, paired: document.body.innerText.includes('Not listed? Pair a new receiver') }));
	check(r.pressed === 'true', 'Network is the chosen source (premise)');
	check(r.host === '192.168.1.7', `the Network form keeps the typed address: ${r.host}`);
	check(!r.paired, 'the Bluetooth list is not shown under Network');
	await p.close();
});
