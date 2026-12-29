// BatRay by ClearEvo.com - the quiet tone that keeps a reader running in the background (pure logic)
// Copyright (C) 2026 Kasidit Yusuf
//
// This program is free software; you can redistribute it and/or modify it
// under the terms of the GNU General Public License as published by the Free
// Software Foundation; either version 2 of the License, or (at your option)
// any later version.
//
// This program is distributed in the hope that it will be useful, but WITHOUT
// ANY WARRANTY; without even the implied warranty of MERCHANTABILITY or
// FITNESS FOR A PARTICULAR PURPOSE. See the GNU General Public License for
// more details: https://www.gnu.org/licenses/old-licenses/gpl-2.0.html
// Source: https://github.com/ykasidit/clearevo_online_tools
//
// Chrome freezes a hidden page a minute after it is hidden unless it is audible (Blink PageSchedulerImpl::
// IsBackgrounded() = !visible && !audio playing); "audible" = the output power, 10*log10(mean square), at or above
// -72.25 dBFS (services/audio/output_stream.cc kSilenceThresholdDBFS). Bluetooth, WebSockets and Web Locks do not
// count (owner's reader 2026-11-29: all three held, frozen 60 s after a search tab came in front). So a reader plays
// a 30 Hz sine at about -47 dBFS: 25 dB over the threshold, meant to be inaudible. The clip is longer
// than 5 s so Chrome treats it as persistent media (media/base/media_content_type.cc): a media session that takes
// the audio focus (other apps pause while it plays; the shell backs off after each pause by the browser).

export const TONE_KEY = 'batray_tone';                  // localStorage: '0' = off; anything else (never set) = on
export const TONE = Object.freeze({ rate: 8000, hz: 30, secs: 8, amp: 0.0063 });
export const SILENCE_DBFS = -72.24719896;                // Chromium's audible threshold
export const TONE_RETRY_MS = [5000, 15000, 60000];       // after the browser pauses it (a call, another app's media): 5 s, 15 s, then every minute
/** On unless the person turned it off. */
export function toneOn(stored) { return stored !== '0'; }

/** The power Chromium measures for a sine of this amplitude, in dBFS. */
export function toneDbfs(amp) { return amp > 0 ? 10 * Math.log10((amp * amp) / 2) : -Infinity; }

/** A mono 16-bit PCM WAV of a whole number of cycles, so the wrap of `loop` makes no click.
 *  @param {{rate: number, hz: number, secs: number, amp: number}} t */
export function toneWav({ rate, hz, secs, amp }) {
  if (!(rate > 0 && hz > 0 && secs > 0 && amp > 0 && amp < 1) || !Number.isInteger(hz * secs) || hz * 2 >= rate)
    throw new RangeError('tone: rate, hz, secs, amp out of range or not a whole number of cycles');
  const n = Math.round(rate * secs), data = n * 2;
  const b = new Uint8Array(44 + data), v = new DataView(b.buffer);
  const str = (o, s) => { for (let i = 0; i < s.length; i++) b[o + i] = s.charCodeAt(i); };
  str(0, 'RIFF'); v.setUint32(4, 36 + data, true); str(8, 'WAVE');
  str(12, 'fmt '); v.setUint32(16, 16, true); v.setUint16(20, 1, true); v.setUint16(22, 1, true);
  v.setUint32(24, rate, true); v.setUint32(28, rate * 2, true); v.setUint16(32, 2, true); v.setUint16(34, 16, true);
  str(36, 'data'); v.setUint32(40, data, true);
  for (let i = 0; i < n; i++)
    v.setInt16(44 + i * 2, Math.round(Math.sin((2 * Math.PI * hz * i) / rate) * amp * 32767), true);
  return b;
}

/** Whether a page wants the tone now: a reader whose own pack is read or being reconnected, or that shares.
 *  @param {{on: boolean, viewer: boolean, reading: boolean, reconnecting: boolean, sharing: boolean}} o */
export function toneWanted({ on, viewer, reading, reconnecting, sharing }) {
  if (viewer) return { want: false, why: 'a viewer' };
  if (!on) return { want: false, why: 'off in Notes' };
  if (!reading && !reconnecting && !sharing) return { want: false, why: 'not reading, reconnecting or sharing' };
  return { want: true, why: [reading ? 'reading' : reconnecting ? 'reconnecting' : '', sharing ? 'sharing' : ''].filter(Boolean).join(' and ') };
}

