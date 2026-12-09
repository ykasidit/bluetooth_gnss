// Review round R21, reviewer B: the satellites-used counts of an NMEA 4.0 receiver.
// R21-B1: a GN-talker GSA without a system ID (NMEA 4.0 and older: one $GNGSA per system, told
// apart by PRN range) that lists no satellite could not be given a system, so it changed
// nothing: the system that had just lost its last satellite kept its old count and its "used"
// marks for the rest of the link. The service sums the per-system counts, so the satellites
// used that were shown, recorded, sent as the "satellites" extra and read by the alarm stayed
// too high.
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::{feed_guarded, State};
use serde_json::Value;

fn ck(body: &str) -> Vec<u8> {
    let c = body.bytes().fold(0u8, |a, b| a ^ b);
    format!("${body}*{c:02X}\r\n").into_bytes()
}

fn states(st: &mut State, lines: &[String]) -> Vec<Value> {
    let mut out = Vec::new();
    for l in lines {
        let s = feed_guarded(st, &ck(l), ProtocolHint::AutoDetectStream, feed_and_parse);
        let v: Value = serde_json::from_str(&s).expect("json");
        for o in v.as_array().expect("array") {
            if let Some(state) = o.get("state") {
                out.push(state.clone());
            }
        }
    }
    out
}

fn rmc(sec: u32) -> String {
    format!("GNRMC,0955{sec:02}.00,A,2733.35607,S,15302.15703,E,0.042,084.4,240719,,,A")
}

fn gga(sec: u32, n: u32) -> String {
    format!("GNGGA,0955{sec:02}.00,2733.35607,S,15302.15703,E,1,{n:02},0.60,33.0,M,-13.0,M,,")
}

/// A $GNGSA without a system ID field (NMEA 4.0), 12 satellite slots.
fn gsa(prns: &[u32]) -> String {
    let mut f: Vec<String> = prns.iter().map(|p| format!("{p:02}")).collect();
    f.resize(12, String::new());
    let mode = if prns.is_empty() { 1 } else { 3 };
    format!("GNGSA,A,{mode},{},1.10,0.49,0.99", f.join(","))
}

const GPS: [u32; 6] = [2, 5, 6, 9, 12, 17];
const GLO: [u32; 4] = [66, 67, 78, 79];

fn n(e: &Value, k: &str) -> u64 {
    e[k].as_u64().unwrap_or_else(|| panic!("{k} in {e}"))
}

#[test]
fn r21_b1_a_system_that_lost_its_last_satellite_does_not_keep_its_count() {
    let mut st = State::new();
    let s = states(&mut st, &[gga(20, 10), gsa(&GPS), gsa(&GLO), rmc(20)]);
    assert_eq!(s.len(), 1);
    // premise: both systems are counted from their own GSA
    assert_eq!(n(&s[0], "GP_n_sats_used"), 6, "{}", s[0]);
    assert_eq!(n(&s[0], "GL_n_sats_used"), 4);
    // GLONASS drops out of the fix: its GSA lists nothing
    let s = states(&mut st, &[gga(21, 6), gsa(&GPS), gsa(&[]), rmc(21)]);
    assert_eq!(s.len(), 1);
    assert_eq!(n(&s[0], "GP_n_sats_used"), 6, "the system named in this cycle keeps its count");
    assert_eq!(n(&s[0], "GL_n_sats_used"), 0, "no GLONASS satellite is used now: {}", s[0]);
    // and back
    let s = states(&mut st, &[gga(22, 10), gsa(&GPS), gsa(&GLO), rmc(22)]);
    assert_eq!(n(&s[0], "GL_n_sats_used"), 4);
    assert_eq!(n(&s[0], "GP_n_sats_used"), 6);
}

#[test]
fn r21_b1_the_empty_gsa_first() {
    // GPS drops out, GLONASS stays; and the empty sentence comes first in the cycle
    let mut st = State::new();
    states(&mut st, &[gga(20, 10), gsa(&GPS), gsa(&GLO), rmc(20)]);
    let s = states(&mut st, &[gga(21, 4), gsa(&[]), gsa(&GLO), rmc(21)]);
    assert_eq!(n(&s[0], "GP_n_sats_used"), 0, "{}", s[0]);
    assert_eq!(n(&s[0], "GL_n_sats_used"), 4, "named after the empty one in the same cycle");
}

#[test]
fn r21_b1_no_satellite_at_all() {
    // dead reckoning / no fix: every GSA is empty
    let mut st = State::new();
    states(&mut st, &[gga(20, 10), gsa(&GPS), gsa(&GLO), rmc(20)]);
    let s = states(&mut st, &[gga(21, 0), gsa(&[]), gsa(&[]), rmc(21)]);
    assert_eq!(n(&s[0], "GP_n_sats_used"), 0, "{}", s[0]);
    assert_eq!(n(&s[0], "GL_n_sats_used"), 0);
}

