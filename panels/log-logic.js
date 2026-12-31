// The Log page's decisions (lib/log_viewer.dart and lib/log_share.dart, batray_merge phase 4): where to read the trace
// file, which lines are the process start header, the new-issue link with the log's start header, the marked moment
// and its tail, the name and room check of the gzipped log file. Pure: the page (pages/log.js) does the reading.
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.

/** The page opens on the file's last LOG_TAIL_BYTES (about its 10000-line cap). */
export const LOG_TAIL_BYTES = 1 << 20;
/** Lines the page keeps (and shows); trimmed once per poll. */
export const MAX_LINES = 10000;
/** The line Mark problem writes, easy to find in a long log. */
export const MARK_LINE = '=== MARKED BY THE PERSON: problem seen here ===';
export const ISSUES_NEW_URL = 'https://github.com/ykasidit/bluetooth_gnss/issues/new';
export const ISSUES_URL = 'https://github.com/ykasidit/bluetooth_gnss/issues';
/** Longest encoded issue body: GitHub refuses very long new-issue URLs. */
export const ISSUE_BODY_MAX = 6000;
/** Longest log line the issue carries; a longer one is cut, so it cannot push the rest out. */
export const ISSUE_LINE_MAX = 300;
/** Largest file GitHub takes as an attachment (its docs, 2026-12-31: 25 MB). */
export const ATTACH_MAX = 25 * 1000 * 1000;
/** Lines before the person's mark carried with it, so the issue shows what led to it. */
export const MARK_CONTEXT = 20;
/** Lines of a crash's stack carried. */
export const CRASH_LINES = 40;
/** How far back from the shown tail lastHeaderBefore looks before it takes the file's head. */
export const HEADER_SCAN_MAX = 32 * 1024 * 1024;
/** The trace file's name (Java app_trace) and its share folder. */
export const TRACE_NAME = 'app_trace.txt';

/** Where to read from next: the service restarts the trace file at its size cap, after which the old offset is past
 *  the end. @param {number} len @param {number} pos */
export const nextReadStart = (len, pos) => (len < pos ? 0 : pos);
/** @param {number} len */
export const firstReadStart = (len) => (len > LOG_TAIL_BYTES ? len - LOG_TAIL_BYTES : 0);

/** The last process-start block in lines (version, device, Android, permissions), or none. @param {string[]} lines */
export function startHeader(lines) {
	for (let i = lines.length - 1; i >= 0; i--) {
		if (lines[i].includes('=== ') && lines[i].includes(' process start ')) {
			const out = [];
			for (const l of lines.slice(i, i + 8)) {
				if (!l.includes(':start: '))
					break;
				out.push(l);
			}
			return out;
		}
	}
	return [];
}

/** One char per byte: indexes are file offsets. @param {Uint8Array} b */
function latin1(b) {
	let s = '';
	for (let i = 0; i < b.length; i += 8192)
		s += String.fromCharCode(...b.subarray(i, i + 8192));
	return s;
}

/** The last process-start block that begins before `end` in the file: read backwards in chunks up to HEADER_SCAN_MAX,
 *  else the file's first header. read(offset, len) gives the bytes there (fewer at the file's end), utf8(bytes) the
 *  text. chunk + 15 must stay within one read (Java's file_read takes 1 MiB).
 *  @param {(offset: number, len: number) => Promise<Uint8Array>} read @param {(b: Uint8Array) => string} utf8
 *  @param {number} end @param {number} [chunk] */
export async function lastHeaderBefore(read, utf8, end, chunk = (1 << 20) - 64) {
	const pat = ' process start ';
	let hi = end;
	const lo = end > HEADER_SCAN_MAX ? end - HEADER_SCAN_MAX : 0;
	while (hi > lo) {
		const from = hi - chunk > lo ? hi - chunk : lo;
		const readEnd = hi + pat.length < end ? hi + pat.length : end;
		const text = latin1(await read(from, readEnd - from));
		for (let i = text.lastIndexOf(pat); i >= 0; i = i > 0 ? text.lastIndexOf(pat, i - 1) : -1) {
			const at = from + i;
			const start = at > 512 ? at - 512 : 0;
			let lines = utf8(await read(start, 8192 + 512)).split('\n');
			if (start > 0)
				lines = lines.slice(1);
			const h = startHeader(lines.length > 1 ? lines.slice(0, lines.length - 1) : lines);
			if (h.length)
				return h;
		}
		hi = from;
	}
	return startHeader(utf8(await read(0, 8192)).split('\n'));
}

