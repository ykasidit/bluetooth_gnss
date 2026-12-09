//! Accuracy and receiver status values for the app (status readouts and the accuracy policy).
//!
//! JSON contract, version [`STATUS_KEYS_VERSION`] (key `status_keys_v` in the RMC "state").
//! Keys go into the parser params, so they ride on every RMC "state" object; a key is ABSENT
//! when the receiver did not send the value (never 0 or NaN):
//! - `gst_rms`, `gst_lat_sd`, `gst_lon_sd`, `gst_alt_sd`: NMEA GST fields 2, 6, 7, 8 in metres
//!   (RMS of the range residuals; 1-sigma error of latitude, longitude, altitude). Present
//!   while a GST came within [`FRESH_S`] of the RMC's own time, or in this or the previous RMC
//!   epoch (`fresh_epoch`).
//! - `diff_age_s` (GGA field 13, seconds since the last differential correction) and
//!   `diff_station` (GGA field 14, reference station id 0..=1023, a number); same freshness.
//! - `rx_model` (u-blox MON-VER extension "MOD="), `rx_fw` ("FWVER=", else the software
//!   version), `rx_hw` (hardware version), `rx_protver` ("PROTVER="): text, printable ASCII.
//! - `rx_pkts` (packets framed since the link started), `rx_bad` (of them, or of the bytes
//!   framing dropped: checksum, refused format/shape, bad UBX length or checksum, cut lines).
//! - `rmc_prev_at_ms` (written in nmea_parser.rs): the arrival (system ms, as `lat_ts`) of the RMC
//!   before this one; absent on a link's first RMC. Java `status_readouts.since_prev_rmc` reads it.
//!
//! Pure: values in, params out; no IO, no clock (an age is the difference of two sentences'
//! own time fields).

use std::collections::HashMap;

use anyhow::{anyhow, Result};
use serde_json::{Map, Value};

use crate::diag::Diag;
use crate::utils::put_param;

pub const STATUS_KEYS_VERSION: u64 = 1;

/// A value is kept this long (seconds of the receiver's own time) after its sentence: an RMC
/// at 10 Hz beside a GST / GGA at 1 Hz (or one per 5 s) must not lose the value between two of
/// them (R22-B1). 5 s as Java `status_readouts.PUBX_FRESH_MS` and `location_extras.FRESH_MS`,
/// so every accuracy source ages alike.
pub const FRESH_S: f64 = 5.0;

/// Keys that expire when their sentence stops coming.
#[derive(Default)]
pub struct Fresh {
    /// key -> RMC epoch it was last set in, and its sentence's time of day (NaN: none)
    at: HashMap<&'static str, (u64, f64)>,
    rmc_n: u64,
}

/// Seconds of day of an hhmmss[.f] field; NaN when it is not one.
pub fn time_of_day(f: &str) -> f64 {
    let b = f.as_bytes();
    if b.len() < 6 || !b[..6].iter().all(u8::is_ascii_digit) {
        return f64::NAN;
    }
    let n = |s: &str| s.parse::<f64>().unwrap_or(f64::NAN);
    n(&f[0..2]) * 3600.0 + n(&f[2..4]) * 60.0 + n(&f[4..])
}

/// Field 1 of a sentence (RMC, GGA, GST: its UTC time) as seconds of day.
pub fn line_time(line: &str) -> f64 {
    time_of_day(line.split(',').nth(1).unwrap_or(""))
}

/// Whether a value last seen `epochs` RMCs ago at time `then` still counts at an RMC of time
/// `now`: seen in this or the previous RMC epoch (receivers put GST before or after RMC; the
/// only rule when a time is missing), or at most `FRESH_S` old by the receiver's time (midnight
/// wraps; a time ahead of `now` is not an age).
pub fn still_fresh(epochs: u64, then: f64, now: f64) -> bool {
    epochs <= 1 || (now - then).rem_euclid(86400.0) <= FRESH_S
}

fn remove_key(params: &mut HashMap<String, Value>, key: &str) {
    params.remove(key);
    params.remove(&format!("ANY_{key}"));
}

fn fresh_put(
    f: &mut Fresh,
    params: &mut HashMap<String, Value>,
    key: &'static str,
    v: Value,
    time: f64,
) {
    put_param(params, String::new(), key.to_string(), v);
    f.at.insert(key, (f.rmc_n, time));
}

fn fresh_remove(f: &mut Fresh, params: &mut HashMap<String, Value>, key: &'static str) {
    remove_key(params, key);
    f.at.remove(key);
}

