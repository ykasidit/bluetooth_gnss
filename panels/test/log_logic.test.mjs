// The Log page's decisions (log-logic.js), ported from test/log_viewer_test.dart, test/log_help_test.dart (gzip name,
// room check, failure text) and the page-side cases of the trace review rounds L1, L2, L13, L14.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import test from 'node:test';
import assert from 'node:assert/strict';
import {
	LOG_TAIL_BYTES, MARK_LINE, ISSUES_NEW_URL, ISSUE_BODY_MAX, firstReadStart, gzipEstimate, gzipLogName, gzipNeedMb,
	gzipRoomOk, headerAfterRead, highlightParts, crashBlock, issueUrl, lastHeaderBefore, lineMatches, nextReadStart, shareFailText,
	splitRead, startHeader,
} from '../log-logic.js';

const body = (url) => decodeURIComponent(url.split('&body=')[1]);

test('read offsets: a restarted file is read from its start, a big one opens on its last MB', () => {
	assert.equal(nextReadStart(120, 100000000), 0);
	assert.equal(nextReadStart(5000, 4000), 4000);
	assert.equal(firstReadStart(0), 0);
	assert.equal(firstReadStart(5000), 0);
	assert.equal(firstReadStart(LOG_TAIL_BYTES), 0);
	assert.equal(firstReadStart(LOG_TAIL_BYTES + 10), 10);
});

test('issue link: header, last lines, bounded; an empty log still gives a usable link', () => {
	const lines = [
		'2026-12-06 10:00:00.000:I:start: === com.clearevo.bluetooth_gnss 2026.12.061 (202612061) process start (app) ===',
		'2026-12-06 10:00:00.001:I:start: device: Google Pixel 8 (google), Android 16 API 36',
		...Array.from({ length: 5000 }, (_, i) => `2026-12-06 10:00:01.000:D:btgnss: line ${i}`),
		`2026-12-06 10:09:00.000:D:btgnss_ui: ${MARK_LINE}`,
	];
	const url = issueUrl('2026.12.061+202612061', lines);
	assert.ok(url.length < ISSUE_BODY_MAX + 300);
	const b = body(url);
	assert.match(b, /process start/);
	assert.match(b, /device: Google Pixel 8/);
	assert.ok(b.includes(MARK_LINE));
	assert.match(b, /line 4999/);
	assert.ok(!b.includes(': line 0\n'));
	assert.ok(url.startsWith(ISSUES_NEW_URL));
	assert.match(body(issueUrl('v', [])), /What happened\?/);
});

test('L1-D5 one oversized log line does not empty the issue', () => {
	const lines = [
		'2026-12-06 10:00:00.000:I:start: === com.clearevo.bluetooth_gnss 2026.12.061 (202612061) process start (app) ===',
		'2026-12-06 10:00:00.001:I:start: device: Google Pixel 8 (google), Android 16 API 36',
		...Array.from({ length: 40 }, (_, i) => `2026-12-06 10:00:0${i % 10}.000:D:btgnss: step ${i}`),
		'2026-12-06 10:01:00.000:D:btgnss_ui: ui state: Connecting -> Connected',
		'2026-12-06 10:01:01.000:D:btgnss: link: no data from the receiver for 5 s (link still up)',
		`2026-12-06 10:01:02.000:D:btgnss_ui: mount_point_str_list: [${Array.from({ length: 900 }, (_, i) => `MOUNT${i};City ${i};RTCM 3.2;1004(1),1005(5);2;GPS+GLO;SNIP;THA;13.00;100.00;1;0;sNTRIP;none;B;N;0;`).join(', ')}]`,
		'2026-12-06 10:01:03.000:D:btgnss_ui: toast: OK, the caster lists 900 streams',
		`2026-12-06 10:01:09.000:D:btgnss_ui: ${MARK_LINE}`,
	];
	const url = issueUrl('2026.12.061+202612061', lines);
	assert.ok(url.length < ISSUE_BODY_MAX + 300);
	assert.ok(body(url).includes(MARK_LINE));
	assert.match(body(url), /no data from the receiver/);
	assert.match(body(url), /more chars\)/, 'the long line is cut, not dropped');
});

