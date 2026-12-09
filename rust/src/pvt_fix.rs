//! Position from binary frames, for receivers that send no NMEA RMC (WP16, experimental):
//! u-blox NAV-PVT (+ NAV-DOP, NAV-SAT of the same or the previous epoch), u-blox HNR-PVT
//! (WP20) and the RaceBox Mini / Micro data message. The output `pvt_state` carries the same keys as an RMC's
//! `state` (lat, lon, lat_ts, ANY_rmc_ts, status, alt, ellipsoidal_height, hdop, vdop, pdop,
//! speed_over_ground, true_course, n_sats_used, ANY_fix_quality, sats), so the service's one
//! fix path (fix_from_params) mocks it. Whether it is used is the service's policy (the
//! experimental switches, and NMEA RMC wins while it arrives).
//!
//! Sources:
//! - u-blox interface descriptions UBX-13003221 (M8, protocol 15-23) and UBX-18010854 (F9P,
//!   protocol 27): NAV-PVT 0x01 0x07 (92-byte payload; 84 bytes in protocol 14, u-blox 7,
//!   without flags3), NAV-DOP 0x01 0x04 (18 bytes), NAV-SAT 0x01 0x35 (8 + 12 x numSvs).
//! - HNR-PVT 0x28 0x00 (72-byte payload, UBX-13003221 section "UBX-HNR-PVT", M8 ADR / UDR
//!   products only): the high-rate output of the sensor-fusion filter. It has no numSV,
//!   carrSoln or pDOP; time nano sits at offset 12 (no tAcc), the position from offset 20.
//!   Rate interplay (decided here, WP20): while a usable HNR-PVT arrived within
//!   `AUX_MAX_AGE_MS` of GPS time, HNR-PVT is THE position and a NAV-PVT only feeds its
//!   context (satellites used, PDOP); an unusable HNR-PVT beside a usable NAV-PVT of the same
//!   time is not sent (a fusion filter still starting would flip the fix Valid / Invalid at
//!   the high rate); once HNR-PVT stops, NAV-PVT is the position again after 2 s. An HNR fix is
//!   at most DGNSS (it carries no carrier solution).
//! - RaceBox data message 0xFF 0x01, 80-byte payload, framed like UBX: offsets as read in
//!   the public ESP32 client github.com/lademeister/ESP32-RaceBox (2025-02-25, which quotes
//!   RaceBox's "BLE Protocol Documentation"; that document is sent by e-mail on request and
//!   was not read). Only the fields that client names are used; the fix-status flags only for
//!   "GNSS fix OK" (bit 0), so a RaceBox fix is never called DGNSS or RTK.
#![warn(warnings, clippy::all)] // new code is clippy-clean (the crate root allows warnings)
use serde_json::{Map, Value};
use std::collections::HashMap;

/// Version of the keys this module writes (the service reads it with the rest).
pub const PVT_KEYS_V: u32 = 1;
/// A NAV-DOP / NAV-SAT is used with a NAV-PVT at most this far behind it (one epoch at 0.5 Hz).
pub const AUX_MAX_AGE_MS: u32 = 2000;
const WEEK_MS: u32 = 604_800_000;
/// Keys also written as `ANY_<key>`, as the NMEA parser writes them.
const ANY_TWINS: [&str; 4] = ["alt", "ellipsoidal_height", "geoidal_height", "pdop"];
/// NAV-SAT holds at most this many satellites (u-blox: numSvs is a u8).
const SAT_MAX: usize = 255;

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Pvt {
    pub source: &'static str, // "NAV-PVT", "HNR-PVT" or "RaceBox"
    pub itow: u32,
    /// receiver UTC time in ms since 1970 when date and time are valid
    pub time_ms: Option<i64>,
    pub fix_type: u8,
    pub fix_ok: bool,
    pub diff: bool,
    pub carr: u8,           // 0 none, 1 float, 2 fixed
    pub num_sv: Option<u8>, // HNR-PVT has none of its own
    pub lat: f64,
    pub lon: f64,
    pub llh_valid: bool,
    pub height_m: f64,
    pub msl_m: f64,
    pub hacc_m: f64,
    pub vacc_m: f64,
    pub speed_m_s: f64,
    pub head_deg: f64,
    pub pdop: f64,
    pub racebox_battery_raw: Option<u8>,
    pub racebox_g_mg: Option<(i16, i16, i16)>,
}

