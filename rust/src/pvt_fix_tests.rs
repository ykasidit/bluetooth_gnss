// WP16: binary position frames (NAV-PVT / NAV-DOP / NAV-SAT, RaceBox data message) -> pvt_state.
use super::*;
use crate::gnss_parser::queue_and_parse_with;
use crate::nmea_parser::Shapes;
use nmea::Nmea;
use std::collections::VecDeque;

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

/// The RaceBox data message from the example values in the ESP32-RaceBox client's comments
/// (2022-01-10 08:51:08.239, 3D fix, 11 SVs, 42.6719035 N 23.2887238 E, 625.761 m).
fn racebox_payload() -> Vec<u8> {
    let mut p = vec![0u8; 80];
    p[0..4].copy_from_slice(&[0xA0, 0xE7, 0x0C, 0x07]);
    p[4..6].copy_from_slice(&[0xE6, 0x07]);
    p[6] = 0x01;
    p[7] = 0x0A;
    p[8] = 0x08;
    p[9] = 0x33;
    p[10] = 0x08;
    p[11] = 0x37;
    p[12..16].copy_from_slice(&[0x19, 0, 0, 0]);
    p[16..20].copy_from_slice(&[0x2A, 0xAD, 0x4D, 0x0E]);
    p[20] = 0x03;
    p[21] = 0x01;
    p[22] = 0xEA;
    p[23] = 0x0B;
    p[24..28].copy_from_slice(&[0xC6, 0x93, 0xE1, 0x0D]);
    p[28..32].copy_from_slice(&[0x3B, 0x37, 0x6F, 0x19]);
    p[32..36].copy_from_slice(&[0x61, 0x8C, 0x09, 0x00]);
    p[36..40].copy_from_slice(&[0x0F, 0x01, 0x09, 0x00]);
    p[40..44].copy_from_slice(&[0x9C, 0x03, 0, 0]);
    p[44..48].copy_from_slice(&[0x2C, 0x07, 0, 0]);
    p[48..52].copy_from_slice(&[0x23, 0, 0, 0]);
    p[56..60].copy_from_slice(&[0xD0, 0, 0, 0]);
    p[60..64].copy_from_slice(&[0x88, 0xA9, 0xDD, 0x00]);
    p[64..66].copy_from_slice(&[0x2C, 0x01]);
    p[66] = 0x00;
    p[67] = 0x5A; // Mini: 90 %, not charging
    p[68..70].copy_from_slice(&[0xFD, 0xFF]);
    p[70..72].copy_from_slice(&[0x71, 0x00]);
    p[72..74].copy_from_slice(&[0xCE, 0x03]);
    p
}

fn nav_pvt_payload(len: usize) -> Vec<u8> {
    let mut p = vec![0u8; len];
    p[0..4].copy_from_slice(&123_456_000u32.to_le_bytes());
    p[4..6].copy_from_slice(&2025u16.to_le_bytes());
    p[6] = 3;
    p[7] = 15;
    p[8] = 12;
    p[9] = 30;
    p[10] = 45;
    p[11] = 0x07;
    p[20] = 3;
    p[21] = 0x01 | 0x02 | (2 << 6); // fix OK, diff, carrier fixed
    p[23] = 21;
    p[24..28].copy_from_slice(&1_015_000_000i32.to_le_bytes());
    p[28..32].copy_from_slice(&137_500_000i32.to_le_bytes());
    p[32..36].copy_from_slice(&50_000i32.to_le_bytes());
    p[36..40].copy_from_slice(&49_000i32.to_le_bytes());
    p[40..44].copy_from_slice(&14u32.to_le_bytes());
    p[44..48].copy_from_slice(&21u32.to_le_bytes());
    p[60..64].copy_from_slice(&5144i32.to_le_bytes());
    p[64..68].copy_from_slice(&9_000_000i32.to_le_bytes());
    p[76..78].copy_from_slice(&130u16.to_le_bytes());
    p
}

fn dop(itow: u32, hdop: u16, vdop: u16) -> Vec<u8> {
    let mut p = vec![0u8; 18];
    p[0..4].copy_from_slice(&itow.to_le_bytes());
    p[10..12].copy_from_slice(&vdop.to_le_bytes());
    p[12..14].copy_from_slice(&hdop.to_le_bytes());
    p
}