test('L1-D6 an issue from a long session still says which device and Android (the held header)', () => {
	const file = [
		'2026-12-01 08:00:00.000:I:start: === com.clearevo.bluetooth_gnss 2026.12.061 (202612061) process start (service), tz Asia/Tokyo, locale ja_JP ===',
		'2026-12-01 08:00:00.001:I:start: device: Amazon KFTRWI (Amazon), Android 9 API 28, patch 2023-05-01, ABI arm64-v8a',
		'2026-12-01 08:00:00.002:I:start: permissions: fine yes coarse yes',
		...Array.from({ length: 12000 }, (_, i) => `2026-12-0${1 + Math.floor(i / 2500)} 10:00:00.000:D:btgnss: hb: service up ${i}m, link up`),
	];
	const held = file.slice(file.length - 10000);
	const b = body(issueUrl('2026.12.061+202612061', held, { header: startHeader(file.slice(0, 40)) }));
	assert.match(b, /hb: service up 11999m/);
	assert.match(b, /KFTRWI/);
});

test('L2-D3 an issue made after "Mark problem" carries the marked moment', () => {
	const two = (n) => String(n).padStart(2, '0');
	const lines = [
		'2026-12-06 10:00:00.000:I:start: === com.clearevo.bluetooth_gnss 2026.12.061 (202612061) process start (app) ===',
		'2026-12-06 10:00:00.001:I:start: device: Google Pixel 8 (google), Android 16 API 36',
		...Array.from({ length: 300 }, (_, i) => `2026-12-06 10:0${Math.floor(i / 60)}:${two(i % 60)}.000:D:btgnss: step ${i}`),
		'2026-12-06 10:20:00.000:D:btgnss: link: no data from the receiver for 5 s (link still up)',
		`2026-12-06 10:20:03.000:D:btgnss_ui: ${MARK_LINE}`,
		...Array.from({ length: 200 }, (_, i) => `2026-12-06 10:2${1 + Math.floor(i / 60)}:${two(i % 60)}.000:D:btgnss: auto-reconnect thread - step ${i} of the next tries`),
		'2026-12-06 10:30:00.000:D:btgnss_ui: page: open LogPage',
		'2026-12-06 10:30:05.000:D:btgnss_ui: log: report via github',
	];
	const b = body(issueUrl('2026.12.061+202612061', lines));
	assert.match(b, /report via github/);
	assert.ok(b.includes(MARK_LINE));
	assert.match(b, /no data from the receiver/);
	assert.match(b, /the marked moment/);
});

test('issue link: a lone surrogate does not throw', () => {
	assert.doesNotThrow(() => issueUrl('v', ['bad \uD800 text']));
});

test('startHeader: the last process start block, only its :start: lines, at most 8', () => {
	const h = (v) => [`x:I:start: === app ${v} process start (app) ===`, 'x:I:start: device: A', 'x:D:btgnss: other'];
	assert.deepEqual(startHeader([...h('1'), 'a', ...h('2')]), ['x:I:start: === app 2 process start (app) ===', 'x:I:start: device: A']);
	assert.deepEqual(startHeader(['no header']), []);
	const long = ['x:I:start: === a process start ===', ...Array.from({ length: 20 }, () => 'x:I:start: more')];
	assert.equal(startHeader(long).length, 8);
});

test('L14-D1/D2 the newest header read wins, also when split across two reads', () => {
	const hdr = ['t:I:start: === app 2026.12.061 process start (app) ===', 't:I:start: device: Amazon KFTRWI'];
	const lines = ['old 1', 'old 2', ...hdr, 'a'];
	assert.deepEqual(headerAfterRead(lines, 3, ['held']), hdr, 'the first line was in the previous read');
	assert.deepEqual(headerAfterRead(['x', 'y'], 1, ['held']), ['held'], 'no header in the new lines: the held one stays');
});

