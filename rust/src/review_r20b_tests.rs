// Review round R20, reviewer B: the keys the service reads from an RMC's state.
// R20-B1: `ellipsoidal_height` was written only while the receiver gave both its altitude and
// its geoid separation and never taken back, so once a GGA came without one of them (a 2D fix,
// a receiver that drops the separation) the state kept the last 3D height for the rest of the
// link: the service mocked it as the altitude and the screen showed it as current.
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::{feed_guarded, State};
use serde_json::Value;

fn ck(body: &str) -> Vec<u8> {
    let c = body.bytes().fold(0u8, |a, b| a ^ b);
    format!("${body}*{c:02X}\r\n").into_bytes()
}

/// The RMC states the parser gives for these sentences, in order.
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
    format!("GNRMC,0955{sec:02}.00,A,2733.35607,S,15302.15703,E,0.042,084.4,240719,,,A,V")
}

fn gga(sec: u32, alt: &str, sep: &str) -> String {
    format!("GNGGA,0955{sec:02}.00,2733.35607,S,15302.15703,E,1,12,0.60,{alt},M,{sep},M,,")
}

#[test]
fn r20_b1_a_height_the_receiver_no_longer_gives_is_not_kept() {
    let mut st = State::new();
    let s = states(&mut st, &[gga(20, "33.0", "-13.0"), rmc(20)]);
    assert_eq!(s.len(), 1);
    // premise: a 3D epoch gives the ellipsoidal height (33.0 - 13.0)
    assert_eq!(s[0]["ellipsoidal_height"].as_f64(), Some(20.0), "{}", s[0]);
    assert_eq!(s[0]["ANY_ellipsoidal_height"].as_f64(), Some(20.0));
    // the next epochs' GGA has no altitude (a 2D fix)
    let s = states(&mut st, &[gga(21, "", ""), rmc(21), gga(22, "", ""), rmc(22)]);
    assert_eq!(s.len(), 2, "both epochs are still positions");
    for e in &s {
        assert!(e["lat"].is_number(), "premise: the position is there: {e}");
        assert!(e["alt"].is_null(), "premise: no altitude now: {}", e["alt"]);
        assert!(
            !e["ellipsoidal_height"].is_number(),
            "the last 3D epoch's height is not this epoch's: {}",
            e["ellipsoidal_height"]
        );
        assert!(!e["ANY_ellipsoidal_height"].is_number());
    }
    // a separation that is no longer given: the MSL altitude stays, the ellipsoidal one is unknown
    let mut st = State::new();
    let s = states(
        &mut st,
        &[gga(20, "33.0", "-13.0"), rmc(20), gga(21, "33.5", ""), rmc(21)],
    );
    assert_eq!(s.len(), 2);
    assert_eq!(s[1]["alt"].as_f64(), Some(33.5));
    assert!(
        !s[1]["ellipsoidal_height"].is_number(),
        "{}",
        s[1]["ellipsoidal_height"]
    );
    // and it comes back with the values
    let s = states(&mut st, &[gga(22, "34.0", "-13.0"), rmc(22)]);
    assert_eq!(s[0]["ellipsoidal_height"].as_f64(), Some(21.0));
}

// Not a finding, kept as a regression test (R19-B made ANY_alt / ANY_pdop "absent = unknown" on
// the screen): a receiver that sends GGA only every fifth epoch and GSA once still has the
// height and PDOP keys in EVERY RMC state, so nothing flickers between its GGAs.
#[test]
fn r20_b_heights_and_pdop_are_in_every_rmc_state_between_sparse_gga_and_gsa() {
    let mut st = State::new();
    let mut lines = vec!["GNGSA,A,3,17,05,12,19,09,28,02,06,,,,,1.10,0.49,0.99,1".to_string()];
    for sec in 0..20u32 {
        if sec % 5 == 0 {
            lines.push(gga(sec, &format!("{}.0", 30 + sec / 5), "-13.0"));
        }
        lines.push(rmc(sec));
    }
    let s = states(&mut st, &lines);
    assert_eq!(s.len(), 20);
    for (i, e) in s.iter().enumerate() {
        let want = 30.0 + (i / 5) as f64;
        for k in [
            "ANY_alt",
            "ANY_ellipsoidal_height",
            "ANY_geoidal_height",
            "ANY_pdop",
            "hdop",
            "vdop",
        ] {
            assert!(
                e.get(k).is_some_and(Value::is_number),
                "epoch {i}: {k} = {:?}",
                e.get(k)
            );
        }
        assert_eq!(e["ANY_alt"].as_f64(), Some(want), "epoch {i}");
        assert_eq!(
            e["ANY_ellipsoidal_height"].as_f64(),
            Some(want - 13.0),
            "epoch {i}"
        );
        assert!((e["ANY_pdop"].as_f64().unwrap() - 1.10).abs() < 1e-6);
    }
}
