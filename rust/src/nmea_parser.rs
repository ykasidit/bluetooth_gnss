use std::any::type_name;
use std::any::Any;
use std::collections::HashMap;
use anyhow::{anyhow, Result};
use nmea::sentences::FixType;
use nmea::sentences::{GnssType};
use serde_json::{Map, Value};
use nmea::{parse_nmea_sentence, parse_str, Nmea, ParseResult, Satellite};

use crate::utils::inc_param;
use crate::utils::put_param;
use crate::utils::TALKER_NONE;
use std::sync::LazyLock;

const TYPE_KEY: &str ="type";
const TYPE_NMEA: &str = "nmea";

pub const TALKER_GP: &str = "GP"; // GPS
pub const TALKER_GL: &str = "GL"; // GLONASS
pub const TALKER_GA: &str = "GA"; // GALILEO
pub const TALKER_GB: &str = "GB"; // BEIDOU
pub const TALKER_GQ: &str = "GQ"; // QZSS
pub const TALKER_GI: &str = "GI"; // NAVIC
pub const TALKER_UBX: &str = "UBX";
pub const TALKER_PUBX_NMEA_PREFIX: &str = "$PUBX";
/// Most keys `params` holds before sentences of a new talker / id stop adding their own
/// (a receiver with every system and PUBX uses about 150).
pub const PARAMS_MAX: usize = 512;
/// Keys (talker + id) the shape and track maps hold; real receivers use a handful. A stream
/// that brings more (damaged talkers that keep their checksum) starts the maps again.
pub const SHAPE_KEYS_MAX: usize = 64;

static PUBX_LOCATION_PARAMS: LazyLock<HashMap<usize, String>> = LazyLock::new( || {
        let mut map = HashMap::new();
        map.insert(2, "POSITION_time".to_string());
	map.insert(3, "POSITION_lat".to_string());
	map.insert(4,"POSITION_NS".to_string());
	map.insert(5,"POSITION_long".to_string());
        map.insert(6,"POSITION_EW".to_string());
        map.insert(7,"POSITION_altRef".to_string());
	map.insert(8,"POSITION_navStat".to_string());
        map.insert(9,"POSITION_hAcc".to_string());
        map.insert(10,"POSITION_vAcc".to_string());
        map.insert(11,"POSITION_SOG".to_string());
        map.insert(12,"POSITION_COG".to_string());
        map.insert(13,"POSITION_vVel".to_string());
        map.insert(14,"POSITION_diffAge".to_string());
        map.insert(15,"POSITION_HDOP".to_string());
        map.insert(16,"POSITION_VDOP".to_string());
        map.insert(17,"POSITION_TDOP".to_string());
        map.insert(18,"POSITION_numSvs".to_string());
	map
});

pub fn get_talker_id_for_gnss_system_id_int(gnss_system_id: u32) -> Option<&'static str> {
    match gnss_system_id {
        1 => Some(TALKER_GP),
        2 => Some(TALKER_GL),
        3 => Some(TALKER_GA),
        4 => Some(TALKER_GB),
        5 => Some(TALKER_GQ),
        // NavIC: system ID 6, talker GI, NMEA 4.11 (u-blox F9 HPG 1.32 interface description
        // UBX-22008968 R01, 1.5.2 table 1 and 2.5.1)
        6 => Some(TALKER_GI),
        _ => None,
    }
}

pub fn get_talker_id_for_gt(gt: &GnssType) -> Option<&'static str> {
    match gt {
        GnssType::Gps => Some(TALKER_GP),
        GnssType::Glonass => Some(TALKER_GL),
        GnssType::Galileo => Some(TALKER_GA),
        GnssType::Beidou => Some(TALKER_GB),
        GnssType::Qzss => Some(TALKER_GQ),
	GnssType::NavIC => Some(TALKER_GI),
        _ => None,
    }
}

/// A GSA of NMEA 4.0 or older: 17 fields after the id, no system ID after VDOP.
fn gsa_has_no_system_id(nmea: &str) -> bool {
    let body = nmea.rsplit_once('*').map_or(nmea, |(b, _)| b);
    body.split(',').nth(18).is_none_or(|f| f.trim().is_empty())
}

pub fn get_gsa_talker_id_from_gsa_nmea(nmea: &str, talker: &str, sids: &[u32]) -> Option<&'static str> {
    if !nmea.contains(',') {
        return None;
    }

    const GSA_SYSTEM_ID_NMEA_CSV_INDEX: usize = 18;
    let parts: Vec<&str> = nmea.split(',').collect();

    // Try to parse explicit system ID at index 18
    if parts.len() > GSA_SYSTEM_ID_NMEA_CSV_INDEX {
	let gsi = parts[GSA_SYSTEM_ID_NMEA_CSV_INDEX].trim();

	let mut part = parts[GSA_SYSTEM_ID_NMEA_CSV_INDEX].trim();

	// Cut off any checksum part like "4*05"
	if let Some(star_pos) = part.find('*') {
	    part = &part[..star_pos];
	}

	
	if let Ok(id) = part.parse::<u32>() {
	    return get_talker_id_for_gnss_system_id_int(id);
	}
    }

    // NMEA 4.0 and older: a talker-specific GSA names its constellation (PRNs restart at 1 in each)
    match talker {
        // older receivers also send GLONASS (65..96) in a second $GPGSA
        "GP" if !sids.is_empty() && sids.iter().all(|s| (65..=96).contains(s)) => return Some(TALKER_GL),
        "GP" => return Some(TALKER_GP),
        "GL" => return Some(TALKER_GL),
        "GA" => return Some(TALKER_GA),
        "GB" | "BD" => return Some(TALKER_GB),
        "GQ" | "QZ" => return Some(TALKER_GQ),
        "GI" => return Some(TALKER_GI),
        _ => {}
    }

    // Otherwise (GN) infer from satellite IDs
    let mut is_gps = false;
    let mut is_glonass = false;

    for &sid in sids {
        if (1..=32).contains(&sid) {
            is_gps = true;
        } else if (65..=96).contains(&sid) {
            is_glonass = true;
        }
    }

    if is_gps {
        Some(TALKER_GP)
    } else if is_glonass {
        Some(TALKER_GL)
    } else {
        None
    }
    
}


/// `$BODY*HH`: HH is the XOR of BODY's bytes.
fn nmea_checksum_ok(line: &str) -> bool {
    let Some(body) = line.strip_prefix('$') else { return false };
    let Some((data, ck)) = body.rsplit_once('*') else { return false };
    let Ok(want) = u8::from_str_radix(ck.trim(), 16) else { return false };
    data.bytes().fold(0u8, |a, b| a ^ b) == want
}

/// nmea 0.7 keeps at most 15 GSV pages per constellation and panics past that once a page
/// number >= 15 was seen; page numbers must also be 1..=total.
const GSV_MAX_PAGE: u16 = 14;
fn gsv_pages_ok(line: &str) -> bool {
    let mut f = line.split(',').skip(1);
    let (Some(total), Some(page)) = (f.next(), f.next()) else { return false };
    match (total.parse::<u16>(), page.parse::<u16>()) {
        (Ok(t), Ok(p)) => p >= 1 && p <= t && t <= GSV_MAX_PAGE,
        _ => false,
    }
}

/// Strict field formats for the sentences a fix comes from. The 8-bit XOR checksum passes
/// when a link drops bytes that XOR to 0 (two equal digits); the crate is lenient and would
/// take "0231.90" as a time or 51226 as a course. A malformed sentence is refused.
fn digits(f: &str) -> bool {
    !f.is_empty() && f.bytes().all(|b| b.is_ascii_digit())
}

