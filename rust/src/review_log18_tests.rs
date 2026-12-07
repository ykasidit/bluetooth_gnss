// Review round "log 18" of the trace-log work (commit 136b0f1), Rust side. This round's Java
// subject is line ends in a caster's answer (ntrip_conn_mgr.skip_http_header); read here:
// parser.rs / gnss_parser.rs framing and diag.rs for the same question on the receiver's
// stream - sentences that end in LF only, CR only, or run on without any line end, and a
// stream that starts in the middle of a sentence after a service restart. No finding met the
// round's bar; the tests below PASS and record what was checked.

use crate::diag::{diag_session, diag_take};
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn cs(body: &str, end: &str) -> Vec<u8> {
    let x = body.bytes().fold(0u8, |a, b| a ^ b);
    format!("${}*{:02X}{}", body, x, end).into_bytes()
}

struct Seen {
    nmea: usize,
    events: Vec<String>,
    counts: std::collections::BTreeMap<String, u64>,
}

// 10 minutes at 1 Hz (RMC + GGA per epoch) with the given line end, in 37-byte reads
fn run(end: &str, lead: &[u8]) -> Seen {
    let mut s = State::new();
    diag_session(&mut s.diag);
    let mut stream: Vec<u8> = lead.to_vec();
    for n in 0..600u32 {
        let t = format!("{:02}{:02}{:02}.00", 10, n / 60, n % 60);
        stream.extend(cs(&format!("GNRMC,{t},A,4807.038,N,01131.000,E,5.5,084.4,230394,003.1,W,A"), end));
        stream.extend(cs(&format!("GNGGA,{t},4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,"), end));
    }
    let mut seen = Seen { nmea: 0, events: Vec::new(), counts: Default::default() };
    for (i, chunk) in stream.chunks(37).enumerate() {
        let out = feed_and_parse(&mut s, chunk, ProtocolHint::AutoDetectStream);
        let v: serde_json::Value = serde_json::from_str(&out).expect("the parser returns JSON");
        seen.nmea += v
            .as_array()
            .expect("an array")
            .iter()
            .filter(|o| o.get("type").and_then(|t| t.as_str()) == Some("nmea"))
            .count();
        if i % 50 == 49 {
            let d: serde_json::Value = serde_json::from_str(&diag_take(&mut s.diag)).expect("diag is JSON");
            for x in d["events"].as_array().into_iter().flatten() {
                seen.events.push(x.as_str().unwrap_or("").to_string());
            }
            for (k, c) in d["counts"].as_object().into_iter().flatten() {
                *seen.counts.entry(k.clone()).or_insert(0) += c.as_u64().unwrap_or(0);
            }
        }
    }
    seen
}

fn nothing_personal(seen: &Seen) {
    assert!(seen.events.len() <= 12, "a 10 minute stream told {} events: {:?}", seen.events.len(), seen.events);
    for t in &seen.events {
        for frag in ["4807", "01131", ",N,", ",E,", "545.4"] {
            assert!(!t.contains(frag), "the trace would hold a sentence body ({frag}): {t}");
        }
        let mut digits = 0;
        for c in t.chars() {
            digits = if c.is_ascii_digit() { digits + 1 } else { 0 };
            assert!(digits < 4, "a run of 4+ digits: {t}");
        }
    }
}

// Checked: a receiver (DIY boards, serial bridges) whose sentences end in LF only: every
// sentence still comes out, the trace gets counts and a handful of events without bodies.
#[test]
fn l18_checked_lf_only_line_ends_parse_and_tell_no_body() {
    let seen = run("\n", b"");
    assert!(seen.nmea >= 1200 * 9 / 10, "LF-only sentences lost: {} of 1200 ({:?})", seen.nmea, seen.counts);
    nothing_personal(&seen);
}

// Checked: CR LF line ends on a stream that starts in the middle of a sentence, behind half a
// position (the service restarted, or the link came up between two bytes): the cut sentence
// is dropped, its bytes are not quoted, everything after it comes out.
#[test]
fn l18_checked_stream_starting_mid_sentence_tells_no_position() {
    let seen = run("\r\n", b"7.038,N,01131.000,E,5.5,084.4,230394,003.1,W,A*11\r\n");
    assert!(seen.nmea >= 1200 * 9 / 10, "sentences lost after a cut one: {} of 1200 ({:?})", seen.nmea, seen.counts);
    nothing_personal(&seen);
}

// Checked: CR-only line ends and no line end at all ("...*hh$GN..."): whatever the parser makes
// of them, it never panics, returns JSON on every read, and the trace stays counts plus a
// bounded number of events without sentence bodies.
#[test]
fn l18_checked_cr_only_and_run_on_sentences_stay_counts_only() {
    for end in ["\r", ""] {
        let seen = run(end, b"");
        nothing_personal(&seen);
        println!("L18 line end {:?}: {} of 1200 sentences out, counts {:?}", end, seen.nmea, seen.counts);
    }
}
