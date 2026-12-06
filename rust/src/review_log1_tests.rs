// Review round "log 1" of the trace-log work (commit d0c5d61): failure cases where the parser's
// diagnostics (diag.rs -> NativeParser.diag() -> the watch loop's lines) say nothing, too much,
// or point at nothing. Each test FAILS on d0c5d61. Production code is not changed here.
use crate::diag::diag_take;
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::State;
use serde_json::Value;

fn ck(body: &str) -> String {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n")
}

fn take(s: &mut State) -> (Value, String) {
	let j = diag_take(&mut s.diag);
	(serde_json::from_str(&j).expect("diag is JSON"), j)
}

fn events(v: &Value) -> Vec<String> {
	v["events"].as_array().unwrap().iter().map(|e| e.as_str().unwrap().to_string()).collect()
}

fn total_counts(v: &Value) -> u64 {
	v["counts"].as_object().unwrap().values().map(|n| n.as_u64().unwrap_or(0)).sum()
}

// L1-R1  rust/src/lib.rs:127-129 (feed_guarded) + diag.rs:25 (diag_event).
// Scenario: a receiver whose data makes the parser panic on every read (a dependency bug on one
// sentence the receiver repeats at 10 Hz). Every caught panic is its own event: 16 are kept per
// take and the rest come back as "N more events not kept", so the watch loop writes 17 lines
// every 10 s for as long as the receiver is connected (about 147,000 lines a day). The house
// rule is one line per change plus a count ("panic" is already counted); the flood pushes the
// start header and the real story out of the Log page's 10000 lines and the issue's tail.
#[test]
fn l1_r1_a_repeating_panic_is_one_event_not_one_per_read() {
	let hook = std::panic::take_hook();
	std::panic::set_hook(Box::new(|_| {}));
	let mut s = State::new();
	for _ in 0..100 {
		let _ = crate::feed_guarded(&mut s, b"x", ProtocolHint::AutoDetectStream, |_, _, _| panic!("index out of bounds: the len is 58 but the index is 58"));
	}
	std::panic::set_hook(hook);
	let (v, raw) = take(&mut s);
	assert_eq!(v["counts"]["panic"].as_u64(), Some(100), "{raw}");
	let n = events(&v).iter().filter(|e| e.contains("parser panic")).count();
	assert!(n <= 1, "the same panic 100 times gave {n} events (+{} dropped) in one take: {raw}", v["events_dropped"]);
}

// L1-R2  rust/src/parser.rs:38-87 (feed_qstarz_ble_chunk) and qstarz_parser.rs:134-141.
// Scenario: a Qstarz BLE receiver (the app's own BLE mode) whose chunks never match the packet
// pattern (other firmware, a lost notification shifting the 4-chunk window) or whose assembled
// packet binrw refuses: every chunk returns "[]" and nothing is counted. The person sees
// "connected, no position"; the heartbeat says "parser: nothing parsed" - the same text as for a
// receiver that sends nothing at all - and no event names Qstarz. diag.rs covers the NMEA/UBX
// stream only.
#[test]
fn l1_r2_qstarz_chunks_that_never_parse_are_counted() {
	let mut s = State::new();
	for i in 0..400u32 {
		// 20-byte chunks whose first byte is never a fix status 1..3: the pattern never matches
		let chunk = [0x55u8 ^ (i as u8 & 0xF0); 20];
		assert_eq!(feed_and_parse(&mut s, &chunk, ProtocolHint::QstarzBleChunk), "[]");
	}
	let (v, raw) = take(&mut s);
	assert!(total_counts(&v) > 0 || !events(&v).is_empty(), "400 Qstarz chunks, none parsed, and the diagnostics are empty: {raw}");
}

