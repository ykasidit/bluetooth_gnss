// Review round R23, reviewer B: satellites used when a receiver sends more than one GSA per
// system in an epoch, and the R22-B freshness rule against odd receiver clocks.
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;
use serde_json::Value;

fn ck(body: &str) -> String {
    let c = body.bytes().fold(0u8, |a, b| a ^ b);
    format!("${body}*{c:02X}\r\n")
}

/// The state objects of every RMC in the output.
fn feed(s: &mut State, body: &str) -> Vec<Value> {
    let out = feed_and_parse(s, ck(body).as_bytes(), ProtocolHint::AutoDetectStream);
    let v: Value = serde_json::from_str(&out).unwrap_or(Value::Null);
    let mut states = vec![];
    if let Value::Array(a) = v {
        for o in a {
            if let Some(st) = o.get("state") {
                states.push(st.clone());
            }
        }
    }
    states
}

fn rmc_s(s: &mut State, time: &str, status: &str) -> Value {
    let st = feed(
        s,
        &format!("GNRMC,{time},{status},4807.0380,N,01131.0000,E,0.5,84.4,031226,,,A"),
    );
    assert_eq!(st.len(), 1, "one state per RMC ({time})");
    st[0].clone()
}

fn rmc(s: &mut State, time: &str) -> Value {
    rmc_s(s, time, "A")
}

fn gga(s: &mut State, time: &str) {
    feed(
        s,
        &format!("GNGGA,{time},4807.0380,N,01131.0000,E,4,13,0.9,545.4,M,46.9,M,1.2,0120"),
    );
}

fn gst(s: &mut State, time: &str) {
    feed(s, &format!("GNGST,{time},1.8,,,,1.7,1.3,2.2"));
}

fn used(st: &Value, sys: &str) -> Option<i64> {
    st.get(format!("{sys}_n_sats_used")).and_then(Value::as_i64)
}

/// The GSA lines of one epoch of gpsd test/daemon/st-teseo-liv4f.log (ST Teseo LIV4F, dual
/// band, NMEA 4.10 system IDs): each system comes twice, the second a subset of the first;
/// its GGA of that epoch says 13 satellites = 3 GPS + 3 Galileo + 7 BeiDou.
const TESEO: [&str; 6] = [
    "GNGSA,A,3,27,08,07,,,,,,,,,,2.5,1.7,1.8,1",
    "GNGSA,A,3,24,16,25,,,,,,,,,,2.5,1.7,1.8,3",
    "GNGSA,A,3,44,34,25,11,19,23,38,,,,,,2.5,1.7,1.8,4",
    "GNGSA,A,3,27,08,,,,,,,,,,,2.5,1.7,1.8,1",
    "GNGSA,A,3,24,16,25,,,,,,,,,,2.5,1.7,1.8,3",
    "GNGSA,A,3,34,25,38,,,,,,,,,,2.5,1.7,1.8,4",
];

// R23-B1 nmea_parser.rs GSA: a receiver that sends several GSA of one system one after the
// other (one per band) had each system counted by its last GSA only: 2 + 3 + 3 = 8 beside a
// GGA that says 13, so "Satellites used", the satellites alarm and the `satellites` extra were
// too low. GSA that follow each other with no other sentence between are one list.
#[test]
fn r23_b1_several_gsa_of_one_system_in_a_row_are_one_list() {
    let mut s = State::new();
    rmc(&mut s, "135806.000");
    gga(&mut s, "135806.000");
    for l in TESEO {
        feed(&mut s, l);
    }
    let st = rmc(&mut s, "135807.000");
    assert_eq!(used(&st, "GP"), Some(3), "GPS: 27, 08, 07");
    assert_eq!(used(&st, "GA"), Some(3), "Galileo: 24, 16, 25");
    assert_eq!(
        used(&st, "GB"),
        Some(7),
        "BeiDou: 44, 34, 25, 11, 19, 23, 38"
    );
}

// The same PRN in both lists is one satellite, and the next epoch's GSA replace the list:
// a satellite that left the fix is not kept.
#[test]
fn r23_b1_the_next_epoch_replaces_the_list() {
    let mut s = State::new();
    rmc(&mut s, "135806.000");
    for l in TESEO {
        feed(&mut s, l);
    }
    rmc(&mut s, "135807.000");
    gga(&mut s, "135807.000");
    feed(&mut s, "GNGSA,A,3,27,,,,,,,,,,,,2.5,1.7,1.8,1");
    feed(&mut s, "GNGSA,A,3,,,,,,,,,,,,,2.5,1.7,1.8,3");
    feed(&mut s, "GNGSA,A,3,44,34,,,,,,,,,,,2.5,1.7,1.8,4");
    feed(&mut s, "GNGSA,A,3,27,,,,,,,,,,,,2.5,1.7,1.8,1");
    feed(&mut s, "GNGSA,A,3,,,,,,,,,,,,,2.5,1.7,1.8,3");
    feed(&mut s, "GNGSA,A,3,34,,,,,,,,,,,,2.5,1.7,1.8,4");
    let st = rmc(&mut s, "135808.000");
    assert_eq!(used(&st, "GP"), Some(1));
    assert_eq!(used(&st, "GA"), Some(0));
    assert_eq!(used(&st, "GB"), Some(2));
}