fn sat(itow: u32, sats: &[(u8, u8, u8, i8, i16, bool)]) -> Vec<u8> {
    let mut p = vec![0u8; 8];
    p[0..4].copy_from_slice(&itow.to_le_bytes());
    p[4] = 1;
    p[5] = sats.len() as u8;
    for &(g, sv, cno, el, az, used) in sats {
        let mut s = vec![g, sv, cno, el as u8];
        s.extend_from_slice(&az.to_le_bytes());
        s.extend_from_slice(&[0, 0]);
        s.extend_from_slice(&(if used { 0x0Fu32 } else { 0x04 }).to_le_bytes());
        p.extend(s);
    }
    p
}

struct Feed {
    buf: VecDeque<u8>,
    params: HashMap<String, Value>,
    nmea: Nmea,
    shapes: Shapes,
    diag: crate::diag::Diag,
}

impl Feed {
    fn new() -> Self {
        Feed {
            buf: VecDeque::new(),
            params: HashMap::new(),
            nmea: Nmea::default(),
            shapes: Shapes::new(),
            diag: Default::default(),
        }
    }
}

fn feed(f: &mut Feed, bytes: &[u8]) -> Vec<Value> {
    queue_and_parse_with(
        &mut f.buf,
        &mut f.params,
        &mut f.nmea,
        &mut f.shapes,
        &mut f.diag,
        bytes,
    )
    .unwrap()
}

fn states(objs: &[Value]) -> Vec<Map<String, Value>> {
    objs.iter()
        .filter_map(|o| o.get("pvt_state").and_then(|s| s.as_object()).cloned())
        .collect()
}

#[test]
fn p1_racebox_message_in_20_byte_notifications_gives_the_documented_fix() {
    let mut f = Feed::new();
    let bytes = frame(0xFF, 0x01, &racebox_payload());
    assert_eq!(bytes.len(), 88);
    let mut objs = vec![];
    for c in bytes.chunks(20) {
        objs.extend(feed(&mut f, c));
    }
    assert_eq!(objs.len(), 1, "{objs:?}");
    assert_eq!(objs[0]["type"], "racebox");
    let s = &states(&objs)[0];
    assert_eq!(s["pvt_source"], "RaceBox");
    assert_eq!(s["status"], "Valid");
    assert_eq!(s["lat"].as_f64().unwrap(), 42.6719035);
    assert_eq!(s["lon"].as_f64().unwrap(), 23.2887238);
    assert!((s["alt"].as_f64().unwrap() - 590.095).abs() < 1e-9);
    assert!((s["ellipsoidal_height"].as_f64().unwrap() - 625.761).abs() < 1e-9);
    assert!((s["pvt_hacc_m"].as_f64().unwrap() - 0.924).abs() < 1e-9);
    assert!((s["pvt_vacc_m"].as_f64().unwrap() - 1.836).abs() < 1e-9);
    assert_eq!(s["pdop"].as_f64().unwrap(), 3.0);
    assert_eq!(s["n_sats_used"], 11);
    assert_eq!(
        s["ANY_fix_quality"], 1,
        "RaceBox is never called DGNSS or RTK"
    );
    assert_eq!(s["ANY_rmc_ts"].as_i64().unwrap(), 1_641_804_668_239);
    assert!((s["speed_over_ground"].as_f64().unwrap() - 0.035 / 0.514444).abs() < 1e-9);
    assert_eq!(s["racebox_battery_raw"], 0x5A);
    assert_eq!(s["racebox_g_mg"], serde_json::json!([-3, 113, 974]));
    assert!(s["lat_ts"].as_u64().unwrap() > 0);
}