// L1-R3  rust/src/nmea_parser.rs:607 (catch_unwind around nmea 0.7 satellites(), unwrap_or_default).
// Scenario: more than 58 satellites in view (four constellations, normal in Asia): satellites()
// panics on every RMC, the panic is caught and replaced by an empty list - silently. The person
// reports "satellites in view / signal levels are wrong or missing"; the trace has no line and
// no count for it (the outer feed_guarded panic count stays 0, every sentence counts nmea_ok).
#[test]
fn l1_r3_the_caught_satellites_panic_is_reported() {
	fn gsv_line(talker: &str, total: usize, idx: usize, n_view: usize, prns: &[u32]) -> String {
		let mut body = format!("{talker}GSV,{total},{idx},{n_view:02}");
		for p in prns {
			body += &format!(",{p:02},45,090,40");
		}
		ck(&body)
	}
	let mut s = State::new();
	let mut data = String::new();
	for (t, base) in [("GP", 1u32), ("GL", 65), ("GA", 1), ("GB", 1)] {
		for page in 0..4 {
			let prns: Vec<u32> = (0..4).map(|k| base + (page * 4 + k) as u32).collect();
			data += &gsv_line(t, 4, page + 1, 16, &prns);
		}
	}
	data += "$GPRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W*6A\r\n";
	// the premise: satellites() really panics on this input
	let mut probe = nmea::Nmea::default();
	for l in data.lines() {
		let _ = probe.parse(l);
	}
	let hook = std::panic::take_hook();
	std::panic::set_hook(Box::new(|_| {}));
	let panics = std::panic::catch_unwind(std::panic::AssertUnwindSafe(|| probe.satellites().len())).is_err();
	let _ = feed_and_parse(&mut s, data.as_bytes(), ProtocolHint::AutoDetectStream);
	std::panic::set_hook(hook);
	assert!(panics, "premise: nmea satellites() panics with 64 satellites");
	let (v, raw) = take(&mut s);
	let named = v["counts"].as_object().unwrap().keys().any(|k| k.contains("sat") || k.contains("panic"))
		|| events(&v).iter().any(|e| e.to_lowercase().contains("satellite"));
	assert!(named, "satellites() panicked and was swallowed; the diagnostics do not say so: {raw}");
}

// L1-R4  rust/src/diag.rs:35-41 (diag_first: `seen` capped at 256, never aged) with
// diag.rs:118-125 (sentence_id takes any three capitals at bytes 3..6).
// Scenario: a noisy link for a long session (days in a car): damaged sentences whose id bytes
// became other capitals each fail under a new id, each a new "first ... on XYZ" event (a line
// each, 256 of them), and once 256 pairs are stored NO first-event fires again until the next
// link: when the receiver later sends an RMC the parser refuses (the real cause of "no
// position"), the trace never names it - only a count at the heartbeat.
#[test]
fn l1_r4_damaged_ids_do_not_use_up_the_first_events() {
	let mut s = State::new();
	let mut junk_events = 0;
	let letters: Vec<char> = ('A'..='Z').collect();
	for i in 0..300usize {
		let id: String = [letters[i % 26], letters[(i / 26) % 26], 'Q'].iter().collect();
		// a body with a wrong checksum under a made-up id
		let line = format!("$GP{id},123519,A*00\r\n");
		let _ = feed_and_parse(&mut s, line.as_bytes(), ProtocolHint::AutoDetectStream);
		if i % 10 == 9 {
			junk_events += events(&take(&mut s).0).len();
		}
	}
	// on d0c5d61 each damaged id was its own event (300); fixed, they share one "other" key
	assert!(junk_events >= 1 && junk_events <= 2, "damaged ids: {junk_events} events");
	let refused = ck("GPRMC,12x519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W");
	let _ = feed_and_parse(&mut s, refused.as_bytes(), ProtocolHint::AutoDetectStream);
	let (v, raw) = take(&mut s);
	assert_eq!(v["counts"]["nmea_refused"].as_u64(), Some(1), "premise: the RMC is refused: {raw}");
	assert!(
		events(&v).iter().any(|e| e.contains("nmea_refused") && e.contains("RMC")),
		"after {junk_events} events for damaged ids, the first refused RMC of the session is not named: {raw}"
	);
}

// L1-R5  rust/src/diag.rs:118-125 (sentence_id) used at gnss_parser.rs:65,76.
// Scenario: a u-blox receiver in PUBX mode (the app parses $PUBX,00) on a weak link: the PUBX
// sentence fails its checksum. The id is read from bytes 3..6 ("BX,"), which is not three
// capitals, so the event is "first nmea_checksum on ?" - every proprietary sentence with a
// 4-letter or digit id ($PUBX, $PMTK001, $PQTM..) collapses into "?", and one "?" event hides
// all later ones. The line points at nothing.
#[test]
fn l1_r5_a_failing_pubx_sentence_is_named() {
	let mut s = State::new();
	let bad = b"$PUBX,00,081350.00,4717.113210,N,00833.915187,E,546.589,G3,2.1,2.0,0.007,77.52,0.007,,0.92,1.19,0.77,9,0,0*00\r\n";
	let _ = feed_and_parse(&mut s, bad, ProtocolHint::AutoDetectStream);
	let (v, raw) = take(&mut s);
	let ev = events(&v);
	assert_eq!(ev.len(), 1, "premise: one first-event: {raw}");
	assert!(ev[0].contains("PUBX") || ev[0].contains("UBX"), "the event does not say which sentence: {raw}");
	assert!(!raw.contains("4717") && !raw.contains("00833"), "position in the diagnostics: {raw}");
}
