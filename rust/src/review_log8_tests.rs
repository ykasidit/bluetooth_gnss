// Review round "log 8" of the trace-log work (commit 0e92c67), Rust side: no finding.
// 0e92c67 changed no Rust code. The test PASSES on 0e92c67 and records the check the Java
// findings of this round (test_review_log8 l8_j1, l8_j5) rest on.
use crate::diag::{diag_session, diag_take};
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn ck(body: &str) -> String {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n")
}

// the receiver of test_review_log8 (epoch): a standing fix at 10 Hz, GGA then RMC
fn epoch(n: u32) -> (String, String) {
	let t = format!("10{:02}{:02}.{}0", n / 600 % 60, n / 10 % 60, n % 10);
	(
		format!("GNGGA,{t},4807.03800,N,01131.00000,E,1,12,0.80,545.4,M,46.9,M,,"),
		format!("GNRMC,{t},A,4807.03800,N,01131.00000,E,0.020,,230394,,,A,V"),
	)
}

// L8-J1 / L8-J5 from the parser's side: a link that comes up on a retry (the service resets
// the parser at each connect) and sends a standing fix. The first GGA and the first RMC of
// every link are taken - so the service's "position:" line and its NTRIP start are due in
// the link's first second, the time its reader thread is quiet - the RMC carries the state
// the service mocks from, and the diagnostics of 200 such links hold nmea_ok only: nothing
// on the parser's side tells the trace what became of the fix, and no text or position.
#[test]
fn l8_checked_the_first_epoch_of_a_retried_link_is_taken_and_the_parser_says_nothing_else() {
	let mut s = State::new();
	let mut raw_all = String::new();
	for link in 0..200u32 {
		s.reset();
		s.buffer.clear();
		diag_session(&mut s.diag);
		for k in 0..4u32 {
			let (gga, rmc) = epoch(link * 150 + k);
			let out = feed_and_parse(&mut s, ck(&gga).as_bytes(), ProtocolHint::AutoDetectStream);
			assert!(out.contains("\"name\":\"GGA\""), "link {link} epoch {k}: {out}");
			let out = feed_and_parse(&mut s, ck(&rmc).as_bytes(), ProtocolHint::AutoDetectStream);
			assert!(out.contains("\"name\":\"RMC\"") && out.contains("\"state\""), "link {link} epoch {k}: {out}");
		}
		let raw = diag_take(&mut s.diag);
		let v: serde_json::Value = serde_json::from_str(&raw).unwrap();
		assert!(v["events"].as_array().unwrap().is_empty(), "link {link}: {raw}");
		let counts = v["counts"].as_object().unwrap();
		// the per-id "got_" counts (R40-4) are not a kind of trouble
		assert_eq!(counts.keys().filter(|k| !k.starts_with("got_")).count(), 1, "link {link}: only nmea_ok: {raw}");
		assert_eq!(counts["nmea_ok"].as_u64(), Some(8), "link {link}: {raw}");
		raw_all.push_str(&raw);
	}
	assert!(!raw_all.contains("GNRMC") && !raw_all.contains("4807") && !raw_all.contains("01131"), "{raw_all}");
}
