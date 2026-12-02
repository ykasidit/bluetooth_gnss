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
