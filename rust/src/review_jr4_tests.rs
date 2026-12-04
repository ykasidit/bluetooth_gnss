// Review JR4 (round 4, after 1e54fa7): each test fails on that commit for the reason in its comment.
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn ck(body: &str) -> String {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n")
}

fn feed(s: &mut State, body: &str) {
	feed_and_parse(s, ck(body).as_bytes(), ProtocolHint::AutoDetectStream);
}

fn p(s: &State, k: &str) -> String {
	s.params.get(k).map(|v| v.to_string()).unwrap_or_default()
}

fn t(i: usize) -> String {
	format!("10{:02}{:02}.00", i / 60, i % 60)
}

// JR4-1: the integer-digit rule compares with the digits of the last ACCEPTED value and only an
// accepted value updates them. A real change of two digits therefore never re-admits: a source
// that prints altitude "0.0" while it has no fix (clock running) and then its real altitude
// (three digits or more, i.e. anywhere above 100 m) has the altitude blanked on every GGA until
// a gap over 5 s. The near/trend/last-seen rules would take it on the second sentence.
#[test]
fn jr4_1_altitude_after_a_zero_placeholder_is_taken() {
	let mut s = State::new();
	for i in 0..3 {
		feed(&mut s, &format!("GPGGA,{},,,,,0,00,99.9,0.0,M,0.0,M,,", t(i)));
		feed(&mut s, &format!("GPRMC,{},V,,,,,,,031226,,,N", t(i)));
	}
	for i in 3..60 {
		feed(&mut s, &format!("GPGGA,{},4807.0380,N,01131.0000,E,1,08,0.9,545.4,M,46.9,M,,", t(i)));
		feed(&mut s, &format!("GPRMC,{},A,4807.0380,N,01131.0000,E,0.5,84.4,031226,,,A", t(i)));
	}
	assert_eq!(p(&s, "alt"), "545.4000244140625", "altitude still unknown 57 s after the fix (lat {})", p(&s, "lat"));
}

// The same lock on speed: 0.0 kn printed without a fix, then the real 3-digit speed (aircraft).
#[test]
fn jr4_1_speed_after_a_zero_placeholder_is_taken() {
	let mut s = State::new();
	for i in 0..3 {
		feed(&mut s, &format!("GPRMC,{},V,,,,,0.0,,031226,,,N", t(i)));
	}
	for i in 3..60 {
		feed(&mut s, &format!("GPRMC,{},A,4807.{:04},N,01131.0000,E,120.5,0.0,031226,,,A", t(i), 1000 + i * 30));
	}
	assert_eq!(p(&s, "speed_over_ground"), "120.5", "speed still not taken 57 s after the fix");
}
