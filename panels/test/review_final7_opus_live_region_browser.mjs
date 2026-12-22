// Final review round 7 (reviewer Opus) O7: numbers that tick inside live regions. The alarm row is role="alert" and
// draws each alarm again every 2 s because its text holds the time it has lasted, so TalkBack interrupts itself with
// the whole alarm every 2 s; the recording card is aria-live="polite" and its file sizes change with every position.
// The Dart AlarmRow and RecordingCard were no live regions. An alarm that starts may be announced, its age not.
// Run: node test/review_final7_opus_live_region_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, VIEW, review } from './support/review_final5_opus.mjs';

/** Counts the changes of shown text inside a live region (what a screen reader is told to read out). */
const watch = (p) => p.page.evaluate(() => {
	window.__said = [];
	const live = (n) => {
		const e = (n instanceof Element ? n : n.parentElement)?.closest('[aria-live], [role="alert"], [role="status"]');
		return e && e.getAttribute('aria-live') !== 'off' ? e : null;
	};
	new MutationObserver((l) => {
		for (const m of l)
			for (const n of m.type === 'childList' ? m.addedNodes : [m.target])
				if (live(n) && n.textContent.trim() !== '')
					window.__said.push(`${live(n).id || live(n).className}: ${n.textContent.trim()}`);
	}).observe(document.body, { childList: true, subtree: true, characterData: true });
});

await review(async ({ h, check }) => {
	const alarm_status = { active: [{ id: 'link', text: 'Receiver link lost', since_ms: Date.now() - 5000 }], silenced: false };
	const p = await h.open({ answers: { ...ANSWERS, alarm_status }, viewport: PHONE });
	await p.send(VIEW);
	await p.page.waitForSelector('.alarm');
	await p.page.waitForTimeout(2500);
	await watch(p);
	await p.page.waitForTimeout(6500); // three checks, the alarm is the same one
	const a = (await p.page.evaluate(() => window.__said)).filter((x) => x.startsWith('alarms'));
	check(a.length === 0, `an alarm that goes on is not announced again: ${a.length} times, ${JSON.stringify(a[0] || '')}`);
	await p.close();

	const q = await h.open({ answers: { ...ANSWERS, session_info: { recording: 'on' } }, viewport: PHONE });
	await q.send(VIEW);
	await q.page.waitForSelector('.reccard');
	const rec = (n) => ({ logfile_location: 'a.csv', logfile_paused: false, logfile_location_n_bytes: 1000 * n, logfile_rx_n_bytes: 5000 * n,
		logfile_files: ['20261222-101010_location.csv'], logfile_files_n_bytes: [1000 * n] });
	await q.event('engine', rec(20));
	await q.page.waitForTimeout(500);
	await watch(q);
	for (let i = 21; i < 26; i++) {
		await q.event('engine', rec(i));
		await q.page.waitForTimeout(300);
	}
	const shown = await q.page.evaluate(() => document.querySelector('.reccard').innerText);
	check(/25 kB/.test(shown), `the card shows the growing size (premise): ${shown.replace(/\s+/g, ' ')}`);
	const r = (await q.page.evaluate(() => window.__said)).filter((x) => x.includes('reccard'));
	check(r.length === 0, `the growing file size is not announced: ${r.length} times, ${JSON.stringify(r[0] || '')}`);
	await q.close();
});
