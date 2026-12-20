// The Corrections section of the main screen (batray_merge phase 4): a stub for the corrections worker's port of
// lib/connect_screen_connected.dart CorrectionsSection / corrections_view.dart, which replaces this file.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

/** Builds the section into el; stops what it started when signal aborts. @param {HTMLElement} el @param {AbortSignal} signal */
export function mountCorrections(el, signal) {
	if (!signal.aborted)
		el.dataset.mounted = 'stub';
}
