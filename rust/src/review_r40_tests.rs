// Review round R40 (a receiver that sends fixes but no GSV): the alternatives to "no GSV at
// all" ruled out, and the satellites used in the fix from GSA as `used_prns`.
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;
use serde_json::Value;

fn ck(body: &str) -> String {
    let c = body.bytes().fold(0u8, |a, b| a ^ b);
    format!("${body}*{c:02X}\r\n")
}

fn feed_raw(s: &mut State, bytes: &[u8]) -> Vec<Value> {
    let out = feed_and_parse(s, bytes, ProtocolHint::AutoDetectStream);
    let v: Value = serde_json::from_str(&out).unwrap_or(Value::Null);
    let mut states = vec![];
    if let Value::Array(a) = v {
        for o in a {
            if let Some(st) = o.get("state") {
                states.push(st.clone());
            }
        }
    }
    states
}

/// The state objects of every RMC in the output.
fn feed(s: &mut State, body: &str) -> Vec<Value> {
    feed_raw(s, ck(body).as_bytes())
}

fn rmc(s: &mut State, time: &str) -> Value {
    let st = feed(s, &format!("GPRMC,{time},A,4807.0380,N,01131.0000,E,0.5,84.4,031226,,,A"));
    assert_eq!(st.len(), 1, "one state per RMC ({time})");
    st[0].clone()
}

/// (`sats` list length after the lines, the diag counts and events they left)
fn after(lines: &[&str]) -> (Option<usize>, String) {
    let mut s = State::new();
    rmc(&mut s, "100000.00");
    crate::diag::diag_take(&mut s.diag);
    for l in lines {
        feed(&mut s, l);
    }
    let st = rmc(&mut s, "100001.00");
    let n = st.get("sats").and_then(Value::as_array).map(Vec::len);
    (n, crate::diag::diag_take(&mut s.diag))
}

const PAGE: &str = "02,30,352,41,05,67,295,38,06,18,039,,09,03,049,37";

// R40-1: the last page was found by comparing the two fields as text, so a receiver that
// prints "2,02" never completed a cycle: no list, and no diag event either.
#[test]
fn r40_1_gsv_page_numbers_are_compared_as_numbers() {
    let p1 = format!("GPGSV,2,01,05,{PAGE}");
    let (n, d) = after(&[&p1, "GPGSV,2,02,05,12,44,295,46"]);
    assert_eq!(n, Some(5), "a cycle whose page numbers have leading zeros completes: {d}");
    let p1 = format!("GPGSV,02,1,05,{PAGE}");
    let (n, _) = after(&[&p1, "GPGSV,02,2,05,12,44,295,46"]);
    assert_eq!(n, Some(5));
    // negative: a first page alone is still no cycle, garbage page fields are refused
    let p1 = format!("GPGSV,2,01,05,{PAGE}");
    assert_eq!(after(&[&p1]).0, None);
    let bad = format!("GPGSV,x,x,04,{PAGE}");
    let (n, d) = after(&[&bad]);
    assert_eq!(n, None);
    assert!(d.contains("nmea_gsv_page"), "{d}");
}

