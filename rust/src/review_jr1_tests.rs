// Review JR1 (Dec 2026): each test fails on the code as reviewed and should pass once fixed.
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn ck(body: &str) -> String {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n")
}

fn names(s: &mut State, data: &[u8]) -> Vec<String> {
	match serde_json::from_str(&feed_and_parse(s, data, ProtocolHint::AutoDetectStream)) {
		Ok(serde_json::Value::Array(a)) => a.iter().map(|o| o["name"].as_str().unwrap_or("?").to_string()).collect(),
		_ => vec![],
	}
}

const RMC: &str = "GNRMC,095520.00,A,2733.35607,S,15302.15703,E,0.042,,240719,,,A,V";
const GGA: &str = "GNGGA,095520.00,2733.35607,S,15302.15703,E,1,12,0.60,3.0,M,-13.0,M,,";

// JR1-2: the link dropped the tail of one line (its CRLF included). The next sentence arrived
// whole, checksum and all, and must not be thrown away with the damaged one: a line runs from
// the LAST '$' before the LF.
#[test]
fn intact_sentence_after_truncated_line_is_kept() {
	let mut s = State::new();
	let gga = ck(GGA);
	let data = format!("{}{}", &gga[..30], ck(RMC));
	assert_eq!(names(&mut s, data.as_bytes()), vec!["RMC"], "the intact RMC behind a cut GGA was lost");
	assert_eq!(s.params.get("status").and_then(|v| v.as_str()), Some("Autonomous"));
}

// JR1-2: the same with a stray '$' in binary data in front (Septentrio SBF blocks start "$@";
// any binary protocol has 0x24 bytes): the sentence behind it is intact.
#[test]
fn intact_sentence_after_binary_dollar_is_kept() {
	let mut s = State::new();
	let mut d = vec![b'$', b'@', 0x01, 0x02, 0xA7, 0x0F, 0x10, 0x00, 0x33, 0x44];
	d.extend_from_slice(ck(RMC).as_bytes());
	assert_eq!(names(&mut s, &d), vec!["RMC"], "the RMC behind a binary block holding a '$' was lost");
}

// JR1-2: a stream that stopped mid-line and resumed with a new line.
#[test]
fn intact_sentence_after_stream_resumes_mid_line() {
	let mut s = State::new();
	assert!(names(&mut s, &ck(RMC).as_bytes()[..41]).is_empty());
	assert_eq!(names(&mut s, format!("{}{}", ck(GGA), ck(RMC)).as_bytes()), vec!["GGA", "RMC"], "the first whole line after the gap was lost");
}

// JR1-3: receivers without the NMEA 4.10 system id field name the constellation in the GSA
// talker ($GPGSA / $BDGSA / $GAGSA, PRNs 1.. in each). Every such line was booked as GPS, each
// overwriting the last, so the satellite count given to Android was the last constellation's only.
#[test]
fn gsa_talker_names_the_constellation() {
	let mut s = State::new();
	names(&mut s, ck("GPGSA,A,3,01,02,03,04,05,06,07,08,,,,,1.3,0.7,1.1").as_bytes());
	names(&mut s, ck("BDGSA,A,3,01,02,03,04,05,,,,,,,,1.3,0.7,1.1").as_bytes());
	names(&mut s, ck("GAGSA,A,3,02,07,13,,,,,,,,,,1.3,0.7,1.1").as_bytes());
	let n = |k: &str| s.params.get(k).and_then(|v| v.as_u64());
	assert_eq!((n("GP_n_sats_used"), n("GB_n_sats_used"), n("GA_n_sats_used")), (Some(8), Some(5), Some(3)));
}

// keep: a $GPGSA holding only GLONASS PRNs (older receivers) is GLONASS
#[test]
fn gpgsa_with_glonass_prns_stays_glonass() {
	let mut s = State::new();
	names(&mut s, ck("GPGSA,A,3,01,02,03,04,05,06,07,08,,,,,1.3,0.7,1.1").as_bytes());
	names(&mut s, ck("GPGSA,A,3,65,66,67,,,,,,,,,,1.3,0.7,1.1").as_bytes());
	let n = |k: &str| s.params.get(k).and_then(|v| v.as_u64());
	assert_eq!((n("GP_n_sats_used"), n("GL_n_sats_used")), (Some(8), Some(3)));
}