/// `int_digits` digits, optional '.' + digits (int_digits 0 = any count >= 1)
fn decimal(f: &str, int_digits: usize) -> bool {
    let (i, frac) = match f.split_once('.') {
        Some((i, fr)) => (i, Some(fr)),
        None => (f, None),
    };
    digits(i) && (int_digits == 0 || i.len() == int_digits) && frac.map_or(true, digits)
}

fn signed_decimal(f: &str) -> bool {
    decimal(f.strip_prefix('-').unwrap_or(f), 0)
}

fn num(f: &str) -> f64 {
    f.parse::<f64>().unwrap_or(f64::NAN)
}

fn time_ok(f: &str) -> bool {
    decimal(f, 6) && num(&f[0..2]) < 24.0 && num(&f[2..4]) < 60.0 && num(&f[4..6]) <= 60.0
}

fn coord_ok(f: &str, hemi: &str, deg_digits: usize, max_deg: f64, pos: &str, neg: &str) -> bool {
    if f.is_empty() && hemi.is_empty() {
        return true; // no fix: the crate keeps it as none
    }
    decimal(f, deg_digits + 2) && (hemi == pos || hemi == neg) && num(&f[..deg_digits]) <= max_deg && num(&f[deg_digits..]) < 60.0
}

fn opt(f: &str, ok: fn(&str) -> bool) -> bool {
    f.is_empty() || ok(f)
}

fn course_ok(f: &str) -> bool {
    decimal(f, 0) && num(f) <= 360.0
}

fn unsigned(f: &str) -> bool {
    decimal(f, 0)
}

fn date_ok(f: &str) -> bool {
    f.len() == 6 && digits(f) && (1.0..=31.0).contains(&num(&f[0..2])) && (1.0..=12.0).contains(&num(&f[2..4]))
}

const GSA_MAX_PRNS: usize = 18;

/// Fields from the third on that nmea 0.7 reads as satellite ids: integer or empty, each
/// followed by a comma (so never the last field).
fn gsa_prn_fields(f: &[&str]) -> usize {
    let end = f.len().saturating_sub(1);
    f.get(3..end).map_or(0, |p| p.iter().take_while(|x| x.is_empty() || digits(x)).count())
}

fn fix_fields_ok(sentence_id: &str, line: &str) -> bool {
    let body = line.rsplit_once('*').map_or(line, |(b, _)| b);
    let f: Vec<&str> = body.split(',').collect();
    let g = |i: usize| f.get(i).copied().unwrap_or("");
    match sentence_id {
        "RMC" => f.len() >= 10 && opt(g(1), time_ok) && (g(2) == "A" || g(2) == "V")
            && coord_ok(g(3), g(4), 2, 90.0, "N", "S") && coord_ok(g(5), g(6), 3, 180.0, "E", "W")
            && opt(g(7), unsigned) && opt(g(8), course_ok) && opt(g(9), date_ok),
        "GGA" => f.len() >= 13 && opt(g(1), time_ok)
            && coord_ok(g(2), g(3), 2, 90.0, "N", "S") && coord_ok(g(4), g(5), 3, 180.0, "E", "W")
            && g(6).len() == 1 && digits(g(6)) && opt(g(7), digits) && g(7).len() <= 2
            && opt(g(8), unsigned) && opt(g(9), signed_decimal) && opt(g(11), signed_decimal),
        // nmea 0.7 holds at most 18 satellite fields and panics on the 19th (gsa.rs many0)
        "GSA" => f.len() >= 18 && gsa_prn_fields(&f) <= GSA_MAX_PRNS && (3..=14).all(|i| g(i).is_empty() || (digits(g(i)) && g(i).len() <= 3))
            && (15..=17).all(|i| opt(g(i), unsigned)),
        "GST" => crate::status_fields::gst_fields_ok(line),
        // NMEA 0183 4.10 GNS as in u-blox UBX-13003221 and UBX-18010854: time, lat, N/S, lon, E/W,
        // mode, satellites, HDOP, altitude, geoid separation
        "GNS" => f.len() >= 11 && opt(g(1), time_ok)
            && coord_ok(g(2), g(3), 2, 90.0, "N", "S") && coord_ok(g(4), g(5), 3, 180.0, "E", "W")
            && opt(g(7), digits) && g(7).len() <= 2
            && opt(g(8), unsigned) && opt(g(9), signed_decimal) && opt(g(10), signed_decimal),
        "VTG" => f.len() >= 9 && opt(g(1), course_ok) && opt(g(5), unsigned) && opt(g(7), unsigned),
        _ => true,
    }
}

/// Per RMC/GGA key (talker + id): the last accepted shape of the locked fields, a new shape seen
/// once, and the tracks of the free-width numbers. Receivers print time/lat/lon with fixed
/// decimals, so a splice that keeps the checksum and the format (dropping "99" from
/// "0347.990003") still changes the shape: refused once. A real change (receiver reconfigured)
/// is taken on its second sentence.
pub struct Shapes {
    last: HashMap<String, Vec<Option<(u8, u8)>>>,
    pending: HashMap<String, Vec<Option<(u8, u8)>>>,
    tracks: HashMap<String, Vec<Track>>,
    track_time: HashMap<String, f64>,
    sky: Sky,
    /// sentences with a field blanked by the splice check, ever (diag reads the change)
    pub blanked: u64,
    /// times nmea's satellites() panicked (more than 58 in view), ever
    pub sat_panics: u64,
    /// GST / GGA differential values that expire when their sentence stops
    pub fresh: crate::status_fields::Fresh,
    /// the latest NAV-DOP / NAV-SAT for a binary position (pvt_fix.rs)
    pub pvt: crate::pvt_fix::PvtCtx,
}

/// Satellites and per-system positions for the UI, kept out of `params` (which is sent whole
/// with every RMC): `sats` goes out once per completed GSV cycle, not at 10 Hz.
#[derive(Default)]
pub struct Sky {
    /// system talker (GP, GL, ...) -> PRNs its latest GSA names as used in the fix
    used: HashMap<&'static str, Vec<u32>>,
    /// system talker -> the RMC count when a GSA last named it (at most one entry per system)
    used_at: HashMap<&'static str, u64>,
    /// sentences other than GSA seen so far: GSA with the same count follow each other
    gsa_run: u64,
    /// system talker -> `gsa_run` when a GSA last named it
    used_run: HashMap<&'static str, u64>,
    /// system talker -> time of day of the last RMC before a GSA last named it (GSA has no
    /// time field; NaN: none)
    used_time: HashMap<&'static str, f64>,
    /// last GSV page of any system seen
    gsv_cycle: u64,
    sent_cycle: u64,
    rmc_n: u64,
    /// sentence talker (GN, GP, ...) -> own lat, lon, the RMC count when it was seen and its
    /// sentence's time of day (NaN: none)
    pos: HashMap<String, (f64, f64, u64, f64)>,
    /// time of day of the last RMC (NaN: none)
    rmc_time: f64,
    /// C/N0 per signal (NMEA 4.10 GSV signal IDs)
    sigs: crate::gsv_signals::Sigs,
}

impl Shapes {
    pub fn new() -> Self {
        Shapes { last: HashMap::new(), pending: HashMap::new(), tracks: HashMap::new(), track_time: HashMap::new(), sky: Sky::default(), blanked: 0, sat_panics: 0, fresh: Default::default(), pvt: Default::default() }
    }

    /// keys held by the largest of the per-key maps (tests)
    pub fn keys(&self) -> usize {
        self.last.len().max(self.pending.len()).max(self.tracks.len()).max(self.track_time.len())
    }