#[derive(Debug, Clone, Default, PartialEq)]
pub struct Sat {
    pub sys: &'static str,
    pub prn: u32,
    pub cn0: u8,
    pub el: i8,
    pub az: i16,
    pub used: bool,
}

/// The latest NAV-DOP / NAV-SAT, kept between frames (in `Shapes`, cleared with it).
#[derive(Debug, Clone, Default)]
pub struct PvtCtx {
    dop: Option<(u32, f64, f64)>, // itow, hdop, vdop
    sats: Option<(u32, Vec<Sat>)>,
    sats_sent_itow: Option<u32>,
    /// the last NAV-PVT: itow, satellites used, pdop, usable
    nav: Option<(u32, u8, f64, bool)>,
    /// GPS time of the last usable HNR-PVT
    hnr_ok_itow: Option<u32>,
    /// when each of the above arrived (the caller's clock, ms): see `fresh`
    dop_seen_ms: u64,
    sats_seen_ms: u64,
    nav_seen_ms: u64,
    hnr_seen_ms: u64,
}

/// A remembered frame counts only this long after it arrived. The time of week repeats every
/// week, so a frame of a message the receiver stopped sending would otherwise be "near" again
/// one week later (R13-C4); an hour is far over any delivery delay and far under a week.
pub const CTX_MAX_AGE_MS: u64 = 3_600_000;

fn fresh(seen_ms: u64, now_ms: u64) -> bool {
    now_ms.abs_diff(seen_ms) <= CTX_MAX_AGE_MS
}

fn u16_at(p: &[u8], o: usize) -> Option<u16> {
    Some(u16::from_le_bytes(p.get(o..o + 2)?.try_into().ok()?))
}
fn i16_at(p: &[u8], o: usize) -> Option<i16> {
    Some(i16::from_le_bytes(p.get(o..o + 2)?.try_into().ok()?))
}
fn u32_at(p: &[u8], o: usize) -> Option<u32> {
    Some(u32::from_le_bytes(p.get(o..o + 4)?.try_into().ok()?))
}
fn i32_at(p: &[u8], o: usize) -> Option<i32> {
    Some(i32::from_le_bytes(p.get(o..o + 4)?.try_into().ok()?))
}

/// Days since 1970-01-01 of a proleptic Gregorian date (H. Hinnant's days_from_civil).
fn days_from_civil(y: i64, m: i64, d: i64) -> i64 {
    let y = if m <= 2 { y - 1 } else { y };
    let era = if y >= 0 { y } else { y - 399 } / 400;
    let yoe = y - era * 400;
    let mp = (m + 9) % 12;
    let doy = (153 * mp + 2) / 5 + d - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    era * 146_097 + doe - 719_468
}

/// UTC ms of a frame's date and time; None unless valid and in range.
fn utc_ms(p: &[u8], valid_date_time: bool, nano_at: usize) -> Option<i64> {
    if !valid_date_time {
        return None;
    }
    let (y, mo, d, h, mi, s) = (
        u16_at(p, 4)?,
        *p.get(6)?,
        *p.get(7)?,
        *p.get(8)?,
        *p.get(9)?,
        *p.get(10)?,
    );
    if !(1980..=2200).contains(&y)
        || !(1..=12).contains(&mo)
        || !(1..=31).contains(&d)
        || h > 23
        || mi > 59
        || s > 60
    {
        return None;
    }
    let nano = i32_at(p, nano_at)? as i64;
    if nano.abs() > 1_000_000_000 {
        return None;
    }
    let days = days_from_civil(y as i64, mo as i64, d as i64);
    Some(
        ((days * 24 + h as i64) * 60 + mi as i64) * 60_000
            + s as i64 * 1000
            + nano.div_euclid(1_000_000),
    )
}

