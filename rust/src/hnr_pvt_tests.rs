// WP20: UBX HNR-PVT (0x28 0x00, 72 bytes, UBX-13003221) as a position beside NAV-PVT.
use super::*;

fn frame(class: u8, id: u8, payload: &[u8]) -> Vec<u8> {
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

/// HNR-PVT laid out field by field from the interface description's table.
fn hnr(itow: u32, fix: u8, flags: u8) -> Vec<u8> {
    let mut p = vec![0u8; 72];
    p[0..4].copy_from_slice(&itow.to_le_bytes());
    p[4..6].copy_from_slice(&2025u16.to_le_bytes());
    p[6] = 3; // month
    p[7] = 15; // day
    p[8] = 12;
    p[9] = 30;
    p[10] = 45;
    p[11] = 0x07; // validDate, validTime, fullyResolved
    p[12..16].copy_from_slice(&250_000_000i32.to_le_bytes()); // nano
    p[16] = fix; // gpsFix
    p[17] = flags; // bit 0 gpsFixOK, bit 1 diffSoln
    p[20..24].copy_from_slice(&1_015_000_000i32.to_le_bytes()); // lon 101.5
    p[24..28].copy_from_slice(&137_500_000i32.to_le_bytes()); // lat 13.75
    p[28..32].copy_from_slice(&50_000i32.to_le_bytes()); // height
    p[32..36].copy_from_slice(&49_000i32.to_le_bytes()); // hMSL
    p[36..40].copy_from_slice(&5144i32.to_le_bytes()); // gSpeed mm/s
    p[40..44].copy_from_slice(&6000i32.to_le_bytes()); // 3D speed (not used)
    p[44..48].copy_from_slice(&9_000_000i32.to_le_bytes()); // headMot 90 deg
    p[48..52].copy_from_slice(&18_000_000i32.to_le_bytes()); // headVeh (not used)
    p[52..56].copy_from_slice(&800u32.to_le_bytes()); // hAcc mm
    p[56..60].copy_from_slice(&1500u32.to_le_bytes()); // vAcc mm
    p
}

fn nav(itow: u32, fix_ok: bool) -> Vec<u8> {
    let mut p = vec![0u8; 92];
    p[0..4].copy_from_slice(&itow.to_le_bytes());
    p[4..6].copy_from_slice(&2025u16.to_le_bytes());
    p[6] = 3;
    p[7] = 15;
    p[8] = 12;
    p[9] = 30;
    p[10] = 45;
    p[11] = 0x07;
    p[20] = 3;
    p[21] = if fix_ok { 0x01 | (2 << 6) } else { 0 };
    p[23] = 17;
    p[24..28].copy_from_slice(&1_015_000_100i32.to_le_bytes());
    p[28..32].copy_from_slice(&137_500_100i32.to_le_bytes());
    p[76..78].copy_from_slice(&140u16.to_le_bytes());
    p
}

fn run(c: &mut PvtCtx, f: &[u8]) -> Map<String, Value> {
    let mut out = Map::new();
    augment(c, f, 7, &HashMap::new(), &mut out);
    out
}

fn state(o: &Map<String, Value>) -> Option<&Map<String, Value>> {
    o.get("pvt_state").and_then(|s| s.as_object())
}

#[test]
fn h1_hnr_pvt_alone_gives_the_documented_fields() {
    let p = hnr_pvt(&hnr(1000, 3, 0x03)).unwrap();
    assert_eq!(p.source, "HNR-PVT");
    assert_eq!(p.lat, 13.75);
    assert_eq!(p.lon, 101.5);
    assert_eq!(p.num_sv, None, "HNR-PVT carries no satellite count");
    let mut c = PvtCtx::default();
    let out = run(&mut c, &frame(0x28, 0x00, &hnr(1000, 3, 0x03)));
    let s = state(&out).unwrap();
    assert_eq!(s["pvt_source"], "HNR-PVT");
    assert_eq!(s["status"], "Valid");
    assert_eq!(s["ANY_fix_quality"], 2, "diffSoln = DGNSS, never RTK");
    assert!(s.get("n_sats_used").is_none(), "unknown is not 0");
    assert!(s.get("pdop").is_none());
    assert!((s["alt"].as_f64().unwrap() - 49.0).abs() < 1e-9);
    assert!((s["ellipsoidal_height"].as_f64().unwrap() - 50.0).abs() < 1e-9);
    assert!((s["pvt_hacc_m"].as_f64().unwrap() - 0.8).abs() < 1e-9);
    assert!((s["pvt_vacc_m"].as_f64().unwrap() - 1.5).abs() < 1e-9);
    assert!((s["speed_over_ground"].as_f64().unwrap() - 5.144 / 0.514444).abs() < 1e-9);
    assert_eq!(
        s["true_course"].as_f64().unwrap(),
        90.0,
        "headMot, not headVeh"
    );
    // 2025-03-15 12:30:45.250 UTC: nano read at offset 12 (HNR has no tAcc)
    assert_eq!(s["ANY_rmc_ts"].as_i64().unwrap(), 1_742_041_845_250);
}

#[test]
fn h2_hnr_wins_over_nav_pvt_of_the_same_time_and_takes_its_count() {
    let mut c = PvtCtx::default();
    // NAV-PVT first (no HNR seen yet): it is the position
    assert!(state(&run(&mut c, &frame(0x01, 0x07, &nav(1000, true)))).is_some());
    let o = run(&mut c, &frame(0x28, 0x00, &hnr(1050, 3, 0x01)));
    let s = state(&o).unwrap();
    assert_eq!(s["n_sats_used"], 17, "from the NAV-PVT of the epoch");
    assert_eq!(s["pdop"].as_f64().unwrap(), 1.4);
    assert_eq!(
        s["ANY_fix_quality"], 1,
        "NAV-PVT's carrier fix is not lent to HNR"
    );
    // the next NAV-PVT only feeds the context
    let o = run(&mut c, &frame(0x01, 0x07, &nav(2000, true)));
    assert!(state(&o).is_none());
    assert_eq!(o["pvt_context_only"], "HNR-PVT");
    // HNR stops: NAV-PVT is the position again once 2 s of GPS time passed
    assert!(state(&run(&mut c, &frame(0x01, 0x07, &nav(3050, true)))).is_none());
    assert!(state(&run(&mut c, &frame(0x01, 0x07, &nav(3051, true)))).is_some());
}

#[test]
fn h3_unusable_hnr_beside_a_usable_nav_pvt_is_not_sent() {
    let mut c = PvtCtx::default();
    run(&mut c, &frame(0x01, 0x07, &nav(1000, true)));
    let o = run(&mut c, &frame(0x28, 0x00, &hnr(1020, 1, 0x00))); // DR only, not OK
    assert!(state(&o).is_none());
    assert_eq!(o["pvt_context_only"], "NAV-PVT");
    // and does not take the position from NAV-PVT
    assert!(state(&run(&mut c, &frame(0x01, 0x07, &nav(1200, true)))).is_some());
    // without a usable NAV-PVT the no-fix HNR is told as Invalid
    let mut c = PvtCtx::default();
    run(&mut c, &frame(0x01, 0x07, &nav(1000, false)));
    let o = run(&mut c, &frame(0x28, 0x00, &hnr(1020, 3, 0x00)));
    assert_eq!(state(&o).unwrap()["status"], "Invalid");
    assert!(state(&o).unwrap().get("lat").is_none());
}

#[test]
fn h4_week_wrap_counts_as_near() {
    let mut c = PvtCtx::default();
    run(&mut c, &frame(0x28, 0x00, &hnr(604_799_500, 3, 0x01)));
    assert!(state(&run(&mut c, &frame(0x01, 0x07, &nav(400, true)))).is_none());
    assert!(near(10, 604_799_000));
    assert!(!near(604_800_000, 1), "an iTOW past the week is not a time");
}

#[test]
fn h5_truncated_long_and_bad_payloads_are_refused() {
    let p = hnr(1000, 3, 0x01);
    for n in 0..72 {
        assert!(hnr_pvt(&p[..n]).is_none(), "{n}");
    }
    let mut long = p.clone();
    long.push(0);
    assert!(hnr_pvt(&long).is_none(), "only the documented 72 bytes");
    let mut c = PvtCtx::default();
    // a length that claims more than the frame holds
    let mut f = frame(0x28, 0x00, &p);
    f[4] = 80;
    assert!(run(&mut c, &f).is_empty());
    // bad date: position kept, time unknown
    let mut bad = hnr(1000, 3, 0x01);
    bad[6] = 13;
    let o = run(&mut c, &frame(0x28, 0x00, &bad));
    assert!(state(&o).unwrap().get("ANY_rmc_ts").is_none());
    let mut bad = hnr(1000, 3, 0x01);
    bad[12..16].copy_from_slice(&2_000_000_000i32.to_le_bytes());
    assert!(hnr_pvt(&bad).unwrap().time_ms.is_none());
    // 0, 0 and out-of-range coordinates are no position
    let mut z = hnr(1000, 3, 0x01);
    z[20..28].fill(0);
    assert!(!usable(&hnr_pvt(&z).unwrap()));
    let mut far = hnr(1000, 3, 0x01);
    far[24..28].copy_from_slice(&(-950_000_000i32).to_le_bytes());
    assert!(!usable(&hnr_pvt(&far).unwrap()));
    // time-only fix (5) is no position
    assert!(!usable(&hnr_pvt(&hnr(1000, 5, 0x01)).unwrap()));
}

#[test]
fn h6_random_hnr_payloads_never_panic() {
    let mut seed: u64 = 0x2545_F491_4F6C_DD1D;
    let mut rnd = || {
        seed ^= seed << 13;
        seed ^= seed >> 7;
        seed ^= seed << 17;
        seed
    };
    let mut c = PvtCtx::default();
    for _ in 0..20_000 {
        let len = if rnd() % 2 == 0 {
            72
        } else {
            (rnd() % 100) as usize
        };
        let payload: Vec<u8> = (0..len).map(|_| rnd() as u8).collect();
        let (class, id) = if rnd() % 3 == 0 {
            (0x01, 0x07)
        } else {
            (0x28, 0x00)
        };
        let out = run(&mut c, &frame(class, id, &payload));
        if let Some(s) = state(&out) {
            if s["status"] == "Valid" {
                assert!(s["lat"].as_f64().unwrap().abs() <= 90.0);
                assert!(s["lon"].as_f64().unwrap().abs() <= 180.0);
            }
        }
    }
}

#[test]
fn h7_through_the_stream_parser() {
    use crate::gnss_parser::queue_and_parse_with;
    use crate::nmea_parser::Shapes;
    use std::collections::VecDeque;
    let mut buf = VecDeque::new();
    let mut params = HashMap::new();
    let mut nmea = nmea::Nmea::default();
    let mut shapes = Shapes::new();
    let mut diag = crate::diag::Diag::default();
    let mut bytes = b"\x00junk".to_vec();
    bytes.extend(frame(0x01, 0x07, &nav(1000, true)));
    bytes.extend(frame(0x28, 0x00, &hnr(1033, 3, 0x01)));
    bytes.extend(frame(0x28, 0x00, &hnr(1066, 3, 0x01)));
    bytes.extend(frame(0x01, 0x07, &nav(1100, true)));
    let objs = queue_and_parse_with(
        &mut buf,
        &mut params,
        &mut nmea,
        &mut shapes,
        &mut diag,
        &bytes,
    )
    .unwrap();
    let src: Vec<_> = objs
        .iter()
        .filter_map(|o| o.get("pvt_state"))
        .map(|s| s["pvt_source"].as_str().unwrap().to_string())
        .collect();
    assert_eq!(src, ["NAV-PVT", "HNR-PVT", "HNR-PVT"]);
}