#[test]
fn p2_nav_pvt_rtk_fixed_with_dop_and_sat_of_the_epoch() {
    let mut f = Feed::new();
    let it = 123_456_000;
    feed(&mut f, &frame(0x01, 0x04, &dop(it, 70, 110)));
    feed(
        &mut f,
        &frame(
            0x01,
            0x35,
            &sat(
                it - 1000,
                &[
                    (0, 5, 40, 45, 120, true),
                    (6, 3, 30, 10, 300, false),
                    (1, 123, 35, 30, 200, false),
                    (4, 1, 20, 5, 5, false),
                ],
            ),
        ),
    );
    let objs = feed(&mut f, &frame(0x01, 0x07, &nav_pvt_payload(92)));
    let s = &states(&objs)[0];
    assert_eq!(objs[0]["ubx_type"], "NAV-PVT", "the existing keys stay");
    assert_eq!(s["ANY_fix_quality"], 4);
    assert_eq!(s["ANY_rmc_ts"].as_i64().unwrap(), 1_742_041_845_000);
    assert_eq!(s["hdop"].as_f64().unwrap(), 0.7);
    assert_eq!(s["vdop"].as_f64().unwrap(), 1.1);
    assert_eq!(s["true_course"].as_f64().unwrap(), 90.0);
    assert_eq!(s["GP_n_sats_in_view"], 2, "GPS 5 and SBAS 123 (as NMEA 36)");
    assert_eq!(s["GL_n_sats_in_view"], 1);
    let sats = s["sats"].as_array().unwrap();
    assert_eq!(sats.len(), 3, "IMES left out");
    assert_eq!(sats[0]["used"], true);
    assert_eq!(sats[1]["sys"], "GL");
    assert_eq!(sats[1]["prn"], 67);
    assert_eq!(sats[2]["prn"], 36);
    // the sky plot goes out once per NAV-SAT
    let again = feed(&mut f, &frame(0x01, 0x07, &nav_pvt_payload(92)));
    assert!(states(&again)[0].get("sats").is_none());
    assert_eq!(states(&again)[0]["GP_n_sats_in_view"], 2);
}

#[test]
fn p3_protocol_14_nav_pvt_of_84_bytes_is_used() {
    let mut f = Feed::new();
    let objs = feed(&mut f, &frame(0x01, 0x07, &nav_pvt_payload(84)));
    let s = &states(&objs)[0];
    assert_eq!(s["status"], "Valid");
    assert_eq!(s["lat"].as_f64().unwrap(), 13.75);
    assert_eq!(s["lon"].as_f64().unwrap(), 101.5);
}

#[test]
fn n1_old_future_and_wrapped_aux_frames() {
    let mut c = PvtCtx::default();
    let p = nav_pvt(&nav_pvt_payload(92)).unwrap();
    c.dop = Some((p.itow - 3000, 0.7, 1.1));
    assert!(
        pvt_state(&mut c, &p, 1, &HashMap::new())
            .get("hdop")
            .is_none(),
        "3 s old"
    );
    c.dop = Some((p.itow + 1000, 0.7, 1.1));
    assert!(
        pvt_state(&mut c, &p, 1, &HashMap::new())
            .get("hdop")
            .is_none(),
        "ahead of the fix"
    );
    let mut q = p.clone();
    q.itow = 500;
    c.dop = Some((WEEK_MS - 500, 0.7, 1.1));
    assert!(
        pvt_state(&mut c, &q, 1, &HashMap::new())
            .get("hdop")
            .is_some(),
        "across the week end"
    );
    c.dop = Some((WEEK_MS + 5, 0.7, 1.1));
    assert!(
        pvt_state(&mut c, &q, 1, &HashMap::new())
            .get("hdop")
            .is_none(),
        "an impossible time of week"
    );
}

#[test]
fn n2_no_fix_ok_or_invalid_coordinates_give_no_position() {
    let mut c = PvtCtx::default();
    let mut raw = nav_pvt_payload(92);
    raw[21] = 0; // gnssFixOK clear
    let s = pvt_state(&mut c, &nav_pvt(&raw).unwrap(), 1, &HashMap::new());
    assert_eq!(s["status"], "Invalid");
    assert_eq!(s["ANY_fix_quality"], 0);
    assert!(s.get("lat").is_none() && s.get("lat_ts").is_none());
    let mut raw = nav_pvt_payload(92);
    raw[78] = 1; // invalidLlh
    assert_eq!(
        pvt_state(&mut c, &nav_pvt(&raw).unwrap(), 1, &HashMap::new())["status"],
        "Invalid"
    );
    let mut raw = nav_pvt_payload(92);
    raw[20] = 5; // time only
    assert_eq!(
        pvt_state(&mut c, &nav_pvt(&raw).unwrap(), 1, &HashMap::new())["status"],
        "Invalid"
    );
    let mut rb = racebox_payload();
    rb[66] = 1; // RaceBox "coordinates invalid"
    assert_eq!(
        pvt_state(&mut c, &racebox(&rb).unwrap(), 1, &HashMap::new())["status"],
        "Invalid"
    );
    let mut rb = racebox_payload();
    rb[28..32].copy_from_slice(&950_000_000i32.to_le_bytes()); // 95 deg
    assert_eq!(
        pvt_state(&mut c, &racebox(&rb).unwrap(), 1, &HashMap::new())["status"],
        "Invalid"
    );
}

