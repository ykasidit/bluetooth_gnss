# Live data, raw recorder, share button (owner, 2026-12-24)

Owner decisions (2026-12-24): share button beside Disconnect; "Live data" on the main screen and near the top of the
menu (the log of the "Report a problem" page stays position-free and separate); tap a line = the view is paused and
shows what the line changed; search and filter; people watching a share see the live data too, with a clear consent
before EVERY share, written to the log; raw input kept for the last 24 hours in the app's private folder; no Room, no
Parquet / DataFusion on the phone (MantaRay's work later, from the raw files). StingRay (the battery app) is started
again, after this release; the order is live page + share button, live data, what-changed, NTRIP and sent lines, raw
recorder, (release), StingRay, MantaRay.

"Raw" = the exact bytes as they came in, before any decoding: a better decoder can decode them again.

## 1. Live data: one list, made by the engine

The engine is the one framer: a row says what the parser did with the bytes, never what another framer guessed.
`clearevo_engine::inspect` (pure): `Diag.insp: Option<Pending>` collects rows while a read is parsed; the glue moves
them into `Ring` (its own mutex; the parser waits only for a push). On from the start of the process, so the last
minutes are there when the page is opened. Bounded: `ROWS_MAX` 40000 rows (10 min at 10 Hz) and `BYTES_MAX` 12 MB,
oldest first; memory only, never the trace.

A row on the wire (compact array):
`[seq, t_ms, src, kind, id, text, n, verdict, why, changes]`
- `seq` counts up from 1 in this process, never again; `t_ms` arrival, phone clock.
- `src`: `rx` receiver, `corr` corrections that came in (caster or radio), `tx` sent to the receiver, `up` sent to the
  caster, `ev` an event of the link (connected, lost, corrections up / down).
- `kind`: `nmea` text `ubx` `rtcm` `qstarz` `bin` `ev`; `id` GNGGA, UBX NAV-PVT, RTCM3 1005; `text` the line, or hex.
- `verdict`: `ok` taken, `refused` (why = checksum, format, shape, unsupported, unparsed), `junk` dropped bytes, `''` not judged
  (corr, tx, up, ev). `why` may also be `blanked` on an `ok` row (one field left out).
- `changes`: `[[key, old, new], ...]` over the watched values (`inspect::WATCHED`), old / new JSON scalars, null = unknown.
`NativeParser.live_rows(after, before, max)` -> `{"v":1,"rows":[...],"first":seq,"last":seq,"vals":{key: value now}}`:
after >= 0: the oldest rows with seq > after; before > 0: the newest rows with seq < before; neither: the newest.
`live_bytes(what, bytes)`: 1 corrections in, 2 sent to the receiver, 3 sent to the caster (framed by the engine);
`live_event(id)`; `live_clear()`; `live_share(after, bytes)` the rows for a viewer. The page asks through the shell calls
`live_rows` {after, before, max} (the answer has `connected` and `writable` too) and `live_clear`.

The page keeps the rows (its own ring), filters, searches and works out the values at a paused line by undoing later
changes (`live-data-logic.js`, pure). The viewer page uses the same code.

## 2. Shared live data

Rows go to the viewers in envelope kind `live` (never retained by the relay) only while a viewer has its Live data
open: the viewer sends the relay's `log-req` with nonce `live0` when it opens and `live` every 20 s while it is open, the phone
sends for 30 s after the last one, at most once a second and 40 KB a message, to the one that asked (`to`) while it is one;
nothing from before the share started. The page in the viewer's frame says `live_want`, the parent asks the phone. `tx` / `up` rows carry id and length only (a command or a typed position is
the person's own). NTRIP address, mountpoint, user and password are in no row at all.

Consent: the warning with its tick before every start; accepted = one trace line `share: the person read the warning and accepted it (warning 3)`; the
stored consent is used up by the start.

## 3. Raw recorder (`raw_rec`, Java shell; `raw_format`, pure)

Always on (Settings > Recording has the switch and says so), private files `files/raw/`, out of every backup.
- One writer thread, fed by a bounded queue (drop newest and count, never block a reader); one write a second.
- Segment `raw_<yyyyMMdd-HHmmss UTC>_<seq>.rawseg`, a new one each hour or at 32 MB; when closed it is gzipped to
  `.rawseg.gz` (temp name, fsync, rename) on the same thread.
- Kept 24 hours, at most 500 MB, and never below the free space floor (`shell_logic.free_floor` rule); checked at start
  and at each roll.
- File: header batch, then batches: magic `RB01`, u32 length, u32 CRC-32 of the payload, payload. A torn or damaged batch is
  skipped by looking for the next magic. All little-endian.
- Header payload (first batch, UTF-8 JSON): `{"v":1,"app","version","install","boot","seq","wall_ms","mono_ms","source"}`; no
  receiver name, address or caster in it.
- Payload of a data batch: u64 wall ms, u64 monotonic ms of the batch start, then records: u32 ms since the batch start,
  u8 kind, u8 channel, u16 flags, u32 length, bytes. Kinds: 1 rx (flags = protocol hint), 2 corrections in, 3 sent to the receiver,
  4 sent to the caster, 5 mark (UTF-8: connected, link lost, ..., dropped N). Channel 0 today (a pack or sensor index later).
The same envelope serves BMS frames and sensors later (SleeperRay PLAN.md 3.3).
