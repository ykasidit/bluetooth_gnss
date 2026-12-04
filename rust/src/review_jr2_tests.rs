// Review JR2 (round 2, after 6ba9ea0): each test fails on that commit for the reason in its comment.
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


fn epoch_time(i: usize) -> String {
	format!("{:02}{:02}{:02}", 10 + i / 3600, (i / 60) % 60, i % 60)
}

// JR2-1: the shape lock takes a sentence only when every field has the decimals of the last
// accepted one (or of the one refused just before). A source that prints numbers without a fixed
// width (software and DIY NMEA sources: "5.3", "5.31", "5") changes shape most epochs, so its
// valid, checksum-correct RMC is refused again and again. Before 6ba9ea0 all were taken.
#[test]
fn jr2_1_rounded_floats_keep_every_fix() {
	let mut s = State::new();
	let n = 600;
	let mut rmc = 0;
	for i in 0..n {
		// two decimals with trailing zeros dropped (Python round(), JS Number, Java DecimalFormat("#.##"))
		let sp = format!("{}", ((5.0 + (i as f64 * 0.37).sin() * 3.0) * 100.0).round() / 100.0);
		rmc += count(&mut s, ck(&format!("GPRMC,{},A,1345.1234,N,10030.5678,E,{sp},84.4,031226,,,A", epoch_time(i))).as_bytes());
	}
	assert_eq!(rmc, n, "valid RMC refused by the shape lock: {} of {n}", n - rmc);
}

#[test]
fn jr2_1_shortest_floats_keep_every_fix() {
	let mut s = State::new();
	let n = 600;
	let (mut rmc, mut gga) = (0, 0);
	let mut longest_gap = 0;
	let mut gap = 0;
	for i in 0..n {
		// shortest round-trip float text (Java Float.toString, Rust {}, Python repr)
		let sp = format!("{}", (5.0 + (i as f64 * 0.37).sin() * 3.0) as f32);
		let alt = format!("{}", (45.0 + (i as f64 * 0.11).cos() * 2.0) as f32);
		let r = count(&mut s, ck(&format!("GPRMC,{},A,1345.1234,N,10030.5678,E,{sp},84.4,031226,,,A", epoch_time(i))).as_bytes());
		gga += count(&mut s, ck(&format!("GPGGA,{},1345.1234,N,10030.5678,E,1,08,0.9,{alt},M,-30.1,M,,", epoch_time(i))).as_bytes());
		rmc += r;
		gap = if r == 0 { gap + 1 } else { 0 };
		longest_gap = longest_gap.max(gap);
	}
	assert_eq!((rmc, gga), (n, n), "valid sentences refused by the shape lock (RMC, GGA taken of {n}); longest run without a fix: {longest_gap} epochs");
}

// JR2-2: fix_fields_ok asks for >= 15 comma fields in a GGA. A GGA that ends after the geoid
// unit (no DGPS age / station fields) parses in the nmea crate and was taken before 6ba9ea0;
// now every one is refused: no altitude, HDOP or satellites-used for the whole session.
#[test]
fn jr2_2_gga_without_dgps_fields_still_gives_altitude() {
	let line = ck("GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M");
	assert!(nmea::parse_str(line.trim()).is_ok(), "the crate takes this GGA");
	let mut s = State::new();
	for _ in 0..3 {
		count(&mut s, line.as_bytes());
		count(&mut s, ck("GPRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W").as_bytes());
	}
	assert_eq!(p(&s, "alt"), "545.4000244140625", "altitude from a GGA without the two DGPS fields");
}