/// At each RMC (`now`: its time of day, NaN when it has none), before its state is sent: drop
/// the values that no longer count (`still_fresh`), then count the epoch.
pub fn fresh_epoch(f: &mut Fresh, params: &mut HashMap<String, Value>, now: f64) {
    let n = f.rmc_n;
    let old: Vec<&'static str> =
        f.at.iter()
            .filter(|(_, &(at, then))| !still_fresh(n.saturating_sub(at), then, now))
            .map(|(k, _)| *k)
            .collect();
    for k in old {
        fresh_remove(f, params, k);
    }
    params.insert(
        "status_keys_v".to_string(),
        Value::from(STATUS_KEYS_VERSION),
    );
    f.rmc_n += 1;
}

fn body_fields(line: &str) -> Vec<&str> {
    let body = line.rsplit_once('*').map_or(line, |(b, _)| b);
    body.split(',').collect()
}

/// A non-negative decimal: digits, optional '.' + digits.
fn unsigned_decimal(f: &str) -> bool {
    let (i, frac) = match f.split_once('.') {
        Some((i, fr)) => (i, Some(fr)),
        None => (f, None),
    };
    let digits = |s: &str| !s.is_empty() && s.bytes().all(|b| b.is_ascii_digit());
    digits(i) && frac.is_none_or(digits)
}

fn opt_unsigned(f: &str) -> bool {
    f.is_empty() || unsigned_decimal(f)
}

/// GST field formats (NMEA 0183 4.10 GST: time, rms, semi-major, semi-minor, orientation,
/// lat / lon / alt sigma, all non-negative numbers; u-blox M8 / F9 and SiRF print them so).
/// A sigma cannot be negative and the orientation is 0..=360: anything else is a damaged line.
pub fn gst_fields_ok(line: &str) -> bool {
    let f = body_fields(line);
    let g = |i: usize| f.get(i).copied().unwrap_or("");
    f.len() >= 9
        && (2..=8).all(|i| opt_unsigned(g(i)))
        && (g(5).is_empty() || g(5).parse::<f64>().is_ok_and(|v| v <= 360.0))
        && (g(1).is_empty()
            || unsigned_decimal(g(1)) && g(1).split('.').next().is_some_and(|s| s.len() == 6))
}

/// Upper bound for a sigma taken as real (metres): larger means the line is not a GST we know.
const SD_MAX_M: f64 = 1.0e6;

/// GST -> gst_* keys; an empty field removes its key (the receiver has no value now).
pub fn gst_to_params(f: &mut Fresh, params: &mut HashMap<String, Value>, line: &str) {
    let fields = body_fields(line);
    let time = line_time(line);
    for (i, key) in [
        (2usize, "gst_rms"),
        (6, "gst_lat_sd"),
        (7, "gst_lon_sd"),
        (8, "gst_alt_sd"),
    ] {
        let v = fields
            .get(i)
            .and_then(|s| s.parse::<f64>().ok())
            .filter(|v| v.is_finite() && (0.0..=SD_MAX_M).contains(v));
        match v {
            Some(v) => fresh_put(f, params, key, Value::from(v), time),
            None => fresh_remove(f, params, key),
        }
    }
}

/// GGA fields 13 / 14 -> diff_age_s / diff_station; absent (or malformed) removes the key.
pub fn gga_diff_to_params(f: &mut Fresh, params: &mut HashMap<String, Value>, line: &str) {
    let fields = body_fields(line);
    let time = line_time(line);
    let age = fields
        .get(13)
        .copied()
        .filter(|s| unsigned_decimal(s))
        .and_then(|s| s.parse::<f64>().ok())
        .filter(|v| v.is_finite());
    match age {
        Some(v) => fresh_put(f, params, "diff_age_s", Value::from(v), time),
        None => fresh_remove(f, params, "diff_age_s"),
    }
    // station id: NMEA 0000-1023
    let st = fields
        .get(14)
        .copied()
        .filter(|s| !s.is_empty() && s.len() <= 4 && s.bytes().all(|b| b.is_ascii_digit()))
        .and_then(|s| s.parse::<u64>().ok())
        .filter(|v| *v <= 1023);
    match st {
        Some(v) => fresh_put(f, params, "diff_station", Value::from(v), time),
        None => fresh_remove(f, params, "diff_station"),
    }
}

