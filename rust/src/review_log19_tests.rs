// Review round "log 19" of the trace-log work (commit 15d6703), Rust side. This round looked
// at a fresh install's first minutes; read here: parser.rs / gnss_parser.rs / nmea_parser.rs /
// diag.rs for what a receiver sends then - a cold start without a fix (void RMC, GGA quality
// 0, empty fields) that later gets its fix, and a USB receiver opened at the wrong baud rate
// (noise only). No finding met the round's bar; the tests below PASS and record what was
// checked.

use crate::diag::{diag_session, diag_take};
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn cs(body: &str) -> Vec<u8> {
    let x = body.bytes().fold(0u8, |a, b| a ^ b);
    format!("${}*{:02X}\r\n", body, x).into_bytes()
}

struct Seen {
    nmea: usize,
    with_position: usize,
    events: Vec<String>,
    counts: std::collections::BTreeMap<String, u64>,
}

// the stream in 41-byte reads; the diagnostics taken as the service's watch loop does
fn run(stream: &[u8]) -> Seen {
    let mut s = State::new();
    diag_session(&mut s.diag);
    let mut seen = Seen { nmea: 0, with_position: 0, events: Vec::new(), counts: Default::default() };
    let chunks: Vec<&[u8]> = stream.chunks(41).collect();
    for (i, chunk) in chunks.iter().enumerate() {
        let out = feed_and_parse(&mut s, chunk, ProtocolHint::AutoDetectStream);
        let v: serde_json::Value = serde_json::from_str(&out).expect("the parser returns JSON on every read");
        for o in v.as_array().expect("an array") {
            if o.get("type").and_then(|t| t.as_str()) == Some("nmea") {
                seen.nmea += 1;
            }
            if o.to_string().contains("4807.038") || o.to_string().contains("48.117") {
                seen.with_position += 1;
            }
        }
        if i % 50 == 49 || i + 1 == chunks.len() {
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
    assert!(seen.events.len() <= 16, "the stream told {} events: {:?}", seen.events.len(), seen.events);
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

// Checked: a receiver switched on indoors for the first time: 10 minutes at 1 Hz of void RMC,
// GGA quality 0 and GSV without satellites (empty position fields), then the fix arrives. The
// no-fix time is counted (rmc_void / gga_no_fix), not told sentence by sentence and not
// counted as unparsed; nothing of it carries a position; the first valid sentences come out.
#[test]
fn l19_checked_cold_start_is_counts_then_the_fix_comes_out() {
    let mut stream = Vec::new();
    for n in 0..600u32 {
        let t = format!("{:02}{:02}{:02}.00", 10, n / 60, n % 60);
        stream.extend(cs(&format!("GNRMC,{t},V,,,,,,,230394,,,N")));
        stream.extend(cs(&format!("GNGGA,{t},,,,,0,00,99.99,,,,,,")));
        stream.extend(cs("GPGSV,1,1,00"));
    }
    let cold = run(&stream);
    assert_eq!(cold.with_position, 0, "no position before the fix");
    nothing_personal(&cold);
    let void = cold.counts.get("rmc_void").copied().unwrap_or(0);
    let nofix = cold.counts.get("gga_no_fix").copied().unwrap_or(0);
    assert!(void >= 540, "void RMC counted as such: {void} of 600 ({:?})", cold.counts);
    assert!(nofix >= 540, "GGA without a fix counted as such: {nofix} of 600 ({:?})", cold.counts);

    for n in 0..60u32 {
        let t = format!("{:02}{:02}{:02}.00", 10, 10 + n / 60, n % 60);
        stream.extend(cs(&format!("GNRMC,{t},A,4807.038,N,01131.000,E,0.1,084.4,230394,003.1,W,A")));
        stream.extend(cs(&format!("GNGGA,{t},4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,")));
    }
    let then = run(&stream);
    assert!(then.with_position >= 100, "the fix comes out after the cold start: {} of 120 ({:?})", then.with_position, then.counts);
    nothing_personal(&then);
}

// Checked: a USB receiver opened at the wrong baud rate: 10 minutes of bytes that are no
// sentence (a fixed pseudo-random sequence with '$', '*', CR and LF among them). Never a
// panic, JSON on every read, nothing parsed as a position, and the trace side is counts plus a
// bounded number of events without digits runs.
#[test]
fn l19_checked_wrong_baud_noise_is_counts_only() {
    let mut x: u32 = 0x1234_5678;
    let mut stream = Vec::with_capacity(600 * 150);
    for _ in 0..600 * 150 {
        x ^= x << 13;
        x ^= x >> 17;
        x ^= x << 5;
        let b = match x % 37 {
            0 => b'$',
            1 => b'*',
            2 => b'\r',
            3 => b'\n',
            4 => b',',
            _ => (x >> 8) as u8,
        };
        stream.push(b);
    }
    let seen = run(&stream);
    assert_eq!(seen.with_position, 0);
    nothing_personal(&seen);
    let total: u64 = seen.counts.values().sum();
    assert!(total > 0, "the noise is counted: {:?}", seen.counts);
}