/// NAV-PVT payload (84 or 92+ bytes); None when too short.
pub fn nav_pvt(p: &[u8]) -> Option<Pvt> {
    if p.len() < 84 {
        return None;
    }
    let valid = *p.get(11)?;
    let flags = *p.get(21)?;
    // flags3 bit 0 invalidLlh exists from protocol 15 (92-byte payload)
    let invalid_llh = p.len() >= 92 && (u16_at(p, 78)? & 1) == 1;
    Some(Pvt {
        source: "NAV-PVT",
        itow: u32_at(p, 0)?,
        time_ms: utc_ms(p, valid & 0x03 == 0x03, 16),
        fix_type: *p.get(20)?,
        fix_ok: flags & 1 == 1,
        diff: flags & 2 == 2,
        carr: (flags >> 6) & 3,
        num_sv: Some(*p.get(23)?),
        lon: i32_at(p, 24)? as f64 / 1e7,
        lat: i32_at(p, 28)? as f64 / 1e7,
        llh_valid: !invalid_llh,
        height_m: i32_at(p, 32)? as f64 / 1000.0,
        msl_m: i32_at(p, 36)? as f64 / 1000.0,
        hacc_m: u32_at(p, 40)? as f64 / 1000.0,
        vacc_m: u32_at(p, 44)? as f64 / 1000.0,
        speed_m_s: i32_at(p, 60)? as f64 / 1000.0,
        head_deg: i32_at(p, 64)? as f64 / 1e5,
        pdop: u16_at(p, 76)? as f64 / 100.0,
        racebox_battery_raw: None,
        racebox_g_mg: None,
    })
}

/// HNR-PVT payload length (the only one documented).
pub const HNR_PVT_LEN: usize = 72;

/// HNR-PVT payload (exactly 72 bytes).
pub fn hnr_pvt(p: &[u8]) -> Option<Pvt> {
    if p.len() != HNR_PVT_LEN {
        return None;
    }
    let valid = *p.get(11)?;
    let flags = *p.get(17)?;
    Some(Pvt {
        source: "HNR-PVT",
        itow: u32_at(p, 0)?,
        time_ms: utc_ms(p, valid & 0x03 == 0x03, 12),
        fix_type: *p.get(16)?,
        fix_ok: flags & 1 == 1,
        diff: flags & 2 == 2,
        carr: 0,
        num_sv: None,
        lon: i32_at(p, 20)? as f64 / 1e7,
        lat: i32_at(p, 24)? as f64 / 1e7,
        llh_valid: true,
        height_m: i32_at(p, 28)? as f64 / 1000.0,
        msl_m: i32_at(p, 32)? as f64 / 1000.0,
        speed_m_s: i32_at(p, 36)? as f64 / 1000.0,
        head_deg: i32_at(p, 44)? as f64 / 1e5,
        hacc_m: u32_at(p, 52)? as f64 / 1000.0,
        vacc_m: u32_at(p, 56)? as f64 / 1000.0,
        pdop: 0.0,
        racebox_battery_raw: None,
        racebox_g_mg: None,
    })
}

/// RaceBox data message payload (exactly 80 bytes).
pub fn racebox(p: &[u8]) -> Option<Pvt> {
    if p.len() != 80 {
        return None;
    }
    let valid = *p.get(11)?;
    Some(Pvt {
        source: "RaceBox",
        itow: u32_at(p, 0)?,
        time_ms: utc_ms(p, valid & 0x03 == 0x03, 16),
        fix_type: *p.get(20)?,
        fix_ok: *p.get(21)? & 1 == 1,
        diff: false,
        carr: 0,
        num_sv: Some(*p.get(23)?),
        lon: i32_at(p, 24)? as f64 / 1e7,
        lat: i32_at(p, 28)? as f64 / 1e7,
        llh_valid: *p.get(66)? & 1 == 0,
        height_m: i32_at(p, 32)? as f64 / 1000.0,
        msl_m: i32_at(p, 36)? as f64 / 1000.0,
        hacc_m: u32_at(p, 40)? as f64 / 1000.0,
        vacc_m: u32_at(p, 44)? as f64 / 1000.0,
        speed_m_s: i32_at(p, 48)? as f64 / 1000.0,
        head_deg: i32_at(p, 52)? as f64 / 1e5,
        pdop: u16_at(p, 64)? as f64 / 100.0,
        racebox_battery_raw: Some(*p.get(67)?),
        racebox_g_mg: Some((i16_at(p, 68)?, i16_at(p, 70)?, i16_at(p, 72)?)),
    })
}