    pub fn clear(&mut self) {
        self.last.clear();
        self.pending.clear();
        self.tracks.clear();
        self.track_time.clear();
        self.sky = Sky::default();
        self.fresh = Default::default();
        self.pvt = Default::default();
    }
}

/// Satellites of one system kept from GSA that follow each other (a GSA names at most 12;
/// no system has more than 64 satellites).
const GSA_USED_MAX: usize = 64;

/// Bounds of the position maps: talkers are two letters, a handful exist.
const SKY_MAX_TALKERS: usize = 16;

/// One entry per satellite in view: system talker, PRN, elevation and azimuth (deg) and
/// C/N0 (dB-Hz, the "SNR" field of GSV), each absent when the receiver left it empty.
pub fn sats_json(sats: &[Satellite], used: &HashMap<&'static str, Vec<u32>>, sigs: &crate::gsv_signals::Sigs) -> Value {
    let mut out = Vec::with_capacity(sats.len());
    for s in sats {
        let Some(sys) = get_talker_id_for_gt(&s.gnss_type()) else { continue };
        let mut m = Map::new();
        m.insert("sys".into(), Value::from(sys));
        m.insert("prn".into(), Value::from(s.prn()));
        let finite = |v: Option<f32>| v.filter(|x| x.is_finite()).map(|x| Value::from(x as f64));
        if let Some(v) = finite(s.elevation()) {
            m.insert("el".into(), v);
        }
        if let Some(v) = finite(s.azimuth()) {
            m.insert("az".into(), v);
        }
        if let Some(v) = finite(s.snr()) {
            m.insert("cn0".into(), v);
        }
        let is_used = used.get(sys).is_some_and(|u| u.contains(&s.prn()));
        m.insert("used".into(), Value::from(is_used));
        let by_sig = crate::gsv_signals::sigs_of(sigs, sys, s.prn());
        if !by_sig.is_empty() {
            let v: Vec<Value> = by_sig.iter().map(|(id, cn0)| Value::from(vec![Value::from(*id), Value::from(*cn0 as f64)])).collect();
            m.insert("sigs".into(), Value::Array(v));
        }
        out.push(Value::Object(m));
    }
    Value::Array(out)
}

/// Remembers a sentence's own position (only a valid one) for its talker.
fn sky_pos(sky: &mut Sky, talker: &str, lat: Option<f64>, lon: Option<f64>, time: f64) {
    let (Some(la), Some(lo)) = (lat, lon) else { return };
    if !la.is_finite() || !lo.is_finite() || la.abs() > 90.0 || lo.abs() > 180.0 {
        return;
    }
    if sky.pos.len() >= SKY_MAX_TALKERS && !sky.pos.contains_key(talker) {
        return;
    }
    sky.pos.insert(talker.to_string(), (la, lo, sky.rmc_n, time));
}

/// Positions that still count at the last RMC (status_fields `still_fresh`: this or the
/// previous RMC epoch, or at most 5 s old - a 1 Hz GGA beside a 10 Hz RMC, R22-B2), by talker:
/// {"GN": [lat, lon], ...}.
pub fn pos_by_sys_json(sky: &Sky) -> Value {
    let mut m = Map::new();
    for (t, (la, lo, n, then)) in &sky.pos {
        if crate::status_fields::still_fresh(sky.rmc_n.saturating_sub(*n), *then, sky.rmc_time) {
            m.insert(t.clone(), Value::from(vec![*la, *lo]));
        }
    }
    Value::Object(m)
}

/// Version of the `used_prns` key of the RMC "state" (key `used_prns_v`).
pub const USED_PRNS_VERSION: u64 = 1;

/// Satellites the receiver's GSA name as used in the fix, for a receiver that sends no GSV
/// (R40-3): {"GP": [2, 5, ...], "GL": [...]}, system keys as `sats` uses, PRNs ascending, at
/// most `GSA_USED_MAX` per system. Only systems whose GSA still counts at the last RMC
/// (`still_fresh`: this or the previous RMC epoch, or at most 5 s old by the RMC times) and
/// that name at least one satellite; the key is absent when there is none. Counted by the
/// R21 / R23 GSA rules, as `<sys>_n_sats_used`. No positions, no levels: those need GSV.
pub fn used_prns_json(sky: &Sky) -> Value {
    let mut m = Map::new();
    for (t, list) in &sky.used {
        let (Some(at), false) = (sky.used_at.get(t), list.is_empty()) else { continue };
        let then = sky.used_time.get(t).copied().unwrap_or(f64::NAN);
        if !crate::status_fields::still_fresh(sky.rmc_n.saturating_sub(*at), then, sky.rmc_time) {
            continue;
        }
        let mut l: Vec<u32> = list.iter().copied().take(GSA_USED_MAX).collect();
        l.sort_unstable();
        m.insert(t.to_string(), Value::from(l));
    }
    Value::Object(m)
}

/// Largest deviation from the expected value: base + rate x seconds since the previous sentence
/// of the same key. A course splice can still land within it (355.5 -> 3.5 is 8 degrees): at
/// 10 Hz that is <= 6.5 degrees on one epoch, at 1 Hz <= 47.
pub const COURSE_BASE: f64 = 2.0;
pub const COURSE_RATE: f64 = 45.0;
/// A gap longer than this (seconds) starts the tracks again.
const TRACK_GAP_S: f64 = 5.0;

/// Free-width numbers (altitude, speed, course) cannot be shape-locked. A splice in their
/// integer digits ("1100.5" -> "10.5", "011.5" -> "0.5") is a lone jump: the value must be near
/// the last accepted one, or the trend of the last two seen (a fast turn or descent is followed
/// after one value), or the last one seen (a real step), and keep its integer digit count within
/// one. A value that fails is blanked (unknown for this epoch); the fix is never withheld for it.
#[derive(Clone, Copy)]
struct Track {
    accepted: f64,
    seen: f64,
    prev_seen: f64,
    digits: u8,
    seen_digits: u8,
}

/// seconds of day of an hhmmss[.f] field
fn time_of_day(f: &str) -> f64 {
    if f.len() < 6 || !f.is_char_boundary(6) {
        return f64::NAN;
    }
    num(&f[0..2]) * 3600.0 + num(&f[2..4]) * 60.0 + num(&f[4..])
}

/// (field, base, rate per second, is a course in degrees)
fn tracked_fields(id: &str) -> &'static [(usize, f64, f64, bool)] {
    match id {
        "RMC" => &[(7, 1.0, 20.0, false), (8, COURSE_BASE, COURSE_RATE, true)],
        "GGA" => &[(9, 2.0, 20.0, false)],
        // GNS altitude replaces GGA's in the parser state (nmea 0.7 merge_gns_data)
        "GNS" => &[(9, 2.0, 20.0, false)],
        _ => &[],
    }
}

fn wrap_signed(d: f64) -> f64 {
    let d = d.rem_euclid(360.0);
    if d > 180.0 { d - 360.0 } else { d }
}

fn near(a: f64, b: f64, max: f64, course: bool) -> bool {
    !a.is_nan() && !b.is_nan() && if course { wrap_signed(a - b).abs() <= max } else { (a - b).abs() <= max }
}

fn int_digits(f: &str) -> u8 {
    let f = f.strip_prefix('-').unwrap_or(f);
    f.split('.').next().unwrap_or("").len().min(255) as u8
}

