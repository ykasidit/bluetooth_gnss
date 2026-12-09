// Review round "log 16" of the trace-log work (commit ae3722c), Rust side. Read for this
// round: gnss_parser.rs (framing of a mixed UBX + NMEA stream), ubx_parser.rs and what both
// give diag.rs. No finding met the round's bar; the tests below PASS and record what was
// checked.

use crate::diag::{diag_session, diag_take};
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn cs(body: &str) -> Vec<u8> {
    let x = body.bytes().fold(0u8, |a, b| a ^ b);
    format!("${}*{:02X}\r\n", body, x).into_bytes()
}

fn ubx(class: u8, id: u8, payload: &[u8]) -> Vec<u8> {
    let len = payload.len() as u16;
    let mut f = vec![0xB5, 0x62, class, id, (len & 0xFF) as u8, (len >> 8) as u8];
    f.extend_from_slice(payload);
    let (mut a, mut b) = (0u8, 0u8);
    for &x in &f[2..] {
        a = a.wrapping_add(x);
        b = b.wrapping_add(a);
    }
    f.push(a);
    f.push(b);
    f
}

// NAV-PVT with a 3D fix at 48.1173 N, 11.516667 E; `len` 92 (protocol 15+) or 84 (u-blox 7)
fn nav_pvt(len: usize) -> Vec<u8> {
    let mut p = vec![0u8; len];
    p[20] = 3;
    p[23] = 12;
    p[24..28].copy_from_slice(&115_166_670i32.to_le_bytes());
    p[28..32].copy_from_slice(&481_173_000i32.to_le_bytes());
    ubx(0x01, 0x07, &p)
}

struct Seen {
    events: Vec<String>,
    counts: std::collections::BTreeMap<String, u64>,
    dropped: u64,
}

// feeds `epochs` epochs in reads of `chunk` bytes (frames and sentences split across reads),
// taking the diagnostics every 10 epochs as the service's watch loop does every 10 s
fn run(epoch: impl Fn(u32) -> Vec<u8>, epochs: u32, chunk: usize) -> (Seen, usize, usize) {
    let mut s = State::new();
    diag_session(&mut s.diag);
    let mut seen = Seen { events: Vec::new(), counts: Default::default(), dropped: 0 };
    let (mut nmea, mut ubx_objs) = (0usize, 0usize);
    let mut pending: Vec<u8> = Vec::new();
    for n in 0..epochs {
        pending.extend(epoch(n));
        while pending.len() >= chunk {
            let rest = pending.split_off(chunk);
            let out = feed_and_parse(&mut s, &pending, ProtocolHint::AutoDetectStream);
            pending = rest;
            let v: serde_json::Value = serde_json::from_str(&out).expect("the parser returns JSON");
            for o in v.as_array().expect("an array of objects") {
                match o.get("type").and_then(|t| t.as_str()) {
                    Some("nmea") => nmea += 1,
                    Some("ubx") => ubx_objs += 1,
                    _ => {}
                }
            }
        }
        if n % 10 == 9 {
            let v: serde_json::Value = serde_json::from_str(&diag_take(&mut s.diag)).expect("diag is JSON");
            for x in v["events"].as_array().into_iter().flatten() {
                seen.events.push(x.as_str().unwrap_or("").to_string());
            }
            for (k, c) in v["counts"].as_object().into_iter().flatten() {
                *seen.counts.entry(k.clone()).or_insert(0) += c.as_u64().unwrap_or(0);
            }
            seen.dropped += v["events_dropped"].as_u64().unwrap_or(0);
        }
    }
    (seen, nmea, ubx_objs)
}

fn no_position(texts: &[String]) {
    for t in texts {
        for frag in ["4807", "01131", "48.117", "11.516", "481173", "115166", ",N,", ",E,", "FWVER", "HPG"] {
            assert!(!t.contains(frag), "the trace would hold receiver data ({frag}): {t}");
        }
        let mut run = 0;
        for c in t.chars() {
            run = if c.is_ascii_digit() { run + 1 } else { 0 };
            assert!(run < 4, "a run of 4+ digits: {t}");
        }
    }
}

