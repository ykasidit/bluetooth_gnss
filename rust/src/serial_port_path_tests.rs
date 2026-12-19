// Review round R12, reviewer C: the serial_port path rule under mutated paths (the parser half
// of that round moved to clearevo_engine with the parsers, batray_merge phase 2).
fn rng(seed: &mut u64) -> u64 {
    *seed ^= *seed << 13;
    *seed ^= *seed >> 7;
    *seed ^= *seed << 17;
    *seed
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
