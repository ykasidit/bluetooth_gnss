// Review round "log 3" of the trace-log work (commit 4b1b5d1): failure cases where the parser's
// diagnostics (diag.rs -> NativeParser.diag() -> the watch loop's lines) still say nothing, or
// not enough to tell what is wrong. Each test FAILS on 4b1b5d1. Production code is not changed
// here.
use crate::diag::diag_take;
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;
use serde_json::Value;

fn take(s: &mut State) -> (Value, String) {
	let j = diag_take(&mut s.diag);
	(serde_json::from_str(&j).expect("diag is JSON"), j)
}

fn events(v: &Value) -> Vec<String> {
	v["events"].as_array().unwrap().iter().map(|e| e.as_str().unwrap().to_string()).collect()
}

fn hex(h: &str) -> Vec<u8> {
	let d: Vec<u8> = h.bytes().filter(|b| b.is_ascii_hexdigit()).collect();
	d.chunks(2).map(|p| u8::from_str_radix(std::str::from_utf8(p).unwrap(), 16).unwrap()).collect()
}

// L3-R1  rust/src/parser.rs:38-48 (feed_qstarz_ble_chunk: every packet that parses is
// "qstarz_ok", whatever it says) against gnss_parser.rs:68-78 / diag.rs:126-140 (the L2 fix:
// NMEA "no sky" sentences are counted as rmc_void / gga_no_fix / ...).
// Scenario: a Qstarz BLE receiver indoors or just switched on. Every packet says fix_status 1
// ("Fix not available"); the service mocks only at fix_status 3. L2-R2 / L2-J7 made "the
// receiver has no fix" visible for NMEA receivers; for the receivers that speak Qstarz binary
// the counts are qstarz_ok=N and nothing else - "no fix for the whole session" and "fixes all
// along" give the same diagnostics. The chunks are the capture in qstarz_parser.rs's own test
// ("01 = GPS is not fixed").
#[test]
fn l3_r1_qstarz_packets_without_a_fix_are_counted_as_such() {
	let chunks = [
		hex("01547801 00000000 00000080 00000000 00000080"),
		hex("85f2de60 61a6fd3f 00000000 14aeca42 6800a9ff"),
		hex("46001400 00000000 00000000 0d00003c 00000000"),
		hex("05460300 3b000041 0c001300 00551100 b00000"),
	];
	let mut s = State::new();
	let mut parsed = 0;
	for _ in 0..30 {
		for c in &chunks {
			let out = feed_and_parse(&mut s, c, ProtocolHint::QstarzBleChunk);
			if out.contains("\"fix_status\":1") {
				parsed += 1;
			}
		}
	}
	let (v, raw) = take(&mut s);
	assert_eq!(parsed, 30, "premise: 30 packets parsed, each without a fix: {raw}");
	assert_eq!(v["counts"]["qstarz_ok"].as_u64(), Some(30), "premise: they are counted as read: {raw}");
	let told = v["counts"].as_object().unwrap().iter().any(|(k, n)| k != "qstarz_ok" && k != "qstarz_chunks" && n.as_u64().unwrap_or(0) > 0)
		|| !events(&v).is_empty();
	assert!(told, "30 Qstarz packets said 'fix not available' and the diagnostics cannot tell them from 30 fixes: {raw}");
}

// L3-R2  rust/src/diag.rs:67-85 (error_kind: a sentence the nmea crate refuses for its missing
// checksum has no "checksum" in the error text, so it is "nmea_unparsed").
// Scenario: a DIY or legacy receiver whose sentences end without "*hh" (the checksum is
// optional in older NMEA 0183; Arduino sketches and some serial bridges leave it out). Not one
// sentence parses, nothing is sent to Android, and the trace says "parser: first nmea_unparsed
// on RMC" and counts nmea_unparsed=N - the same words as for any sentence the crate does not
// know. The one fact that explains the session (no checksum on any sentence) is known to the
// parser and not said: nmea_checksum is only used for a wrong one.
#[test]
fn l3_r2_sentences_without_a_checksum_are_named_as_such() {
	let set = ["$GPRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W\r\n", "$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,\r\n"];
	let mut s = State::new();
	let mut parsed = 0;
	for _ in 0..50 {
		for l in &set {
			if feed_and_parse(&mut s, l.as_bytes(), ProtocolHint::AutoDetectStream).contains("\"name\"") {
				parsed += 1;
			}
		}
	}
	let (v, raw) = take(&mut s);
	assert_eq!(parsed, 0, "premise: no sentence without a checksum is taken: {raw}");
	let named = v["counts"].as_object().unwrap().iter().any(|(k, n)| k.contains("checksum") && n.as_u64().unwrap_or(0) > 0)
		|| events(&v).iter().any(|e| e.to_lowercase().contains("checksum"));
	assert!(named, "100 sentences without a checksum, none taken, and the diagnostics do not say why: {raw}");
}
