// Review round R13, reviewer C (Rust): the binary position context over a week of running.
// R13-C4: PvtCtx compared its remembered frames by GPS time of week only. The time of week
// repeats every 604800 s, so a frame of a message the receiver stopped sending (HNR-PVT switched
// off, NAV-DOP / NAV-SAT no longer sent) counted as "near" again exactly one week later:
// NAV-PVT positions were withheld as "context only" for 4 s, and week-old DOP values and a
// week-old sky were attached to a fix.
use crate::pvt_fix::{augment, PvtCtx, AUX_MAX_AGE_MS, CTX_MAX_AGE_MS};
use serde_json::{Map, Value};
use std::collections::HashMap;

const WEEK_MS: u64 = 604_800_000;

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

fn date(p: &mut [u8]) {
    p[4..6].copy_from_slice(&2025u16.to_le_bytes());
    p[6] = 3;
    p[7] = 15;
    p[8] = 12;
    p[9] = 30;
    p[10] = 45;
    p[11] = 0x07;
}

fn hnr(itow: u32, fix_ok: bool) -> Vec<u8> {
    let mut p = vec![0u8; 72];
    p[0..4].copy_from_slice(&itow.to_le_bytes());
    date(&mut p);
    p[16] = 3;
    p[17] = u8::from(fix_ok);
    p[20..24].copy_from_slice(&1_015_000_000i32.to_le_bytes());
    p[24..28].copy_from_slice(&137_500_000i32.to_le_bytes());
    p[52..56].copy_from_slice(&800u32.to_le_bytes());
    frame(0x28, 0x00, &p)
}

fn nav(itow: u32, fix_ok: bool) -> Vec<u8> {
    let mut p = vec![0u8; 92];
    p[0..4].copy_from_slice(&itow.to_le_bytes());
    date(&mut p);
    p[20] = 3;
    p[21] = u8::from(fix_ok);
    p[23] = 17;
    p[24..28].copy_from_slice(&1_015_000_100i32.to_le_bytes());
    p[28..32].copy_from_slice(&137_500_100i32.to_le_bytes());
    p[40..44].copy_from_slice(&900u32.to_le_bytes());
    p[76..78].copy_from_slice(&140u16.to_le_bytes());
    frame(0x01, 0x07, &p)
}

fn dop(itow: u32) -> Vec<u8> {
    let mut p = vec![0u8; 18];
    p[0..4].copy_from_slice(&itow.to_le_bytes());
    p[10..12].copy_from_slice(&110u16.to_le_bytes()); // vDOP 1.10
    p[12..14].copy_from_slice(&70u16.to_le_bytes()); // hDOP 0.70
    frame(0x01, 0x04, &p)
}

fn sat(itow: u32) -> Vec<u8> {
    let mut p = vec![0u8; 8 + 12];
    p[0..4].copy_from_slice(&itow.to_le_bytes());
    p[4] = 1; // version
    p[5] = 1; // numSvs
    p[8] = 0; // GPS
    p[9] = 7; // svId
    p[10] = 40; // cno
    p[11] = 45; // elev
    p[12..14].copy_from_slice(&120i16.to_le_bytes());
    p[16..20].copy_from_slice(&0x08u32.to_le_bytes());
    frame(0x01, 0x35, &p)
}

fn run(c: &mut PvtCtx, f: &[u8], now_ms: u64) -> Map<String, Value> {
    let mut out = Map::new();
    augment(c, f, now_ms, &HashMap::new(), &mut out);
    out
}

fn state(o: &Map<String, Value>) -> Option<&Map<String, Value>> {
    o.get("pvt_state").and_then(|s| s.as_object())
}

const T0: u64 = 1_765_000_000_000;

#[test]
fn c4_a_week_old_hnr_pvt_does_not_withhold_nav_pvt() {
    let mut c = PvtCtx::default();
    // HNR-PVT and NAV-PVT together: HNR is the position, NAV-PVT is context
    assert!(state(&run(&mut c, &hnr(100_000, true), T0)).is_some());
    let o = run(&mut c, &nav(100_000, true), T0 + 5);
    assert_eq!(o["pvt_context_only"], "HNR-PVT", "premise: the rate rule");
    // the receiver stops sending HNR-PVT (reconfigured); NAV-PVT is the position from 2 s on
    let o = run(&mut c, &nav(103_000, true), T0 + 3000);
    assert!(state(&o).is_some());
    // one week later the time of week is the same again: still the position
    for d in [0u32, 500, 1900, 2000] {
        let o = run(&mut c, &nav(100_000 + d, true), T0 + WEEK_MS + d as u64);
        assert!(
            o.get("pvt_context_only").is_none(),
            "a NAV-PVT one week after the last HNR-PVT (+{d} ms) is not context only"
        );
        let s = state(&o).expect("it is the position");
        assert_eq!(s["status"], "Valid");
        assert_eq!(s["pvt_source"], "NAV-PVT");
    }
}

