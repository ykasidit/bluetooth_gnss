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

export const sleepMs = (ms) => new Promise((r) => setTimeout(r, ms));

/** Waits until fn() in the page is truthy (ms at most). */
export async function until(page, fn, arg, ms = 8000) {
	await page.waitForFunction(fn, arg, { timeout: ms });
}
