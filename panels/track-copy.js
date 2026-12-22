// The page's copy of the session's track: Java view_track for the history, then the view state's newest point. The
// full-screen map and the main screen's map each keep one. T: { track, trackN, trackAt }; changed(): the history came.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { callOr } from './bridge.js';

export const TRACK_MAX = 3600; // plot_logic.dart trackMax

const VIEW_GAP_MS = 3000; // the shell sends no view state while the screen is hidden

/** The newest point of each view state; when states were missed the engine's whole track is read again. */
export function trackFollow(T, v, changed, signal) {
	const t = v && v.track && typeof v.track === 'object' ? v.track : null;
	if (!t)
		return;
	const now = performance.now();
	const missed = T.trackN !== null && (t.n < T.trackN || t.n > T.trackN + 1 || now - T.trackAt > VIEW_GAP_MS);
	T.trackN = t.n;
	T.trackAt = now;
	if (t.n === 0) {
		T.track = [];
		return;
	}
	const last = Array.isArray(t.last) ? t.last : null;
	if (missed && last && Number.isFinite(last[2]) && (T.track.length === 0 || last[2] !== T.track[T.track.length - 1][2])) {
		T.track = [last];
		void trackLoad(T, changed, signal);
		return;
	}
	const newest = T.track.length ? T.track[T.track.length - 1][2] : -Infinity;
	if (last && Number.isFinite(last[2]) && last[2] > newest) {
		T.track.push(last);
		if (T.track.length > TRACK_MAX)
			T.track.splice(0, T.track.length - TRACK_MAX);
	} else if (last && Number.isFinite(last[2]) && last[2] < newest) {
		T.track = [last]; // the receiver's time went back or a new session: a new track
	}
}

export async function trackLoad(T, changed, signal) {
	let r;
	try {
		r = await callOr('view_track', { after_ms: -1 }, null, { signal });
	} catch {
		return; // the page was left
	}
	if (signal.aborted || !r || !Array.isArray(r.rows))
		return;
	const rows = r.rows.filter((x) => Array.isArray(x) && Number.isFinite(x[0]) && Number.isFinite(x[1]) && Number.isFinite(x[2]));
	const newest = rows.length ? rows[rows.length - 1][2] : -Infinity;
	T.track = rows.concat(T.track.filter((x) => x[2] > newest)).slice(-TRACK_MAX);
	changed();
}
