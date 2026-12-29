// BatRay by ClearEvo.com - the door into the rules shared with the Android app (rust/batray_core, WebAssembly)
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

// A rule that both BatRay in a browser and BatRay for Android need is in Rust, once; the *-logic.js modules keep their
// names and reasons and ask here. JSON in, JSON out: undefined and NaN arrive as null = not known.
import { WASM_B64 } from './core-wasm-bytes.js';

/** @typedef {{ memory: WebAssembly.Memory, bc_in: (n: number) => number, bc_call: (n: number) => number, bc_out: () => number }} CoreExports */
const { instance } = await WebAssembly.instantiate(Uint8Array.from(atob(WASM_B64), (c) => c.charCodeAt(0)));
const ex = /** @type {CoreExports} */ (/** @type {unknown} */ (instance.exports));
const enc = new TextEncoder(), dec = new TextDecoder();

/** Ask one rule: core('row_due', last, now).
 *  @param {string} f @param {...any} a @returns {any} */
export function core(f, ...a) {
  const b = enc.encode(JSON.stringify({ f, a }));
  const at = ex.bc_in(b.length);
  new Uint8Array(ex.memory.buffer, at, b.length).set(b);
  const n = ex.bc_call(b.length);
  const r = JSON.parse(dec.decode(new Uint8Array(ex.memory.buffer, ex.bc_out(), n)));
  if (r.e !== undefined) throw new Error(`core ${f}: ${r.e}`);
  return r.r;
}
/** The rules' numbers: { link, alerts, history, share, status, sql }. */
export const CORE = core('constants');