/// Fields of this sentence to blank; updates the tracks.
fn suspect_fields(shapes: &mut Shapes, key: &str, id: &str, f: &[&str]) -> Vec<usize> {
    let fields = tracked_fields(id);
    let mut out = Vec::new();
    if fields.is_empty() {
        return out;
    }
    let speed_kn = if id == "RMC" { f.get(7).and_then(|v| v.parse::<f64>().ok()).unwrap_or(f64::NAN) } else { f64::NAN };
    let none = Track { accepted: f64::NAN, seen: f64::NAN, prev_seen: f64::NAN, digits: 0, seen_digits: 0 };
    let now = time_of_day(f.get(1).copied().unwrap_or(""));
    let then = shapes.track_time.insert(key.to_string(), now).unwrap_or(f64::NAN);
    let dt = (now - then).rem_euclid(86400.0); // midnight
    let tracks = shapes.tracks.entry(key.to_string()).or_insert_with(|| vec![none; fields.len()]);
    if !(dt > 0.0 && dt <= TRACK_GAP_S) {
        tracks.iter_mut().for_each(|t| *t = none); // first, after a gap, or no time: start again
    }
    for (j, &(i, base, rate, course)) in fields.iter().enumerate() {
        let max = base + rate * if dt.is_nan() { 0.0 } else { dt.min(TRACK_GAP_S) };
        let raw = f.get(i).copied().unwrap_or("");
        let v = raw.parse::<f64>().unwrap_or(f64::NAN);
        if v.is_nan() {
            continue; // empty (no fix, tunnel): the track stays
        }
        let t = &mut tracks[j];
        let trend = if course { t.seen + wrap_signed(t.seen - t.prev_seen) } else { t.seen + (t.seen - t.prev_seen) };
        let first = t.accepted.is_nan();
        let standstill = course && !(speed_kn > 5.0); // course is noise at standstill
        // within one digit of the accepted or the last seen value: a real change is taken on its second sentence
        let nd = int_digits(raw);
        let digits_ok = course || first || nd.abs_diff(t.digits) <= 1 || nd.abs_diff(t.seen_digits) <= 1;
        t.seen_digits = nd;
        let ok = first || standstill
            || (digits_ok && (near(v, t.accepted, max, course) || near(v, trend, max, course) || near(v, t.seen, max, course) && t.seen != t.accepted));
        t.prev_seen = if t.seen.is_nan() { v } else { t.seen };
        t.seen = v;
        if ok {
            t.accepted = v;
            if !course {
                t.digits = int_digits(raw);
            }
        } else {
            out.push(i);
        }
    }
    out
}

/// The line with the given fields emptied and its checksum recomputed.
fn blank_fields(line: &str, idx: &[usize]) -> String {
    let body = line.strip_prefix('$').unwrap_or(line);
    let body = body.rsplit_once('*').map_or(body, |(b, _)| b);
    let f: Vec<&str> = body.split(',').enumerate().map(|(i, v)| if idx.contains(&i) { "" } else { v }).collect();
    let b = f.join(",");
    let c = b.bytes().fold(0u8, |a, x| a ^ x);
    format!("${b}*{c:02X}")
}

/// (integer digits, decimals) per field; None for an empty field
fn shape_of(line: &str) -> Vec<Option<(u8, u8)>> {
    let body = line.rsplit_once('*').map_or(line, |(b, _)| b);
    body.split(',')
        .map(|f| {
            if f.is_empty() {
                return None;
            }
            let f = f.strip_prefix('-').unwrap_or(f);
            let (i, d) = f.split_once('.').map_or((f, ""), |(i, d)| (i, d));
            Some((i.len().min(255) as u8, d.len().min(255) as u8))
        })
        .collect()
}

/// Locked: decimals of time, lat and lon, which every receiver prints fixed-width (fix_fields_ok
/// already fixes their integer digits). Speed, altitude and DOP are printed free-width by some
/// software / DIY sources, so they get the format check only.
fn locked_fields(id: &str) -> &'static [usize] {
    match id {
        "RMC" => &[1, 3, 5],
        "GGA" => &[1, 2, 4],
        // GST: only the time (its sigmas are printed free-width by some receivers)
        "GST" => &[1],
        _ => &[],
    }
}

fn shape_fits(id: &str, old: &[Option<(u8, u8)>], new: &[Option<(u8, u8)>]) -> bool {
    old.len() == new.len()
        && locked_fields(id).iter().all(|&i| match (old.get(i).copied().flatten(), new.get(i).copied().flatten()) {
            (Some((_, od)), Some((_, nd))) => od == nd,
            _ => true,
        })
}

fn shape_ok(shapes: &mut Shapes, key: &str, id: &str, line: &str) -> bool {
    if shapes.last.len() >= SHAPE_KEYS_MAX && !shapes.last.contains_key(key) {
        shapes.last.clear();
        shapes.pending.clear();
        shapes.tracks.clear();
        shapes.track_time.clear();
    }
    let new = shape_of(line);
    let ok = match shapes.last.get(key) {
        None => true,
        Some(old) => shape_fits(id, old, &new),
    };
    if ok {
        shapes.pending.remove(key);
        shapes.last.insert(key.to_string(), new);
        return true;
    }
    let again = matches!(shapes.pending.get(key), Some(p) if shape_fits(id, p, &new));
    if again {
        shapes.pending.remove(key);
        shapes.last.insert(key.to_string(), new);
        return true;
    }
    shapes.pending.insert(key.to_string(), new);
    false
}

