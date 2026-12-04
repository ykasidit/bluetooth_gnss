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


// The month run at 10 Hz: a link that drops a run of bytes whose XOR is 0 (e.g. two equal
// digits) keeps the NMEA checksum valid. The crate then took "011231.935" as a time and
// 51226.0 as a course: one teleported fix. Every spliced sentence that still passes the
// checksum must be refused or give exactly the original values.
fn core(s: &State) -> Vec<String> {
	["lat", "lon", "ANY_rmc_ts", "true_course", "speed_over_ground", "alt", "hdop", "status"]
		.iter()
		.map(|k| s.params.get(*k).map(|v| v.to_string()).unwrap_or_default())
		.collect()
}

fn splices_never_change_the_fix(base: &[&str], victim: &str, suffix: &str) {
	let mut ref_s = State::new();
	let prefix: String = base.iter().map(|b| ck(b)).collect();
	count(&mut ref_s, prefix.as_bytes());
	count(&mut ref_s, ck(victim).as_bytes());
	let tail = if suffix.is_empty() { String::new() } else { ck(suffix) };
	count(&mut ref_s, tail.as_bytes());
	let want = core(&ref_s);
	let line = ck(victim);
	let b = line.as_bytes();
	let mut accepted = 0;
	let unchanged = core(&{ let mut p = State::new(); count(&mut p, prefix.as_bytes()); count(&mut p, tail.as_bytes()); p });
	assert!(want != unchanged, "the victim must change the fix");
	for a in 1..b.len() - 2 {
		for n in 1..=40.min(b.len() - 2 - a) {
			let mut v = b[..a].to_vec();
			v.extend_from_slice(&b[a + n..]);
			let mut s = State::new();
			count(&mut s, prefix.as_bytes());
			assert_ne!(count(&mut s, &v), usize::MAX, "panic on {}", String::from_utf8_lossy(&v));
			count(&mut s, tail.as_bytes());
			let after = core(&s);
			if after != unchanged {
				accepted += 1;
				// time, position, status exact; free-width numbers (speed, course, altitude,
				// HDOP) may only move by less than one unit (a splice in their decimals)
				let line = String::from_utf8_lossy(&v);
				for (i, (a, w)) in after.iter().zip(&want).enumerate() {
					if matches!(i, 3 | 4 | 5 | 6) && a == "null" {
						// blanked as suspect: unknown for this epoch is not wrong
					} else if i == 3 {
						let (x, y) = (a.parse::<f64>().unwrap_or(f64::NAN), w.parse::<f64>().unwrap_or(f64::NAN));
						let d = (x - y).abs().min(360.0 - (x - y).abs());
						assert!(d <= crate::nmea_parser::COURSE_BASE + crate::nmea_parser::COURSE_RATE * 0.1 + 1e-9, "spliced line moved the course by {d}: {}", line.trim());
					} else if matches!(i, 4 | 5 | 6) {
						let (x, y) = (a.parse::<f64>().unwrap_or(f64::NAN), w.parse::<f64>().unwrap_or(f64::NAN));
						assert!((x - y).abs() < 1.0, "spliced line moved field {i} by {}: {}", (x - y).abs(), line.trim());
					} else {
						assert_eq!(a, w, "spliced line changed the fix: {}", line.trim());
					}
				}
			}
		}
	}
	let _ = accepted;
}

#[test]
fn spliced_rmc_with_valid_checksum_refused() {
	splices_never_change_the_fix(&["GNGGA,011231.80,0347.990011,N,17937.562302,E,1,11,0.74,71.960,M,20.000,M,,",
		"GNRMC,011231.80,A,0347.990011,N,17937.562302,E,13.093,45.00,051226,,,A",
		"GNGGA,011231.90,0347.990003,N,17937.562331,E,1,11,0.74,71.960,M,20.000,M,,"],
		"GNRMC,011231.90,A,0347.990003,N,17937.562331,E,13.093,45.00,051226,,,A", "");
}

#[test]
fn spliced_gga_with_valid_checksum_refused() {
	splices_never_change_the_fix(&["GNGGA,011231.90,0347.990003,N,17937.562331,E,1,11,0.74,71.960,M,20.000,M,,",
		"GNRMC,011231.90,A,0347.990003,N,17937.562331,E,13.093,45.00,051226,,,A"],
		"GNGGA,011232.00,0347.990011,N,17937.562300,E,1,11,0.81,72.433,M,20.000,M,,",
		"GNRMC,011232.00,A,0347.990011,N,17937.562300,E,13.093,45.00,051226,,,A");
}

fn status(s: &State) -> String {
	s.params.get("lat").map(|v| v.to_string()).unwrap_or_default()
}

// the lock must not refuse a receiver that changed its output (decimals): second one is taken
#[test]
fn shape_change_taken_on_second_sentence() {
	let mut s = State::new();
	count(&mut s, ck("GNRMC,011231.90,A,0347.99001,N,17937.56230,E,13.093,45.00,051226,,,A").as_bytes());
	count(&mut s, ck("GNRMC,011232.00,A,0348.000000,N,17937.562300,E,13.093,45.00,051226,,,A").as_bytes());
	assert_eq!(status(&s), "3.7998335", "first new-shape sentence refused");
	count(&mut s, ck("GNRMC,011232.10,A,0348.000000,N,17937.562300,E,13.093,45.00,051226,,,A").as_bytes());
	assert_eq!(status(&s), "3.8", "second new-shape sentence taken");
}

