// Review round "log 21" of the trace-log work (commit e7cb20a), Rust side. L20 changed nothing
// here; read again for this round: diag.rs (clean, sentence_id, KNOWN_IDS / KNOWN_PROPRIETARY,
// the 256-key cap of diag_once) and every diag_first caller for an id built from the damaged
// packet itself (a failure names the sentence before anything proved it is one).
// No finding met the round's bar; the tests below PASS and record what was checked.

use crate::diag::{diag_session, diag_take, sentence_id};
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn cs(body: &str) -> Vec<u8> {
	let x = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${}*{:02X}\r\n", body, x).into_bytes()
}

// Checked: a noisy link that drops bytes out of sentences, so that the sentence NAME runs into
// the fields behind it (a lost comma: "$PUBX00101530", "$GNRMC101530.00", "$PMTK0104807") - the
// name a failure is reported under is then made of the time or the latitude. Six hours
// of it at 1 Hz, every damaged sentence with a different time: the diagnostics name only
// known ids or "other", carry no digit run of the time or the position, and the event list
// stays a handful (damage cannot use up the once-per-session keys).
#[test]
fn l21_checked_names_run_into_fields_by_dropped_bytes_stay_other_and_few() {
	let mut s = State::new();
	diag_session(&mut s.diag);
	let mut said = String::new();
	let mut events = 0usize;
	let mut fixes = 0usize;
	let mut chunk: Vec<u8> = Vec::new();
	for i in 0..(6 * 3600u32) {
		let t = format!("{:02}{:02}{:02}.00", 10 + (i / 3600) % 12, (i / 60) % 60, i % 60);
		chunk.extend(cs(&format!("GNRMC,{t},A,4807.03812,N,01131.00077,E,022.4,084.4,071226,,,A")));
		chunk.extend(cs(&format!("GNGGA,{t},4807.03812,N,01131.00077,E,1,08,0.9,545.4,M,46.9,M,,")));
		// the same sentences with their first comma (or two) lost on the link; the checksum is the
		// undamaged one: none of them parses
		let x = format!("PUBX,00,{t},4807.03812,N,01131.00077,E,545.4,G3,2.1,2.0,0.007,77.52,0.007,,0.92,1.19,0.77,9,0,0");
		let sum = x.bytes().fold(0u8, |a, b| a ^ b);
		chunk.extend(format!("${}*{:02X}\r\n", x.replacen(',', "", 2), sum).into_bytes());
		let r = format!("GNRMC,{t},A,4807.03812,N,01131.00077,E,022.4,084.4,071226,,,A");
		let sum = r.bytes().fold(0u8, |a, b| a ^ b);
		chunk.extend(format!("${}*{:02X}\r\n", r.replacen(',', "", 1), sum).into_bytes());
		let m = format!("PMTK010,{:03}", i % 1000);
		let sum = m.bytes().fold(0u8, |a, b| a ^ b);
		chunk.extend(format!("${}*{:02X}\r\n", m.replacen(',', "", 1), sum).into_bytes());
		// the name itself cut: "$4807.03812,N,..." (everything before the latitude lost)
		chunk.extend(format!("$4807.03812,N,01131.00077,E,1,08,0.9,545.4,M,46.9,M,,*{:02X}\r\n", i % 256).into_bytes());
		if i % 10 == 9 {
			let out = feed_and_parse(&mut s, &chunk, ProtocolHint::AutoDetectStream);
			fixes += out.matches("48.117").count().min(1);
			chunk.clear();
			let d: serde_json::Value = serde_json::from_str(&diag_take(&mut s.diag)).expect("diag is JSON");
			events += d["events"].as_array().map(|a| a.len()).unwrap_or(0);
			said.push_str(&d["events"].to_string());
			for (k, _) in d["counts"].as_object().into_iter().flatten() {
				said.push_str(k);
				said.push(' ');
			}
		}
	}
	assert!(fixes > 2000, "premise: the parser took the position from the clean sentences ({fixes} reads with it)");
	assert!(said.contains("nmea_unparsed"), "premise: the damage was counted (as unparsed sentences)");
	for bad in ["4807", "03812", "01131", "00077", "48.117", "11.516", "545.4", ",N,", ",E,", "1015", "PUBX00", "PMTK0"] {
		assert!(!said.contains(bad), "diagnostics carry a piece of a sentence ({bad}): {said}");
	}
	assert!(events <= 12, "six hours of the same damage are a handful of events, not one per name: {events} events\n{said}");
}

// Checked: sentence_id on names that are not names - whatever stands where the name should be,
// the id is a known one or "other", never text taken from the packet.
#[test]
fn l21_checked_sentence_id_never_returns_packet_text_for_an_unknown_name() {
	for pkt in [
		"$4807.03812,N,01131.00077,E*00",
		"$GN4807,03812",
		"$PUBX00101530.00,4807.03812",
		"$P4807038,N",
		"$PSMITHFM,secret",
		"$GNXYZ,1,2",
		"!AIVDM,1,1,,A,13aEOK?P00PD2wVMdLDRhgvL289?,0*26",
		"$",
		"",
	] {
		assert_eq!(sentence_id(pkt.as_bytes()), "other", "{pkt}");
	}
	assert_eq!(sentence_id(b"$GNRMC,101530.00,A"), "RMC");
	assert_eq!(sentence_id(b"$PUBX,00,101530.00"), "PUBX");
}
