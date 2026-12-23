// The page's one way to the Java shell (batray_merge phase 4, docs/web_bridge.md): messages as JSON with key "k".
// call(method, args) = the Flutter screen's MethodChannel call, answered by {k:"answer", id}; listen(channel, fn) =
// its EventChannels ({k:"event", channel}); on(k, fn) for the shell's own messages (view, note, offline, back).
// The WebMessageListener object, or the JavascriptInterface fallback (window.btgnssReceive).
// Copyright (C) 2026 Kasidit Yusuf. GPL v2 or later.
import { Flag, TIMEOUT, isAbort } from './sync.js';

const CALL_MS = 20000; // a call Java never answers fails here; pickers and late answers pass their own ms
const br = /** @type {any} */ (window).btgnss;
const handlers = new Map(); // k -> Set of fn
const channels = new Map(); // channel -> Set of fn
const pending = new Map(); // id -> { flag, answer }
let nextId = 1;

export function post(o) {
	if (br && typeof br.postMessage === 'function')
		br.postMessage(JSON.stringify(o));
}

/** Whether the page runs inside the app (a browser opening the file has no bridge). */
export const inApp = () => !!(br && typeof br.postMessage === 'function');

/** Whether this is the live viewer's copy of the screen (viewer-bridge.js): it shows the phone and changes nothing there. */
export const isViewer = () => !!(br && br.viewer === true);

function receive(data) {
	let o;
	try {
		o = typeof data === 'string' ? JSON.parse(data) : data;
	} catch {
		return;
	}
	if (!o || typeof o !== 'object' || Array.isArray(o) || typeof o.k !== 'string')
		return;
	if (o.k === 'answer') {
		const p = pending.get(o.id);
		if (!p)
			return; // a call that timed out or was stopped: its late answer is dropped
		pending.delete(o.id);
		p.answer = o;
		p.flag.set(true);
		return;
	}
	if (o.k === 'event') {
		const set = channels.get(o.channel);
		if (set)
			for (const fn of set)
				fn(o.data);
		return;
	}
	const set = handlers.get(o.k);
	if (set)
		for (const fn of set)
			fn(o);
}

if (br)
	br.onmessage = (ev) => receive(ev && ev.data);
// an old WebView's JavascriptInterface object takes no property: window.btgnssReceive is the way in
/** @type {any} */ (window).btgnssReceive = receive;

/** The shell's own messages of kind k. Returns the remover. @param {string} k @param {(o: any) => void} fn */
export function on(k, fn) {
	if (!handlers.has(k))
		handlers.set(k, new Set());
	handlers.get(k).add(fn);
	return () => handlers.get(k).delete(fn);
}

/** Events of a channel ("engine", "settings", "compass"). Java forwards a channel while anyone listens. Returns the
 *  remover. @param {string} channel @param {(data: any) => void} fn */
export function listen(channel, fn) {
	if (!channels.has(channel))
		channels.set(channel, new Set());
	const set = channels.get(channel);
	if (set.size === 0)
		post({ k: 'listen', channel, on: true });
	set.add(fn);
	return () => {
		set.delete(fn);
		if (set.size === 0)
			post({ k: 'listen', channel, on: false });
	};
}

export class CallError extends Error {
	/** @param {string} code @param {string} message */
	constructor(code, message) {
		super(message || code);
		this.name = 'CallError';
		this.code = code;
	}
}

/** A method of the Java shell, as the Flutter screen called it. Resolves the value; throws CallError (code
 *  "timeout", "no_bridge", "not_implemented" or the shell's), or AbortError on the signal.
 *  @param {string} method @param {any} [args] @param {{ ms?: number, signal?: AbortSignal }} [opts] */
export async function call(method, args = null, { ms = CALL_MS, signal } = {}) {
	if (!inApp())
		throw new CallError('no_bridge', 'not inside the app');
	const id = nextId++;
	const p = { flag: new Flag(false), answer: null };
	pending.set(id, p);
	post({ k: 'call', id, method, args });
	let r;
	try {
		r = await p.flag.wait(true, { ms, signal });
	} catch (e) {
		pending.delete(id);
		if (isAbort(e))
			throw e;
		throw new CallError('failed', String(e && e.message));
	}
	if (r === TIMEOUT) {
		pending.delete(id);
		throw new CallError('timeout', method + ' had no answer');
	}
	const a = p.answer;
	if (a && a.ok)
		return a.value;
	throw new CallError(a && typeof a.code === 'string' ? a.code : 'failed', a && typeof a.message === 'string' ? a.message : '');
}

/** call() that answers `fallback` on any failure but a stop (a status poll that must not break the page).
 *  @param {string} method @param {any} args @param {any} fallback @param {{ ms?: number, signal?: AbortSignal }} [opts] */
export async function callOr(method, args, fallback, opts) {
	try {
		return await call(method, args, opts);
	} catch (e) {
		if (isAbort(e))
			throw e;
		return fallback;
	}
}

