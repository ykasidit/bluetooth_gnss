// Review round "log 10" of the trace-log work (commit 1c46d6f), Rust side: no finding.
// 1c46d6f changed no Rust code. The test PASSES on 1c46d6f and records what was checked of
// the parser's diagnostics for the scenario the Java side keeps quiet since rounds L6-L9: a
// link that comes up and drops on every pass (each link is a new diag session).
use crate::diag::{diag_session, diag_take};
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn ck(body: &str) -> String {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n")
}

// 200 links of a receiver that sends, beside GGA and RMC, a sentence with a bad checksum, a
// proprietary one and one cut by the link coming up in its middle. Per link the parser adds
// counts and at most one event per kind and sentence id (the per-link cost on the watch
// loop's thread: a handful of lines whose number does not grow with the link's length), no
// sentence body, no run of 4+ digits (a position), and every whole fix is taken on every
// link: the first-seen memory of one link does not leak into the next one's parsing.
#[test]
fn l10_checked_two_hundred_short_links_cost_a_bounded_number_of_events_each_and_no_position() {
	let mut s = State::new();
	let mut max_events = 0usize;
	let mut all = String::new();
	for link in 0..200u32 {
		s.reset();
		s.buffer.clear();
		diag_session(&mut s.diag);
		// the link comes up in the middle of a sentence
		feed_and_parse(&mut s, b"7.03800,N,01131.00000,E,1,12,0.80,545.4,M,46.9,M,,*4F\r\n", ProtocolHint::AutoDetectStream);
		let mut fixes = 0;
		for k in 0..20u32 {
			let t = format!("10{:02}{:02}.00", link % 60, k);
			let gga = ck(&format!("GNGGA,{t},4807.03800,N,01131.00000,E,1,12,0.80,545.4,M,46.9,M,,"));
			let rmc = ck(&format!("GNRMC,{t},A,4807.03800,N,01131.00000,E,0.020,,230394,,,A,V"));
			feed_and_parse(&mut s, gga.as_bytes(), ProtocolHint::AutoDetectStream);
			let out = feed_and_parse(&mut s, rmc.as_bytes(), ProtocolHint::AutoDetectStream);
			if out.contains("\"name\":\"RMC\"") {
				fixes += 1;
			}
			feed_and_parse(&mut s, b"$GNGLL,4807.03800,N,01131.00000,E,100000.00,A,A*00\r\n", ProtocolHint::AutoDetectStream);
			feed_and_parse(&mut s, ck("PXYZ,4807.03800,01131.00000").as_bytes(), ProtocolHint::AutoDetectStream);
		}
		assert!(fixes >= 19, "link {link}: every whole RMC is taken ({fixes} of 20)");
		let raw = diag_take(&mut s.diag);
		let v: serde_json::Value = serde_json::from_str(&raw).unwrap();
		let ev = v["events"].as_array().unwrap();
		max_events = max_events.max(ev.len());
		for e in ev {
			let e = e.as_str().unwrap();
			let mut run = 0;
			for c in e.chars() {
				run = if c.is_ascii_digit() { run + 1 } else { 0 };
				assert!(run < 4, "an event with a number that could be a position: {e}");
			}
		}
		all.push_str(&raw);
	}
	assert!(max_events <= 4, "per link: one event per kind and sentence id, {max_events}");
	assert!(!all.contains("4807") && !all.contains("01131") && !all.contains("GNRMC,"), "no sentence body in the diagnostics");
}
