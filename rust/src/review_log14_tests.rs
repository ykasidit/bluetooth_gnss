// Review round "log 14" of the trace-log work (commit b5e6a09), Rust side. Read for this
// round: diag.rs (events, counts, masking), the paths that feed it (gnss_parser.rs, parser.rs,
// nmea_parser.rs, qstarz_parser.rs), lib.rs feed_guarded / diag over JNI. No finding met the
// round's bar; the test below PASSES and records what was checked.

use crate::diag::{diag_session, diag_take};
use crate::parser::feed_and_parse;
use crate::State;
use crate::protocol::ProtocolHint;

fn cs(body: &str) -> String {
    let x = body.bytes().fold(0u8, |a, b| a ^ b);
    format!("${}*{:02X}\r\n", body, x)
}

// A bad link for an hour's worth of kinds: valid sentences, bad checksums, splices that keep
// the checksum field but damage the body, sentences cut short, binary junk, unknown and long
// sentence ids, all carrying a position. What the trace gets from Rust (events + counts text):
// - never a coordinate, a time of day or any run of 4+ digits, never a decimal number;
// - events bounded by kinds x known ids, not by the number of bad sentences;
// - a second pass of the same damage in the same session tells no event again.
#[test]
fn l14_checked_damaged_sentences_with_positions_leave_only_kinds_and_ids() {
    let mut s = State::new();
    diag_session(&mut s.diag);
    let lat = "3545.1234567";
    let lon = "13945.7654321";
    let good = [
        format!("GNRMC,101500.00,A,{lat},N,{lon},E,12.3,187.4,061226,,,A"),
        format!("GNGGA,101500.00,{lat},N,{lon},E,1,12,0.8,45.6,M,39.1,M,,"),
        format!("GNGLL,{lat},N,{lon},E,101500.00,A,A"),
    ];
    let mut input: Vec<u8> = Vec::new();
    let mut bad = 0usize;
    for round in 0..200 {
        for g in &good {
            input.extend_from_slice(cs(g).as_bytes());
            // wrong checksum
            input.extend_from_slice(format!("${}*00\r\n", g).as_bytes());
            // cut short, no checksum
            input.extend_from_slice(format!("${}\r\n", &g[..g.len() / 2]).as_bytes());
            // a splice: bytes dropped from the middle, checksum recomputed as a lucky XOR would
            let mut sp = g.clone();
            sp.replace_range(20..27, "");
            input.extend_from_slice(cs(&sp).as_bytes());
            bad += 3;
        }
        // an id no table knows, and one that is itself a number
        input.extend_from_slice(cs(&format!("PXYZ{round:05},{lat},N,{lon},E")).as_bytes());
        input.extend_from_slice(cs(&format!("{lat},{lon},GGA")).as_bytes());
        input.extend_from_slice(&[0xB5, 0x62, 0xFF, 0x00, 0x13, 0x37, 0x80, 0x81]);
        input.extend_from_slice(format!("{lat} {lon}\r\n").as_bytes());
        bad += 4;
    }
    let mut events: Vec<String> = Vec::new();
    let mut counts = String::new();
    for chunk in input.chunks(733) {
        let _ = feed_and_parse(&mut s, chunk, ProtocolHint::AutoDetectStream);
        let d = diag_take(&mut s.diag);
        let v: serde_json::Value = serde_json::from_str(&d).expect("diag is JSON");
        if let Some(ev) = v.get("events").and_then(|e| e.as_array()) {
            for e in ev {
                events.push(e.as_str().unwrap_or("").to_string());
            }
        }
        if let Some(c) = v.get("counts") {
            counts = c.to_string();
        }
    }
    assert!(bad > 2000, "premise: thousands of bad sentences were fed");
    assert!(!counts.is_empty(), "premise: the parser counted");
    assert!(!events.is_empty(), "premise: the damage was told as events");
    assert!(
        events.len() <= 40,
        "{} events for {} bad sentences of 3 known ids and 2 unknown shapes: {:?}",
        events.len(),
        bad,
        events
    );
    for e in &events {
        assert!(e.len() <= 120, "an event is a short text: {e}");
        let mut run = 0;
        for c in e.chars() {
            run = if c.is_ascii_digit() { run + 1 } else { 0 };
            assert!(run < 4, "an event holds a run of 4+ digits (a coordinate, a time): {e}");
        }
        for frag in ["3545", "13945", "1015", "1234567", "7654321", ",N,", ",E,"] {
            assert!(!e.contains(frag), "an event holds part of a sentence body ({frag}): {e}");
        }
    }
    for frag in ["3545.", "13945.", "101500", "1234567", "7654321"] {
        assert!(!counts.contains(frag), "the counts hold part of a position ({frag}): {counts}");
    }

    // the same damage again in the same session: counted, not told again
    let mut again = 0;
    for chunk in input.chunks(733) {
        let _ = feed_and_parse(&mut s, chunk, ProtocolHint::AutoDetectStream);
        let v: serde_json::Value = serde_json::from_str(&diag_take(&mut s.diag)).expect("diag is JSON");
        again += v.get("events").and_then(|e| e.as_array()).map_or(0, |a| a.len());
    }
    assert_eq!(again, 0, "events told a second time in one session");
}
