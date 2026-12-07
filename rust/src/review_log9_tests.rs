// Review round "log 9" of the trace-log work (commit f5dbaca), Rust side: no finding.
// f5dbaca changed no Rust code. The test PASSES on f5dbaca and records the parser's part in
// the scenario the Java findings of this round are about (test_review_log9 l9_j2, l9_j3: a
// receiver whose data keep stopping while the link stays up).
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

// One link, 300 stops: each stop cuts an RMC in the middle and the data come back with a
// whole epoch (the cut sentence and the next "$" arrive as one damaged line). The parser
// has no clock and no part in the stall watch; what it adds to the trace for such a
// session is bounded whatever the number of stops: counts, and at most one event per kind
// and sentence id (not one per stop), with no sentence body and no position. Every whole
// epoch after a stop is taken at once: the "data again" the watch loop sees is real data.
#[test]
fn l9_checked_three_hundred_stops_inside_a_sentence_add_counts_and_a_bounded_number_of_events() {
	let mut s = State::new();
	s.reset();
	diag_session(&mut s.diag);
	let mut events = 0usize;
	let mut raw_all = String::new();
	for stop in 0..300u32 {
		for k in 0..5u32 {
			let (gga, rmc) = epoch(stop * 100 + k);
			let out = feed_and_parse(&mut s, ck(&gga).as_bytes(), ProtocolHint::AutoDetectStream);
			assert!(out.contains("\"name\":\"GGA\""), "stop {stop} epoch {k}: {out}");
			let out = feed_and_parse(&mut s, ck(&rmc).as_bytes(), ProtocolHint::AutoDetectStream);
			assert!(out.contains("\"name\":\"RMC\""), "stop {stop} epoch {k}: {out}");
		}
		// the data stop inside an RMC
		let (_, rmc) = epoch(stop * 100 + 5);
		let cut = ck(&rmc);
		let out = feed_and_parse(&mut s, &cut.as_bytes()[..30], ProtocolHint::AutoDetectStream);
		assert!(!out.contains("\"name\""), "stop {stop}: half a sentence is not a sentence: {out}");
		// the watch loop asks every 10 s
		let raw = diag_take(&mut s.diag);
		let v: serde_json::Value = serde_json::from_str(&raw).unwrap();
		events += v["events"].as_array().unwrap().len();
		raw_all.push_str(&raw);
	}
	let raw = diag_take(&mut s.diag);
	raw_all.push_str(&raw);
	assert!(events <= 8, "one event per kind and sentence id for the session, not per stop: {events}");
	assert!(!raw_all.contains("GNRMC,") && !raw_all.contains("4807") && !raw_all.contains("01131"), "{raw_all}");
}