// The alternatives to "the receiver sends no GSV": every GSV form that gives no list leaves a
// count or an event in the trace (the trace of a receiver with fixes and no list had none),
// and the other forms give a list.
#[test]
fn r40_gsv_forms_give_a_list_or_leave_a_trace() {
    let gives: [(&str, String, usize); 8] = [
        ("leading zeros", format!("GPGSV,01,01,04,{PAGE}"), 4),
        ("NMEA 4.10 signal id", format!("GPGSV,1,1,04,{PAGE},1"), 4),
        ("signal id and an empty field after it", "GPGSV,1,1,01,02,30,352,41,1,".to_string(), 1),
        ("Galileo", "GAGSV,1,1,01,02,30,352,41,7".to_string(), 1),
        ("BeiDou GB", "GBGSV,1,1,01,02,30,352,41,1".to_string(), 1),
        ("BeiDou BD", "BDGSV,1,1,01,02,30,352,41".to_string(), 1),
        ("NavIC", "GIGSV,1,1,01,02,30,352,41".to_string(), 1),
        ("no elevation or azimuth", "GPGSV,1,1,04,02,,,41,05,,,,,,,,,,,".to_string(), 2),
    ];
    for (name, line, want) in &gives {
        let (n, d) = after(&[line]);
        assert_eq!(n, Some(*want), "{name}: {d}");
    }
    let traced: [(&str, Vec<String>, &str); 5] = [
        ("none in view", vec!["GPGSV,1,1,00".to_string()], "gsv_no_sats"),
        ("blanks in the page fields", vec![format!("GPGSV, 1, 1, 04,{PAGE}")], "first nmea_gsv_page on GSV"),
        ("GN talker (nmea 0.7 refuses it)", vec![format!("GNGSV,1,1,04,{PAGE}")], "first nmea_unsupported on GSV"),
        ("GQ talker (nmea 0.7 refuses it)", vec!["GQGSV,1,1,01,02,30,352,41".to_string()], "first nmea_unsupported on GSV"),
        ("an empty last page", vec![format!("GPGSV,2,1,04,{PAGE}"), "GPGSV,2,2,04".to_string()], "first nmea_unparsed on GSV"),
    ];
    for (name, lines, want) in &traced {
        let l: Vec<&str> = lines.iter().map(String::as_str).collect();
        let (n, d) = after(&l);
        assert_eq!(n, None, "{name}");
        assert!(d.contains(want), "{name} leaves {want} for the trace: {d}");
    }
}

fn gga(s: &mut State, time: &str) {
    feed(s, &format!("GPGGA,{time},4807.0380,N,01131.0000,E,1,08,0.9,545.4,M,46.9,M,,"));
}

fn used(st: &Value) -> Option<&serde_json::Map<String, Value>> {
    st.get("used_prns").and_then(Value::as_object)
}

// R40-3: a receiver that sends GGA + RMC + GSA and no GSV still names the satellites of its fix.
#[test]
fn r40_3_used_prns_from_gsa_without_gsv() {
    let mut s = State::new();
    for i in 0..5 {
        let t = format!("1000{i:02}.00");
        gga(&mut s, &t);
        feed(&mut s, "GPGSA,A,3,12,05,02,25,29,,,,,,,,1.8,0.9,1.5");
        let st = rmc(&mut s, &t);
        assert!(st.get("sats").is_none(), "no GSV, no list");
        let u = used(&st).expect("used_prns with a GSA in the epoch");
        assert_eq!(u.get("GP"), Some(&serde_json::json!([2, 5, 12, 25, 29])), "ascending");
        assert_eq!(u.len(), 1, "only systems a GSA named: {u:?}");
        assert_eq!(st["used_prns_v"], 1);
        assert_eq!(st["GP_n_sats_used"], 5);
    }
}

#[test]
fn r40_3_used_prns_per_system_and_only_numbers() {
    let mut s = State::new();
    rmc(&mut s, "100000.00");
    feed(&mut s, "GNGSA,A,3,02,05,,,,,,,,,,,1.8,0.9,1.5,1");
    feed(&mut s, "GNGSA,A,3,66,67,,,,,,,,,,,1.8,0.9,1.5,2");
    feed(&mut s, "GNGSA,A,3,,,,,,,,,,,,,1.8,0.9,1.5,3");
    let st = rmc(&mut s, "100001.00");
    let u = used(&st).unwrap();
    assert_eq!(u.get("GP"), Some(&serde_json::json!([2, 5])));
    assert_eq!(u.get("GL"), Some(&serde_json::json!([66, 67])));
    assert!(u.get("GA").is_none(), "a system with no satellite in the fix is left out");
    for v in u.values() {
        assert!(v.as_array().unwrap().iter().all(Value::is_u64));
    }
}

