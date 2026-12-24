// The map's library, there before a map is made. In the app index.html loads it with the page (nothing waits here); in the
// live viewer it comes after the screen is drawn: 277 KB that would have held the first drawing back.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { isViewer } from './bridge.js';
import { Flag, sleep } from './sync.js';

const SRC = 'vendor/maplibre-gl.js';
const WAIT_MS = 60000;
const TRIES = 3, GAP_MS = 3000;

const here = () => typeof maplibregl !== 'undefined';
let ended = /** @type {Flag|null} */ (null); // the load on its way: the main screen's map and the full one share it

/** One load of the file, up to WAIT_MS. @param {AbortSignal} signal */
async function loadOnce(signal) {
	if (ended === null) {
		const f = new Flag(false);
		const s = document.createElement('script');
		s.src = SRC;
		s.addEventListener('load', () => f.set(true));
		s.addEventListener('error', () => f.set(true));
		document.head.append(s);
		ended = f;
	}
	await ended.wait(true, { ms: WAIT_MS, signal });
	if (!here())
		ended = null;
}

/** Returns once the library is there, or cannot be had (makeMap then says that there is no map). @param {AbortSignal} signal */
export async function mapLib(signal) {
	for (let i = 0; i < TRIES && !here() && isViewer(); i++) {
		if (i > 0)
			await sleep(GAP_MS, signal);
		await loadOnce(signal);
	}
}
