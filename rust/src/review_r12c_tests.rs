// Review round R12, reviewer C: the WP15 / WP16 / WP20 parsers (pvt_fix NAV-PVT, HNR-PVT,
// RaceBox, NAV-DOP, NAV-SAT; gsv_signals; the serial_port path rule) under mutated input that
// keeps a valid checksum, through the JNI path's guard. No finding: these pass on 4dadfd7 and
// stay as regression tests.
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::{feed_guarded, State};
use serde_json::Value;

fn rng(seed: &mut u64) -> u64 {
    *seed ^= *seed << 13;
    *seed ^= *seed >> 7;
    *seed ^= *seed << 17;
    *seed
}

fn panics(s: &State) -> u64 {
    s.diag.counts.get("panic").copied().unwrap_or(0)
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

/// What goes to Java as a binary position: in range and finite, or not there.
fn check_pvt(out: &str) {
    let v: Value = serde_json::from_str(out).expect("JSON out");
    for o in v.as_array().into_iter().flatten() {
        let st = &o["pvt_state"];
        if st.is_null() {
            continue;
        }
        let valid = st["status"] == "Valid";
        for (k, max) in [("lat", 90.0), ("lon", 180.0)] {
            let x = &st[k];
            assert_eq!(x.is_null(), !valid, "{k} {st}");
            assert!(
                x.is_null() || x.as_f64().is_some_and(|f| f.abs() <= max),
                "{k} {x}"
            );
        }
        for k in [
            "alt",
            "speed_over_ground",
            "true_course",
            "hdop",
            "vdop",
            "pdop",
            "pvt_hacc_m",
            "pvt_vacc_m",
        ] {
            let x = &st[k];
            assert!(
                x.is_null() || x.as_f64().is_some_and(f64::is_finite),
                "{k} {x}"
            );
        }
        if let Some(sats) = st["sats"].as_array() {
            assert!(sats.len() <= 255, "{}", sats.len());
        }
    }
}

/// Random payloads of every length around the documented ones, the frame checksum recomputed:
/// never a panic, never a position out of range, nothing kept but the last DOP / SAT.
#[test]
fn r12c_binary_position_frames_of_any_length_and_content_never_panic() {
    let kinds: [(u8, u8, &[usize]); 5] = [
        (0x01, 0x07, &[0, 1, 83, 84, 85, 91, 92, 93, 96, 200]),
        (0x28, 0x00, &[0, 71, 72, 73, 92]),
        (0xFF, 0x01, &[0, 79, 80, 81]),
        (0x01, 0x04, &[0, 17, 18, 19]),
        (
            0x01,
            0x35,
            &[
                0,
                7,
                8,
                9,
                20,
                32,
                8 + 12 * 40,
                8 + 12 * 255,
                8 + 12 * 255 + 1,
            ],
        ),
    ];
    let mut seed = 0x5eed_0012_c0de_0001u64;
    let mut s = State::new();
    let t0 = std::time::Instant::now();
    for n in 0..60_000u32 {
        let (class, id, lens) = kinds[(rng(&mut seed) % kinds.len() as u64) as usize];
        let len = lens[(rng(&mut seed) % lens.len() as u64) as usize];
        let mut p: Vec<u8> = match rng(&mut seed) % 3 {
            0 => vec![0u8; len],
            1 => vec![0xFFu8; len],
            _ => (0..len).map(|_| rng(&mut seed) as u8).collect(),
        };
        // often a plausible frame: fix OK, 3D, valid date, a numSvs that matches the length
        if rng(&mut seed) % 2 == 0 && len >= 24 {
            let (fix_at, flags_at) = if class == 0x28 { (16, 17) } else { (20, 21) };
            p[fix_at] = (rng(&mut seed) % 6) as u8;
            p[flags_at] = rng(&mut seed) as u8 | 1;
            p[11] = 0x07;
            // times of the week around the wrap
            let itow = [0u32, 1, 1999, 2000, 604_799_999, 604_800_000, u32::MAX]
                [(rng(&mut seed) % 7) as usize];
            p[0..4].copy_from_slice(&itow.to_le_bytes());
        }
        if class == 0x01 && id == 0x35 && len >= 8 && rng(&mut seed) % 2 == 0 {
            p[5] = ((len - 8) / 12) as u8;
        }
        let f = ubx(class, id, &p);
        // whole, or in two reads cut anywhere
        let cut = (rng(&mut seed) % (f.len() as u64 + 1)) as usize;
        for part in [&f[..cut], &f[cut..]] {
            let out = feed_guarded(&mut s, part, ProtocolHint::AutoDetectStream, feed_and_parse);
            assert_eq!(
                panics(&s),
                0,
                "panic at frame {n}: {class:02X} {id:02X} len {len}"
            );
            check_pvt(&out);
        }
        assert!(
            s.buffer.len() <= 8192 + 16,
            "bytes held: {}",
            s.buffer.len()
        );
    }
    assert!(
        s.params.len() <= crate::nmea_parser::PARAMS_MAX + 64,
        "{}",
        s.params.len()
    );
    assert!(t0.elapsed().as_secs() < 120, "{:?}", t0.elapsed());
}

/// GSV sentences with signal IDs, mutated, the checksum recomputed, RMC between them so `sats`
/// lists go out: never a panic, never more signals per satellite than there are IDs.
#[test]
fn r12c_mutated_gsv_with_signal_ids_never_panic_and_stay_bounded() {
    let bodies = [
        "GPGSV,3,1,12,02,30,352,41,05,67,295,38,06,18,039,28,09,03,049,37,1",
        "GPGSV,3,3,12,02,30,352,41,05,67,295,38,06,18,039,28,09,03,049,37,6",
        "GLGSV,1,1,03,65,30,352,41,66,67,295,38,67,18,039,,3",
        "GAGSV,1,1,02,02,30,352,41,05,67,295,38,7",
        "GBGSV,1,1,01,02,30,352,41,B",
        "GQGSV,1,1,01,02,30,352,41,",
        "GNGSV,1,1,01,02,30,352,41,1",
        "GNRMC,123519.00,A,4807.03800,N,01131.00000,E,022.4,084.4,230394,003.1,W,A,V",
    ];
    let alphabet = b"0123456789ABCDEF.,-+*$ \xe2\x82\xac";
    let mut seed = 0x5eed_0012_c0de_0002u64;
    let mut s = State::new();
    for n in 0..150_000u32 {
        let mut b = bodies[(rng(&mut seed) % bodies.len() as u64) as usize]
            .as_bytes()
            .to_vec();
        // one in three unchanged but for the PRN: many satellites, many signals
        if n % 3 == 0 && b.starts_with(b"G") && &b[2..5] == b"GSV" {
            let prn = format!("{:02}", rng(&mut seed) % 100);
            b[13..15].copy_from_slice(prn.as_bytes());
            let last = b.len() - 1;
            if b[last] != b',' {
                b[last] = b"123456789ABCDEF0"[(rng(&mut seed) % 16) as usize];
            }
        } else {
            for _ in 0..1 + rng(&mut seed) % 3 {
                let i = (rng(&mut seed) % b.len() as u64) as usize;
                match rng(&mut seed) % 3 {
                    0 => b[i] = alphabet[(rng(&mut seed) % alphabet.len() as u64) as usize],
                    1 if b.len() > 1 => {
                        b.remove(i);
                    }
                    _ => b.insert(
                        i,
                        alphabet[(rng(&mut seed) % alphabet.len() as u64) as usize],
                    ),
                }
            }
        }
        let c = b.iter().fold(0u8, |a, x| a ^ x);
        let mut line = vec![b'$'];
        line.extend_from_slice(&b);
        line.extend_from_slice(format!("*{c:02X}\r\n").as_bytes());
        let out = feed_guarded(
            &mut s,
            &line,
            ProtocolHint::AutoDetectStream,
            feed_and_parse,
        );
        assert_eq!(
            panics(&s),
            0,
            "panic on {:?}",
            String::from_utf8_lossy(&line)
        );
        let v: Value = serde_json::from_str(&out).expect("JSON out");
        for o in v.as_array().into_iter().flatten() {
            for sat in o["state"]["sats"].as_array().into_iter().flatten() {
                let sigs = sat["sigs"].as_array().map_or(0, Vec::len);
                assert!(sigs <= 15, "{sat}");
                for g in sat["sigs"].as_array().into_iter().flatten() {
                    let cn0 = g[1].as_f64().expect("a C/N0");
                    assert!((0.0..=99.0).contains(&cn0), "{sat}");
                }
            }
        }
    }
}

/// The signal table is capped whatever arrives and however long no `sats` list goes out.
#[test]
fn r12c_signals_without_a_sats_list_stay_at_the_cap() {
    let mut g = crate::gsv_signals::Sigs::default();
    for sys in ["GP", "GL", "GA", "GB", "GQ", "GI"] {
        for prn in 1..=999u32 {
            for sig in "123456789ABCDEF".chars() {
                let body = format!("{sys}GSV,1,1,01,{prn},30,352,41,{sig}");
                let c = body.bytes().fold(0u8, |a, b| a ^ b);
                crate::gsv_signals::sigs_feed(&mut g, &format!("${body}*{c:02X}"));
            }
        }
    }
    assert_eq!(
        crate::gsv_signals::sigs_len(&g),
        crate::gsv_signals::SIGS_MAX
    );
    // after two lists the old ones are gone and new satellites are taken again
    crate::gsv_signals::sigs_sent(&mut g);
    crate::gsv_signals::sigs_sent(&mut g);
    assert_eq!(crate::gsv_signals::sigs_len(&g), 0);
}

/// The path rule on mutated paths: only /dev/tty<letters digits _ - .>, never a walk, a NUL or
/// a non-ASCII byte; and a refused path opens nothing (EINVAL, no fd).
#[test]
fn r12c_serial_path_rule_on_mutated_paths() {
    let alphabet = b"/.\0 \n-_~*$abcZ09tyd\xe2\x82\xac\\";
    let mut seed = 0x5eed_0012_c0de_0003u64;
    for _ in 0..200_000u32 {
        let mut b = b"/dev/ttyUSB0".to_vec();
        for _ in 0..1 + rng(&mut seed) % 4 {
            let i = (rng(&mut seed) % (b.len() as u64 + 1)) as usize;
            let c = alphabet[(rng(&mut seed) % alphabet.len() as u64) as usize];
            match rng(&mut seed) % 3 {
                0 if i < b.len() => b[i] = c,
                1 if i < b.len() && b.len() > 1 => {
                    b.remove(i);
                }
                _ => b.insert(i, c),
            }
        }
        let Ok(p) = String::from_utf8(b) else {
            continue;
        };
        if crate::serial_port::path_ok(&p) {
            assert!(
                p.starts_with("/dev/tty") && p.len() > 8 && p.len() <= 64,
                "{p:?}"
            );
            assert!(!p.contains("..") && !p[5..].contains('/'), "{p:?}");
            assert!(
                p[5..]
                    .bytes()
                    .all(|c| c.is_ascii_alphanumeric() || b"_-.".contains(&c)),
                "{p:?}"
            );
        } else {
            assert_eq!(
                crate::serial_port::open(&p, 9600),
                Err(libc::EINVAL),
                "{p:?}"
            );
        }
    }
    assert!(!crate::serial_port::path_ok(&format!(
        "/dev/tty{}",
        "a".repeat(57)
    )));
    assert_eq!(
        crate::serial_port::open("/dev/ttyS0", 12345),
        Err(libc::EINVAL)
    );
}