/** The loop's own facts. Whether the element really plays is not here: the shell reads it (`!el.paused`) every turn,
 *  so a browser that resumes the player by itself, or a play() that answers late, can never be missed.
 *  ours: the next pause event is our own stop; starting: a play() of ours is in flight; held: paused from the media
 *  notification, for this page load only. */
export function toneState() { return { refused: '', retrying: false, ours: false, starting: false, held: false, plays: 0, pauses: 0, inRow: 0 }; }

/** What the loop does now: 'play' | 'stop' | 'wait' (a back-off, or a refusal waiting for a tap) | 'none'.
 *  playing: the element plays now; retryLeftMs: what is left of the back-off (the shell's deadline(), so a clock
 *  stepped back cannot stretch it). */
export function toneDecision(ts, { want, playing, retryLeftMs = 0 }) {
  if (!want || ts.held) return playing ? 'stop' : 'none';
  if (playing) return 'none';
  if (ts.refused === 'NotAllowedError') return 'wait';  // autoplay: only a tap on the page lets it start
  if (ts.retrying && retryLeftMs > 0) return 'wait';
  return 'play';
}

/** One thing that happened; updates ts. Returns { line, retryMs }: the log line ('' = nothing to say) and, when > 0,
 *  the back-off the shell waits before it tries again.
 *  ev: start | played | refused (name, message) | stopped | browser-paused | browser-played | tap | unwanted | hold */
export function toneEvent(ts, ev, { name = '', message = '' } = {}) {
  const r = (line, retryMs = 0) => ({ line, retryMs });
  switch (ev) {
  case 'start':
    ts.starting = true;
    return r('');
  case 'played':
    ts.retrying = false; ts.refused = ''; ts.ours = false; ts.plays++;   // starting stays until its own playing event
    return r(`tone: playing (${ts.plays})`);
  case 'refused':
    ts.starting = false; ts.refused = name || 'Error';
    if (ts.refused === 'NotAllowedError') { ts.retrying = false; return r('tone: Chrome wants a tap first - it starts at the next tap on the page'); }
    ts.retrying = true;
    return r(`tone: refused ${ts.refused} ${message}`.trim(), TONE_RETRY_MS[0]);
  case 'stopped':
    ts.ours = true; ts.starting = false; ts.retrying = false; ts.inRow = 0;
    return r('tone: stopped');
  case 'browser-paused': {
    if (ts.ours) { ts.ours = false; return r(''); }        // our own stop
    const ms = TONE_RETRY_MS[Math.min(ts.inRow, TONE_RETRY_MS.length - 1)];
    ts.pauses++; ts.inRow++; ts.retrying = true;
    return r(`tone: paused by the browser (${ts.pauses}, ${ts.inRow} in a row) - again in ${ms / 1000} s`, ms);
  }
  case 'browser-played':
    if (ts.starting) { ts.starting = false; return r(''); }  // the playing event of our own play()
    if (!ts.retrying) return r('');                         // a loop wrap fires 'playing' every 8 s on Android (owner's reader 2026-11-30: 3176 lines)
    ts.retrying = false; ts.refused = '';
    return r('tone: playing again - the browser resumed it');
  case 'tap':
    if (ts.refused !== 'NotAllowedError') return r('');
    ts.refused = '';
    return r('tone: a tap - starting');
  case 'unwanted':
    if (!ts.retrying) return r('');
    ts.retrying = false; ts.inRow = 0;
    return r('');
  case 'hold':
    ts.held = true;
    return r('tone: paused from the media notification - off until this page reloads or the box is ticked again');
  default:
    return r('');
  }
}

/** The box was set (Notes, or ticked again after a hold): a tick is a tap, and lifts a hold. */
export function toneSet(ts, on) {
  if (on) { ts.held = false; if (ts.refused === 'NotAllowedError') ts.refused = ''; }
  ts.retrying = false; ts.inRow = 0;
}

/** The state word for Notes, the status, the checklist and the log: playing / off / held / tap / waiting / idle. */
export function toneWord(ts, { on, want, playing }) {
  if (!on) return 'off';
  if (ts.held) return 'held';
  if (playing) return 'playing';
  if (ts.refused === 'NotAllowedError') return 'tap';
  return want ? 'waiting' : 'idle';
}

/** The checklist item from the word: off / held / waiting for a tap = missing (Chrome will pause a hidden reader). */
export function toneCheck(word) {
  if (!word) return 'unknown';
  return ['off', 'held', 'tap'].includes(word) ? 'missing' : 'ok';
}
