// Review round "log 5" of the trace-log work (commit a73d317), Rust side: no finding.
// Checked here and found right (this test PASSES on a73d317; it records the check that the
// Java and Dart flap findings of this round rest on): a receiver at the edge of a fix sends
// RMC status A, V, A, V every few seconds for a long time. Every sentence must come out as
// an RMC (valid ones never refused by the shape lock or the value checks after a void
// stretch - else the service would see more "no fix" than the receiver sent), counted as
// nmea_ok / rmc_void, and the diagnostics must stay at most one event per kind however
// long the flapping lasts, with no sentence text or position in them.
use crate::diag::diag_take;
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn ck(body: &str) -> String {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n")
}

#[test]
fn l5_checked_a_fix_that_comes_and_goes_is_parsed_and_counted_not_reported_per_flip() {
	let mut s = State::new();
	let secs = 3600u32;
	let mut valid = 0u64;
	let mut void = 0u64;
	let mut events = 0usize;
	let mut raw_all = String::new();
	let mut counts = std::collections::BTreeMap::<String, u64>::new();
	for i in 0..secs {
		let t = format!("{:02}{:02}{:02}.00", 10 + i / 3600, i / 60 % 60, i % 60);
		let ok = i / 3 % 2 == 0;
		let body = if ok {
			format!("GNRMC,{t},A,4807.03800,N,01131.00000,E,0.022,084.4,230394,,,A,V")
		} else {
			format!("GNRMC,{t},V,,,,,,,230394,,,N,V")
		};
		let out = feed_and_parse(&mut s, ck(&body).as_bytes(), ProtocolHint::AutoDetectStream);
		assert!(out.contains("\"name\":\"RMC\""), "second {i}: {body} -> {out}");
		if ok {
			valid += 1;
		} else {
			void += 1;
		}
		if i % 10 == 9 {
			// the service's watch loop takes the diagnostics every 10 s (counts since the last take)
			let raw = diag_take(&mut s.diag);
			let v: serde_json::Value = serde_json::from_str(&raw).unwrap();
			events += v["events"].as_array().unwrap().len();
			for (k, n) in v["counts"].as_object().unwrap() {
				*counts.entry(k.clone()).or_default() += n.as_u64().unwrap();
			}
			raw_all.push_str(&raw);
		}
	}
	assert_eq!(counts.get("nmea_ok"), Some(&(valid + void)), "{counts:?}");
	assert_eq!(counts.get("rmc_void"), Some(&void), "{counts:?}");
	// the per-id "got_" counts (R40-4) are not a kind of trouble
	assert_eq!(counts.keys().filter(|k| !k.starts_with("got_")).count(), 2, "only these two kinds: {counts:?}");
	assert_eq!(events, 0, "diagnostic events in an hour of a fix that comes and goes");
	assert!(!raw_all.contains("GNRMC") && !raw_all.contains("4807") && !raw_all.contains("01131"), "{raw_all}");
}