/// NAV-DOP payload: (itow, hdop, vdop).
pub fn nav_dop(p: &[u8]) -> Option<(u32, f64, f64)> {
    if p.len() != 18 {
        return None;
    }
    Some((
        u32_at(p, 0)?,
        u16_at(p, 12)? as f64 / 100.0,
        u16_at(p, 10)? as f64 / 100.0,
    ))
}

/// The NMEA talker and PRN of a u-blox gnssId / svId (NMEA 4.10 numbering as GSV uses).
fn sys_prn(gnss_id: u8, sv: u8) -> Option<(&'static str, u32)> {
    let sv = sv as u32;
    match gnss_id {
        0 => Some(("GP", sv)),
        1 if (120..=158).contains(&sv) => Some(("GP", sv - 87)), // SBAS as NMEA 33-71
        2 => Some(("GA", sv)),
        3 => Some(("GB", sv)),
        5 => Some(("GQ", sv)),
        6 if sv <= 32 => Some(("GL", sv + 64)),
        7 => Some(("GI", sv)),
        _ => None,
    }
}

/// NAV-SAT payload: (itow, satellites); None when its length does not match numSvs.
pub fn nav_sat(p: &[u8]) -> Option<(u32, Vec<Sat>)> {
    let n = *p.get(5)? as usize;
    if p.len() != 8 + 12 * n || n > SAT_MAX {
        return None;
    }
    let mut out = Vec::with_capacity(n);
    for i in 0..n {
        let b = 8 + 12 * i;
        let Some((sys, prn)) = sys_prn(p[b], p[b + 1]) else {
            continue;
        };
        out.push(Sat {
            sys,
            prn,
            cn0: p[b + 2],
            el: p[b + 3] as i8,
            az: i16_at(p, b + 4)?,
            used: u32_at(p, b + 8)? & 0x08 != 0,
        });
    }
    Some((u32_at(p, 0)?, out))
}

/// Whether two GPS times of the week are within `AUX_MAX_AGE_MS` of each other (either way).
fn near(a: u32, b: u32) -> bool {
    if a >= WEEK_MS || b >= WEEK_MS {
        return false;
    }
    let d = (a + WEEK_MS - b) % WEEK_MS;
    d.min(WEEK_MS - d) <= AUX_MAX_AGE_MS
}

/// How far `aux` is behind `pvt` in ms of the GPS week; None when ahead or too old.
fn behind(pvt: u32, aux: u32) -> Option<u32> {
    if pvt >= WEEK_MS || aux >= WEEK_MS {
        return None;
    }
    let d = (pvt + WEEK_MS - aux) % WEEK_MS;
    (d <= AUX_MAX_AGE_MS).then_some(d)
}

/// GGA quality number of a PVT: 0 no fix, 1 autonomous, 2 DGNSS, 4 RTK fixed, 5 float, 6 DR.
pub fn quality(p: &Pvt) -> u8 {
    if !usable(p) {
        return 0;
    }
    match (p.carr, p.diff, p.fix_type) {
        (2, _, _) => 4,
        (1, _, _) => 5,
        (_, true, _) => 2,
        _ => 1,
    }
}

/// A position that may be mocked: fix OK, a 2D / 3D / GNSS+DR fix, coordinates in range.
pub fn usable(p: &Pvt) -> bool {
    p.fix_ok
        && matches!(p.fix_type, 2..=4)
        && p.llh_valid
        && p.lat.is_finite()
        && p.lon.is_finite()
        && p.lat.abs() <= 90.0
        && p.lon.abs() <= 180.0
        && !(p.lat == 0.0 && p.lon == 0.0)
}