#[test]
fn n3_a_2d_fix_has_no_height_and_bad_dates_no_time() {
    let mut c = PvtCtx::default();
    let mut raw = nav_pvt_payload(92);
    raw[20] = 2;
    let s = pvt_state(&mut c, &nav_pvt(&raw).unwrap(), 1, &HashMap::new());
    assert_eq!(s["status"], "Valid");
    assert!(
        s.get("alt").is_none()
            && s.get("ellipsoidal_height").is_none()
            && s.get("pvt_vacc_m").is_none()
    );
    let mut raw = nav_pvt_payload(92);
    raw[11] = 0x01; // time not valid
    assert!(
        pvt_state(&mut c, &nav_pvt(&raw).unwrap(), 1, &HashMap::new())
            .get("ANY_rmc_ts")
            .is_none()
    );
    let mut raw = nav_pvt_payload(92);
    raw[6] = 13;
    assert!(
        pvt_state(&mut c, &nav_pvt(&raw).unwrap(), 1, &HashMap::new())
            .get("ANY_rmc_ts")
            .is_none()
    );
}

#[test]
fn n4_truncated_long_and_mismatched_payloads_are_refused() {
    let rb = racebox_payload();
    for n in 0..rb.len() {
        assert!(racebox(&rb[..n]).is_none(), "{n}");
    }
    let mut long = rb.clone();
    long.push(0);
    assert!(
        racebox(&long).is_none(),
        "the data message is exactly 80 bytes"
    );
    let pv = nav_pvt_payload(92);
    for n in 0..84 {
        assert!(nav_pvt(&pv[..n]).is_none(), "{n}");
    }
    assert!(nav_dop(&dop(1, 1, 1)[..17]).is_none());
    let s = sat(1, &[(0, 1, 1, 1, 1, true)]);
    assert!(nav_sat(&s[..s.len() - 1]).is_none());
    let mut s2 = s.clone();
    s2[5] = 2; // says two, holds one
    assert!(nav_sat(&s2).is_none());
}

#[test]
fn n5_damaged_frames_in_the_stream_give_nothing_and_the_next_one_works() {
    let mut f = Feed::new();
    let mut bad = frame(0xFF, 0x01, &racebox_payload());
    bad[40] ^= 0x10; // checksum no longer matches
    let mut short = frame(0xFF, 0x01, &racebox_payload()[..79]);
    short[2] = 0xFF;
    let mut bytes = b"\x00garbage\xB5".to_vec();
    bytes.extend(&bad);
    bytes.extend(&short);
    bytes.extend(frame(0xFF, 0x01, &racebox_payload()));
    let objs = feed(&mut f, &bytes);
    let st = states(&objs);
    assert_eq!(st.len(), 1, "only the intact 80-byte message: {objs:?}");
    assert_eq!(st[0]["status"], "Valid");
}

#[test]
fn n6_random_bytes_never_panic() {
    let mut seed: u64 = 0x9E37_79B9_7F4A_7C15;
    let mut rnd = || {
        seed ^= seed << 13;
        seed ^= seed >> 7;
        seed ^= seed << 17;
        seed
    };
    let mut c = PvtCtx::default();
    for _ in 0..20_000 {
        let len = (rnd() % 120) as usize;
        let payload: Vec<u8> = (0..len).map(|_| rnd() as u8).collect();
        let (class, id) = match rnd() % 4 {
            0 => (0x01, 0x07),
            1 => (0xFF, 0x01),
            2 => (0x01, 0x35),
            _ => (0x01, 0x04),
        };
        let mut out = Map::new();
        augment(
            &mut c,
            &frame(class, id, &payload),
            1,
            &HashMap::new(),
            &mut out,
        );
        if let Some(Value::Object(s)) = out.get("pvt_state") {
            if s["status"] == "Valid" {
                let (la, lo) = (s["lat"].as_f64().unwrap(), s["lon"].as_f64().unwrap());
                assert!(la.abs() <= 90.0 && lo.abs() <= 180.0);
            }
        }
    }
    // a header that claims more than it holds
    let mut out = Map::new();
    augment(
        &mut c,
        &[0xB5, 0x62, 0x01, 0x07, 0xFF, 0x00, 1, 2],
        1,
        &HashMap::new(),
        &mut out,
    );
    assert!(out.is_empty());
}

