// Review round R30, reviewer B: `rmc_prev_at_ms`, the arrival of the previous RMC, so Java can
// tell "since the previous RMC" for a receiver slower than its fixed 5 s freshness limit.
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;
use serde_json::Value;

fn ck(body: &str) -> String {
    let c = body.bytes().fold(0u8, |a, b| a ^ b);
    format!("${body}*{c:02X}\r\n")
}

fn rmc_state(s: &mut State, body: &str) -> Value {
    let out = feed_and_parse(s, ck(body).as_bytes(), ProtocolHint::AutoDetectStream);
    let v: Value = serde_json::from_str(&out).unwrap_or(Value::Null);
    v.as_array()
        .and_then(|a| a.iter().find_map(|o| o.get("state").cloned()))
        .unwrap_or(Value::Null)
}

fn rmc(hhmmss: &str) -> String {
    format!("GPRMC,{hhmmss}.00,A,4807.03800,N,01131.00000,E,0.5,84.4,230394,,,A")
}

#[test]
fn r30_b3_the_first_rmc_has_no_previous_one() {
    let mut s = State::new();
    let st = rmc_state(&mut s, &rmc("123519"));
    assert!(st.get("lat_ts").is_some(), "premise: an RMC state");
    assert!(st.get("rmc_prev_at_ms").is_none());
}

#[test]
fn r30_b3_each_rmc_carries_the_arrival_of_the_one_before() {
    let mut s = State::new();
    let a = rmc_state(&mut s, &rmc("123519"));
    std::thread::sleep(std::time::Duration::from_millis(20));
    let b = rmc_state(&mut s, &rmc("123529"));
    let c = rmc_state(&mut s, &rmc("123539"));
    assert_eq!(b["rmc_prev_at_ms"], a["lat_ts"]);
    assert_eq!(c["rmc_prev_at_ms"], b["lat_ts"]);
    assert!(b["rmc_prev_at_ms"].as_u64().unwrap() < b["lat_ts"].as_u64().unwrap());
}

// a damaged or void sentence between two RMC changes nothing
#[test]
fn r30_b3_garbage_between_two_rmc_is_not_an_rmc() {
    let mut s = State::new();
    let a = rmc_state(&mut s, &rmc("123519"));
    let bad = "$GPRMC,123524.00,A,4807.03800,N,01131.00000,E,0.5,84.4,230394,,,A*00\r\n";
    let _ = feed_and_parse(&mut s, bad.as_bytes(), ProtocolHint::AutoDetectStream);
    let _ = feed_and_parse(&mut s, b"\xff\x00$GP", ProtocolHint::AutoDetectStream);
    let _ = feed_and_parse(&mut s, b"junk\r\n", ProtocolHint::AutoDetectStream);
    let b = rmc_state(&mut s, &rmc("123529"));
    assert_eq!(b["rmc_prev_at_ms"], a["lat_ts"]);
}