fn put(m: &mut Map<String, Value>, k: &str, v: impl Into<Value>) {
    m.insert(k.to_string(), v.into());
}

/// The RMC-shaped state of one PVT. `now_ms` is lat_ts as the NMEA path writes it (the
/// phone's clock when the position was parsed); `counts` are copied (rx_pkts, rx_bad).
pub fn pvt_state(
    ctx: &mut PvtCtx,
    p: &Pvt,
    now_ms: u64,
    counts: &HashMap<String, Value>,
) -> Map<String, Value> {
    let mut m = Map::new();
    let ok = usable(p);
    put(&mut m, "pvt_keys_v", PVT_KEYS_V);
    put(&mut m, "pvt_source", p.source);
    put(&mut m, "status", if ok { "Valid" } else { "Invalid" });
    put(&mut m, "ANY_fix_quality", quality(p));
    if let Some(n) = p.num_sv {
        put(&mut m, "n_sats_used", n);
    }
    if let Some(t) = p.time_ms {
        put(&mut m, "ANY_rmc_ts", t);
    }
    if ok {
        put(&mut m, "lat", p.lat);
        put(&mut m, "lon", p.lon);
        put(&mut m, "lat_ts", now_ms);
        if p.fix_type != 2 {
            // a 2D fix has no height of its own
            put(&mut m, "alt", p.msl_m);
            put(&mut m, "ellipsoidal_height", p.height_m);
            put(&mut m, "geoidal_height", p.height_m - p.msl_m);
        }
        if p.hacc_m > 0.0 {
            put(&mut m, "pvt_hacc_m", p.hacc_m);
        }
        if p.vacc_m > 0.0 && p.fix_type != 2 {
            put(&mut m, "pvt_vacc_m", p.vacc_m);
        }
        if p.speed_m_s >= 0.0 {
            put(&mut m, "speed_over_ground", p.speed_m_s / 0.514444);
            if (0.0..=360.0).contains(&p.head_deg) {
                put(&mut m, "true_course", p.head_deg);
            }
        }
    }
    if p.pdop > 0.0 && p.pdop < 99.0 {
        put(&mut m, "pdop", p.pdop);
    }
    if let Some((it, h, v)) = ctx.dop {
        if behind(p.itow, it).is_some() && fresh(ctx.dop_seen_ms, now_ms) {
            if h > 0.0 && h < 99.0 {
                put(&mut m, "hdop", h);
            }
            if v > 0.0 && v < 99.0 {
                put(&mut m, "vdop", v);
            }
        }
    }
    if let Some((it, sats)) = &ctx.sats {
        if behind(p.itow, *it).is_some() && fresh(ctx.sats_seen_ms, now_ms) {
            let mut view: HashMap<&str, u32> = HashMap::new();
            for s in sats {
                *view.entry(s.sys).or_default() += 1;
            }
            for (sys, n) in view {
                put(&mut m, &format!("{sys}_n_sats_in_view"), n);
            }
            // the sky plot once per NAV-SAT, as once per GSV cycle on the NMEA path
            if ctx.sats_sent_itow != Some(*it) {
                ctx.sats_sent_itow = Some(*it);
                m.insert("sats".into(), sats_json(sats));
            }
        }
    }
    if let Some(b) = p.racebox_battery_raw {
        put(&mut m, "racebox_battery_raw", b);
    }
    if let Some((x, y, z)) = p.racebox_g_mg {
        put(&mut m, "racebox_g_mg", Value::from(vec![x, y, z]));
    }
    for k in ["rx_pkts", "rx_bad"] {
        if let Some(v) = counts.get(k) {
            m.insert(k.into(), v.clone());
        }
    }
    // the NMEA state has every value under ANY_ too, and that is the name the screen and the
    // PDOP alarm read
    for k in ANY_TWINS {
        if let Some(v) = m.get(k).cloned() {
            m.insert(format!("ANY_{k}"), v);
        }
    }
    m
}

