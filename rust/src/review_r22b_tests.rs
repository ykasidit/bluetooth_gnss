// Review round R22, reviewer B: values that came and went at mixed sentence rates.
// A key that expires "when its sentence stops" was judged by counting RMC epochs, so a 10 Hz
// RMC beside a 1 Hz GST / GGA had the key in 2 states of 10.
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

/// hhmmss.ss of `tenths` tenths of a second after `base_s` seconds of the day (wraps at midnight)
fn t(base_s: u32, tenths: u32) -> String {
    let s = (base_s + tenths / 10) % 86400;
    format!(
        "{:02}{:02}{:02}.{}0",
        s / 3600,
        s / 60 % 60,
        s % 60,
        tenths % 10
    )
}

const NOON: u32 = 12 * 3600;

fn rmc(s: &mut State, talker: &str, time: &str) -> Value {
    let st = feed(
        s,
        &format!("{talker}RMC,{time},A,4807.0380,N,01131.0000,E,0.5,84.4,031226,,,A"),
    );
    assert_eq!(st.len(), 1, "one state per RMC");
    st[0].clone()
}

fn gst(s: &mut State, time: &str) {
    feed(s, &format!("GNGST,{time},1.8,,,,1.7,1.3,2.2"));
}

fn gga(s: &mut State, talker: &str, time: &str) {
    feed(
        s,
        &format!("{talker}GGA,{time},4807.0500,N,01131.0000,E,2,08,0.9,545.4,M,46.9,M,1.2,0120"),
    );
}

const KEYS: [&str; 6] = [
    "gst_rms",
    "gst_lat_sd",
    "gst_lon_sd",
    "gst_alt_sd",
    "diff_age_s",
    "diff_station",
];

// R22-B1 status_fields.rs fresh_epoch: RMC at 10 Hz, GST and GGA at 1 Hz (a fast position with
// slow status sentences). On e85368f the keys are in the state of the RMC before and after
// their sentence only: the accuracy source alternates within each second.
#[test]
fn r22_b1_gst_and_gga_at_1hz_stay_in_every_10hz_rmc_state() {
    for gst_first in [true, false] {
        let mut s = State::new();
        let mut missing = vec![];
        for i in 0..50u32 {
            let time = t(NOON, i);
            if i % 10 == 0 && gst_first {
                gga(&mut s, "GN", &time);
                gst(&mut s, &time);
            }
            let st = rmc(&mut s, "GN", &time);
            if i % 10 == 0 && !gst_first {
                gga(&mut s, "GN", &time);
                gst(&mut s, &time);
            }
            if i >= 1 {
                for k in KEYS {
                    if st.get(k).is_none() {
                        missing.push((i, k));
                    }
                }
            }
        }
        assert!(
            missing.is_empty(),
            "gst_first {gst_first}: keys missing from 10 Hz states (tenth, key): {missing:?}"
        );
    }
}

// The rule that must stay (R17-C1 class): a receiver that stops the sentence loses the value,
// after FRESH_S 5 s of the receiver's own time, at any RMC rate.
#[test]
fn r22_b1_values_go_5_s_after_the_sentence_stops() {
    for step in [1u32, 2, 10] {
        // RMC every 0.1 s, 0.2 s, 1 s
        let mut s = State::new();
        gga(&mut s, "GN", &t(NOON, 0));
        gst(&mut s, &t(NOON, 0));
        let mut i = 0;
        while i <= 50 {
            let st = rmc(&mut s, "GN", &t(NOON, i));
            for k in KEYS {
                assert!(st.get(k).is_some(), "step {step}: {k} kept at {i} tenths");
            }
            i += step;
        }
        while i <= 80 {
            let st = rmc(&mut s, "GN", &t(NOON, i));
            for k in KEYS {
                assert!(
                    st.get(k).is_none() && st.get(format!("ANY_{k}")).is_none(),
                    "step {step}: {k} must be gone at {i} tenths: {st}"
                );
            }
            i += step;
        }
    }
}

// A slow receiver (one fix per 10 s) that sends GST after RMC: the previous epoch's value still
// counts, as before (the time rule only adds).
#[test]
fn r22_b1_a_10_s_receiver_keeps_the_previous_epochs_value() {
    let mut s = State::new();
    for e in 0..4u32 {
        let time = t(NOON, e * 100);
        let st = rmc(&mut s, "GN", &time);
        if e > 0 {
            assert_eq!(st["gst_lat_sd"], 1.7, "epoch {e}");
        }
        gst(&mut s, &time);
    }
    // stopped: this receiver's GST counted for the next epoch, kept over one more, then gone
    assert_eq!(rmc(&mut s, "GN", &t(NOON, 400))["gst_lat_sd"], 1.7);
    assert_eq!(rmc(&mut s, "GN", &t(NOON, 500))["gst_lat_sd"], 1.7);
    assert!(rmc(&mut s, "GN", &t(NOON, 600)).get("gst_lat_sd").is_none());
}