// tunnel: empty fields are not a shape change, before, during and after
#[test]
fn empty_fields_never_refused() {
	let mut s = State::new();
	count(&mut s, ck("GNRMC,011231.90,A,0347.990011,N,17937.562302,E,13.093,45.00,051226,,,A").as_bytes());
	count(&mut s, ck("GNRMC,011232.00,V,,,,,,,051226,,,N").as_bytes());
	assert_eq!(s.params.get("status").map(|v| v.to_string()).unwrap_or_default(), "\"Invalid\"");
	count(&mut s, ck("GNRMC,011232.10,A,0348.000000,N,17937.562300,E,13.093,45.00,051226,,,A").as_bytes());
	assert_eq!(status(&s), "3.8");
}

// integer digits that repeat: a splice there is a jump (refused once), not a shape change
#[test]
fn spliced_integer_digits_refused() {
	splices_never_change_the_fix(&["GNGGA,011231.90,0347.990003,N,17937.562331,E,1,11,0.74,1100.960,M,20.000,M,,",
		"GNRMC,011231.90,A,0347.990003,N,17937.562331,E,113.093,355.40,051226,,,A"],
		"GNRMC,011232.00,A,0347.990011,N,17937.562300,E,113.193,355.50,051226,,,A", "");
	splices_never_change_the_fix(&["GNGGA,011231.90,0347.990003,N,17937.562331,E,1,11,0.74,1100.960,M,20.000,M,,",
		"GNRMC,011231.90,A,0347.990003,N,17937.562331,E,113.093,355.40,051226,,,A"],
		"GNGGA,011232.00,0347.990011,N,17937.562300,E,1,11,0.81,1100.433,M,20.000,M,,",
		"GNRMC,011232.00,A,0347.990011,N,17937.562300,E,113.193,355.50,051226,,,A");
}

// a real jump (bad fix -> good fix after a tunnel) is taken on the second sentence
#[test]
fn real_altitude_jump_taken_on_second_sentence() {
	let mut s = State::new();
	let gga = |t: &str, alt: &str| ck(&format!("GNGGA,{t},0347.990003,N,17937.562331,E,1,11,0.74,{alt},M,20.000,M,,"));
	let rmc = |t: &str| ck(&format!("GNRMC,{t},A,0347.990003,N,17937.562331,E,1.093,35.40,051226,,,A"));
	let alt = |s: &State| s.params.get("alt").map(|v| v.to_string()).unwrap_or_default();
	count(&mut s, (gga("011231.00", "100.000") + &rmc("011231.00")).as_bytes());
	count(&mut s, (gga("011232.00", "250.000") + &rmc("011232.00")).as_bytes());
	assert_eq!(alt(&s), "null", "a lone jump is unknown for its epoch");
	count(&mut s, (gga("011233.00", "251.000") + &rmc("011233.00")).as_bytes());
	assert_eq!(alt(&s), "251.0");
}

// a fast real change is followed after one unknown value (trend), not blanked for its duration
#[test]
fn fast_turn_and_descent_followed() {
	let t = |i: usize| format!("10{:02}{:02}.00", i / 60, i % 60);
	let mut s = State::new();
	let mut course = 10.0f64;
	let mut unknown = 0;
	for i in 0..20 {
		if (4..16).contains(&i) {
			course = (course + 50.0) % 360.0;
		}
		count(&mut s, ck(&format!("GPRMC,{},A,1345.{:04},N,10030.5678,E,8.0,{course:.1},031226,,,A", t(i), 1000 + i * 3)).as_bytes());
		let c = s.params.get("true_course").and_then(|v| v.as_f64());
		match c {
			None => unknown += 1,
			Some(c) => assert!((c - course).abs() < 1e-3, "epoch {i}: course {c} truth {course}"),
		}
	}
	assert!(unknown <= 1, "course unknown for {unknown} epochs of a steady 50 deg/s turn");
	let mut s = State::new();
	let mut alt = 3000.0f64;
	let mut unknown = 0;
	for i in 0..20 {
		if (3..18).contains(&i) {
			alt -= 25.0;
		}
		count(&mut s, (ck(&format!("GPGGA,{},1345.1234,N,10030.5678,E,1,08,0.9,{alt:.1},M,-30.1,M,,", t(i)))
			+ &ck(&format!("GPRMC,{},A,1345.1234,N,10030.5678,E,1.0,10.0,031226,,,A", t(i)))).as_bytes());
		match s.params.get("alt").and_then(|v| v.as_f64()) {
			None => unknown += 1,
			Some(a) => assert!((a - alt).abs() < 1e-3, "epoch {i}: alt {a} truth {alt}"),
		}
	}
	assert!(unknown <= 1, "altitude unknown for {unknown} epochs of a steady 25 m/s descent");
}

// month run (round-1 code), epoch 7235595 at 10 Hz: "331.65" lost "33" -> "1.65", a 30 degree
// jump that the fixed 45 degree step let through. The limit now scales with the epoch interval.
#[test]
fn course_splice_at_10hz_blanked() {
	let mut s = State::new();
	for (i, c) in ["331.51", "331.58", "331.65"].iter().enumerate() {
		let t = format!("0112{:02}.{}0", 31 + (i + 8) / 10, (i + 8) % 10);
		let line = ck(&format!("GNRMC,{t},A,0347.990003,N,17937.562331,E,13.093,{c},051226,,,A"));
		let line = if i == 2 { line.replacen(",331.65,", ",1.65,", 1) } else { line };
		count(&mut s, line.as_bytes());
	}
	assert_eq!(s.params.get("true_course").map(|v| v.to_string()).unwrap_or_default(), "null", "the spliced course must be unknown, not 1.65");
	assert_eq!(s.params.get("lat").map(|v| v.to_string()).unwrap_or_default(), "3.7998333833333335", "the fix itself is kept");
}
