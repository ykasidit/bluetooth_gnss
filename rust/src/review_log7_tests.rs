// Review round "log 7" of the trace-log work (commit bb85557), Rust side: no finding.
// Both tests PASS on bb85557; they record the checks the two Java findings of this round
// (test_review_log7 l7_j1, l7_j2) rest on.
use crate::diag::{diag_session, diag_take};
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn ck(body: &str) -> String {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n")
}

// what NativeParser.reset does at each connect (lib.rs, the JNI entry)
fn new_link(s: &mut State) {
	s.reset();
	s.buffer.clear();
	diag_session(&mut s.diag);
}

fn epoch(tenths: u32) -> (String, String) {
	let sec = tenths / 10;
	let t = format!("{:02}{:02}{:02}.{}0", 10 + sec / 3600, sec / 60 % 60, sec % 60, tenths % 10);
	let x = f64::from(tenths) / 10.0;
	// a drive: position, altitude, speed and course all move, also across a 20 s hole
	let lat_min = 7.038 + x * 0.0004;
	let lon_min = 31.0 + x * 0.0003;
	let alt = 500.0 + 40.0 * (x / 60.0).sin();
	let kn = 40.0 + 20.0 * (x / 45.0).sin();
	let course = 180.0 + 60.0 * (x / 50.0).sin();
	(
		format!("GNRMC,{t},A,48{lat_min:08.5},N,011{lon_min:08.5},E,{kn:.3},{course:.1},230394,,,A,V"),
		format!("GNGGA,{t},48{lat_min:08.5},N,011{lon_min:08.5},E,1,12,0.80,{alt:.1},M,46.9,M,,"),
	)
}

// L7-J2's scenario from the parser's side: a 10 Hz receiver whose link freezes for 20 s out
// of every 25 (whole sentences before and after each hole, as a paused link delivers them).
// Every sentence is taken, the first one after each hole included (the value checks start
// again after a gap over 5 s), and the diagnostics hold nmea_ok only: no event, no blanked
// field, no refusal. So the parser line of the heartbeat says nothing about the freezes
// either - the watch loop's "link:" lines are the trace's only word on them.
#[test]
fn l7_checked_a_10_hz_receiver_with_20_s_holes_parses_clean_so_only_the_stall_watch_can_tell() {
	let mut s = State::new();
	let mut fed = 0u64;
	let mut events = Vec::<String>::new();
	let mut counts = std::collections::BTreeMap::<String, u64>::new();
	let mut raw_all = String::new();
	for cycle in 0..144u32 {
		for k in 0..50u32 {
			let (rmc, gga) = epoch(cycle * 250 + k);
			for (name, body) in [("RMC", rmc), ("GGA", gga)] {
				let out = feed_and_parse(&mut s, ck(&body).as_bytes(), ProtocolHint::AutoDetectStream);
				assert!(out.contains(&format!("\"name\":\"{name}\"")), "cycle {cycle} epoch {k}: {body} -> {out}");
				fed += 1;
			}
		}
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
	assert_eq!(counts.get("nmea_ok"), Some(&fed), "{counts:?}");
	// the per-id "got_" counts (R40-4) are not a kind of trouble
	assert_eq!(counts.keys().filter(|k| !k.starts_with("got_")).count(), 1, "only nmea_ok: {counts:?}");
	assert!(events.is_empty(), "{events:?}");
	assert!(!raw_all.contains("GNRMC") && !raw_all.contains("011"), "{raw_all}");
}

// L7-J1's scenario from the parser's side: a link that comes up and is dropped a moment
// later, every pass, in the middle of a sentence. The service resets the parser at each
// connect (NativeParser.reset: State::reset, the byte buffer cleared, a new diag session). The cut sentence of one link is never
// joined to the first bytes of the next, the diagnostics of 200 such links stay a count
// (at most one event per kind per link, without sentence text or position), and a whole
// sentence right after the reset is taken.
#[test]
fn l7_checked_links_cut_mid_sentence_every_pass_leave_counts_not_text() {
	let mut s = State::new();
	let mut raw_all = String::new();
	let mut events = 0usize;
	for link in 0..200u32 {
		new_link(&mut s);
		let (rmc, gga) = epoch(link * 150);
		let whole = ck(&rmc);
		let out = feed_and_parse(&mut s, whole.as_bytes(), ProtocolHint::AutoDetectStream);
		assert!(out.contains("\"name\":\"RMC\""), "link {link}: the first whole sentence after a reset: {out}");
		let cut = ck(&gga);
		let out = feed_and_parse(&mut s, &cut.as_bytes()[..cut.len() / 2], ProtocolHint::AutoDetectStream);
		assert!(!out.contains("\"name\":\"GGA\""), "half a sentence is no sentence: {out}");
		let raw = diag_take(&mut s.diag);
		let v: serde_json::Value = serde_json::from_str(&raw).unwrap();
		events += v["events"].as_array().unwrap().len();
		raw_all.push_str(&raw);
		// the next link starts with the second half of some sentence: never glued to the cut one
		new_link(&mut s);
		let out = feed_and_parse(&mut s, &cut.as_bytes()[cut.len() / 2..], ProtocolHint::AutoDetectStream);
		assert!(!out.contains("\"name\":\"GGA\""), "link {link}: a tail without its head was taken: {out}");
		let raw = diag_take(&mut s.diag);
		let v: serde_json::Value = serde_json::from_str(&raw).unwrap();
		events += v["events"].as_array().unwrap().len();
		raw_all.push_str(&raw);
	}
	assert!(events <= 2 * 200, "at most one event per kind per link: {events}");
	assert!(!raw_all.contains("GNGGA,") && !raw_all.contains("4807") && !raw_all.contains("01131"), "{raw_all}");
}
