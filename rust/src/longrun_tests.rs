// Findings of the month-long run (android test_longrun): each failed before its fix.
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn ck(body: &str) -> String {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n")
}

fn count(s: &mut State, data: &[u8]) -> usize {
	std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| {
		match serde_json::from_str(&feed_and_parse(s, data, ProtocolHint::AutoDetectStream)) {
			Ok(serde_json::Value::Array(a)) => a.len(),
			_ => 0,
		}
	}))
	.unwrap_or(usize::MAX)
}

// nmea 0.7 keeps <= 15 GSV pages per constellation and trusts the largest page number it saw:
// one line with a page number >= 15 (a link splice that kept a valid checksum) made every later
// GSV of that constellation panic once 15 pages piled up.
#[test]
fn gsv_page_number_out_of_range_no_panic() {
	let mut s = State::new();
	assert_eq!(count(&mut s, ck("GAGSV,20,20,12,01,10,223,30").as_bytes()), 0, "page 20 refused");
	for i in 0..40 {
		let n = count(&mut s, ck(&format!("GAGSV,3,{},12,01,10,223,30,02,25,313,31", 1 + i % 3)).as_bytes());
		assert_ne!(n, usize::MAX, "panic at page {i}");
	}
}

#[test]
fn gsv_page_beyond_total_rejected() {
	let mut s = State::new();
	assert_eq!(count(&mut s, ck("GPGSV,3,4,12,01,10,223,30").as_bytes()), 0);
	assert_eq!(count(&mut s, ck("GPGSV,16,16,64,01,10,223,30").as_bytes()), 0);
	assert_eq!(count(&mut s, ck("GPGSV,3,3,12,01,10,223,30").as_bytes()), 1);
}