// GSA every second beside an RMC every 5 s (a slow RMC): each second's GSA group stands
// alone, the lists of five seconds are never added up.
#[test]
fn r23_b1_gsa_groups_between_two_rmc_are_not_added_up() {
    let mut s = State::new();
    rmc(&mut s, "120000.00");
    for (i, prns) in ["01,02,03", "04,05,06", "07,08,"].iter().enumerate() {
        gga(&mut s, &format!("12000{}.00", i + 1));
        feed(&mut s, &format!("GNGSA,A,3,{prns},,,,,,,,,,2.5,1.7,1.8"));
        feed(&mut s, "GNGSA,A,3,65,66,,,,,,,,,,,2.5,1.7,1.8");
    }
    let st = rmc(&mut s, "120005.00");
    assert_eq!(used(&st, "GP"), Some(2), "the last group: 07, 08");
    assert_eq!(used(&st, "GL"), Some(2));
}

// R21-B1 still holds beside it: NMEA 4.0 GPS list then an all-empty $GNGSA (no GLONASS).
#[test]
fn r23_b1_an_empty_gngsa_still_zeroes_the_system_not_named() {
    let mut s = State::new();
    rmc(&mut s, "120000.00");
    feed(&mut s, "GNGSA,A,3,01,02,03,,,,,,,,,,2.5,1.7,1.8");
    feed(&mut s, "GNGSA,A,3,65,66,,,,,,,,,,,2.5,1.7,1.8");
    rmc(&mut s, "120001.00");
    feed(&mut s, "GNGSA,A,3,01,02,03,,,,,,,,,,2.5,1.7,1.8");
    feed(&mut s, "GNGSA,A,3,,,,,,,,,,,,,2.5,1.7,1.8");
    let st = rmc(&mut s, "120002.00");
    assert_eq!(used(&st, "GP"), Some(3));
    assert_eq!(used(&st, "GL"), Some(0));
}

// Shapes of GSA seen in gpsd's test/daemon logs, counted as their receiver means them.
#[test]
fn r23_gsa_shapes_of_real_receivers() {
    // u-blox M9N / F9P, NMEA 4.10: SBAS 33-64 in the GPS list, BeiDou and Galileo by system ID
    let mut s = State::new();
    rmc(&mut s, "120000.00");
    feed(
        &mut s,
        "GNGSA,A,3,02,05,13,15,18,23,29,36,,,,,1.2,0.6,1.0,1",
    );
    feed(&mut s, "GNGSA,A,3,65,66,81,,,,,,,,,,1.2,0.6,1.0,2");
    feed(&mut s, "GNGSA,A,3,02,07,30,,,,,,,,,,1.2,0.6,1.0,3");
    feed(&mut s, "GNGSA,A,3,19,20,36,44,,,,,,,,,1.2,0.6,1.0,4");
    feed(&mut s, "GNGSA,A,3,,,,,,,,,,,,,1.2,0.6,1.0,5");
    let st = rmc(&mut s, "120001.00");
    assert_eq!(
        ["GP", "GL", "GA", "GB", "GQ"].map(|k| used(&st, k)),
        [Some(8), Some(3), Some(3), Some(4), Some(0)]
    );
    // an old receiver: one $GPGSA with GPS, SBAS (33-64, or 120-158 as some print it) and
    // QZSS (193+) PRNs is one GPS list
    let mut s = State::new();
    rmc(&mut s, "120000.00");
    feed(
        &mut s,
        "GPGSA,A,3,02,05,13,15,18,23,29,40,123,193,,,1.2,0.6,1.0",
    );
    let st = rmc(&mut s, "120001.00");
    assert_eq!(used(&st, "GP"), Some(10));
    assert_eq!(used(&st, "GL"), None);
    // NMEA 4.0 $GNGSA: GPS with a QZSS PRN is the GPS list, then GLONASS
    let mut s = State::new();
    rmc(&mut s, "120000.00");
    feed(&mut s, "GNGSA,A,3,02,05,13,193,,,,,,,,,1.2,0.6,1.0");
    feed(&mut s, "GNGSA,A,3,65,66,81,,,,,,,,,,1.2,0.6,1.0");
    let st = rmc(&mut s, "120001.00");
    assert_eq!(used(&st, "GP"), Some(4));
    assert_eq!(used(&st, "GL"), Some(3));
    // $GPGSA then $GNGSA of the same satellites with system ID (Quectel EG25-G): one list
    let mut s = State::new();
    rmc(&mut s, "120000.00");
    feed(&mut s, "GPGSA,A,3,02,05,13,,,,,,,,,,1.2,0.6,1.0,1");
    feed(&mut s, "GNGSA,A,3,02,05,13,,,,,,,,,,1.2,0.6,1.0,1");
    feed(&mut s, "GNGSA,A,3,65,66,81,70,71,,,,,,,,1.2,0.6,1.0,2");
    feed(&mut s, "GNGSA,A,3,,,,,,,,,,,,,1.2,0.6,1.0,3");
    let st = rmc(&mut s, "120001.00");
    assert_eq!(
        ["GP", "GL", "GA"].map(|k| used(&st, k)),
        [Some(3), Some(5), Some(0)]
    );
}

