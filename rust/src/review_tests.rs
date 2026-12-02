// Regression tests for review findings (2026-12): each failed before its fix.
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn objects(s: &mut State, data: &[u8]) -> Vec<serde_json::Value> {
	match serde_json::from_str(&feed_and_parse(s, data, ProtocolHint::AutoDetectStream)) {
		Ok(serde_json::Value::Array(a)) => a,
		_ => vec![],
	}
}

// Qstarz sends signed DDDMM.MMMM; west/south must not be off by up to a degree.
#[test]
fn qstarz_negative_coordinate() {
	let v = crate::qstarz_parser::dddmm_to_decimal(-12122.3664);
	assert!((v - (-121.37277)).abs() < 1e-5, "got {v}");
	let v = crate::qstarz_parser::dddmm_to_decimal(12122.3664);
	assert!((v - 121.37277).abs() < 1e-5, "got {v}");
}

// A PUBX,00 with a wrong checksum must not set the accuracy used for the mock.
#[test]
fn pubx_bad_checksum_rejected() {
	let mut s = State::new();
	let bad = b"$PUBX,00,081350.00,4717.113210,N,00833.915187,E,546.589,G3,2.1,2.0,0.007,77.52,0.007,,0.92,1.19,0.77,9,0,0*00\r\n";
	objects(&mut s, bad);
	assert!(!s.params.contains_key("UBX_hAcc") && !s.params.keys().any(|k| k.contains("hAcc")),
		"bad-checksum PUBX set {:?}", s.params.keys().filter(|k| k.contains("Acc")).collect::<Vec<_>>());
}

#[test]
fn pubx_good_checksum_accepted() {
	let mut s = State::new();
	let body = "PUBX,00,081350.00,4717.113210,N,00833.915187,E,546.589,G3,2.1,2.0,0.007,77.52,0.007,,0.92,1.19,0.77,9,0,0";
	let ck = body.bytes().fold(0u8, |a, b| a ^ b);
	let line = format!("${body}*{ck:02X}\r\n");
	objects(&mut s, line.as_bytes());
	assert!(s.params.keys().any(|k| k.contains("hAcc")), "good PUBX ignored");
}

// A UBX frame whose first sync byte ends one read must still parse.
#[test]
fn ubx_split_after_first_sync_byte() {
	let payload = [0u8; 92];
	let mut f = vec![0xB5, 0x62, 0x01, 0x07, 92, 0];
	f.extend_from_slice(&payload);
	let (mut a, mut b) = (0u8, 0u8);
	for &x in &f[2..] {
		a = a.wrapping_add(x);
		b = b.wrapping_add(a);
	}
	f.push(a);
	f.push(b);
	let mut s = State::new();
	let n = objects(&mut s, &f[..1]).len() + objects(&mut s, &f[1..]).len();
	assert_eq!(n, 1, "frame split after 0xB5 was lost");
}

// The parser runs for every byte read; stdout printing there is pure cost.
#[test]
fn no_println_in_parser_code() {
	let files = [
		("gnss_parser.rs", include_str!("gnss_parser.rs")),
		("nmea_parser.rs", include_str!("nmea_parser.rs")),
		("ubx_parser.rs", include_str!("ubx_parser.rs")),
		("qstarz_parser.rs", include_str!("qstarz_parser.rs")),
		("parser.rs", include_str!("parser.rs")),
		("utils.rs", include_str!("utils.rs")),
		("lib.rs", include_str!("lib.rs")),
		("protocol.rs", include_str!("protocol.rs")),
	];
	for (name, src) in files {
		let code = src.split("#[cfg(test)]").next().unwrap();
		for (i, line) in code.lines().enumerate() {
			let t = line.trim_start();
			if !t.starts_with("//") && t.contains("println!") {
				panic!("{name}:{} prints in the parse path: {t}", i + 1);
			}
		}
	}
}

// Round 2: nmea 0.7 Nmea::satellites() panics past 58 satellites (fixed-capacity
// Vec + unwrap). Four constellations in view in Asia get there; a panic aborts the app.
fn gsv_line(talker: &str, total: usize, idx: usize, n_view: usize, prns: &[u32]) -> String {
	let mut body = format!("{talker}GSV,{total},{idx},{n_view:02}");
	for p in prns {
		body += &format!(",{p:02},45,090,40");
	}
	let ck = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{ck:02X}\r\n")
}

#[test]
fn many_satellites_no_panic() {
	let mut s = State::new();
	let mut data = String::new();
	for (t, base) in [("GP", 1u32), ("GL", 65), ("GA", 1), ("GB", 1), ("GQ", 193)] {
		for page in 0..4 {
			let prns: Vec<u32> = (0..4).map(|k| base + (page * 4 + k) as u32).collect();
			data += &gsv_line(t, 4, page + 1, 16, &prns);
		}
	}
	data += "$GPRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W*6A\r\n";
	let n = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| objects(&mut s, data.as_bytes()).len()))
		.expect("parser panicked with 80 satellites in view");
	let names: Vec<String> = objects(&mut State::new(), data.as_bytes()).iter().map(|o| format!("{}{}", o["talker"].as_str().unwrap_or(""), o["name"].as_str().unwrap_or(""))).collect();
	// GP/GL/GA/GB GSV (nmea 0.7 drops the GQ talker) and the RMC
	assert_eq!(n, 17, "got {names:?}");
	assert_eq!(names.last().map(|s| s.as_str()), Some("GPRMC"));
	assert_eq!(s.params.get("status").and_then(|v| v.as_str()), Some("Autonomous"));
}

// The JNI entry must survive any parser panic: reset and carry on.
#[test]
fn feed_guarded_contains_panic() {
	let mut s = State::new();
	s.buffer.extend(b"$GPGGA,partial");
	let out = crate::feed_guarded(&mut s, b"x", ProtocolHint::AutoDetectStream, |_, _, _| panic!("boom"));
	assert_eq!(out, "[]");
	assert!(s.buffer.is_empty(), "state not reset after a panic");
	let out = crate::feed_guarded(&mut s, b"y", ProtocolHint::AutoDetectStream, |_, _, _| "[1]".to_string());
	assert_eq!(out, "[1]");
}