// a lone surrogate would make encodeURIComponent throw
const wellFormed = (s) => s.replace(/[\uD800-\uDBFF](?![\uDC00-\uDFFF])|(?<![\uD800-\uDBFF])[\uDC00-\uDFFF]/g, '\uFFFD');
const enc = (s) => encodeURIComponent(wellFormed(s));
const issueLine = (l) => (l.length <= ISSUE_LINE_MAX ? l : `${l.slice(0, ISSUE_LINE_MAX)}... (${l.length - ISSUE_LINE_MAX} more chars)`);

/** The last crash or freeze in the lines, [first, last] index: its stack (whose lines have no time stamps) when the run
 *  that ended or this one wrote one, else Android's own exit line. Null when there is none. @param {string[]} lines */
export function crashBlock(lines) {
	let exit = -1, starts = 0;
	for (let i = lines.length - 1; i >= 0 && starts < 2; i--) {
		if (/:(app|start): (CRASH|FREEZE): /.test(lines[i])) {
			let end = i;
			while (end + 1 < lines.length && end - i < CRASH_LINES && /^\s+(at |\.\.\.|native:|- )|^Caused by: /.test(lines[end + 1]))
				end++;
			return [i, end];
		}
		if (exit < 0 && /:start: previous exit [^"]*: (crashed|not responding) \(/.test(lines[i]))
			exit = i;
		if (lines[i].includes(' process start ')) // the previous run's lines are between the last two starts
			starts++;
	}
	return exit < 0 ? null : [exit, exit];
}

/** A new-issue link: the template, the log's start header, the last "Mark problem" with the lines before it, and as
 *  many of the log's last lines as fit. header: the file's own start header, for a long session whose lines no longer
 *  hold it. crash: the last crash takes the marked moment's place. file: the full log saved in Downloads, to attach.
 *  @param {string} version @param {string[]} lines @param {{ maxEncoded?: number, header?: string[], crash?: boolean, file?: string }} [o] */
export function issueUrl(version, lines, { maxEncoded = ISSUE_BODY_MAX, header = [], crash = false, file = '' } = {}) {
	let head = startHeader(lines);
	if (!head.length)
		head = header;
	const body = (block, tail) => '**What happened?**\n\n(please describe: what you did, what you expected, what you saw)\n\n'
		+ (file === '' ? '' : `**Full log** (please attach \`${file}\` from Downloads here: Attach files, the paperclip)\n\n`)
		+ `**App** ${version}\n\n<details><summary>Log: start header${block.length ? (crash ? ', the crash' : ', the marked moment') : ''} and last ${tail.length} lines</summary>\n\n\`\`\`\n`
		+ [...head.map(issueLine), ...(head.length ? ['...'] : []), ...block, ...(block.length ? ['...'] : []), ...tail].join('\n')
		+ '\n```\n</details>\n';
	const fits = (block, tail) => enc(body(block, tail)).length <= maxEncoded;
	let mark = -1;
	for (let i = lines.length - 1; i >= 0; i--)
		if (lines[i].includes(MARK_LINE)) {
			mark = i;
			break;
		}
	// the mark and the lines before it, in at most half the room
	const block = [];
	const cr = crash ? crashBlock(lines) : null;
	if (cr) { // from its first line on: that one says what it was
		for (let i = cr[0]; i <= cr[1]; i++) {
			block.push(issueLine(lines[i]));
			if (enc(body(block, [])).length > Math.floor(maxEncoded / 2) && block.length > 1) {
				block.pop();
				break;
			}
		}
		mark = cr[0] + block.length - 1;
	} else if (mark >= 0)
		for (let i = mark; i >= 0 && i >= mark - MARK_CONTEXT; i--) {
			block.unshift(issueLine(lines[i]));
			if (enc(body(block, [])).length > Math.floor(maxEncoded / 2)) {
				block.shift();
				break;
			}
		}
	const tail = [];
	for (let i = lines.length - 1; i > mark; i--) {
		tail.unshift(issueLine(lines[i]));
		if (!fits(block, tail)) {
			tail.shift();
			return issueOf(version, body(block, tail));
		}
	}
	// everything after the mark fits: the mark joins the tail, which goes on before it
	tail.unshift(...block);
	for (let i = mark - block.length; i >= 0; i--) {
		tail.unshift(issueLine(lines[i]));
		if (!fits([], tail)) {
			tail.shift();
			break;
		}
	}
	return issueOf(version, body([], tail));
}

const issueOf = (version, body) => `${ISSUES_NEW_URL}?title=${enc(`Problem in ${version}: `)}&body=${enc(body)}`;

/** Trace text gzips to 7-14 %; this is the estimate the free-space check doubles. @param {number} len */
export const gzipEstimate = (len) => Math.floor(len / 6) + 4096;
/** Enough free space: unknown (< 0) lets the write try and report its own failure. @param {number} free @param {number} len */
export const gzipRoomOk = (free, len) => free < 0 || free >= 2 * gzipEstimate(len);
/** The MB the "not enough free space" text names. @param {number} len */
export const gzipNeedMb = (len) => Math.floor(2 * gzipEstimate(len) / (1 << 20)) + 1;

const two = (v) => String(v).padStart(2, '0');
/** `bluetooth_gnss_log_<version>_<yyyyMMdd-HHmm>.txt.gz`; the version keeps only safe characters.
 *  @param {string} version @param {{ y: number, mo: number, d: number, h: number, mi: number }} t local time, mo 1-12 */
export function gzipLogName(version, t) {
	const v = String(version).replace(/[^0-9A-Za-z.+-]/g, '_');
	return `bluetooth_gnss_log_${v}_${t.y}${two(t.mo)}${two(t.d)}-${two(t.h)}${two(t.mi)}.txt.gz`;
}

/** What a failure is in the trace: its kind and the shell's code only (a message can carry a path). @param {any} e */
export function shareFailText(e) {
	if (!e || typeof e !== 'object')
		return typeof e;
	const name = typeof e.name === 'string' && /^[A-Za-z]{1,40}$/.test(e.name) ? e.name : 'Error';
	return typeof e.code === 'string' && /^[a-z_]{1,32}$/.test(e.code) ? `${name} ${e.code}` : name;
}

/** Lines of a read: carry is the unfinished line of the previous read (kept until its newline), midLine drops the
 *  first part of a read that started inside a line. Blank lines are left out.
 *  @param {string} carry @param {string} text @param {boolean} midLine */
export function splitRead(carry, text, midLine) {
	const parts = (carry + text).split('\n');
	const rest = parts.pop();
	if (midLine) {
		if (!parts.length)
			return { lines: [], carry: '', midLine: true }; // still inside the first, cut line
		parts.shift();
	}
	return { lines: parts.filter((l) => l.trim() !== ''), carry: rest, midLine: false };
}

/** Whether a line is shown: the filter shows matching lines only, and none while the search is empty.
 *  @param {string} line @param {string} search @param {boolean} filterOnly */
export function lineMatches(line, search, filterOnly) {
	if (!filterOnly)
		return true;
	if (search === '')
		return false;
	return line.toLowerCase().includes(search.toLowerCase());
}

/** A line in parts, the search's matches marked. Lowercasing that changes the length (e.g. U+0130) marks nothing.
 *  @param {string} line @param {string} search @returns {{ t: string, hit: boolean }[]} */
export function highlightParts(line, search) {
	if (search === '')
		return [{ t: line, hit: false }];
	const lower = line.toLowerCase();
	const q = search.toLowerCase();
	if (lower.length !== line.length || q.length !== search.length)
		return [{ t: line, hit: false }];
	const out = [];
	let start = 0;
	for (;;) {
		const i = lower.indexOf(q, start);
		if (i < 0) {
			if (start < line.length)
				out.push({ t: line.slice(start), hit: false });
			break;
		}
		if (i > start)
			out.push({ t: line.slice(start, i), hit: false });
		out.push({ t: line.slice(i, i + search.length), hit: true });
		start = i + search.length;
	}
	return out.length ? out : [{ t: line, hit: false }];
}

/** The newest start header the page has read wins (L14): `before` is the line count before the read was added; the 8
 *  lines before it cover a header split across two reads. @param {string[]} lines @param {number} before
 *  @param {string[]} held */
export function headerAfterRead(lines, before, held) {
	const h = startHeader(lines.slice(before > 8 ? before - 8 : 0));
	return h.length ? h : held;
}
