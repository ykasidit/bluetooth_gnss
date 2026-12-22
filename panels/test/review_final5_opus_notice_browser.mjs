// Final review round 5 (reviewer Opus) O3: a notice shown while a dialog is open is not seen. notice() (ui.js) puts
// #notice in the page body; a modal <dialog> is in the browser's top layer, above it whatever its z-index. Settings >
// Corrections > Share > Copy link shows nothing at all; in Map layers "Open a file" with a file the app cannot read,
// the refusal is behind the sheet, so the tap looks like it did nothing.
// Run: node test/review_final5_opus_notice_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { ANSWERS, PHONE, PREFS, review, under } from './support/review_final5_opus.mjs';

await review(async ({ h, check }) => {
	const p = await h.open({ prefs: PREFS, answers: ANSWERS, viewport: PHONE, hash: '#/ntrip' });
	await p.page.context().grantPermissions(['clipboard-read', 'clipboard-write']);
	await p.page.click('#profile_share');
	await p.page.locator('dialog button', { hasText: 'Copy link' }).click();
	await p.page.waitForFunction(() => document.getElementById('notice')?.textContent === 'Link copied'); // premise: it was said
	const u = await under(p, '#notice');
	check(u.hit, `Share, Copy link: "Link copied" is on top of the dialog (there: ${u.by})`);
	await p.close();
	const q = await h.open({ prefs: PREFS, answers: { ...ANSWERS, pick_track_file: { path: '/x/track_layers/a.bin', name: 'a.bin' }, file_read: { b64: 'AAAA', total: 3 } }, viewport: PHONE, hash: '#/fullmap' });
	await q.page.click('#fmlayersbtn');
	await q.page.click('#fmopenfile');
	await q.page.waitForFunction(() => /^Not a track file/.test(document.getElementById('notice')?.textContent || ''));
	check(await q.page.locator('dialog[open]').count() === 1, 'the layers sheet is still open (premise)');
	const v = await under(q, '#notice');
	check(v.hit, `Map layers, Open a file: why the file was refused is on top of the sheet (there: ${v.by})`);
	await q.close();
});
