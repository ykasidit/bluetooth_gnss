// BatRay by ClearEvo.com - backup pure logic: a .tar of the daily gzip files, restore plan (tested against system tar)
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
// Source: https://github.com/ykasidit/clearevo_online_tools//
// Backup and restore of the whole history as one .tar (ustar) holding the
// day databases (<day>.sqlite): 7-Zip, Windows 11 and every Unix open the
// tar, DB Browser for SQLite / Python / DuckDB open the files. Pure functions
// over bytes; the headers are batray_core's (tar.rs), the app's backup has the same.

import { core } from './core.js';

export const BACKUP_MAX_BYTES = 512 * 1048576;
export const BACKUP_DIR = 'batray-history/';
/** entries: [{ name, bytes }] -> the .tar bytes. */
export function tarPack(entries, mtimeS = Math.floor(Date.now() / 1000)) {
  let total = 1024;
  for (const e of entries) total += 512 + Math.ceil(e.bytes.length / 512) * 512;
  const out = new Uint8Array(total); let o = 0;
  for (const e of entries) {
    out.set(core('tar_header', e.name, e.bytes.length, mtimeS), o); o += 512;
    out.set(e.bytes, o); o += Math.ceil(e.bytes.length / 512) * 512;
  }
  return out;
}
/** The members of a .tar: [{ name, bytes }]; stops at the end blocks; throws on a bad header. */
export function tarParse(bytes) {
  const out = []; let o = 0;
  while (o + 512 <= bytes.length) {
    const h = core('tar_read', Array.from(bytes.subarray(o, o + 512)));
    if (h && h.end) break;
    if (!h || !h.name) throw new Error('not a tar file');
    const { name, size } = h;
    o += 512;
    if (h.plain) out.push({ name, bytes: bytes.subarray(o, o + size) });
    o += Math.ceil(size / 512) * 512;
  }
  return out;
}
/** Day databases inside a backup: {day, bytes} for members named <day>.sqlite (with or without the directory). */
export function backupDays(entries) {
  const out = [];
  for (const e of entries) {
    const m = /(?:^|\/)(\d{4}-\d{2}-\d{2})\.sqlite$/.exec(e.name);
    if (m) out.push({ day: m[1], bytes: e.bytes });
  }
  return out;
}
export const backupName = (dayKey) => `batray-history-${dayKey}.tar`;
