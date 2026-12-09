//! C/N0 per satellite per signal (frequency band) from NMEA 4.10 / 4.11 GSV sentences.
//!
//! NMEA 4.10 added a signal ID as the last field of GSV: `$GPGSV,3,1,12,<4 x (prn,el,az,cn0)>,1*68`.
//! A dual-band receiver sends one GSV set per signal (GPS L1 C/A with id 1, L2 CL with id 6, ...),
//! and nmea 0.7 keeps one C/N0 per satellite (the last set's), so the band is read here.
//! The id is a mechanism value; band names per system are the app's (Dart `signalName`).
//!
//! JSON contract (sats key version [`SATS_KEYS_VERSION`], key `sats_keys_v` in the RMC "state"):
//! each entry of `sats` may carry `sigs`: `[[signal_id, cn0], ...]`, ascending id, only signals
//! with a C/N0 seen since the previous `sats` list; absent when the receiver sends no signal IDs.
//!
//! Pure: a sentence in, entries out; no IO, no clock. Never panics (garbage is skipped).

use std::collections::HashMap;

pub const SATS_KEYS_VERSION: u64 = 2;

/// Entries kept (system, PRN, signal): 6 systems x 64 satellites would be far above any sky.
pub const SIGS_MAX: usize = 512;

/// The system key of a GSV talker, as `sats` names it (nmea_parser get_talker_id_for_gt).
pub fn gsv_system(talker: &str) -> Option<&'static str> {
    match talker {
        "GP" => Some("GP"),
        "GL" => Some("GL"),
        "GA" => Some("GA"),
        "GB" | "BD" => Some("GB"),
        "GQ" | "QZ" => Some("GQ"),
        "GI" => Some("GI"),
        _ => None,
    }
}

/// One GSV sentence's signal ID and its (PRN, C/N0) pairs. None when the sentence has no signal
/// ID (NMEA before 4.10), the ID is 0 ("all signals") or not one hex digit, the talker is not a
/// single system, or the field count is not 4 + 4n + 1. A pair with an empty C/N0 is left out.
pub fn gsv_signal(line: &str) -> Option<(&'static str, u8, Vec<(u32, f32)>)> {
    let line = line.trim_end();
    let body = line.rsplit_once('*').map_or(line, |(b, _)| b);
    let body = &body[body.find('$')? + 1..];
    let f: Vec<&str> = body.split(',').collect();
    let head = f.first()?;
    if head.len() != 5 || !head.is_ascii() || &head[2..] != "GSV" {
        return None;
    }
    let sys = gsv_system(&head[..2])?;
    // header (id, total, page, in view) + 4 per satellite + signal id
    if f.len() < 5 || (f.len() - 4) % 4 != 1 {
        return None;
    }
    let sig_f = f[f.len() - 1];
    if sig_f.len() != 1 {
        return None;
    }
    let sig = u8::from_str_radix(sig_f, 16).ok()?;
    if sig == 0 {
        return None;
    }
    let mut out = Vec::new();
    for g in f[4..f.len() - 1].chunks(4) {
        let (Ok(prn), Ok(cn0)) = (g[0].parse::<u32>(), g[3].parse::<f32>()) else {
            continue;
        };
        if prn == 0 || prn > 999 || !cn0.is_finite() || !(0.0..=99.0).contains(&cn0) {
            continue;
        }
        out.push((prn, cn0));
    }
    Some((sys, sig, out))
}

/// The newest C/N0 per (system, PRN, signal) and the `sats` list count it was seen at.
#[derive(Default)]
pub struct Sigs {
    seen: HashMap<(&'static str, u32, u8), (f32, u64)>,
    /// `sats` lists sent so far
    lists: u64,
}

/// Records a GSV sentence (a non-4.10 one changes nothing).
pub fn sigs_feed(s: &mut Sigs, line: &str) {
    let Some((sys, sig, pairs)) = gsv_signal(line) else {
        return;
    };
    for (prn, cn0) in pairs {
        let k = (sys, prn, sig);
        if s.seen.len() >= SIGS_MAX && !s.seen.contains_key(&k) {
            continue;
        }
        s.seen.insert(k, (cn0, s.lists));
    }
}

/// When a `sats` list goes out: the signals of one satellite seen since the previous list
/// (a GSV set split across an RMC still counts), ascending id. Call [`sigs_sent`] after.
pub fn sigs_of(s: &Sigs, sys: &str, prn: u32) -> Vec<(u8, f32)> {
    let mut v: Vec<(u8, f32)> = s
        .seen
        .iter()
        .filter(|((ks, kp, _), (_, at))| {
            *ks == sys && *kp == prn && s.lists.saturating_sub(*at) <= 1
        })
        .map(|((_, _, sig), (cn0, _))| (*sig, *cn0))
        .collect();
    v.sort_by_key(|x| x.0);
    v
}

/// A `sats` list went out: count it and forget entries older than the previous list.
pub fn sigs_sent(s: &mut Sigs) {
    s.lists += 1;
    let now = s.lists;
    s.seen.retain(|_, (_, at)| now.saturating_sub(*at) <= 1);
}

pub fn sigs_len(s: &Sigs) -> usize {
    s.seen.len()
}
