// Review round "log 4" of the trace-log work (commit ed3e356), Rust side: no finding.
// Checked here and found right (this test PASSES on ed3e356; it records the check that the
// Java findings of this round rest on): a receiver that loses the sky sends void RMC and
// empty GGA sentences, with and without a time. Each must still come out as its sentence
// ("name":"RMC" / "GGA") - else the service would call the receiver "GGA but no RMC"
// (bluetooth_gnss_service.java:1071-1076) - and be counted as rmc_void / gga_no_fix, not as
// unparsed, with no event and no sentence text in the diagnostics.
use crate::diag::diag_take;
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn ck(body: &str) -> String {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n")
}

#[test]
fn l4_checked_no_sky_sentences_keep_their_name_and_are_counted_not_reported() {
	let mut s = State::new();
	let set = [
		("RMC", "GPRMC,,V,,,,,,,,,,N"),
		("GGA", "GPGGA,,,,,,0,00,99.99,,,,,,"),
		("RMC", "GNRMC,,V,,,,,,,,,,N,V"),
		("GGA", "GNGGA,,,,,,0,00,99.99,,,,,,"),
		("RMC", "GPRMC,123519.00,V,,,,,,,230394,,,N"),
		("GGA", "GPGGA,123519.00,,,,,0,00,99.99,,,,,,"),
	];
	for (name, body) in set {
		let out = feed_and_parse(&mut s, ck(body).as_bytes(), ProtocolHint::AutoDetectStream);
		assert!(out.contains(&format!("\"name\":\"{name}\"")), "{body} -> {out}");
	}
	let raw = diag_take(&mut s.diag);
	let v: serde_json::Value = serde_json::from_str(&raw).unwrap();
	assert_eq!(v["counts"]["nmea_ok"].as_u64(), Some(6), "{raw}");
	assert_eq!(v["counts"]["rmc_void"].as_u64(), Some(3), "{raw}");
	assert_eq!(v["counts"]["gga_no_fix"].as_u64(), Some(3), "{raw}");
	assert!(v["events"].as_array().unwrap().is_empty(), "{raw}");
	assert!(!raw.contains("GPRMC") && !raw.contains("99.99"), "{raw}");
}