pub fn parse_nmea_pkt(params: &mut HashMap<String, Value>, parser: &mut Nmea, shapes: &mut Shapes, pkt: Vec<u8>) -> Result<Map<String, Value>> {
    let mut ret:Map<String, Value> = Map::new();
    ret.insert(TYPE_KEY.to_string(), Value::from(TYPE_NMEA));
    let nmea_str_pretrim = String::from_utf8(pkt).map_err(|e| {anyhow!("from_utf8 error: {e}")})?;
    let nmea_str = nmea_str_pretrim.trim();

    if nmea_str.starts_with(TALKER_PUBX_NMEA_PREFIX) {
        // the nmea crate validates other sentences; PUBX bypasses it, so check here
        if !nmea_checksum_ok(nmea_str) {
            return Err(anyhow!("PUBX checksum mismatch"));
        }
	ret.insert("name".to_string(), Value::from("PUBX"));
	ret.insert("nmea".to_string(), Value::from(nmea_str));
	let parts: Vec<&str> = nmea_str.split(',').collect();
	if parts.len() > 1 {
	    let p1 = parts.get(1).unwrap();
	    if p1.to_string() == "00" {
		let emsg = "pubx position parse error: {e}";
		for (k, v) in PUBX_LOCATION_PARAMS.iter() {

		    put_param(params, TALKER_UBX.to_string(), v.clone(), Value::from(parts.get(*k).ok_or(emsg).map_err(|e| {anyhow!(emsg)})?.to_string()));
		}
	    }
	}
	return Ok(ret);
    }
    
    let sentence = parse_nmea_sentence(nmea_str).map_err(|e| {anyhow!("parse_nmea_sentence error: {e}")})?;
    let talker_id = sentence.talker_id;
    let sentence_id = sentence.message_id.as_str();
    ret.insert("talker".to_string(), Value::from(talker_id));
    ret.insert("name".to_string(), Value::from(sentence_id));
    ret.insert("nmea".to_string(), Value::from(nmea_str));
    let parser = parser;
    if sentence_id != "GSA" {
        shapes.sky.gsa_run += 1;
    }
    let sentence_counter = format!("{sentence_id}_count");
    // a talker / id not seen before gets its keys only while there is room (params goes out whole with every RMC)
    let room = params.len() < PARAMS_MAX || params.contains_key(&format!("{talker_id}_{sentence_counter}"));
    if room {
        inc_param(params, talker_id.to_string(), sentence_counter);
    }
    if !fix_fields_ok(sentence_id, nmea_str) {
        return Err(anyhow!("{sentence_id} field format refused"));
    }
    let mut blanked = String::new();
    if matches!(sentence_id, "RMC" | "GGA" | "GNS") {
        // get: a talker of multi-byte characters puts byte 6 inside one
        let key = nmea_str.get(1..6).ok_or_else(|| anyhow!("{sentence_id} talker is not ASCII"))?;
        let body = nmea_str.rsplit_once('*').map_or(nmea_str, |(b, _)| b);
        let fields: Vec<&str> = body.split(',').collect();
        if !shape_ok(shapes, key, sentence_id, nmea_str) {
            return Err(anyhow!("{sentence_id} field shape changed"));
        }
        let suspect = suspect_fields(shapes, key, sentence_id, &fields);
        if !suspect.is_empty() {
            blanked = blank_fields(nmea_str, &suspect);
            shapes.blanked += 1;
        }
    }
    let nmea_str: &str = if blanked.is_empty() { nmea_str } else { &blanked };
    if sentence_id == "GST" {
        // nmea 0.7's Nmea::parse refuses GST (unsupported): read it here, the same rules as RMC/GGA
        let key = nmea_str.get(1..6).ok_or_else(|| anyhow!("{sentence_id} talker is not ASCII"))?;
        if !shape_ok(shapes, key, sentence_id, nmea_str) {
            return Err(anyhow!("{sentence_id} field shape changed"));
        }
        crate::status_fields::gst_to_params(&mut shapes.fresh, params, nmea_str);
        return Ok(ret);
    }
    if sentence_id == "GSV" && !gsv_pages_ok(nmea_str) {
        return Err(anyhow!("GSV page number out of range"));
    }
    if sentence_id == "GSV" {
        crate::gsv_signals::sigs_feed(&mut shapes.sky.sigs, nmea_str);
    }
    let gsv_last_page = sentence_id == "GSV" && {
        // as numbers: "2,02" is a last page too (compared as text, such a cycle never completed, R40-1)
        let mut f = nmea_str.split(',').skip(1);
        matches!((f.next().map(str::parse::<u16>), f.next().map(str::parse::<u16>)), (Some(Ok(t)), Some(Ok(p))) if t == p)
    };
    let fix_type = parser.parse(nmea_str).map_err(|e| anyhow!("{e}"))?;
    let pr = parse_str(nmea_str).map_err(|e| {anyhow!("{e}")})?;

    match pr {
        ParseResult::AAM(_) => {}
        ParseResult::ALM(_) => {}
        ParseResult::APA(_) => {}
        ParseResult::BOD(_) => {}
        ParseResult::BWC(_) => {}
        ParseResult::BWW(_) => {}
        ParseResult::DBK(_) => {}
        ParseResult::DPT(_) => {}
        ParseResult::GBS(_) => {}
        ParseResult::GGA(gga) => {
	    crate::status_fields::gga_diff_to_params(&mut shapes.fresh, params, nmea_str);
	    if gga.fix_type.is_some_and(|f| f.is_valid()) {
		sky_pos(&mut shapes.sky, talker_id, gga.latitude, gga.longitude, crate::status_fields::line_time(nmea_str));
	    } else {
		// this talker says it has no position now: not kept for the 5 s of `still_fresh`
		shapes.sky.pos.remove(talker_id);
	    }
	    match gga.fix_type {
		Some(ft) => {
		    let ft_str = format!("{:?}", ft);
		    let t = if room { talker_id } else { crate::utils::TALKER_ID_ANY };
		    put_param(params, t.to_string(), "fix_quality".to_string(), Value::from(ft_str));
		}
		_ => {}
	    }
	    
        }
        ParseResult::GLL(_) => {}
        ParseResult::GNS(_) => {}
        ParseResult::GSA(gsa) => {
	    let sids = gsa.fix_sats_prn;
	    // a second, empty $GPGSA (old receivers: GLONASS in a $GPGSA) is not "GPS has none":
	    // it never takes back the GPS satellites a $GPGSA named since the last RMC (R21-B1)
	    let second_gp = talker_id == "GP" && sids.is_empty() && gsa_has_no_system_id(nmea_str)
		&& shapes.sky.used_at.get(TALKER_GP) == Some(&shapes.sky.rmc_n)
		&& shapes.sky.used.get(TALKER_GP).is_some_and(|u| !u.is_empty());
	    if second_gp {
	    } else if let Some(talker) = get_gsa_talker_id_from_gsa_nmea(nmea_str, talker_id, &sids) {
		//println!("Detected talker: {}", talker);
		// Several GSA of one system that follow each other with no other sentence between
		// are one list (R23-B1): ST Teseo LIV4F sends each system twice per epoch, the
		// second a part of the first, and its GGA counts the first (gpsd
		// test/daemon/st-teseo-liv4f.log: 3 + 3 + 7 in the first GSA of GPS / Galileo /
		// BeiDou, GGA 13). A GSA after any other sentence starts the list again.
		let run = shapes.sky.gsa_run;
		let mut list: Vec<u32> = match shapes.sky.used.remove(talker) {
		    Some(l) if shapes.sky.used_run.get(talker) == Some(&run) => l,
		    _ => Vec::new(),
		};
		for p in sids.iter() {
		    if !list.contains(p) && list.len() < GSA_USED_MAX {
			list.push(*p);
		    }
		}
		put_param(params, format!("{}", talker), "n_sats_used".to_string(), Value::from(list.len()));
		shapes.sky.used.insert(talker, list);
		shapes.sky.used_run.insert(talker, run);
		shapes.sky.used_at.insert(talker, shapes.sky.rmc_n);
		shapes.sky.used_time.insert(talker, shapes.sky.rmc_time);
	    } else if talker_id == "GN" && sids.is_empty() && gsa_has_no_system_id(nmea_str) {
		// NMEA 4.0: one $GNGSA per system, told apart by its PRNs; an empty one names none.
		// It still says a system has no satellite in the fix: each system counted this way
		// (GPS, GLONASS) and not named since the last RMC has none now (R21-B1). GN talker
		// only. Sources: u-blox M8 UBX-13003221 R28 31.1.7 and 31.2.11.1 (GSA "output
		// multiple times, once for each GNSS", unused fields empty, systemId only from NMEA
		// 4.10); gpsd test/daemon/neo-m8n.log (two $GNGSA, GPS then GLONASS PRNs, no system
		// ID) and sl869.log (Telit SL869: a $GNGSA with satellites, then all-empty ones)
		for t in [TALKER_GP, TALKER_GL] {
		    if shapes.sky.used_at.get(t).is_some_and(|at| *at != shapes.sky.rmc_n) {
			put_param(params, t.to_string(), "n_sats_used".to_string(), Value::from(0));
			shapes.sky.used.insert(t, Vec::new());
		    }
		}
	    }
	}
        ParseResult::GST(_) => {}
        ParseResult::GSV(_) => {
	    if gsv_last_page {
		shapes.sky.gsv_cycle += 1;
	    }
	}
        ParseResult::HDT(_) => {}
        ParseResult::MDA(_) => {}
        ParseResult::MTW(_) => {}
        ParseResult::MWV(_) => {}
        ParseResult::RMC(rmc) => {
	    let rmc_ts = match (rmc.fix_date, rmc.fix_time) {
		(Some(fd), Some(ft)) => {
		    fd.and_time(ft).and_utc().timestamp_millis()
		}
		_ => -1,
            };
	    
	    // Java reads the ANY_ keys: they are written also when the talker's own are not
	    let t = if room { talker_id } else { crate::utils::TALKER_ID_ANY };
	    put_param(params, t.to_string(), "rmc_ts".to_string(), Value::from(rmc_ts));
	    shapes.sky.rmc_n += 1;
	    shapes.sky.rmc_time = crate::status_fields::line_time(nmea_str);
	    if !matches!(format!("{:?}", rmc.status_of_fix).as_str(), "Invalid") {
		let rmc_time = shapes.sky.rmc_time;
		sky_pos(&mut shapes.sky, talker_id, rmc.lat, rmc.lon, rmc_time);
	    } else {
		shapes.sky.pos.remove(talker_id);
	    }

	    // nmea 0.7 satellites() panics past 58 satellites (fixed Vec + unwrap): keep the last count then
	    let sat_groups = match std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| parser.satellites())) {
		Ok(v) => v,
		Err(_) => {
		    shapes.sat_panics += 1; // diag reads the change
		    Default::default()
		}
	    };
	    let sat_groups_all: Vec<Satellite> = sat_groups.iter().cloned().collect();
	    let mut type_to_sat_map: HashMap<GnssType, Vec<Satellite>> = HashMap::new();
	    for sg in sat_groups {
		type_to_sat_map.entry(sg.gnss_type()).or_default().push(sg.clone());
	    }
	    
	    // sorted: put_param also writes ANY_n_sats_in_view, which HashMap order made random (golden_tests)
	    let mut by_type: Vec<(&GnssType, &Vec<Satellite>)> = type_to_sat_map.iter().collect();
	    by_type.sort_by_key(|(gt, _)| get_talker_id_for_gt(gt).map(|t| t.to_string()).unwrap_or_default());
	    for (gt, sats) in by_type {
		let talker = get_talker_id_for_gt(gt);
		match talker {
		    Some(t) => {
			put_param(params, format!("{}", t), "n_sats_in_view".to_string(), Value::from(sats.len()));
		    }
		    None => {
		    }
		}
		
	    }


	    //dump parser state
            put_param(params, TALKER_NONE.to_string(), "fix_type".to_string(), Value::from(format!("{:?}", fix_type)));
	    put_param(params, TALKER_NONE.to_string(), "status".to_string(), Value::from(format!("{:?}", rmc.status_of_fix)));
            // when the previous RMC arrived: Java judges "this or the previous epoch's" by it (R30-B3)
            if let Some(prev) = params.get("lat_ts").cloned() {
                params.insert("rmc_prev_at_ms".to_string(), prev);
            }
            put_param(params, TALKER_NONE.to_string(), "lat".to_string(), Value::from(parser.latitude));
            put_param(params, TALKER_NONE.to_string(), "lon".to_string(), Value::from(parser.longitude));
            put_param(params, TALKER_NONE.to_string(), "alt".to_string(), Value::from(parser.altitude)); //MSL Altitude in meters
            //Get height/separation of geoid above WGS84 ellipsoid, i.e. difference between WGS-84 earth ellipsoid and mean sea level.
            put_param(params, TALKER_NONE.to_string(), "geoidal_height".to_string(), Value::from(parser.geoid_separation));
	    //println!("set n_sats_used: {:?}", parser.num_of_fix_satellites);
            put_param(params, TALKER_NONE.to_string(), "n_sats_used".to_string(), Value::from(parser.num_of_fix_satellites));
	    //put_param(talker_id, "ellipsoidal_height", gga.getAltitude() + gga.getGeoidalHeight());
	    match parser.geoid_altitude() {
		Some(alt_plus_geodal_height) => {
		    put_param(params, TALKER_NONE.to_string(), "ellipsoidal_height".to_string(), Value::from(alt_plus_geodal_height));
		}
		// unknown now (a 2D fix, no geoid separation): never the last 3D epoch's height (R20-B1)
		None => put_param(params, TALKER_NONE.to_string(), "ellipsoidal_height".to_string(), Value::Null),
	    }
            put_param(params, TALKER_NONE.to_string(), "vdop".to_string(), Value::from(parser.vdop));
            put_param(params, TALKER_NONE.to_string(), "hdop".to_string(), Value::from(parser.hdop));
            put_param(params, TALKER_NONE.to_string(), "pdop".to_string(), Value::from(parser.pdop));
            put_param(params, TALKER_NONE.to_string(), "speed_over_ground".to_string(), Value::from(parser.speed_over_ground));
            put_param(params, TALKER_NONE.to_string(), "true_course".to_string(), Value::from(parser.true_course));

	    crate::status_fields::fresh_epoch(&mut shapes.fresh, params, shapes.sky.rmc_time);
	    let mut psd = serde_json::to_value(&params)?;
	    if let Value::Object(st) = &mut psd {
		if shapes.sky.gsv_cycle != shapes.sky.sent_cycle {
		    shapes.sky.sent_cycle = shapes.sky.gsv_cycle;
		    st.insert("sats".to_string(), sats_json(&sat_groups_all, &shapes.sky.used, &shapes.sky.sigs));
		    st.insert("sats_keys_v".to_string(), Value::from(crate::gsv_signals::SATS_KEYS_VERSION));
		    crate::gsv_signals::sigs_sent(&mut shapes.sky.sigs);
		}
		let used = used_prns_json(&shapes.sky);
		if used.as_object().is_some_and(|m| !m.is_empty()) {
		    st.insert("used_prns".to_string(), used);
		    st.insert("used_prns_v".to_string(), Value::from(USED_PRNS_VERSION));
		}
		let pos = pos_by_sys_json(&shapes.sky);
		if pos.as_object().is_some_and(|m| !m.is_empty()) {
		    st.insert("pos_by_sys".to_string(), pos);
		}
	    }
	    ret.insert("state".to_string(), psd);
        }
        ParseResult::TTM(_) => {}
        ParseResult::TXT(_) => {}
        ParseResult::VHW(_) => {}
        ParseResult::VTG(_) => {}
        ParseResult::WNC(_) => {}
        ParseResult::ZDA(_) => {}
        ParseResult::ZFO(_) => {}
        ParseResult::ZTG(_) => {}
        ParseResult::PGRMZ(_) => {}
        ParseResult::Unsupported(us) => {
	}
    }

    
    Ok(ret)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::collections::VecDeque;
    use crate::gnss_parser::queue_and_parse;
    use nmea::SentenceType;
    use serde_json::json;

    #[test]
    fn test_nmea_parse_map_state()
    {
	let nav_st = vec![SentenceType::RMC];
	let mut input_buffer: VecDeque<u8> = VecDeque::new();
	let mut params: HashMap<String, Value> = HashMap::new();
	let mut parser: Nmea = Nmea::create_for_navigation(&nav_st).unwrap();
	let example_nmea_gga = "$GNGGA,045115.00,0000.000,N,00000.000,E,1,12,0.60,3.0,M,-13.0,M,,*6F\n";
	let _ex1 = format!("chad_yak_pai_wangkeaw_leaw{}", example_nmea_gga);
	let ex1 = _ex1.as_str();
	let inputs = vec![
	    example_nmea_gga,
            "$GAGSV,2,1,07,02,28,068,28,07,04,307,21,13,16,327,29,15,68,339,,0*73\n",
            "$GAGSV,2,1,07,02,28,068,28,07,04,307,21,13,16,327,29,15,68,339,,0*73\r\n",
            "$GNRMC,095520.00,A,2733.35607,S,15302.15703,E,0.042,,240719,,,A,V*0A\n",

            "03:01:42  $GNGSA,A,3,17,05,12,19,09,28,02,06,,,,,1.10,0.49,0.99,1*03\n",
            "03:01:42  $GNGSA,A,3,81,67,66,79,78,,,,,,,,1.10,0.49,0.99,2*06\n",
            "03:01:42  $GNGSA,A,3,04,33,19,31,24,12,,,,,,,1.10,0.49,0.99,3*05\n",
            "03:01:42  $GNGSA,A,3,23,28,27,08,10,07,13,16,09,,,,1.10,0.49,0.99,4*05\n",
            "$GNGSA,A,3,26,31,10,32,14,16,25,20,18,22,41,,1.34,0.74,1.12*16\n",

            "03:52:31  $GPGSV,3,1,12,02,30,352,41,05,67,295,38,06,18,039,28,09,03,049,37,1*68\n",
            "03:52:31  $GPGSV,3,2,12,12,44,295,46,13,32,171,31,15,12,204,32,17,34,106,31,1*6B\n",
            "03:52:31  $GPGSV,3,3,12,19,43,089,27,24,06,235,,25,08,315,,28,06,154,,1*6C\n",

            "03:52:31  $GPGSV,3,1,12,02,30,352,,05,67,295,23,06,18,039,35,09,03,049,,6*68\n",
            "03:52:31  $GPGSV,3,2,12,12,44,295,35,13,32,171,,15,12,204,23,17,34,106,25,6*6F\n",
            "03:52:31  $GPGSV,3,3,12,19,43,089,,24,06,235,,25,08,315,,28,06,154,,6*6E\n",

            "03:52:31  $GLGSV,3,1,10,66,14,029,43,67,66,046,39,68,51,193,,69,03,202,,1*76\n",
            "03:52:31  $GLGSV,3,2,10,78,05,173,,79,23,220,28,80,16,275,,81,26,053,34,1*71\n",
            "03:52:31  $GLGSV,3,3,10,82,20,360,32,88,08,097,,1*73\n",
            "03:52:31  $GLGSV,3,1,10,66,14,029,33,67,66,046,09,68,51,193,,69,03,202,,3*70\n",
            "03:52:31  $GLGSV,3,2,10,78,05,173,,79,23,220,21,80,16,275,,81,26,053,27,3*78\n",
            "03:52:31  $GLGSV,3,3,10,82,20,360,26,88,08,097,,3*74\n",
            "03:52:31  $GAGSV,3,1,10,01,14,165,18,04,53,180,30,09,07,208,22,11,05,307,,7*72\n",
            "03:52:31  $GAGSV,3,2,10,12,29,354,41,19,52,068,24,24,29,280,43,26,00,093,11,7*75\n",
            "03:52:31  $GAGSV,3,3,10,31,40,214,28,33,26,051,30,7*7A\n",
            "03:52:31  $GAGSV,3,1,10,01,14,165,,04,53,180,25,09,07,208,,11,05,307,,2*7A\n",
            "03:52:31  $GAGSV,3,2,10,12,29,354,33,19,52,068,23,24,29,280,33,26,00,093,,2*75\n",
            "03:52:31  $GAGSV,3,3,10,31,40,214,15,33,26,051,,2*72\n",
            "03:52:31  $GBGSV,5,1,18,01,45,099,,02,68,253,,03,77,122,,04,23,094,,1*79\n",
            "03:52:31  $GBGSV,5,2,18,05,40,264,,06,54,132,10,07,42,177,30,08,28,020,30,1*7F\n",
            "03:52:31  $GBGSV,5,3,18,09,43,169,,10,55,209,27,13,33,352,39,16,53,145,37,1*7F\n",
            "03:52:31  $GBGSV,5,4,18,18,37,350,,20,16,216,,23,08,156,,27,38,003,39,1*79\n",
            "03:52:31  $GBGSV,5,5,18,28,37,072,35,30,04,321,,1*75\n",
            "03:52:31  $GBGSV,5,1,18,01,45,099,,02,68,253,,03,77,122,,04,23,094,,3*7B\n",
            "03:52:31  $GBGSV,5,2,18,05,40,264,,06,54,132,26,07,42,177,29,08,28,020,37,3*77\n",
            "03:52:31  $GBGSV,5,3,18,09,43,169,,10,55,209,24,13,33,352,39,16,53,145,26,3*7E\n",
            "03:52:31  $GBGSV,5,4,18,18,37,350,,20,16,216,,23,08,156,,27,38,003,,3*71\n",
            "03:52:31  $GBGSV,5,5,18,28,37,072,,30,04,321,,3*71\n",
            "03:52:31  $GNGLL,0641.64673,N,10137.05675,E,035231.00,A,A*77\n",
            "03:52:31  $PUBX,00,035231.00,0641.64673,N,10137.05675,E,19.144,G3,1.2,2.2,0.015,0.00,0.037,,0.51,0.93,0.58,26,0,0*6D\n",
            "03:52:31  $PUBX,03,32,2,U,352,30,41,064,5,U,295,67,38,064,6,U,039,18,28,064,9,e,049,03,,000,12,U,295,44,46,064,13,U,171,32,31,061,15,U,204,12,32,064,17,U,106,34,31,007,19,U,089,43,27,003,24,-,235,06,,000,25,-,315,08,,000,28,e,154,06,,000,30,-,123,-2,,000,211,e,165,14,18,000,214,U,180,53,30,020,219,-,208,07,,000,221,-,307,05,,000,222,U,354,29,41,064,229,U,068,52,24,000,234,U,280,29,43,064,236,e,093,00,,000,241,U,214,40,28,026,243,U,051,26,30,064,159,-,099,45,,000,160,-,253,68,,000,161,-,122,77,,000,162,-,094,23,,000,163,-,264,40,,000,33,e,132,54,10,000,34,U,177,42,30,020,35,U,020,28,30,064,36,e,169,43,,000*38\n" ,
            "03:52:31  $PUBX,04,035231.00,140919,532351.00,2070,18,541289,165.421,08*1A\n",
            "$GNVTG,,T,,M,0.206,N,0.382,K,A*30\n",
            ex1,
	    "$GNRMC,095520.00,A,2733.35607,S,15302.15703,E,0.042,,240719,,,A,V*0A\n",
	];

	for instr in inputs {
	    println!("instr0: {instr}");
            let bb = instr.as_bytes();
            let parsed_pkts = queue_and_parse(&mut input_buffer, &mut params, &mut parser, bb).unwrap();
            println!("parsed_json: {}", serde_json::to_string_pretty(&parsed_pkts).unwrap());
	}
	
	println!("params state: {:?}", params);
	println!("parser state: {:?}", parser);
	

	assert_eq!(2, params.get("GN_GGA_count").unwrap().as_number().unwrap().as_u64().unwrap()) ;
	assert_eq!(2, params.get("GN_RMC_count").unwrap().as_number().unwrap().as_u64().unwrap());
        assert_eq!(8, params.get("GA_GSV_count").unwrap().as_number().unwrap().as_u64().unwrap());
	
        //println!("n_sats_in_view: {}", );
	println!("n_sats_used: {:?}", parser.num_of_fix_satellites);
	assert_eq!(12, params["n_sats_used"].as_u64().unwrap());

	assert_eq!(11, params["GP_n_sats_used"].as_u64().unwrap());
	assert_eq!(12, params["GP_n_sats_in_view"].as_u64().unwrap());

	assert_eq!(5, params["GL_n_sats_used"].as_u64().unwrap());
	assert_eq!(10, params["GL_n_sats_in_view"].as_u64().unwrap());

	assert_eq!(6, params["GA_n_sats_used"].as_u64().unwrap());
	assert_eq!(10, params["GA_n_sats_in_view"].as_u64().unwrap());

	assert_eq!(9, params["GB_n_sats_used"].as_u64().unwrap());
	assert_eq!(18, params["GB_n_sats_in_view"].as_u64().unwrap());

	println!("UBX_POSITION_numSvs: {}", params["UBX_POSITION_numSvs"]);
	assert_eq!(26, params["UBX_POSITION_numSvs"].as_str().unwrap().parse::<i32>().unwrap());

	let plist = ["lat", "lon", "alt", "geoidal_height",  "ellipsoidal_height"];
	for pi in plist.iter() {
	    let k = &format!("{}", pi);
	    println!("k: {k}");
            println!("{}: {}", pi, params[k]);
	}

	assert!(params["lat"].as_f64().unwrap() == -27.5559345);
	assert!(params["lon"].as_f64().unwrap() == 153.0359505);
	
    }

    #[test]
    fn test_nmea_pkt_parse()
    {
	let mut input_buffer: VecDeque<u8> = VecDeque::new();
	let mut params_state: HashMap<String, Value> = HashMap::new();
	let mut parser_state: Nmea = Nmea::default();

	//GA-GSV
	let nmea = "$GAGSV,2,1,07,02,28,068,28,07,04,307,21,13,16,327,29,15,68,339,,0*73\n".to_string();
	let bb = nmea.as_bytes();
	queue_and_parse(&mut input_buffer, &mut params_state, &mut parser_state, bb).unwrap();
	let parsed_pkts = queue_and_parse(&mut input_buffer, &mut params_state, &mut parser_state, bb).unwrap();
	println!("parsed_json: {}", serde_json::to_string_pretty(&parsed_pkts).unwrap());
	assert_eq!(parsed_pkts.len(), 1);
	assert_eq!(
            parsed_pkts[0],
            json!({
		"type": "nmea",
		"talker": "GA",
		"name": "GSV",
		"nmea": "$GAGSV,2,1,07,02,28,068,28,07,04,307,21,13,16,327,29,15,68,339,,0*73"
            })
	);

	let s = concat!(
	    "�b\u{1}0\u{4}\u{1}�e�\u{11}\u{15}\u{4}\u{0}\u{0}\n",
	    "\u{2}\n",
	    "\u{7}\" \u{1F}Z\u{1}W���\u{3}\u{6}\n",
	    "\u{7}\"?,\u{0}����\u{8}\u{C}\n",
	    "\u{7} \n",
	    "�\u{0}����\u{4}\n",
	    "\n",
	    "\u{7}\u{1B}\u{14}D\u{1}\u{15}���\u{0}\u{F}\n",
	    "\u{7}\"\u{E}\u{1F}\u{1}����\u{1}\u{11}\n",
	    "\u{7}&.�\u{0}����\u{7}\u{13}\n",
	    "\u{4}\u{14}=�\u{0}L���\u{E}\u{18}\n",
	    "\u{7}\u{1D}\"�\u{0}�\u{3}\u{0}\u{0}\u{2}\u{1C}\n",
	    "\u{7}\u{1F}\u{1C}a\u{0}U���\u{11}\u{1E}\n",
	    "\u{7}\u{1A}\u{B} \u{0}�\u{2}\u{0}\u{0}\u{B}�\n",
	    "\u{7}\u{1C}\u{1C}D\u{0}�\u{7}\u{0}\u{0}\n",
	    "�\u{C}\u{4}\u{14}\u{4}3\u{1}z\u{3}\u{0}\u{0}\t�\n",
	    "\u{7}\u{1D}\u{10}G\u{1}!\u{1}\u{0}\u{0}\u{C}�\u{10}\u{1}\u{0}�\u{0}\u{0}\u{0}\u{0}\u{0}\u{0}��\u{C}\u{0}\u{0}DS\u{1}\u{0}\u{0}\u{0}\u{0}\u{6}�\n",
	    "\u{7}\u{1F}%�\u{0}.\u{0}\u{0}\u{0}\u{F}�\n",
	    "\u{7}$D�\u{0}A\u{0}\u{0}\u{0}��\u{4}\u{0}\u{0}\u{4}�\u{0}\u{0}\u{0}\u{0}\u{0}\u{12}�\u{4}\u{4}\u{10}\u{C}[...\n",
	    "$GNRMC,095520.00,A,2733.35607,S,15302.15703,E,0.042,,240719,,,A,V*0A\n"
	);
	let bb = s.as_bytes();
	let parsed_pkts = queue_and_parse(&mut input_buffer, &mut params_state, &mut parser_state, bb).unwrap();
	println!("parsed_json: {}", serde_json::to_string_pretty(&parsed_pkts).unwrap());
	assert_eq!(parsed_pkts.len(), 1);
	assert_eq!(
            parsed_pkts[0].get("name").unwrap().as_str().unwrap(),
	    "RMC"
	);
    }

    #[test]
    fn test_talker_gp_badelf_gps_pro_plus()
    {
	let mut input_buffer: VecDeque<u8> = VecDeque::new();
	let mut params_state: HashMap<String, Value> = HashMap::new();
	let mut parser_state: Nmea = Nmea::default();

	let nmea = "$GPRMC,074955.000,A,0641.0037,N,10139.4031,E,0.14,118.40,101223,,,D*60\n".to_string();
	let bb = nmea.as_bytes();
	queue_and_parse(&mut input_buffer, &mut params_state, &mut parser_state, bb).unwrap();
	let parsed_pkts = queue_and_parse(&mut input_buffer, &mut params_state, &mut parser_state, bb).unwrap();
	println!("parsed_json: {}", serde_json::to_string_pretty(&parsed_pkts).unwrap());
	println!("pm: {}", serde_json::to_string_pretty(&params_state).unwrap());
	assert_eq!(params_state["lat"], 6.683395);
	assert_eq!(params_state["lon"], 101.65671833333333);
	assert_eq!(params_state["GP_rmc_ts"], 1702194595000u64);
		
    }

    #[test]
    fn test_talker_gn_case()
    {
	let mut input_buffer: VecDeque<u8> = VecDeque::new();
	let mut params_state: HashMap<String, Value> = HashMap::new();
	let mut parser_state: Nmea = Nmea::default();

	let mut parsed_pkts = queue_and_parse(&mut input_buffer, &mut params_state, &mut parser_state, "$GNGSA,A,3,26,31,10,32,14,16,25,20,18,22,41,,1.34,0.74,1.12*16\n".as_bytes()).unwrap();
	parsed_pkts = queue_and_parse(&mut input_buffer, &mut params_state, &mut parser_state, "$GNGSA,A,3,73,80,70,,,,,,,,,,1.34,0.74,1.12*10\n".as_bytes()).unwrap();
	parsed_pkts = queue_and_parse(&mut input_buffer, &mut params_state, &mut parser_state, "$GNRMC,020125.00,A,1845.82207,N,09859.94984,E,0.027,,101219,,,F,V*1A\n".as_bytes()).unwrap();
	println!("parsed_json: {}", serde_json::to_string_pretty(&parsed_pkts).unwrap());
	println!("pm: {}", serde_json::to_string_pretty(&params_state).unwrap());
	assert_eq!(params_state["lat"], 18.763701166666667);
	assert_eq!(params_state["lon"], 98.999164);
		
    }
}