// Midnight: 23:59:59 is one second before 00:00:00, not a day after it.
#[test]
fn r22_b1_midnight_does_not_drop_the_values() {
    let mut s = State::new();
    let base = 86400 - 3;
    let mut missing = vec![];
    for i in 0..60u32 {
        let time = t(base, i);
        if i % 10 == 0 {
            gga(&mut s, "GN", &time);
            gst(&mut s, &time);
        }
        let st = rmc(&mut s, "GN", &time);
        if st.get("gst_lat_sd").is_none() || st.get("diff_age_s").is_none() {
            missing.push(i);
        }
    }
    assert!(missing.is_empty(), "missing at tenths {missing:?}");
}

// Negative: sentences without a time never panic and never keep a value for good.
#[test]
fn r22_b1_no_time_field_falls_back_to_the_epoch_rule() {
    let mut s = State::new();
    feed(&mut s, "GNGST,,1.8,,,,1.7,1.3,2.2");
    let st = rmc(&mut s, "GN", &t(NOON, 0));
    assert_eq!(st["gst_lat_sd"], 1.7);
    for i in 1..100u32 {
        let st = rmc(&mut s, "GN", &t(NOON, i));
        if i >= 2 {
            assert!(st.get("gst_lat_sd").is_none(), "tenth {i}: {st}");
        }
    }
    // RMCs without a time after a timed GST
    let mut s = State::new();
    gst(&mut s, &t(NOON, 0));
    let mut last = Value::Null;
    for _ in 0..6 {
        for st in feed(&mut s, "GNRMC,,V,,,,,,,,,,N") {
            last = st;
        }
    }
    assert!(last.get("gst_lat_sd").is_none(), "{last}");
}

// R22-B2 nmea_parser.rs pos_by_sys_json: the same epoch count for the per-system positions.
// A receiver with $GNRMC at 10 Hz and $GPGGA at 1 Hz had its GP position in 2 states of 10;
// the app clears the square when the key is left out, so it blinked on the map.
#[test]
fn r22_b2_a_1hz_per_system_position_stays_in_every_10hz_state() {
    let mut s = State::new();
    let mut missing = vec![];
    for i in 0..50u32 {
        let time = t(NOON, i);
        if i % 10 == 0 {
            gga(&mut s, "GP", &time);
        }
        let st = rmc(&mut s, "GN", &time);
        if !st["pos_by_sys"]
            .as_object()
            .is_some_and(|m| m.contains_key("GP") && m.contains_key("GN"))
        {
            missing.push(i);
        }
    }
    assert!(missing.is_empty(), "GP missing at tenths {missing:?}");
    // GP stops (last at 4.0 s): gone once over 5 s old, GN stays
    for i in 50..120u32 {
        let st = rmc(&mut s, "GN", &t(NOON, i));
        let m = st["pos_by_sys"].as_object().unwrap();
        assert!(m.contains_key("GN"));
        if i > 90 {
            assert!(!m.contains_key("GP"), "tenth {i}: a stale square: {st}");
        }
    }
}

// With the 5 s rule a talker that says "no position" must lose its square at once, not 5 s later.
#[test]
fn r22_b2_a_talker_that_reports_no_fix_loses_its_position_at_once() {
    let mut s = State::new();
    gga(&mut s, "GP", &t(NOON, 0));
    let st = rmc(&mut s, "GN", &t(NOON, 0));
    assert!(st["pos_by_sys"]["GP"].is_array(), "premise: {st}");
    feed(
        &mut s,
        &format!("GPGGA,{},,,,,0,00,99.9,,M,,M,,", t(NOON, 10)),
    );
    let st = rmc(&mut s, "GN", &t(NOON, 10));
    let m = st["pos_by_sys"].as_object().unwrap();
    assert!(m.contains_key("GN") && !m.contains_key("GP"), "{st}");
    // and a void RMC of a talker removes that talker's own
    feed(
        &mut s,
        &format!(
            "GNRMC,{},V,4807.0600,N,01131.0000,E,,,031226,,,N",
            t(NOON, 20)
        ),
    );
    gga(&mut s, "GP", &t(NOON, 30));
    let st = rmc(&mut s, "GP", &t(NOON, 30));
    let m = st["pos_by_sys"].as_object().unwrap();
    assert!(m.contains_key("GP") && !m.contains_key("GN"), "{st}");
}
