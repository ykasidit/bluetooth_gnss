// Bluetooth GNSS pilot (phase 1 of batray_merge). Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
//
// Review round 10 (code as of 8ce5a45): the stand-in for a hidden WebView in browser_review9.mjs.
//
// R10-T1 browser_review9.mjs "a: no page error" (and "b: no page error") fails on correct code when the machine is
// busy: 1 run of 4 beside another node job, 5 of 5 beside three busy loops, with
//     TypeError: Cannot read properties of undefined (reading 'projection')   at Map._render
// The page is not at fault. fakeBridge()'s paused requestAnimationFrame answers id 0 for every held callback, so
// cancelAnimationFrame cannot cancel one, and __pause(false) runs them all. MapLibre's triggerRepaint() relies on the
// cancel (browser.frame: abort -> cancelAnimationFrame(id), the callback itself is not guarded): a map that asked
// for a frame while "hidden" (a tile answer landing after the context loss) and was then removed by mapRun gets its
// _render() run on unpause, with its style already deleted. A real hidden page hands out real ids and honours the
// cancel. With a fake that does (ids for held callbacks, cancelAnimationFrame removes them) scenario a passed 4 of 4
// under the same load.
// Fix (test code only): the held callbacks get ids, and window.cancelAnimationFrame drops a held one. The same fake
// is copied in browser_review1..8; only round 9 removes a map while paused.
import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import vm from 'node:vm';
import { fileURLToPath } from 'node:url';

const HERE = path.dirname(fileURLToPath(import.meta.url));

/** fakeBridge() of a browser check, run over a plain window whose own rAF hands out ids and honours a cancel. */
function fakeOf(file) {
	const src = fs.readFileSync(path.join(HERE, file), 'utf8');
	const at = src.indexOf('function fakeBridge() {');
	assert.ok(at >= 0, `${file} has fakeBridge()`);
	const fn = src.slice(at, src.indexOf('\n}\n', at) + 3);
	const real = new Map();
	let id = 0;
	const window = {
		requestAnimationFrame(cb) {
			real.set(++id, cb);
			return id;
		},
		cancelAnimationFrame(i) {
			real.delete(i);
		},
		setTimeout,
	};
	const document = { dispatchEvent() {} };
	class Event {}
	vm.runInNewContext(fn + '\nfakeBridge();', { window, document, Event, Object });
	const frame = () => { // the browser draws one frame
		const due = [...real.values()];
		real.clear();
		for (const cb of due)
			cb(0);
	};
	return { window, frame };
}

test('R10-T1 premise: a frame asked for while the fake page is hidden runs once the page is shown', () => {
	const { window, frame } = fakeOf('browser_review9.mjs');
	let ran = 0;
	window.__pause(true);
	window.requestAnimationFrame(() => ran++);
	frame();
	assert.equal(ran, 0, 'held while hidden');
	window.__pause(false);
	frame();
	assert.equal(ran, 1);
});

test('R10-T1 a frame asked for while the fake page is hidden and then cancelled does not run when the page is shown', () => {
	const { window, frame } = fakeOf('browser_review9.mjs');
	let ran = 0;
	window.__pause(true);
	const id = window.requestAnimationFrame(() => ran++); // MapLibre triggerRepaint() on the map about to be removed
	window.cancelAnimationFrame(id); // map.remove(): its frame request is aborted
	window.__pause(false);
	frame();
	assert.equal(ran, 0, 'the cancelled callback ran: a removed map renders on unpause (the flaky "a: no page error")');
});
