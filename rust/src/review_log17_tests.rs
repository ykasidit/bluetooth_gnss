// Review round "log 17" of the trace-log work (commit 8d23de1), Rust side. Read for this
// round: gnss_parser.rs / parser.rs framing and diag.rs for what a stream of NTRIP answer
// text and RTCM 3 frames (what L16's caster-side change handles in Java) does when it reaches
// the receiver parser. No finding met the round's bar; the test below PASSES and records
// what was checked.

use crate::diag::{diag_session, diag_take};
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn cs(body: &str) -> Vec<u8> {
    let x = body.bytes().fold(0u8, |a, b| a ^ b);
    format!("${}*{:02X}\r\n", body, x).into_bytes()
}

// an RTCM 3 shaped frame whose payload holds CR and LF bytes
fn rtcm(seq: u8, len: usize) -> Vec<u8> {
    let mut f = vec![0xD3, (len >> 8) as u8 & 0x03, len as u8];
    for i in 0..len + 3 {
        f.push(match i % 9 {
            1 => b'\r',
            2 => b'\n',
            _ => 0x80 | seq.wrapping_mul(31).wrapping_add(i as u8),
        });
    }
    f
}

// A person points the app's Network receiver at their caster's port (or a receiver echoes
// its correction input): the stream is "ICY 200 OK", a blank line, then RTCM 3 frames, with
// the receiver's own NMEA between them, for 10 minutes at 1 Hz in 61-byte reads. Checked:
// - no panic, the parser returns JSON on every read and the NMEA sentences still come out;
// - the trace gets counts and at most a handful of events, none with the answer text, a
//   position or a run of 4+ digits.
#[test]
fn l17_checked_caster_answer_and_rtcm_in_the_receiver_stream_is_counts_only() {
    let mut s = State::new();
    diag_session(&mut s.diag);
    let mut stream: Vec<u8> = b"ICY 200 OK\r\nServer: NTRIP Caster 2.0.45/2.0\r\n\r\n".to_vec();
    let epochs = 600u32;
    for n in 0..epochs {
        let t = format!("{:02}{:02}{:02}.00", 10, n / 60, n % 60);
        stream.extend(rtcm(n as u8, 60 + (n as usize % 5) * 40));
        stream.extend(cs(&format!("GNRMC,{t},A,4807.038,N,01131.000,E,5.5,084.4,230394,003.1,W,A")));
        stream.extend(rtcm(n as u8 ^ 0x55, 19));
        stream.extend(cs(&format!("GNGGA,{t},4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,")));
    }
    let mut nmea = 0usize;
    let mut events: Vec<String> = Vec::new();
    let mut counts: std::collections::BTreeMap<String, u64> = Default::default();
    for (i, chunk) in stream.chunks(61).enumerate() {
        let out = feed_and_parse(&mut s, chunk, ProtocolHint::AutoDetectStream);
        let v: serde_json::Value = serde_json::from_str(&out).expect("the parser returns JSON");
        nmea += v
            .as_array()
            .expect("an array")
            .iter()
            .filter(|o| o.get("type").and_then(|t| t.as_str()) == Some("nmea"))
            .count();
        if i % 50 == 49 {
            let d: serde_json::Value = serde_json::from_str(&diag_take(&mut s.diag)).expect("diag is JSON");
            for x in d["events"].as_array().into_iter().flatten() {
                events.push(x.as_str().unwrap_or("").to_string());
            }
            for (k, c) in d["counts"].as_object().into_iter().flatten() {
                *counts.entry(k.clone()).or_insert(0) += c.as_u64().unwrap_or(0);
            }
        }
    }
    assert!(nmea >= (2 * epochs as usize) * 9 / 10, "NMEA lost beside RTCM frames: {nmea} of {} ({counts:?})", 2 * epochs);
    assert!(counts.get("junk_bytes").copied().unwrap_or(0) > 0, "the RTCM bytes are counted as junk: {counts:?}");
    assert!(events.len() <= 12, "a 10 minute stream told {} events: {events:?}", events.len());
    for t in &events {
        for frag in ["ICY", "200 OK", "Caster", "4807", "01131", ",N,", ",E,"] {
            assert!(!t.contains(frag), "the trace would hold stream content ({frag}): {t}");
        }
        let mut run = 0;
        for c in t.chars() {
            run = if c.is_ascii_digit() { run + 1 } else { 0 };
            assert!(run < 4, "a run of 4+ digits: {t}");
        }
    }
}