#[test]
fn r21_b1_the_sky_marks_follow() {
    // the sky list (sent once per GSV cycle) marks a satellite "used" from its system's last GSA
    let gsv = |sec: u32| {
        vec![
            "GPGSV,1,1,02,02,30,352,41,05,67,295,38".to_string(),
            "GLGSV,1,1,02,66,30,352,41,67,67,295,38".to_string(),
            rmc(sec),
        ]
    };
    let used = |e: &Value, prn: u64| -> bool {
        let sats = e["sats"].as_array().unwrap_or_else(|| panic!("sats in {e}"));
        let s = sats
            .iter()
            .find(|s| s["prn"].as_u64() == Some(prn))
            .unwrap_or_else(|| panic!("prn {prn} in {e}"));
        s["used"].as_bool().expect("used")
    };
    let mut st = State::new();
    let mut l = vec![gga(20, 10), gsa(&GPS), gsa(&GLO)];
    l.extend(gsv(20));
    let s = states(&mut st, &l);
    assert!(used(&s[0], 66), "premise: GLONASS 66 is marked used: {}", s[0]);
    assert!(used(&s[0], 2));
    let mut l = vec![gga(21, 6), gsa(&GPS), gsa(&[])];
    l.extend(gsv(21));
    let s = states(&mut st, &l);
    assert!(used(&s[0], 2));
    assert!(!used(&s[0], 66), "no GLONASS satellite is used now: {}", s[0]);
}

#[test]
fn r21_b1_what_must_not_change() {
    // a slow GSA (1 Hz) beside a fast RMC (10 Hz): the counts stay between GSA cycles
    let mut st = State::new();
    let mut l = vec![gga(20, 10), gsa(&GPS), gsa(&GLO)];
    for i in 0..10 {
        l.push(rmc(20 + i));
    }
    let s = states(&mut st, &l);
    assert_eq!(s.len(), 10);
    for e in &s {
        assert_eq!(n(e, "GP_n_sats_used"), 6);
        assert_eq!(n(e, "GL_n_sats_used"), 4);
    }
    // NMEA 4.10: the system ID names the system, also of an empty GSA; the others are untouched
    let mut st = State::new();
    let g = |prns: &[u32], sys: u32| format!("{},{sys}", gsa(prns));
    let s = states(&mut st, &[gga(20, 10), g(&GPS, 1), g(&GLO, 2), g(&[4, 11], 3), rmc(20)]);
    assert_eq!(n(&s[0], "GA_n_sats_used"), 2, "{}", s[0]);
    let s = states(&mut st, &[gga(21, 8), g(&GPS, 1), g(&[], 2), g(&[4, 11], 3), rmc(21)]);
    assert_eq!(n(&s[0], "GP_n_sats_used"), 6);
    assert_eq!(n(&s[0], "GL_n_sats_used"), 0);
    assert_eq!(n(&s[0], "GA_n_sats_used"), 2);
    // a talker-specific empty GSA names its own system only
    let mut st = State::new();
    let gp = |prns: &[u32]| gsa(prns).replacen("GNGSA", "GPGSA", 1);
    let gl = |prns: &[u32]| gsa(prns).replacen("GNGSA", "GLGSA", 1);
    states(&mut st, &[gga(20, 10), gp(&GPS), gl(&GLO), rmc(20)]);
    let s = states(&mut st, &[gga(21, 6), gp(&GPS), gl(&[]), rmc(21)]);
    assert_eq!(n(&s[0], "GP_n_sats_used"), 6);
    assert_eq!(n(&s[0], "GL_n_sats_used"), 0);
}