const FRESH: [&str; 3] = ["gst_rms", "gst_lat_sd", "diff_age_s"];

fn has_all(st: &Value) -> bool {
    FRESH.iter().all(|k| st.get(*k).is_some())
}

fn has_any(st: &Value) -> bool {
    FRESH.iter().any(|k| st.get(*k).is_some())
}

// R22-B `still_fresh` against odd clocks, 10 Hz RMC and 1 Hz GST / GGA. Kept as tests.
#[test]
fn r23_fresh_values_do_not_outlive_a_clock_that_jumps() {
    // the receiver's clock is set back at its first fix (2 h), then GST / GGA stop: the
    // values are gone by the second RMC after, not kept as "ahead of now"
    let mut s = State::new();
    rmc(&mut s, "140000.00");
    gga(&mut s, "140000.00");
    gst(&mut s, "140000.00");
    assert!(has_all(&rmc(&mut s, "140000.10")));
    rmc(&mut s, "120000.20");
    assert!(!has_any(&rmc(&mut s, "120000.30")), "set back");
    // set forward by more than 5 s
    let mut s = State::new();
    gga(&mut s, "140000.00");
    gst(&mut s, "140000.00");
    rmc(&mut s, "140000.00");
    rmc(&mut s, "140010.10");
    assert!(!has_any(&rmc(&mut s, "140010.20")), "set forward");
    // an RMC without a time (no time yet) beside timed GST / GGA: the epoch rule only
    let mut s = State::new();
    gga(&mut s, "140000.00");
    gst(&mut s, "140000.00");
    let no_time = |s: &mut State| {
        let st = feed(s, "GNRMC,,V,,,,,,,,,,N");
        assert_eq!(st.len(), 1);
        st[0].clone()
    };
    no_time(&mut s);
    no_time(&mut s);
    assert!(!has_any(&no_time(&mut s)), "no RMC time");
}

#[test]
fn r23_fresh_values_stay_over_midnight_and_mixed_decimals() {
    // GST with 3 decimals, GGA with none, RMC with 2; over midnight
    let mut s = State::new();
    let mut missing = vec![];
    for i in 0..60u32 {
        let sec = 86397 + i / 10;
        let (h, m, ss) = (sec / 3600 % 24, sec / 60 % 60, sec % 60);
        if i % 10 == 0 {
            feed(
                &mut s,
                &format!("GNGGA,{h:02}{m:02}{ss:02},4807.0380,N,01131.0000,E,4,13,0.9,545.4,M,46.9,M,1.2,0120"),
            );
            gst(&mut s, &format!("{h:02}{m:02}{ss:02}.000"));
        }
        let st = rmc(&mut s, &format!("{h:02}{m:02}{ss:02}.{}0", i % 10));
        if !has_all(&st) {
            missing.push(i);
        }
    }
    assert!(missing.is_empty(), "values missing at {missing:?}");
}

// What must go at once does: a GGA that reports no fix takes its correction age with it, and
// a GST with empty fields its sigmas, in the next RMC state - not 5 s later.
#[test]
fn r23_fresh_values_of_a_lost_fix_go_at_once() {
    let mut s = State::new();
    for i in 0..3 {
        gga(&mut s, &format!("14000{i}.00"));
        gst(&mut s, &format!("14000{i}.00"));
        assert!(has_all(&rmc(&mut s, &format!("14000{i}.00"))));
    }
    feed(&mut s, "GNGGA,140003.00,,,,,0,00,99.99,,,,,,");
    feed(&mut s, "GNGST,140003.00,,,,,,,");
    let st = rmc_s(&mut s, "140003.00", "V");
    assert!(!has_any(&st), "lost fix: {st}");
    assert!(st.get("pos_by_sys").is_none(), "no position by system");
}
