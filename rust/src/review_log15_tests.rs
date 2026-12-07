// Review round "log 15" of the trace-log work (commit 2b57c35), Rust side. Read for this
// round: diag.rs (events, counts, sentence_id, masking) and what feeds it from a stream that
// is mostly other instruments' sentences. No finding met the round's bar; the test below
// PASSES and records what was checked.

use crate::diag::{diag_session, diag_take};
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn cs(lead: char, body: &str) -> String {
    let x = body.bytes().fold(0u8, |a, b| a ^ b);
    format!("{}{}*{:02X}\r\n", lead, body, x)
}

// A boat's NMEA 0183 gateway for an hour at 1 Hz: the GPS's RMC / GGA / GLL beside wind,
// depth, heading, weather, transducer and AIS sentences, some of which carry a position or a
// vessel's identity in their body. What the trace gets from Rust:
// - the instruments' sentences are counted, and told as at most a handful of events;
// - no event or count names a sentence body, an AIS payload, a coordinate or a time.
#[test]
fn l15_checked_marine_gateway_sentences_are_counted_not_quoted() {
    let mut s = State::new();
    diag_session(&mut s.diag);
    let mut events: Vec<String> = Vec::new();
    let mut counts = String::new();
    for n in 0..3600u32 {
        let t = format!("{:02}{:02}{:02}.00", 10 + n / 3600, n / 60 % 60, n % 60);
        let mut e = String::new();
        e += &cs('$', &format!("GPRMC,{t},A,4807.038,N,01131.000,E,5.5,084.4,230394,003.1,W,A"));
        e += &cs('$', &format!("GPGGA,{t},4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,"));
        e += &cs('$', &format!("GPGLL,4807.038,N,01131.000,E,{t},A,A"));
        e += &cs('$', "IIMWV,045.0,R,10.5,N,A");
        e += &cs('$', "SDDBT,12.3,f,3.7,M,2.0,F");
        e += &cs('$', "WIMDA,29.9,I,1.01,B,20.0,C,,,,,,,,,,,,,,");
        e += &cs('$', "HCHDG,101.1,,,7.1,W");
        e += &cs('$', "YXXDR,C,19.5,C,AIRTEMP");
        e += &cs('$', "IIVHW,,T,,M,5.1,N,9.4,K");
        e += &cs('$', &format!("GPWPL,4807.038,N,01131.000,E,HOME{n:04}"));
        e += &cs('!', "AIVDM,1,1,,A,13aEOK?P00PD2wVMdLDRhgvL289?,0");
        let _ = feed_and_parse(&mut s, e.as_bytes(), ProtocolHint::AutoDetectStream);
        if n % 10 == 9 {
            let v: serde_json::Value = serde_json::from_str(&diag_take(&mut s.diag)).expect("diag is JSON");
            if let Some(ev) = v.get("events").and_then(|x| x.as_array()) {
                for x in ev {
                    events.push(x.as_str().unwrap_or("").to_string());
                }
            }
            if let Some(c) = v.get("counts") {
                counts = c.to_string();
            }
        }
    }
    assert!(!counts.is_empty(), "premise: the parser counted");
    assert!(counts.contains("nmea_ok"), "premise: the GPS's sentences were taken: {counts}");
    assert!(
        events.len() <= 8,
        "{} events for an hour of 8 instrument sentence kinds: {:?}",
        events.len(),
        events
    );
    for text in events.iter().chain(std::iter::once(&counts)) {
        for frag in [
            "4807", "01131", "13aEOK", "AIVDM", "IIMWV", "SDDBT", "WIMDA", "HCHDG", "YXXDR", "IIVHW", "HOME", "AIRTEMP", ",N,", ",E,",
        ] {
            assert!(!text.contains(frag), "the trace would hold part of a sentence ({frag}): {text}");
        }
    }
    for e in &events {
        assert!(e.len() <= 120, "an event is a short text: {e}");
        let mut run = 0;
        for c in e.chars() {
            run = if c.is_ascii_digit() { run + 1 } else { 0 };
            assert!(run < 4, "an event holds a run of 4+ digits: {e}");
        }
    }
}