fn sats_json(sats: &[Sat]) -> Value {
    Value::Array(
        sats.iter()
            .map(|s| {
                let mut m = Map::new();
                put(&mut m, "sys", s.sys);
                put(&mut m, "prn", s.prn);
                // u-blox: elevation and azimuth unknown are -91 / 0 with cno 0 often; keep sane ones
                if (-90..=90).contains(&s.el) {
                    put(&mut m, "el", s.el as f64);
                }
                if (0..=360).contains(&s.az) {
                    put(&mut m, "az", s.az as f64);
                }
                if s.cn0 > 0 {
                    put(&mut m, "cn0", s.cn0 as f64);
                }
                put(&mut m, "used", s.used);
                Value::Object(m)
            })
            .collect(),
    )
}

/// One framed UBX-style packet (B5 62 class id len payload ck): remembers NAV-DOP / NAV-SAT,
/// and for NAV-PVT and the RaceBox message adds `pvt_state` to the parser's output object
/// (`type` becomes "racebox" for RaceBox). Anything malformed is left as it was.
pub fn augment(
    ctx: &mut PvtCtx,
    pkt: &[u8],
    now_ms: u64,
    counts: &HashMap<String, Value>,
    out: &mut Map<String, Value>,
) {
    if pkt.len() < 8 {
        return;
    }
    let (class, id) = (pkt[2], pkt[3]);
    let len = (pkt[4] as usize) | ((pkt[5] as usize) << 8);
    let Some(payload) = pkt.get(6..6 + len) else {
        return;
    };
    match (class, id) {
        (0x01, 0x04) => {
            if let Some(d) = nav_dop(payload) {
                ctx.dop = Some(d);
                ctx.dop_seen_ms = now_ms;
            }
        }
        (0x01, 0x35) => {
            if let Some(s) = nav_sat(payload) {
                ctx.sats = Some(s);
                ctx.sats_seen_ms = now_ms;
            }
        }
        (0x01, 0x07) => {
            if let Some(p) = nav_pvt(payload) {
                ctx.nav = Some((p.itow, p.num_sv.unwrap_or(0), p.pdop, usable(&p)));
                ctx.nav_seen_ms = now_ms;
                // HNR-PVT is the position while it arrives (module header)
                if ctx.hnr_ok_itow.is_some_and(|h| near(p.itow, h))
                    && fresh(ctx.hnr_seen_ms, now_ms)
                {
                    out.insert("pvt_context_only".into(), Value::from("HNR-PVT"));
                    return;
                }
                out.insert(
                    "pvt_state".into(),
                    Value::Object(pvt_state(ctx, &p, now_ms, counts)),
                );
            }
        }
        (0x28, 0x00) => {
            if let Some(mut p) = hnr_pvt(payload) {
                let ok = usable(&p);
                let nav_fresh = fresh(ctx.nav_seen_ms, now_ms);
                let nav = ctx.nav.filter(|n| nav_fresh && near(p.itow, n.0));
                if ok {
                    ctx.hnr_ok_itow = Some(p.itow);
                    ctx.hnr_seen_ms = now_ms;
                } else if nav.is_some_and(|n| n.3) {
                    out.insert("pvt_context_only".into(), Value::from("NAV-PVT"));
                    return;
                }
                if let Some((_, n, pdop, _)) = nav {
                    p.num_sv = Some(n);
                    p.pdop = pdop;
                }
                out.insert(
                    "pvt_state".into(),
                    Value::Object(pvt_state(ctx, &p, now_ms, counts)),
                );
            }
        }
        (0xFF, 0x01) => {
            if let Some(p) = racebox(payload) {
                out.insert("type".into(), Value::from("racebox"));
                out.insert(
                    "pvt_state".into(),
                    Value::Object(pvt_state(ctx, &p, now_ms, counts)),
                );
            }
        }
        _ => {}
    }
}

#[cfg(test)]
#[path = "pvt_fix_tests.rs"]
mod tests;

#[cfg(test)]
#[path = "hnr_pvt_tests.rs"]
mod hnr_tests;
