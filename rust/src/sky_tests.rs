// Satellites in view and per-system positions for the UI (Dec 2026 instrument view).
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;
use serde_json::Value;

fn ck(body: &str) -> String {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n")
}

/// The state objects of every RMC in the output.
fn feed(s: &mut State, body: &str) -> Vec<Value> {
	let out = feed_and_parse(s, ck(body).as_bytes(), ProtocolHint::AutoDetectStream);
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

fn rmc(s: &mut State, talker: &str, i: usize, lat: &str) -> Value {
	let st = feed(s, &format!("{talker}RMC,1000{i:02}.00,A,{lat},N,01131.0000,E,0.5,84.4,031226,,,A"));
	assert_eq!(st.len(), 1, "one state per RMC");
	st[0].clone()
}

fn gsv_gps(s: &mut State) {
	feed(s, "GPGSV,2,1,05,02,30,352,41,05,67,295,38,06,18,039,,09,03,049,37");
	feed(s, "GPGSV,2,2,05,12,44,295,46");
}

#[test]
fn sats_sent_once_per_completed_gsv_cycle() {
	let mut s = State::new();
	feed(&mut s, "GPGSA,A,3,02,05,12,,,,,,,,,,1.8,0.9,1.5");
	gsv_gps(&mut s);
	let st = rmc(&mut s, "GP", 0, "4807.0380");
	let sats = st["sats"].as_array().expect("sats after a full GSV cycle");
	assert_eq!(sats.len(), 5);
	let s2 = sats.iter().find(|x| x["prn"] == 2).unwrap();
	assert_eq!(s2["sys"], "GP");
	assert_eq!(s2["el"], 30.0);
	assert_eq!(s2["az"], 352.0);
	assert_eq!(s2["cn0"], 41.0);
	assert_eq!(s2["used"], true);
	let s6 = sats.iter().find(|x| x["prn"] == 6).unwrap();
	assert!(s6.get("cn0").is_none(), "an empty C/N0 field stays absent, never 0: {s6}");
	assert_eq!(s6["used"], false);
	// the next RMC without a new GSV cycle carries no list (not 10 Hz)
	let st = rmc(&mut s, "GP", 1, "4807.0380");
	assert!(st.get("sats").is_none());
	// a first page alone is not a completed cycle
	feed(&mut s, "GPGSV,2,1,05,02,31,352,40,05,67,295,38,06,18,039,,09,03,049,37");
	assert!(rmc(&mut s, "GP", 2, "4807.0380").get("sats").is_none());
	feed(&mut s, "GPGSV,2,2,05,12,44,295,46");
	assert!(rmc(&mut s, "GP", 3, "4807.0380").get("sats").is_some());
}

#[test]
fn used_flags_follow_each_systems_own_gsa() {
	let mut s = State::new();
	// NMEA 4.10: GN GSA with system id 1 (GPS) and 2 (GLONASS)
	feed(&mut s, "GNGSA,A,3,02,05,,,,,,,,,,,1.8,0.9,1.5,1");
	feed(&mut s, "GNGSA,A,3,66,,,,,,,,,,,,1.8,0.9,1.5,2");
	gsv_gps(&mut s);
	feed(&mut s, "GLGSV,1,1,02,66,14,029,43,67,66,046,39");
	let st = rmc(&mut s, "GN", 0, "4807.0380");
	let sats = st["sats"].as_array().unwrap();
	let used: Vec<String> = sats.iter().filter(|x| x["used"] == true).map(|x| format!("{}{}", x["sys"].as_str().unwrap(), x["prn"])).collect();
	let mut used = used;
	used.sort();
	assert_eq!(used, ["GL66", "GP2", "GP5"]);
	assert_eq!(used.len(), 3, "{used:?}");
	assert!(!used.contains(&"GL67".to_string()));
}

#[test]
fn positions_by_system_only_valid_and_recent() {
	let mut s = State::new();
	let st = rmc(&mut s, "GN", 0, "4807.0380");
	assert_eq!(st["pos_by_sys"]["GN"][0].as_f64().unwrap().round(), 48.0);
	// a receiver that also prints a GPS-only position
	feed(&mut s, "GPGGA,100001.00,4807.0500,N,01131.0000,E,1,08,0.9,545.4,M,46.9,M,,");
	let st = rmc(&mut s, "GN", 1, "4807.0380");
	assert!(st["pos_by_sys"]["GP"].is_array(), "{st}");
	// void sentences add nothing
	feed(&mut s, "GLGGA,100002.00,4807.0600,N,01131.0000,E,0,00,99.9,,M,,M,,");
	feed(&mut s, "GARMC,100002.00,V,4807.0600,N,01131.0000,E,,,031226,,,N");
	let st = rmc(&mut s, "GN", 2, "4807.0380");
	let m = st["pos_by_sys"].as_object().unwrap();
	assert!(!m.contains_key("GL") && !m.contains_key("GA"), "{m:?}");
	// GP not seen for over 5 s of the receiver's time (R22-B2): dropped, not shown as a stale dot
	let st = rmc(&mut s, "GN", 7, "4807.0380");
	assert!(!st["pos_by_sys"].as_object().unwrap().contains_key("GP"));
}

#[test]
fn garbage_gsv_never_panics_or_lists_junk() {
	let mut s = State::new();
	feed(&mut s, "GPGSV,2,2,05,xx,yy,zz,ww");
	feed(&mut s, "GPGSV,9,9,05");
	feed(&mut s, "GPGSV,1,1,01,02,999,999,999");
	let st = rmc(&mut s, "GP", 0, "4807.0380");
	if let Some(a) = st.get("sats").and_then(|v| v.as_array()) {
		for x in a {
			assert!(x["prn"].is_u64(), "{x}");
		}
	}
	// reset clears the sky
	s = State::new();
	assert!(rmc(&mut s, "GP", 1, "4807.0380").get("sats").is_none());
}
