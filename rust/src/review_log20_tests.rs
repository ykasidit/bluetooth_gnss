// Review round "log 20" of the trace-log work (commit c40cf34), Rust side. L19 changed nothing
// here; read again for this round: diag.rs (events, sentence_id, digits_masked) and every
// diag_event / diag_first / diag_once caller for a value from the person's position reaching
// the diagnostics Java writes to the trace. No finding met the round's bar; the test below
// PASSES and records what was checked.

use crate::diag::{diag_session, diag_take};
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;

fn cs(body: &str) -> Vec<u8> {
	let x = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${}*{:02X}\r\n", body, x).into_bytes()
}

// Checked: receivers that also send their position in proprietary sentences (u-blox PUBX,00,
// ST PSTMPV, Quectel PQTMPVT), a sentence the parser refuses, one with a bad checksum and one
// cut by the link. Whatever the diagnostics say about them (events and count names), no digit
// run of the position, no field of a sentence and no hemisphere-tagged coordinate is in it,
// and the event list stays short for an hour of it.
#[test]
fn l20_checked_proprietary_and_damaged_position_sentences_leave_no_position_in_diag() {
	let mut stream: Vec<u8> = Vec::new();
	for i in 0..3600u32 {
		let t = format!("{:02}{:02}{:02}.00", 10 + i / 3600, (i / 60) % 60, i % 60);
		stream.extend(cs(&format!("GNRMC,{t},A,4807.03812,N,01131.00077,E,022.4,084.4,071226,,,A")));
		stream.extend(cs(&format!("GNGGA,{t},4807.03812,N,01131.00077,E,1,08,0.9,545.4,M,46.9,M,,")));
		stream.extend(cs(&format!("PUBX,00,{t},4807.03812,N,01131.00077,E,545.4,G3,2.1,2.0,0.007,77.52,0.007,,0.92,1.19,0.77,9,0,0")));
		stream.extend(cs(&format!("PSTMPV,{t},4807.03812,N,01131.00077,E,545.4,0.1,0.2,0.3,1.1,2.2,3.3,4.4,5.5,6.6,7.7,8.8")));
		stream.extend(cs(&format!("PQTMPVT,1,{t},071226,1,3,08,48.11730200,11.51667950,545.4,46.9,0.1,0.2,0.3,84.4,0.9")));
		// refused: a latitude field that is not a number
		stream.extend(cs(&format!("GNRMC,{t},A,48O7.03812,N,01131.00077,E,022.4,084.4,071226,,,A")));
		// a bad checksum, then a sentence cut by the link
		stream.extend(format!("$GNGGA,{t},4807.03812,N,01131.00077,E,1,08,0.9,545.4,M,46.9,M,,*00\r\n").into_bytes());
		stream.extend(format!("$GNRMC,{t},A,4807.038").into_bytes());
	}
	let mut s = State::new();
	diag_session(&mut s.diag);
	let mut said = String::new();
	let mut events = 0usize;
	let mut fixes = 0usize;
	let chunks: Vec<&[u8]> = stream.chunks(97).collect();
	for (i, chunk) in chunks.iter().enumerate() {
		let out = feed_and_parse(&mut s, chunk, ProtocolHint::AutoDetectStream);
		fixes += out.matches("48.117").count().min(1);
		if i % 100 == 99 || i + 1 == chunks.len() {
			let d: serde_json::Value = serde_json::from_str(&diag_take(&mut s.diag)).expect("diag is JSON");
			events += d["events"].as_array().map(|a| a.len()).unwrap_or(0);
			said.push_str(&d["events"].to_string());
			for (k, _) in d["counts"].as_object().into_iter().flatten() {
				said.push_str(k);
				said.push(' ');
			}
		}
	}
	assert!(fixes > 1000, "premise: the parser took the position from the clean sentences ({fixes} reads with it)");
	assert!(!said.is_empty(), "premise: the diagnostics said something about the damage");
	for bad in ["4807", "03812", "01131", "00077", "48.117", "11.516", "545.4", "48O7", ",N,", ",E,"] {
		assert!(!said.contains(bad), "diagnostics carry a piece of the position ({bad}): {said}");
	}
	assert!(events <= 40, "an hour of the same damage is a short event list, not one per sentence: {events} events");
}