// L14 checked: lastHeaderBefore at a chunk edge, at the tail edge and on a cut file
const header = (day, ver, who) => [
	`${day} 10:00:00.000:I:start: === com.clearevo.bluetooth_gnss ${ver} process start (${who}) ===`,
	`${day} 10:00:00.001:I:start: device: samsung SM-X200 (samsung), Android 14 API 34`,
	`${day} 10:00:00.002:I:start: permissions: nearby yes`,
	`${day} 10:00:00.003:I:start: mock location app is this app: yes`,
];
const fileOf = (text) => {
	const b = Buffer.from(text, 'utf8');
	return {
		read: async (o, n) => new Uint8Array(b.subarray(Math.min(o, b.length), Math.min(o + n, b.length))),
		len: b.length,
	};
};
const dec = (b) => Buffer.from(b).toString('utf8');

test('L14 lastHeaderBefore: a mark straddling a chunk edge, the tail edge, a cut file, no header', async () => {
	const chunk = 4096; // the same arithmetic as the 1 MiB chunk, faster
	const old = header('2026-11-10', '2026.11.101 (202611101)', 'app');
	const cur = header('2026-12-04', '2026.12.061 (202612061)', 'service');
	const line = `2026-12-04 10:00:00.000:D:btgnss: hb: up, fixes sent ${'y'.repeat(40)}\n`;
	for (let cut = 1; cut < ' process start '.length; cut++) {
		let b = old.join('\n') + '\n';
		while (b.length < 3000)
			b += line;
		const markAt = b.length + cur[0].indexOf(' process start ');
		b += cur.join('\n') + '\n';
		const end = markAt + cut + chunk;
		while (b.length < end + 5000)
			b += line;
		const f = fileOf(b);
		const h = await lastHeaderBefore(f.read, dec, end, chunk);
		assert.match(h.join('\n'), /2026\.12\.061/, `mark split ${cut} bytes into the newer chunk`);
		assert.equal(h.length, 4);
	}
	let b = old.join('\n') + '\n';
	for (let i = 0; i < 200; i++)
		b += line;
	const end = b.length;
	b += cur.join('\n') + '\n' + line;
	const f = fileOf(b);
	assert.match((await lastHeaderBefore(f.read, dec, end, chunk)).join('\n'), /2026\.11\.101/, 'a header at end belongs to the tail');
	assert.match((await lastHeaderBefore(f.read, dec, f.len, chunk)).join('\n'), /2026\.12\.061/);
	const cutF = fileOf(cur.join('\n') + '\n' + line);
	assert.match((await lastHeaderBefore(cutF.read, dec, 3 * chunk, chunk)).join('\n'), /2026\.12\.061/);
	assert.deepEqual(await lastHeaderBefore(fileOf('').read, dec, 2 * chunk, chunk), []);
	const none = fileOf(line.repeat(300));
	assert.deepEqual(await lastHeaderBefore(none.read, dec, none.len, chunk), []);
	// the default chunk fits Java's 1 MiB read
	let asked = 0;
	await lastHeaderBefore(async (o, n) => {
		asked = Math.max(asked, n);
		return new Uint8Array(0);
	}, dec, 5 << 20);
	assert.ok(asked <= 1 << 20, `a read of ${asked} bytes`);
});

test('gzip log file: name, room check, failure text', () => {
	assert.equal(gzipLogName('2026.12.031+202612031', { y: 2026, mo: 12, d: 8, h: 9, mi: 5 }), 'bluetooth_gnss_log_2026.12.031+202612031_20261208-0905.txt.gz');
	assert.equal(gzipLogName('a/b c', { y: 2026, mo: 1, d: 2, h: 3, mi: 4 }), 'bluetooth_gnss_log_a_b_c_20260102-0304.txt.gz');
	assert.ok(gzipRoomOk(-1, 100 << 20), 'unknown free space: the write reports its own failure');
	assert.ok(gzipRoomOk(2 * gzipEstimate(100 << 20), 100 << 20));
	assert.ok(!gzipRoomOk(2 * gzipEstimate(100 << 20) - 1, 100 << 20));
	assert.ok(!gzipRoomOk(0, 0), 'a full disk cannot take even the gzip header');
	assert.equal(gzipNeedMb(2 << 20), 1);
	const e = Object.assign(new Error('/sdcard/secret/path'), { name: 'CallError', code: 'bad_name' });
	assert.equal(shareFailText(e), 'CallError bad_name');
	assert.equal(shareFailText(new TypeError('/data/user/0/x')), 'TypeError');
	assert.equal(shareFailText(Object.assign(new Error('x'), { code: 'Has /path' })), 'Error');
	assert.equal(shareFailText(null), 'object');
});

