// Final review round 6 (Opus), F2: a track file shared to the app, or opened with it, that Java could not copy
// (import_track answers {error: "unreadable"}: the other app's grant is gone, a cloud file offline, storage full) is
// taken once from Java and dropped without a word: main-connect.js trackImport() speaks only for "too_big". The Dart
// listener opened the map and said "Could not read the file."; pickedRefusal() still has that rule.
// Run: node test/review_final6_opus_trackimport_browser.mjs
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { harness } from './support/page_harness.mjs';

const h = await harness();
const once = (error) => (error === 'too_big'
	? () => (window.__taken ? null : (window.__taken = true, { error: 'too_big' }))
	: () => (window.__taken ? null : (window.__taken = true, { error: 'unreadable' })));
try {
	for (const [error, words] of [['too_big', 'larger than 200 MB'], ['unreadable', 'Could not read the file.']]) {
		const p = await h.open({ answers: { is_bt_connected: false, files_list: [], take_track_import: once(error) } });
		await p.page.waitForFunction(() => window.__taken === true, null, { timeout: 10000 });
		let said = true;
		try {
			await p.page.waitForFunction((w) => document.body.innerText.includes(w), words, { timeout: 6000 });
		} catch {
			said = false;
		}
		if (said)
			console.log(`ok: ${error}: the person is told "${words}"`);
		else {
			console.log(`FAIL: F2 ${error}: the file was taken from Java and nothing was said (address "${await p.page.evaluate(() => location.hash)}")`);
			process.exitCode = 1;
		}
		await p.close();
	}
} finally {
	await h.close();
}