#[test]
fn c4_week_old_dop_and_sky_are_not_this_fix_s() {
    let mut c = PvtCtx::default();
    run(&mut c, &dop(200_000), T0);
    run(&mut c, &sat(200_000), T0);
    let o = run(&mut c, &nav(200_000, true), T0 + 10);
    let s = state(&o).unwrap();
    assert_eq!(
        s["hdop"].as_f64().unwrap(),
        0.7,
        "premise: this epoch's DOP"
    );
    assert_eq!(s["GP_n_sats_in_view"], 1, "premise: this epoch's sky");
    // NAV-DOP / NAV-SAT are switched off; a week later their time of week comes round
    let o = run(&mut c, &nav(200_500, true), T0 + WEEK_MS + 500);
    let s = state(&o).unwrap();
    assert!(s.get("hdop").is_none(), "week-old HDOP");
    assert!(s.get("vdop").is_none(), "week-old VDOP");
    assert!(s.get("GP_n_sats_in_view").is_none(), "week-old sky");
    assert!(s.get("sats").is_none());
    assert_eq!(s["status"], "Valid", "the fix itself is sent");
}

#[test]
fn c4_a_week_old_nav_pvt_does_not_withhold_or_dress_an_hnr_pvt() {
    let mut c = PvtCtx::default();
    assert!(state(&run(&mut c, &nav(300_000, true), T0)).is_some());
    // a week later only HNR-PVT arrives, without a fix: it is told (Invalid), not hidden behind
    // a NAV-PVT of last week, and it does not take last week's satellite count
    let o = run(&mut c, &hnr(300_100, false), T0 + WEEK_MS + 100);
    assert!(o.get("pvt_context_only").is_none());
    let s = state(&o).expect("the HNR-PVT's own state");
    assert_eq!(s["status"], "Invalid");
    assert!(s.get("n_sats_used").is_none());
    let o = run(&mut c, &hnr(300_200, true), T0 + WEEK_MS + 200);
    let s = state(&o).unwrap();
    assert!(s.get("n_sats_used").is_none(), "last week's count");
    assert!(s.get("pdop").is_none(), "last week's PDOP");
}

// the rules that must not change: the same epoch, the week wrap, and slow delivery
#[test]
fn c4_fresh_context_still_counts() {
    let mut c = PvtCtx::default();
    // across the week end, arriving 400 ms apart
    run(&mut c, &dop(604_799_800), T0);
    let o = run(&mut c, &nav(200, true), T0 + 400);
    assert_eq!(state(&o).unwrap()["hdop"].as_f64().unwrap(), 0.7);
    // HNR across the week end keeps NAV-PVT as context
    run(&mut c, &hnr(604_799_900, true), T0 + 500);
    let o = run(&mut c, &nav(300, true), T0 + 900);
    assert_eq!(o["pvt_context_only"], "HNR-PVT");
    // a batch delivered late (minutes) but of one epoch is still that epoch's
    let mut c = PvtCtx::default();
    run(&mut c, &dop(50_000), T0);
    let o = run(&mut c, &nav(50_000, true), T0 + 10 * 60_000);
    assert!(state(&o).unwrap().get("hdop").is_some());
    // the clock stepping back (a time correction) does not make this epoch stale
    let mut c = PvtCtx::default();
    run(&mut c, &dop(60_000), T0);
    let o = run(&mut c, &nav(60_000, true), T0 - 30_000);
    assert!(state(&o).unwrap().get("hdop").is_some());
    assert!(CTX_MAX_AGE_MS > AUX_MAX_AGE_MS as u64 * 100 && CTX_MAX_AGE_MS < WEEK_MS / 100);
}

// a receiver that sends RMC and NAV-PVT turn by turn, through the JNI path's guard: every
// NAV-PVT still gives its state (Java's pvt_rules decides which is used), the RMC between them
// is parsed, and nothing panics while the time of week wraps several times
#[test]
fn c4_nav_pvt_and_rmc_alternating_while_the_week_wraps() {
    use crate::parser::feed_and_parse;
    use crate::protocol::ProtocolHint;
    use crate::{feed_guarded, State};
    let mut st = State::new();
    let rmc = b"$GPRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W*6A\r\n";
    let (mut pvts, mut rmcs) = (0u32, 0u32);
    for i in 0..20_000u64 {
        let itow = ((i * 97_000) % WEEK_MS) as u32; // 97 s a step: the week wraps three times
        let mut bytes = nav(itow, true);
        bytes.extend_from_slice(rmc);
        let out = feed_guarded(
            &mut st,
            &bytes,
            ProtocolHint::AutoDetectStream,
            feed_and_parse,
        );
        let v: Value = serde_json::from_str(&out).expect("JSON out");
        for o in v.as_array().into_iter().flatten() {
            if !o["pvt_state"].is_null() {
                pvts += 1;
                assert_eq!(o["pvt_state"]["status"], "Valid");
            }
            if o["type"] == "nmea" {
                rmcs += 1;
            }
        }
    }
    assert_eq!(pvts, 20_000, "every NAV-PVT gives a state");
    assert_eq!(rmcs, 20_000, "every RMC between them is parsed");
    assert_eq!(st.diag.counts.get("panic").copied().unwrap_or(0), 0);
}
