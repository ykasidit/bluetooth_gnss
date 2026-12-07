// Review round "log 11" of the trace-log work (commit 58bf688), Rust side: no finding.
// 58bf688 changed no Rust code. The test PASSES on 58bf688 and records what was checked of
// diag.rs for this round's classes: an event text keyed on something that varies per
// occurrence, and a value a receiver sends reaching the trace.
use crate::diag::{diag_session, diag_take};
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn ck(body: &str) -> String {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n")
}

// A receiver that answers configuration commands for hours: a thousand different proprietary
// sentence names (PMTK000..PMTK999, each a "known" id that gets its own first-seen event),
// each with a position in its body, fed ten times over. The names are the only thing that
// varies per occurrence and they are bounded: at most 256 first-seen keys per session, 16
// events per take (older ones counted in events_dropped), every event at most 120 chars, no
// run of 4+ digits, no sentence body. The fixes between them are all taken.
#[test]
fn l11_checked_a_thousand_proprietary_names_cost_a_bounded_number_of_events_and_no_body() {
	let mut s = State::new();
	diag_session(&mut s.diag);
	let (mut events, mut dropped, mut fixes) = (0usize, 0u64, 0usize);
	let mut all = String::new();
	for round in 0..10u32 {
		for n in 0..1000u32 {
			feed_and_parse(&mut s, ck(&format!("PMTK{n:03},4807.03800,N,01131.00000,E")).as_bytes(), ProtocolHint::AutoDetectStream);
			if n % 100 == 0 {
				let t = format!("10{:02}{:02}.00", round, n / 100);
				feed_and_parse(
					&mut s,
					ck(&format!("GNGGA,{t},4807.03800,N,01131.00000,E,1,12,0.80,545.4,M,46.9,M,,")).as_bytes(),
					ProtocolHint::AutoDetectStream,
				);
				let out = feed_and_parse(
					&mut s,
					ck(&format!("GNRMC,{t},A,4807.03800,N,01131.00000,E,0.020,,230394,,,A,V")).as_bytes(),
					ProtocolHint::AutoDetectStream,
				);
				if out.contains("\"name\":\"RMC\"") {
					fixes += 1;
				}
				// the watch loop takes the diagnostics every 10 s
				let raw = diag_take(&mut s.diag);
				let v: serde_json::Value = serde_json::from_str(&raw).unwrap();
				let ev = v["events"].as_array().unwrap();
				assert!(ev.len() <= crate::diag::EVENTS_MAX, "a take holds at most EVENTS_MAX events: {}", ev.len());
				events += ev.len();
				dropped += v["events_dropped"].as_u64().unwrap();
				for e in ev {
					let e = e.as_str().unwrap();
					assert!(e.len() <= 120, "an event is short: {e}");
					let mut run = 0;
					for c in e.chars() {
						run = if c.is_ascii_digit() { run + 1 } else { 0 };
						assert!(run < 4, "an event with a number that could be a position: {e}");
					}
				}
				all.push_str(&raw);
			}
		}
	}
	println!("L11 checked: 10000 proprietary sentences of 1000 names -> {events} events written, {dropped} dropped unsent");
	assert!(fixes >= 99, "every fix between them is taken: {fixes} of 100");
	assert!(events as u64 + dropped <= 256, "first-seen events are bounded per session: {events} + {dropped}");
	assert!(!all.contains("4807") && !all.contains("01131"), "no sentence body in the diagnostics");
}