// R21-B3: a GSA whose system ID is 6 (NavIC / IRNSS in NMEA 0183 v4.11, where the "GI" talker
// is from too) named no system, so its satellites were in no
// count: the per-system sum the service uses for "satellites used" left NavIC out, and its
// satellites were never marked used in the sky list. (The Java sum also left out the count a
// $GIGSA gives: test_review_r21b.) An ID the parser does not know still names no system and is
// never guessed from the PRNs.
#[test]
fn r21_b3_a_navic_gsa_is_not_gps() {
    let g = |prns: &[u32], sys: u32| format!("{},{sys}", gsa(prns));
    let mut st = State::new();
    let s = states(&mut st, &[gga(20, 8), g(&GPS, 1), g(&[2, 5], 6), rmc(20)]);
    assert_eq!(s.len(), 1);
    assert_eq!(n(&s[0], "GP_n_sats_used"), 6, "the GPS count is the GPS sentence's: {}", s[0]);
    assert_eq!(n(&s[0], "GI_n_sats_used"), 2, "NavIC has its own count");
    // a system ID nobody defined: no system, nothing guessed
    let mut st = State::new();
    let s = states(&mut st, &[gga(20, 8), g(&GPS, 1), g(&[2, 5], 9), rmc(20)]);
    assert_eq!(n(&s[0], "GP_n_sats_used"), 6, "{}", s[0]);
    // the known IDs are unchanged
    let mut st = State::new();
    let s = states(
        &mut st,
        &[gga(20, 8), g(&GPS, 1), g(&GLO, 2), g(&[4], 3), g(&[7, 8], 4), g(&[1, 2, 3], 5), rmc(20)],
    );
    for (k, want) in [("GP", 6), ("GL", 4), ("GA", 1), ("GB", 2), ("GQ", 3)] {
        assert_eq!(n(&s[0], &format!("{k}_n_sats_used")), want, "{k}");
    }
}

/// A talker-specific GSA without a system ID.
fn gsa_of(talker: &str, prns: &[u32]) -> String {
    gsa(prns).replacen("GN", talker, 1)
}

// An old receiver sends GLONASS in a second $GPGSA. When that one is empty it says nothing about
// GPS: the count the first $GPGSA gave must stay (an alarm on "0 satellites" would be false).
#[test]
fn r21_b1_a_second_empty_gpgsa_does_not_zero_gps() {
    let mut st = State::new();
    let s = states(
        &mut st,
        &[
            gga(20, 10),
            gsa_of("GP", &GPS),
            gsa_of("GP", &GLO),
            rmc(20),
            gga(21, 6),
            gsa_of("GP", &GPS),
            gsa_of("GP", &[]),
            rmc(21),
            gga(22, 6),
            gsa_of("GP", &GPS),
            gsa_of("GP", &[]),
            rmc(22),
        ],
    );
    assert_eq!(s.len(), 3);
    assert_eq!((n(&s[0], "GP_n_sats_used"), n(&s[0], "GL_n_sats_used")), (6, 4));
    for e in &s[1..] {
        assert_eq!(n(e, "GP_n_sats_used"), 6, "the empty second $GPGSA took the GPS count");
    }
}

// The empty $GNGSA rule is for the GN talker only: an empty $GLGSA or $GPGSA zeroes its own
// system as before and never another one.
#[test]
fn r21_b1_talker_specific_gsa_only_speaks_for_itself() {
    let mut st = State::new();
    let s = states(
        &mut st,
        &[
            gga(20, 10),
            gsa_of("GP", &GPS),
            gsa_of("GL", &GLO),
            rmc(20),
            gga(21, 6),
            gsa_of("GP", &GPS),
            gsa_of("GL", &[]),
            rmc(21),
            gga(22, 4),
            gsa_of("GL", &GLO),
            rmc(22),
            gga(23, 0),
            gsa_of("GP", &[]),
            rmc(23),
        ],
    );
    assert_eq!(s.len(), 4);
    assert_eq!((n(&s[1], "GP_n_sats_used"), n(&s[1], "GL_n_sats_used")), (6, 0));
    // no $GPGSA in this epoch: an empty $GLGSA / a missing GSA changes no other system
    assert_eq!((n(&s[2], "GP_n_sats_used"), n(&s[2], "GL_n_sats_used")), (6, 4));
    // a lone empty $GPGSA (single-GSA receiver that lost its fix) still means none
    assert_eq!((n(&s[3], "GP_n_sats_used"), n(&s[3], "GL_n_sats_used")), (0, 4));
}

// The capture's shape (Telit SL869, gpsd test/daemon/sl869.log): one $GNGSA with satellites,
// then two all-empty ones in the same epoch. The named system keeps its count.
#[test]
fn r21_b1_one_named_then_two_empty_gngsa() {
    let mut st = State::new();
    let s = states(
        &mut st,
        &[
            gga(20, 10),
            gsa(&GPS),
            gsa(&GLO),
            gsa(&[]),
            rmc(20),
            gga(21, 2),
            gsa(&[10, 17]),
            gsa(&[]),
            gsa(&[]),
            rmc(21),
        ],
    );
    assert_eq!(s.len(), 2);
    assert_eq!((n(&s[0], "GP_n_sats_used"), n(&s[0], "GL_n_sats_used")), (6, 4));
    assert_eq!((n(&s[1], "GP_n_sats_used"), n(&s[1], "GL_n_sats_used")), (2, 0));
}
