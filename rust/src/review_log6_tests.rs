// Review round "log 6" of the trace-log work (commit 91b66e5), Rust side: no finding.
// Checked here and found right (this test PASSES on 91b66e5; it records the check that the
// Java finding L6-J4 of this round rests on): a healthy receiver set to one fix every 10 s
// (the watch loop calls each of its fixes a stall, test_review_log6 l6_j4) is nothing the
// parser objects to. Over an hour of a moving vehicle (the altitude, speed and course change
// a lot between two fixes that far apart) every RMC and GGA must come out as its sentence,
// counted as nmea_ok only, with no first-failure event, no blanked field and no sentence
// text or position in the diagnostics - so the "link:" lines are the trace's only word on
// such a receiver, and they are about a rhythm, not about damage.
use crate::diag::diag_take;
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn ck(body: &str) -> String {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n")
}

#[test]
fn l6_checked_a_receiver_with_a_10_s_fix_interval_parses_clean_with_no_diag_events() {
	let mut s = State::new();
	let fixes = 360u32;
	let mut events = Vec::<String>::new();
	let mut raw_all = String::new();
	let mut counts = std::collections::BTreeMap::<String, u64>::new();
	for i in 0..fixes {
		let sec = i * 10;
		let t = format!("{:02}{:02}{:02}.00", 10 + sec / 3600, sec / 60 % 60, sec % 60);
		// a drive in the hills: values far apart from one fix to the next
		let lat_min = 7.038 + f64::from(i) * 0.09;
		let lon_min = 31.0 + f64::from(i) * 0.05;
		let alt = 500.0 + 300.0 * (f64::from(i) * 0.7).sin();
		let kn = 40.0 + 35.0 * (f64::from(i) * 1.3).sin();
		let course = (f64::from(i) * 67.0) % 360.0;
		let rmc = format!("GNRMC,{t},A,48{lat_min:08.5},N,011{lon_min:08.5},E,{kn:.3},{course:.1},230394,,,A,V");
		let gga = format!("GNGGA,{t},48{lat_min:08.5},N,011{lon_min:08.5},E,1,12,0.80,{alt:.1},M,46.9,M,,");
		for (name, body) in [("RMC", rmc), ("GGA", gga)] {
			let out = feed_and_parse(&mut s, ck(&body).as_bytes(), ProtocolHint::AutoDetectStream);
			assert!(out.contains(&format!("\"name\":\"{name}\"")), "fix {i}: {body} -> {out}");
		}
		// the service's watch loop takes the diagnostics every 10 s (counts since the last take)
		let raw = diag_take(&mut s.diag);
		let v: serde_json::Value = serde_json::from_str(&raw).unwrap();
		for e in v["events"].as_array().unwrap() {
			events.push(e.to_string());
		}
		for (k, n) in v["counts"].as_object().unwrap() {
			*counts.entry(k.clone()).or_default() += n.as_u64().unwrap();
		}
		raw_all.push_str(&raw);
	}
	assert_eq!(counts.get("nmea_ok"), Some(&u64::from(2 * fixes)), "{counts:?}");
	// the per-id "got_" counts (R40-4) are not a kind of trouble
	assert_eq!(counts.keys().filter(|k| !k.starts_with("got_")).count(), 1, "only nmea_ok: {counts:?}");
	assert!(events.is_empty(), "diagnostic events for a healthy slow receiver: {events:?}");
	assert!(!raw_all.contains("GNRMC") && !raw_all.contains("GNGGA") && !raw_all.contains("011"), "{raw_all}");
}