#[test]
fn r40_3_used_prns_age_out_when_gsa_stops() {
    let mut s = State::new();
    rmc(&mut s, "100000.00");
    feed(&mut s, "GPGSA,A,3,12,05,02,,,,,,,,,,1.8,0.9,1.5");
    // 10 Hz RMC beside the one GSA: kept for 5 s of the receiver's own time, then gone
    for i in 1..=80 {
        let t = format!("1000{:02}.{}0", i / 10, i % 10);
        let st = rmc(&mut s, &t);
        if i <= 50 {
            assert!(used(&st).is_some(), "still counts at {t}");
        } else {
            assert!(used(&st).is_none(), "aged out at {t}: {:?}", st.get("used_prns"));
            assert!(st.get("used_prns_v").is_none());
        }
    }
    // an RMC without a time: only "this or the previous epoch" counts
    let mut s = State::new();
    feed(&mut s, "GPGSA,A,3,12,05,02,,,,,,,,,,1.8,0.9,1.5");
    let no_time = "GPRMC,,A,4807.0380,N,01131.0000,E,0.5,84.4,031226,,,A";
    assert!(used(&feed(&mut s, no_time)[0]).is_some(), "the GSA's own epoch");
    feed(&mut s, "GPGSA,A,3,12,05,02,,,,,,,,,,1.8,0.9,1.5");
    assert!(used(&feed(&mut s, no_time)[0]).is_some(), "a GSA that followed the RMC: the next one");
    assert!(used(&feed(&mut s, no_time)[0]).is_none());
    // a GSA that names none ends the list at once
    let mut s = State::new();
    feed(&mut s, "GPGSA,A,3,12,05,02,,,,,,,,,,1.8,0.9,1.5");
    assert!(used(&rmc(&mut s, "100000.00")).is_some());
    feed(&mut s, "GPGSA,A,1,,,,,,,,,,,,,,,");
    assert!(used(&rmc(&mut s, "100001.00")).is_none());
}

#[test]
fn r40_3_used_prns_are_capped_and_garbage_is_harmless() {
    let mut s = State::new();
    rmc(&mut s, "100000.00");
    // 20 GSA of one system in a row (one list, R23-B1), 12 new satellites each
    for k in 0..20u32 {
        let ids: Vec<String> = (0..12).map(|i| format!("{:03}", 1 + k * 12 + i)).collect();
        feed(&mut s, &format!("GAGSA,A,3,{},1.8,0.9,1.5", ids.join(",")));
    }
    let st = rmc(&mut s, "100001.00");
    let u = used(&st).unwrap();
    assert_eq!(u.len(), 1);
    assert_eq!(u["GA"].as_array().unwrap().len(), 64, "GSA_USED_MAX");
    // refused or damaged GSA change nothing and never panic
    for bad in ["GPGSA,A,3,xx,05,,,,,,,,,,,1.8,0.9,1.5", "GPGSA", "GPGSA,A,3", "GPGSA,A,3,1,2,3,4,5,6,7,8,9,10,11,12,13,14,15,16,17,18,19,20,1.8,0.9,1.5"] {
        feed(&mut s, bad);
    }
    assert!(rmc(&mut s, "100002.00").get("used_prns").is_some());
    let mut s = State::new();
    for bad in ["GPGSA,A,3,xx,05,,,,,,,,,,,1.8,0.9,1.5", "GPGSA"] {
        feed(&mut s, bad);
    }
    assert!(rmc(&mut s, "100000.00").get("used_prns").is_none(), "nothing from a refused GSA");
}

// a receiver with GSV carries both: the list flags the same satellites as used
#[test]
fn r40_3_used_prns_agree_with_the_sats_list() {
    let mut s = State::new();
    feed(&mut s, "GPGSA,A,3,02,05,12,,,,,,,,,,1.8,0.9,1.5");
    feed(&mut s, &format!("GPGSV,2,1,05,{PAGE}"));
    feed(&mut s, "GPGSV,2,2,05,12,44,295,46");
    let st = rmc(&mut s, "100000.00");
    let listed: Vec<u64> = st["sats"].as_array().unwrap().iter().filter(|x| x["used"] == true).map(|x| x["prn"].as_u64().unwrap()).collect();
    assert_eq!(serde_json::json!(listed), used(&st).unwrap()["GP"]);
}