#[test]
fn n7_reset_forgets_the_epoch() {
    let mut f = Feed::new();
    feed(&mut f, &frame(0x01, 0x04, &dop(123_456_000, 70, 110)));
    f.shapes.clear();
    let objs = feed(&mut f, &frame(0x01, 0x07, &nav_pvt_payload(92)));
    assert!(states(&objs)[0].get("hdop").is_none());
}

#[test]
fn civil_days() {
    assert_eq!(days_from_civil(1970, 1, 1), 0);
    assert_eq!(days_from_civil(2000, 2, 29) * 86_400_000, 951_782_400_000);
    assert_eq!(days_from_civil(1969, 12, 31), -1);
}

#[test]
fn quality_words() {
    let mut p = nav_pvt(&nav_pvt_payload(92)).unwrap();
    assert_eq!(quality(&p), 4);
    p.carr = 1;
    assert_eq!(quality(&p), 5);
    p.carr = 0;
    assert_eq!(quality(&p), 2);
    p.diff = false;
    assert_eq!(quality(&p), 1);
}

/// The ANY_ keys the screen (Dart) and the service's rules read of an RMC's state, which a
/// binary position must carry too. A list of keys, not of values: each pairs a plain key.
const ANY_TWINS: [&str; 4] = ["alt", "ellipsoidal_height", "geoidal_height", "pdop"];

// R19-B2: the NMEA path writes every GGA / GSA value as "<key>" and "ANY_<key>" (put_param);
// the screen reads ANY_alt (the Altitude tile), ANY_ellipsoidal_height, ANY_geoidal_height and
// ANY_pdop (Position section; the service's PDOP alarm), and a binary-only receiver showed "-"
// for all four although its NAV-PVT carried them.
#[test]
fn r19_b2_a_binary_position_carries_the_any_keys_the_screen_reads() {
    let mut c = PvtCtx::default();
    let s = pvt_state(
        &mut c,
        &nav_pvt(&nav_pvt_payload(92)).unwrap(),
        1,
        &HashMap::new(),
    );
    for k in ANY_TWINS {
        assert!(s.get(k).is_some(), "premise: the frame carries {k}");
        assert_eq!(
            s.get(&format!("ANY_{k}")),
            s.get(k),
            "ANY_{k} as the NMEA state has it"
        );
    }
    assert_eq!(
        s["ANY_alt"].as_f64().unwrap(),
        49.0,
        "mean sea level, as GGA's altitude"
    );
    assert_eq!(s["ANY_pdop"].as_f64().unwrap(), 1.3);
    // RaceBox too
    let s = pvt_state(
        &mut c,
        &racebox(&racebox_payload()).unwrap(),
        1,
        &HashMap::new(),
    );
    assert_eq!(s.get("ANY_alt"), s.get("alt"));
    assert!(s["ANY_alt"].as_f64().is_some());
}

// negative: what the frame does not give stays unknown, never 0
#[test]
fn r19_b2_no_any_key_for_a_value_the_frame_lacks() {
    let mut c = PvtCtx::default();
    let mut raw = nav_pvt_payload(92);
    raw[20] = 2; // a 2D fix has no height
    raw[76..78].copy_from_slice(&9999u16.to_le_bytes()); // pDOP 99.99: "none"
    let s = pvt_state(&mut c, &nav_pvt(&raw).unwrap(), 1, &HashMap::new());
    assert_eq!(s["status"], "Valid", "premise");
    for k in ANY_TWINS {
        assert!(s.get(k).is_none(), "premise: no {k}");
        assert!(s.get(&format!("ANY_{k}")).is_none(), "no ANY_{k} either");
    }
    raw[21] = 0; // no fix: no position, no height
    let s = pvt_state(&mut c, &nav_pvt(&raw).unwrap(), 1, &HashMap::new());
    assert_eq!(s["status"], "Invalid", "premise");
    assert!(s.get("ANY_alt").is_none());
}
