// Copy to the clipboard: the WebView's navigator.clipboard first (bounded: a platform promise that may never settle),
// and the shell's copy_text when the page's clipboard is missing or refused (no focus, no permission in a WebView).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { call } from './bridge.js';
import { isAbort, select, sleep } from './sync.js';

const COPY_MS = 1000; // the clipboard answers at once or not at all

/** True when the text was copied by either way. @param {string} text @param {AbortSignal} signal */
export async function copyText(text, signal) {
	const clip = navigator.clipboard;
	if (clip && typeof clip.writeText === 'function') {
		try {
			const r = await select(signal, { done: () => clip.writeText(text), late: (s) => sleep(COPY_MS, s) });
			if (r.key === 'done')
				return true;
		} catch (e) {
			if (isAbort(e))
				throw e;
		}
	}
	try {
		await call('copy_text', { text }, { signal });
		return true;
	} catch (e) {
		if (isAbort(e))
			throw e;
		return false;
	}
}
