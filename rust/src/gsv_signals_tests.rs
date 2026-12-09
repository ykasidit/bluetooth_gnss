// C/N0 per signal from NMEA 4.10 / 4.11 GSV signal IDs (WP15).
use crate::gsv_signals::{gsv_signal, sigs_feed, sigs_len, sigs_of, sigs_sent, Sigs, SIGS_MAX};
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;
use serde_json::Value;

fn ck(body: &str) -> String {
    let c = body.bytes().fold(0u8, |a, b| a ^ b);
    format!("${body}*{c:02X}\r\n")
}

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

fn rmc(s: &mut State, i: usize) -> Value {
    let st = feed(
        s,
        &format!("GNRMC,1000{i:02}.00,A,4807.0380,N,01131.0000,E,0.5,84.4,031226,,,A"),
    );
    assert_eq!(st.len(), 1);
    st[0].clone()
}

fn sat<'a>(st: &'a Value, sys: &str, prn: u64) -> &'a Value {
    st["sats"]
        .as_array()
        .expect("sats")
        .iter()
        .find(|x| x["sys"] == sys && x["prn"] == prn)
        .expect("satellite")
}

// A u-blox F9P style dual-band set (GPS L1 C/A id 1, L2 CL id 6; Galileo E1 id 7, E5b id 2):
// the shape of the multi-band sentences in nmea_parser.rs test_nmea_parse_map_state.
fn dual_band(s: &mut State) {
    feed(s, "GPGSV,1,1,03,02,30,352,41,05,67,295,38,06,18,039,,1");
    feed(s, "GPGSV,1,1,03,02,30,352,,05,67,295,23,06,18,039,35,6");
    feed(s, "GAGSV,1,1,02,12,29,354,41,19,52,068,24,7");
    feed(s, "GAGSV,1,1,02,12,29,354,33,19,52,068,23,2");
}

#[test]
fn per_signal_cn0_rides_on_each_satellite() {
    let mut s = State::new();
    dual_band(&mut s);
    let st = rmc(&mut s, 0);
    assert_eq!(st["sats_keys_v"], 2);
    assert_eq!(
        sat(&st, "GP", 2)["sigs"],
        serde_json::json!([[1, 41.0]]),
        "an empty C/N0 on L2 is left out"
    );
    assert_eq!(
        sat(&st, "GP", 5)["sigs"],
        serde_json::json!([[1, 38.0], [6, 23.0]])
    );
    assert_eq!(sat(&st, "GP", 6)["sigs"], serde_json::json!([[6, 35.0]]));
    assert_eq!(
        sat(&st, "GA", 12)["sigs"],
        serde_json::json!([[2, 33.0], [7, 41.0]]),
        "ascending id"
    );
}

#[test]
fn receivers_without_signal_ids_get_no_sigs() {
    let mut s = State::new();
    feed(&mut s, "GPGSV,1,1,02,02,30,352,41,05,67,295,38");
    let st = rmc(&mut s, 0);
    for x in st["sats"].as_array().unwrap() {
        assert!(x.get("sigs").is_none(), "{x}");
    }
    assert_eq!(
        sat(&st, "GP", 2)["cn0"],
        41.0,
        "the single C/N0 is unchanged"
    );
}

#[test]
fn a_signal_that_stops_is_dropped_after_two_lists() {
    let mut s = State::new();
    dual_band(&mut s);
    rmc(&mut s, 0);
    // L1 only from now on
    feed(&mut s, "GPGSV,1,1,01,05,67,295,39,1");
    let st = rmc(&mut s, 1);
    assert_eq!(
        sat(&st, "GP", 5)["sigs"],
        serde_json::json!([[1, 39.0], [6, 23.0]]),
        "a set split across an RMC still counts"
    );
    feed(&mut s, "GPGSV,1,1,01,05,67,295,40,1");
    let st = rmc(&mut s, 2);
    assert_eq!(sat(&st, "GP", 5)["sigs"], serde_json::json!([[1, 40.0]]));
}

#[test]
fn signal_field_parse_positive_and_negative() {
    let (sys, sig, p) =
        gsv_signal("$GPGSV,3,1,12,02,30,352,41,05,67,295,38,06,18,039,28,09,03,049,37,1*68")
            .unwrap();
    assert_eq!((sys, sig), ("GP", 1));
    assert_eq!(p, vec![(2, 41.0), (5, 38.0), (6, 28.0), (9, 37.0)]);
    // a timestamp prefix as in logged lines, BeiDou "BD" talker, hex id B (B2I)
    let (sys, sig, _) = gsv_signal("03:52:31  $BDGSV,1,1,01,07,42,177,30,B*00").unwrap();
    assert_eq!((sys, sig), ("GB", 11));
    for bad in [
        "$GPGSV,1,1,02,02,30,352,41,05,67,295,38*00", // NMEA 4.0: no signal id
        "$GPGSV,1,1,02,02,30,352,41,05,67,295,38,0*00", // 0 = all signals
        "$GPGSV,1,1,02,02,30,352,41,05,67,295,38,G*00", // not hex
        "$GPGSV,1,1,02,02,30,352,41,05,67,295,38,12*00", // two digits
        "$GPGSV,1,1,02,02,30,352,41,05,67,295,1*00",  // a cut satellite group
        "$GNGSV,1,1,01,02,30,352,41,1*00",            // GN is not one system
        "$GPGSA,A,3,02,,,,,,,,,,,,1.8,0.9,1.5,1*00",
        "$G\u{e9}GSV,1,1,01,02,30,352,41,1*00", // multi-byte talker
        "GPGSV,1,1,01,02,30,352,41,1",          // no '$'
        "$GPGSV",
        "",
        "$",
        "*",
    ] {
        assert!(gsv_signal(bad).is_none(), "{bad}");
    }
    // bad pairs are skipped, the good one kept
    let (_, _, p) =
        gsv_signal("$GPGSV,1,1,04,00,30,352,41,05,67,295,abc,06,18,039,999,07,18,039,44.5,1*00")
            .unwrap();
    assert_eq!(p, vec![(7, 44.5)]);
}

#[test]
fn garbage_through_the_whole_parser_never_panics() {
    let mut s = State::new();
    for body in [
        "GPGSV,1,1,01,02,30,352,41,F",
        "GPGSV,1,1,01,02,30,352,41,,",
        "GPGSV,1,1,01,02,30,352,4\u{1}1,1",
        "GPGSV,1,1,99,02,30,352,41,1",
        "GPGSV,9,1,01,02,30,352,41,1",
        "GPGSV,,,,,,,,1",
        "GPGSV,1,1,01,-2,30,352,-41,1",
    ] {
        feed(&mut s, body);
    }
    let st = rmc(&mut s, 0);
    assert!(st.is_object());
}

#[test]
fn entries_are_bounded() {
    let mut sg = Sigs::default();
    for prn in 1..=999u32 {
        for sig in 1..=15u8 {
            sigs_feed(
                &mut sg,
                &format!("$GPGSV,1,1,01,{prn:02},30,352,41,{sig:X}*00"),
            );
        }
    }
    assert_eq!(sigs_len(&sg), SIGS_MAX);
    // a known key still updates when full
    sigs_feed(&mut sg, "$GPGSV,1,1,01,01,30,352,20,1*00");
    assert_eq!(sigs_of(&sg, "GP", 1)[0], (1, 20.0));
    sigs_sent(&mut sg);
    sigs_sent(&mut sg);
    assert_eq!(sigs_len(&sg), 0, "nothing new for two lists: all gone");
}
