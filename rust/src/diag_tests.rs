// The parser's diagnostics (diag.rs): what the trace log gets when Rust sees something wrong.
// Each test fails on the commit before diag.rs had a body: the parser dropped all of it silently.
use crate::diag::diag_take;
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;
use serde_json::Value;

fn ck(body: &str) -> String {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n")
}

fn take(s: &mut State) -> (Value, String) {
	let j = diag_take(&mut s.diag);
	(serde_json::from_str(&j).expect("diag is JSON"), j)
}

fn count(v: &Value, k: &str) -> u64 {
	v["counts"][k].as_u64().unwrap_or(0)
}

fn events(v: &Value) -> Vec<String> {
	v["events"].as_array().unwrap().iter().map(|e| e.as_str().unwrap().to_string()).collect()
}

// R1: a panic inside the parser was caught and the state reset, with no word anywhere: a user
// whose positions stopped for a moment had nothing in the log. Now: a count, an event with the
// panic's own text (long numbers masked: a panic message may print a value) and the reset.
#[test]
fn r1_caught_panic_is_reported() {
	let mut s = State::new();
	let out = crate::feed_guarded(&mut s, b"x", ProtocolHint::AutoDetectStream, |_, _, _| panic!("index 58 out of range at 13.7563001"));
	assert_eq!(out, "[]");
	let (v, raw) = take(&mut s);
	assert_eq!(count(&v, "panic"), 1, "{raw}");
	let ev = events(&v);
	assert!(ev.iter().any(|e| e.contains("parser panic") && e.contains("out of range") && e.contains("parser reset")), "{raw}");
	assert!(!raw.contains("7563001"), "a long number from the panic text reached the log: {raw}");
	// taken: the next take is empty
	let (v, raw) = take(&mut s);
	assert_eq!(count(&v, "panic"), 0, "{raw}");
	assert!(events(&v).is_empty(), "{raw}");
}

// R2: checksum failures and junk bytes on the wire (a weak Bluetooth link, a wrong baud rate)
// were dropped without a count. Now: counts per kind, one event the first time per sentence id,
// and never the sentence itself (it holds the position).
#[test]
fn r2_checksum_and_junk_are_counted_without_the_sentence() {
	let mut s = State::new();
	let good = ck("GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,47.0,M,,");
	let bad = good.replace("*", "0*"); // one byte more, checksum no longer matches
	let mut data = vec![0xFFu8, 0x00, 0x13, 0x99];
	data.extend_from_slice(bad.as_bytes());
	data.extend_from_slice(bad.as_bytes());
	data.extend_from_slice(good.as_bytes());
	let _ = feed_and_parse(&mut s, &data, ProtocolHint::AutoDetectStream);
	let (v, raw) = take(&mut s);
	assert_eq!(count(&v, "junk_bytes"), 4, "{raw}");
	assert_eq!(count(&v, "nmea_checksum"), 2, "{raw}");
	assert_eq!(count(&v, "nmea_ok"), 1, "{raw}");
	let ev = events(&v);
	assert_eq!(ev.iter().filter(|e| e.contains("nmea_checksum") && e.contains("GGA")).count(), 1, "one event, not one per sentence: {raw}");
	assert!(!raw.contains("4807") && !raw.contains("01131"), "position in the diagnostics: {raw}");
	// a new link: the first-seen event fires again
	crate::diag::diag_session(&mut s.diag);
	let _ = feed_and_parse(&mut s, bad.as_bytes(), ProtocolHint::AutoDetectStream);
	let (v, raw) = take(&mut s);
	assert_eq!(events(&v).len(), 1, "{raw}");
}

// R3: the splice check blanking a field, and a refused field format, are the parser deciding
// against the receiver's own data - the first thing to look at when "altitude is missing".
// They were silent. Now each kind is counted and named once with its sentence id.
#[test]
fn r3_blanked_and_refused_fields_are_named() {
	let mut s = State::new();
	for i in 0..5 {
		let alt = if i == 4 { "945.4" } else { "545.4" }; // a 400 m jump in 1 s: blanked
		let g = ck(&format!("GPGGA,1235{:02}.00,4807.038,N,01131.000,E,1,08,0.9,{alt},M,47.0,M,,", 10 + i));
		let _ = feed_and_parse(&mut s, g.as_bytes(), ProtocolHint::AutoDetectStream);
	}
	let refused = ck("GPRMC,12x519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W");
	let _ = feed_and_parse(&mut s, refused.as_bytes(), ProtocolHint::AutoDetectStream);
	let (v, raw) = take(&mut s);
	assert_eq!(count(&v, "field_blanked"), 1, "{raw}");
	assert_eq!(count(&v, "nmea_refused"), 1, "{raw}");
	let ev = events(&v);
	assert!(ev.iter().any(|e| e.contains("field_blanked") && e.contains("GGA")), "{raw}");
	assert!(ev.iter().any(|e| e.contains("nmea_refused") && e.contains("RMC")), "{raw}");
	assert!(!raw.contains("945") && !raw.contains("4807"), "{raw}");
}