test('splitRead: a cut first line is dropped, an unfinished last line waits for its newline, blanks are left out', () => {
	assert.deepEqual(splitRead('', 'tail of a line\nfull 1\n\nfull 2\nhalf', true), { lines: ['full 1', 'full 2'], carry: 'half', midLine: false });
	assert.deepEqual(splitRead('half', ' more\n', false), { lines: ['half more'], carry: '', midLine: false });
	assert.deepEqual(splitRead('', 'no newline yet', true), { lines: [], carry: '', midLine: true });
	assert.deepEqual(splitRead('', 'still\nthe rest\n', true), { lines: ['the rest'], carry: '', midLine: false });
});

test('search: matching only, highlight, a length-changing lowercase marks nothing', () => {
	assert.ok(lineMatches('x', '', false));
	assert.ok(!lineMatches('x', '', true), 'filter with an empty search shows nothing');
	assert.ok(lineMatches('Link Lost', 'lost', true));
	assert.ok(!lineMatches('Link up', 'lost', true));
	assert.deepEqual(highlightParts('a Lost b lost', 'lost'), [{ t: 'a ', hit: false }, { t: 'Lost', hit: true }, { t: ' b ', hit: false }, { t: 'lost', hit: true }]);
	assert.deepEqual(highlightParts('abc', ''), [{ t: 'abc', hit: false }]);
	assert.deepEqual(highlightParts('\u0130x', 'x'), [{ t: '\u0130x', hit: false }]);
});

test('a report after a crash carries its stack from the first line, else Android\'s exit line', () => {
	const at = (t) => `2026-12-23 10:00:00.000:${t}`;
	const start = at('I:start: === com.clearevo.bluetooth_gnss 2026.12.233 (202612233) process start (activity) ===');
	const stack = [at('E:app: CRASH: uncaught exception in thread "main": java.lang.IllegalStateException: x'), ...Array.from({ length: 12 }, (_, i) => `\tat com.clearevo.a.b(c.java:${i})`), '\t...', 'Caused by: java.io.IOException: y', '\tat z.z(z.java:1)'];
	const exit = at('I:start: previous exit 2026-12-23 09:59:59.000: crashed (Java) while foreground, status 0');
	const run = [start, ...Array.from({ length: 300 }, (_, i) => at(`D:btgnss: before ${i}`)), ...stack, start, exit, ...Array.from({ length: 300 }, (_, i) => at(`D:btgnss: after ${i}`))];
	assert.deepEqual(crashBlock(run), [301, 301 + stack.length - 1]);
	const b = body(issueUrl('v', run, { crash: true }));
	for (const l of [...stack, 'the crash', 'after 299'])
		assert.ok(b.includes(l), l);
	assert.ok(!body(issueUrl('v', run)).includes('CRASH: '), 'an ordinary report is as before');
	// a native crash: no stack of ours; an old crash two runs ago is not this one
	const native = [start, ...stack, start, at('D:btgnss: x'), start, exit.replace('(Java)', '(native code)')];
	assert.deepEqual(crashBlock(native), [native.length - 1, native.length - 1]);
	assert.equal(crashBlock([start, at('D:btgnss: x'), start, at('I:start: previous exit 1: stopped by the user (force stop) while cached, status 0')]), null);
	// a stack too long for the room keeps its beginning
	const long = [at('E:app: CRASH: first'), ...Array.from({ length: 60 }, () => '\tat ' + 'a'.repeat(280))];
	const u = issueUrl('v', long, { crash: true });
	assert.ok(body(u).includes('CRASH: first') && u.length < ISSUE_BODY_MAX + 400);
});