// A u-blox F9P for 10 minutes at 5 Hz with UBX on beside NMEA: NAV-PVT (a position in
// binary), NAV-SAT, RXM-RAWX, RXM-SFRBX, NAV-HPPOSLLH, MON-VER (text), read in 97-byte pieces
// so frames and sentences are split across reads. Checked:
// - every sentence and every frame comes out (none lost at a read boundary, none as junk);
// - the trace gets counts only: no event at all, no position, no MON-VER text.
#[test]
fn l16_checked_mixed_ubx_nmea_stream_is_counted_and_tells_no_event() {
    let epochs = 3000u32;
    let (seen, nmea, ubx_objs) = run(
        |n| {
            let t = format!("{:02}{:02}{:02}.{}0", 10 + n / 18000, n / 300 % 60, n / 5 % 60, n % 5 * 2);
            let mut e = nav_pvt(92);
            e.extend(cs(&format!("GNRMC,{t},A,4807.038,N,01131.000,E,5.5,084.4,230394,003.1,W,A")));
            e.extend(ubx(0x01, 0x35, &[0x24u8; 8 + 12 * 20])); // payload full of '$'
            e.extend(cs(&format!("GNGGA,{t},4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,")));
            e.extend(ubx(0x02, 0x15, &[0x0Au8; 16 + 32 * 10])); // payload full of line feeds
            e.extend(ubx(0x02, 0x13, &[0xB5u8; 48])); // payload full of sync bytes
            e.extend(ubx(0x01, 0x14, &[0u8; 36]));
            // MON-VER as the receiver lays it out: sw char[30], hw char[10], extensions char[30]
            let mut mv = b"ROM CORE 3.01 (107888)".to_vec();
            mv.resize(30, 0);
            mv.extend_from_slice(b"00190000\0\0");
            let mut ext = b"FWVER=HPG 1.32".to_vec();
            ext.resize(30, 0);
            mv.extend(ext);
            e.extend(ubx(0x0A, 0x04, &mv));
            e
        },
        epochs,
        97,
    );
    assert!(nmea >= 2 * (epochs as usize - 1), "sentences lost in the mixed stream: {nmea}");
    assert!(ubx_objs >= 6 * (epochs as usize - 1), "UBX frames lost in the mixed stream: {ubx_objs}");
    assert!(seen.counts.get("ubx_ok").copied().unwrap_or(0) >= 6 * (epochs as u64 - 10), "frames counted: {:?}", seen.counts);
    for bad in ["junk_bytes", "ubx_bad_checksum", "ubx_bad_length", "nmea_cut_short", "nmea_unparsed", "ubx_unparsed"] {
        assert_eq!(seen.counts.get(bad), None, "a clean mixed stream counted {bad}: {:?}", seen.counts);
    }
    assert!(seen.events.is_empty(), "a clean mixed stream told events: {:?}", seen.events);
    assert_eq!(seen.dropped, 0);
    let mut texts = seen.events.clone();
    texts.push(format!("{:?}", seen.counts.keys().collect::<Vec<_>>()));
    no_position(&texts);
}

// A NAV-PVT the parser cannot read (80 bytes: shorter than any layout; the 84-byte protocol-14
// one of a u-blox 7 is read since WP16, pvt_fix_tests) for an hour at 1 Hz, and the same
// stream with a noisy link dropping a byte in every 7th frame. Checked: the frame the parser
// cannot read is one event for the whole hour ("first ubx_unparsed on 01-07") plus a count, a
// damaged frame is counted (checksum / junk), the NMEA beside it is still taken, and no event
// carries a position.
#[test]
fn l16_checked_short_nav_pvt_and_damaged_frames_are_one_event_and_counts() {
    let epoch = |n: u32, damage: bool| {
        let t = format!("{:02}{:02}{:02}.00", 10 + n / 3600, n / 60 % 60, n % 60);
        let mut f = nav_pvt(80);
        if damage && n % 7 == 3 {
            f.remove(30);
        }
        f.extend(cs(&format!("GPRMC,{t},A,4807.038,N,01131.000,E,5.5,084.4,230394,003.1,W,A")));
        f.extend(cs(&format!("GPGGA,{t},4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,")));
        f
    };
    for damage in [false, true] {
        let (seen, nmea, _) = run(|n| epoch(n, damage), 3600, 64);
        assert!(nmea >= 2 * 3590, "damage {damage}: sentences beside the UBX frames were lost: {nmea}");
        assert_eq!(
            seen.events.iter().filter(|e| e.contains("ubx_unparsed")).count(),
            1,
            "damage {damage}: the unreadable NAV-PVT is told once: {:?}",
            seen.events
        );
        assert!(seen.events.len() <= 3, "damage {damage}: {} events for an hour: {:?}", seen.events.len(), seen.events);
        assert!(seen.counts.get("ubx_unparsed").copied().unwrap_or(0) >= 3000, "damage {damage}: counted: {:?}", seen.counts);
        if damage {
            assert!(
                seen.counts.get("ubx_bad_checksum").copied().unwrap_or(0) + seen.counts.get("junk_bytes").copied().unwrap_or(0) > 0,
                "the damaged frames are counted: {:?}",
                seen.counts
            );
        }
        no_position(&seen.events);
    }
}
