// A fake Java side of the Receiver data tap for the browser checks (as test/support/fake_platform.dart's rx_tap_* /
// rx_send / rx_pick_file): lines queued in window.__rxq come out of the next rx_tap_poll; rx_send records
// {kind, hex} in window.__sent and, when window.__reply(bytes) is set, queues its answer lines; window.__conn /
// __wr / __sendStatus / __pick / __settingsPick steer the answers; dlog lines go to window.__dlog.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

export const rxAnswers = {
	rx_tap_open: () => {
		window.__tapOpen = true;
		window.__rxq = [];
		return true;
	},
	rx_tap_close: () => {
		window.__tapOpen = false;
		return true;
	},
	rx_tap_poll: () => {
		window.__polls = (window.__polls || 0) + 1;
		const q = window.__rxq || [];
		window.__rxq = [];
		return { lines: q, connected: window.__conn !== false, writable: window.__wr !== false, dropped_bytes: window.__dropB || 0, dropped_lines: 0 };
	},
	rx_send: (a) => {
		const s = atob(a.data.$b64);
		const b = Array.from(s, (c) => c.charCodeAt(0));
		const hex = b.map((x) => x.toString(16).toUpperCase().padStart(2, '0')).join(' ');
		(window.__sent = window.__sent || []).push({ kind: a.kind, hex, text: s });
		const st = window.__sendStatus || 'sent';
		if (st === 'sent' && window.__reply)
			for (const l of window.__reply(b) || [])
				(window.__rxq = window.__rxq || []).push(l);
		return st;
	},
	rx_pick_file: () => (window.__pick === undefined ? null : window.__pick),
	pick_settings_file: () => (window.__settingsPick === undefined ? null : window.__settingsPick),
	rx_log_set: (a) => {
		window.__rxLog = a;
		return true;
	},
	get_log_dir: '/storage/emulated/0/Android/data/com.clearevo.bluetooth_gnss/files',
	session_info: null,
	dlog: (a) => {
		(window.__dlog = window.__dlog || []).push(a.msg);
		return null;
	},
	file_write: (a) => {
		window.__written = a;
		window.__parts = (window.__parts || 0) + 1;
		return { bytes: 1 };
	},
	share_file: (a) => {
		window.__shared = a;
		return { shared: true };
	},
	file_delete: () => true,
};

/** Defines window.__ack(bytes, ok) (an ACK-ACK / ACK-NAK line for a UBX frame) and window.__ubxLine(bytes). */
export async function installUbx(page) {
	await page.evaluate(() => {
		const hex = (b) => b.map((x) => x.toString(16).toUpperCase().padStart(2, '0')).join(' ');
		const frame = (cls, id, p) => {
			const f = [0xb5, 0x62, cls, id, p.length & 0xff, p.length >> 8, ...p];
			let a = 0, c = 0;
			for (let k = 2; k < f.length; k++) {
				a = (a + f[k]) & 0xff;
				c = (c + a) & 0xff;
			}
			return [...f, a, c];
		};
		window.__frame = frame;
		const unfold = () => document.querySelectorAll('.ubx details:not([open])').forEach((d) => {
			d.open = true; // the person opened the card's groups
		});
		new MutationObserver(unfold).observe(document.body, { childList: true, subtree: true });
		window.__ubxLine = (b) => ({ k: 'ubx', id: 'UBX', t: hex(b) });
		window.__ack = (d, ok = true) => window.__ubxLine(frame(0x05, ok ? 0x01 : 0x00, [d[2], d[3]]));
	});
}

/** The service's live lines (clearevo_engine inspect.rs) as live_rows answers them, kept in window.__live. */
export const liveAnswers = {
	live_rows: (a) => {
		window.__polls = (window.__polls || 0) + 1;
		const L = window.__live || [];
		const max = a.max || 2000;
		const rows = a.before > 0 ? L.filter((r) => r[0] < a.before).slice(-max) : a.after >= 0 ? L.filter((r) => r[0] > a.after).slice(0, max) : L.slice(-max);
		return { v: 1, rows, first: L.length ? L[0][0] : 0, last: L.length ? L[L.length - 1][0] : 0, vals: { ...(window.__vals || {}) }, connected: window.__conn !== false, writable: window.__wr !== false };
	},
	live_clear: () => {
		window.__live = [];
		window.__cleared = (window.__cleared || 0) + 1;
		return true;
	},
};

/** window.__line(src, kind, id, text, verdict, why, changes) adds one; window.__epoch(i) one 10 Hz epoch (5 lines). */
export async function installLive(page) {
	await page.evaluate(() => {
		window.__live = [];
		window.__vals = {};
		let seq = 0;
		const t0 = Date.UTC(2026, 11, 24, 6, 0, 0);
		let t = t0;
		window.__line = (src, kind, id, text, verdict = 'ok', why = '', set = {}) => {
			const ch = [];
			for (const [k, v] of Object.entries(set))
				if (window.__vals[k] !== v) {
					ch.push([k, window.__vals[k] ?? null, v]);
					window.__vals[k] = v;
				}
			window.__live.push([++seq, t, src, kind, id, text, text.length, verdict, why, ch]);
			if (window.__live.length > 40000)
				window.__live.splice(0, window.__live.length - 40000);
			return seq;
		};
		const cs = (b) => `$${b}*${[...b].reduce((x, c) => x ^ c.charCodeAt(0), 0).toString(16).toUpperCase().padStart(2, '0')}`;
		window.__cs = cs;
		window.__epoch = (i) => {
			t = t0 + i * 100;
			const lat = 18.8 + i * 1e-6, m = ((lat - 18) * 60).toFixed(5).padStart(8, '0'), hms = new Date(t).toISOString().slice(11, 22).replace(/:/g, '');
			window.__line('rx', 'nmea', 'GNGGA', cs(`GNGGA,${hms},18${m},N,09900.12345,E,4,12,0.8,${(310 + (i % 7) / 10).toFixed(1)},M,-35.1,M,1.0,0123`), 'ok', '', { alt: 310 + (i % 7) / 10, fix: 'RTK fixed', sats: 12, hdop: 0.8 });
			window.__line('rx', 'nmea', 'GNGSA', cs('GNGSA,A,3,02,05,07,,,,,,,,,,1.4,0.8,1.1,1'), 'ok', '', { pdop: 1.4, vdop: 1.1 });
			window.__line('rx', 'nmea', 'GPGSV', cs('GPGSV,1,1,03,02,40,083,46,05,17,308,41,07,07,344,39,1'), 'ok', '', { view_GP: 3 });
			window.__line('rx', 'nmea', 'GNRMC', cs(`GNRMC,${hms},A,18${m},N,09900.12345,E,${(i % 5) + 0.1},84.4,241226,,,R`), 'ok', '', { lat, lon: 99.0020575, speed: (i % 5) + 0.1, course: 84.4 });
			window.__line('corr', 'rtcm', 'RTCM 1077', 'D3 00 08 43 50 00');
		};
	});
}

export const sleepMs = (ms) => new Promise((r) => setTimeout(r, ms));

/** Waits until fn() in the page is truthy (ms at most). */
export async function until(page, fn, arg, ms = 8000) {
	await page.waitForFunction(fn, arg, { timeout: ms });
}