// R40-4: the trace's parser counts name the sentences taken, by id. The trace of a receiver
// with fixes and no satellite list said "nmea_ok=99" and could not tell whether a GSV came.
#[test]
fn r40_4_the_counts_say_which_sentences_the_receiver_sends() {
    let mut s = State::new();
    for i in 0..5 {
        let t = format!("1000{i:02}.00");
        gga(&mut s, &t);
        feed(&mut s, "GPGSA,A,3,12,05,02,25,29,,,,,,,,1.8,0.9,1.5");
        rmc(&mut s, &t);
    }
    feed(&mut s, "PXYZQ,1,2,3");
    feed(&mut s, "GPXYZ,1,2,3");
    let d: Value = serde_json::from_str(&crate::diag::diag_take(&mut s.diag)).unwrap();
    let c = &d["counts"];
    assert_eq!(c["got_GGA"], 5, "{c}");
    assert_eq!(c["got_RMC"], 5);
    assert_eq!(c["got_GSA"], 5);
    assert!(c.get("got_GSV").is_none(), "no GSV came: {c}");
    assert_eq!(c["nmea_ok"], 15);
    // only ids of the fixed table become keys (a damaged id cannot add keys), never sentence text
    for k in c.as_object().unwrap().keys() {
        assert!(!k.contains("XYZ") && !k.contains("XYZQ"), "{k}");
    }
    feed(&mut s, &format!("GPGSV,1,1,04,{PAGE}"));
    let d: Value = serde_json::from_str(&crate::diag::diag_take(&mut s.diag)).unwrap();
    assert_eq!(d["counts"]["got_GSV"], 1);
    // a refused sentence is not "got"
    feed(&mut s, &format!("GPGSV, 1, 1, 04,{PAGE}"));
    let d: Value = serde_json::from_str(&crate::diag::diag_take(&mut s.diag)).unwrap();
    assert!(d["counts"].get("got_GSV").is_none());
    assert_eq!(crate::diag::got_kind("other"), None);
    assert_eq!(crate::diag::got_kind(""), None);
}

/// Method (not run by default): `R40_GPSD_DIR=<dir of gpsd test/daemon/*.log> cargo test
/// --release r40_gpsd_logs -- --nocapture` feeds each log and prints the ones that hold GSV
/// sentences but never gave a `sats` list.
#[test]
fn r40_gpsd_logs() {
    let Ok(dir) = std::env::var("R40_GPSD_DIR") else { return };
    let mut names: Vec<_> = std::fs::read_dir(dir).unwrap().flatten().map(|e| e.path()).collect();
    names.sort();
    for p in names {
        let Ok(bytes) = std::fs::read(&p) else { continue };
        let gsv = bytes.windows(4).filter(|w| w[0].is_ascii_uppercase() && &w[1..] == b"GSV").count();
        let rmcs = bytes.windows(3).filter(|w| *w == b"RMC").count();
        if gsv == 0 {
            continue;
        }
        let mut s = State::new();
        let (mut lists, mut states, mut used) = (0, 0, 0);
        for chunk in bytes.chunks(512) {
            for st in feed_raw(&mut s, chunk) {
                states += 1;
                if st.get("sats").is_some() {
                    lists += 1;
                }
                if st.get("used_prns").is_some() {
                    used += 1;
                }
            }
        }
        let d = crate::diag::diag_take(&mut s.diag);
        let mark = if lists == 0 && states > 0 { "NO LIST" } else { "" };
        eprintln!("R40 gpsd {:?}: gsv {gsv} rmc {rmcs} states {states} lists {lists} used {used} {mark} {}", p.file_name().unwrap(), if lists == 0 { d } else { String::new() });
    }
}
