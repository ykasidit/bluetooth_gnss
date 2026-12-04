// Review JR3 (round 3, after 7aafc20): each test fails on that commit for the reason in its comment.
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

fn p(s: &State, k: &str) -> String {
	s.params.get(k).map(|v| v.to_string()).unwrap_or_default()
}

fn t(i: usize) -> String {
	format!("10{:02}{:02}.00", i / 60, i % 60)
}

// JR3-1: values_ok takes a jump only when the next sentence is within the limit of the refused
// one. A value that keeps moving faster than the limit per sentence never "agrees": a 1 Hz
// receiver turning faster than 45 degrees a second above 5 kn (bicycle, motorcycle, kart,
// forklift, a car in a tight roundabout or sliding) has every RMC refused for the whole turn,
// and the RMC is the fix: no position for those seconds. Before 7aafc20 all were taken.
#[test]
fn jr3_1_tight_turn_keeps_its_fixes() {
	let mut s = State::new();
	let mut taken = Vec::new();
	// straight, then 6 s at 50 deg/s and 8 kn, then straight
	let mut course = 10.0f64;
	for i in 0..14 {
		if (4..10).contains(&i) {
			course = (course + 50.0) % 360.0;
		}
		let lat = format!("1345.{:04}", 1000 + i * 3);
		taken.push(count(&mut s, ck(&format!("GPRMC,{},A,{lat},N,10030.5678,E,8.0,{course:.1},031226,,,A", t(i))).as_bytes()));
	}
	let lost = taken.iter().filter(|&&n| n == 0).count();
	assert!(lost <= 1, "RMC refused during a 50 deg/s turn: {lost} of 14 fixes lost in a row {taken:?}");
}

// Same rule on altitude: more than 20 m between two GGAs, sustained (1 Hz receiver in a fast
// descent or climb: 21 m/s = 4100 ft/min; a skydiver; a 5 s GGA interval at 5 m/s). Every GGA is
// refused until the rate drops: altitude, HDOP and satellites frozen, no GGA for NTRIP.
#[test]
fn jr3_1_fast_descent_keeps_its_altitude() {
	let mut s = State::new();
	let mut taken = Vec::new();
	let mut alt = 3000.0f64;
	for i in 0..20 {
		if (3..18).contains(&i) {
			alt -= 25.0;
		}
		taken.push(count(&mut s, ck(&format!("GPGGA,{},1345.1234,N,10030.5678,E,1,08,0.9,{alt:.1},M,-30.1,M,,", t(i))).as_bytes()));
	}
	let lost = taken.iter().filter(|&&n| n == 0).count();
	assert!(lost <= 1, "GGA refused during a 25 m/s descent: {lost} of 20 lost {taken:?}");
}

// JR3-2: CLAUDE.md states the residual as "a decimals splice moves a free-width number by < 1
// unit; a course splice by <= 45 deg". An integer-digit splice that lands within the jump limit
// passes too: a receiver that zero-pads speed (the classic "022.4" form) loses "11" from
// "011.5" (two equal bytes, checksum unchanged) and the fix carries 0.5 kn instead of 11.5 kn.
#[test]
fn jr3_2_integer_splice_within_the_jump_limit() {
	let mut s = State::new();
	count(&mut s, ck("GPRMC,100000.00,A,1345.1000,N,10030.5678,E,011.5,084.4,031226,,,A").as_bytes());
	let good = ck("GPRMC,100001.00,A,1345.1003,N,10030.5678,E,011.5,084.4,031226,,,A");
	let spliced = good.replacen(",011.5,", ",0.5,", 1);
	assert_eq!(count(&mut State::new(), spliced.as_bytes()), 1, "the splice keeps a valid checksum and format");
	count(&mut s, spliced.as_bytes());
	let v: f64 = p(&s, "speed_over_ground").parse().unwrap_or(f64::NAN);
	// blanked (unknown) is fine, a wrong value is not
	assert!(v.is_nan() || (v - 11.5).abs() < 1.0, "a spliced RMC changed the speed from 11.5 to {v} kn");
}