/// UBX-MON-VER (class 0x0A id 0x04) payload: swVersion char[30], hwVersion char[10], then
/// 0..n extension char[30] (u-blox M8 / F9 interface descriptions). Text is NUL-terminated.
pub const MON_VER_HEAD: usize = 40;
pub const MON_VER_EXT: usize = 30;
/// Real receivers send under 10 extensions; more is not a MON-VER we know.
const MON_VER_EXT_MAX: usize = 32;

fn ubx_text(b: &[u8]) -> Result<String> {
    let end = b.iter().position(|&c| c == 0).unwrap_or(b.len());
    let s = &b[..end];
    if !s.iter().all(|&c| (0x20..0x7F).contains(&c)) {
        return Err(anyhow!("MON-VER text not printable"));
    }
    Ok(String::from_utf8_lossy(s).trim().to_string())
}

/// The MON-VER object: ubx_type "MON-VER" and the rx_* keys that were present.
pub fn mon_ver_json(payload: &[u8]) -> Result<Map<String, Value>> {
    if payload.len() < MON_VER_HEAD || !(payload.len() - MON_VER_HEAD).is_multiple_of(MON_VER_EXT) {
        return Err(anyhow!("MON-VER length {}", payload.len()));
    }
    let n_ext = (payload.len() - MON_VER_HEAD) / MON_VER_EXT;
    if n_ext > MON_VER_EXT_MAX {
        return Err(anyhow!("MON-VER has {n_ext} extensions"));
    }
    let sw = ubx_text(&payload[0..30])?;
    let hw = ubx_text(&payload[30..40])?;
    let mut model = String::new();
    let mut fw = String::new();
    let mut prot = String::new();
    for i in 0..n_ext {
        let o = MON_VER_HEAD + i * MON_VER_EXT;
        let e = ubx_text(&payload[o..o + MON_VER_EXT])?;
        if let Some(v) = e.strip_prefix("MOD=") {
            model = v.trim().to_string();
        } else if let Some(v) = e.strip_prefix("FWVER=") {
            fw = v.trim().to_string();
        } else if let Some(v) = e.strip_prefix("PROTVER=") {
            prot = v.trim().to_string();
        }
        // other extensions (ROM base, systems, any serial-like text) are not passed on
    }
    if fw.is_empty() {
        fw = sw;
    }
    let mut m = Map::new();
    m.insert("type".into(), Value::from("ubx"));
    m.insert("ubx_type".into(), Value::from("MON-VER"));
    for (k, v) in [
        ("rx_model", model),
        ("rx_fw", fw),
        ("rx_hw", hw),
        ("rx_protver", prot),
    ] {
        if !v.is_empty() {
            m.insert(k.into(), Value::from(v));
        }
    }
    Ok(m)
}

/// The rx_* keys of a parsed MON-VER into params (they stay for the link: the model does not change).
pub fn mon_ver_to_params(params: &mut HashMap<String, Value>, obj: &Map<String, Value>) {
    if obj.get("ubx_type").and_then(Value::as_str) != Some("MON-VER") {
        return;
    }
    for k in ["rx_model", "rx_fw", "rx_hw", "rx_protver"] {
        match obj.get(k) {
            Some(v) => put_param(params, String::new(), k.to_string(), v.clone()),
            None => remove_key(params, k),
        }
    }
}

/// Diag kinds that mean a damaged packet or dropped bytes.
const DAMAGE: [&str; 10] = [
    "nmea_checksum",
    "nmea_refused",
    "nmea_shape_changed",
    "nmea_gsv_page",
    "nmea_bad_text",
    "nmea_too_long",
    "nmea_cut_short",
    "ubx_bad_checksum",
    "ubx_bad_length",
    "ubx_unparsed",
];

pub fn damage_sum(d: &Diag) -> u64 {
    DAMAGE
        .iter()
        .map(|k| d.counts.get(k).copied().unwrap_or(0))
        .sum()
}

fn add(params: &mut HashMap<String, Value>, key: &str, n: u64) {
    let v = params.get(key).and_then(Value::as_u64).unwrap_or(0);
    params.insert(key.to_string(), Value::from(v.saturating_add(n)));
}

/// Counts one framed packet and the damage the diag counts grew by since `before`.
pub fn count_packet(
    params: &mut HashMap<String, Value>,
    framed: bool,
    damage_before: u64,
    damage_now: u64,
) {
    if framed {
        add(params, "rx_pkts", 1);
    }
    add(params, "rx_bad", damage_now.saturating_sub(damage_before));
}
