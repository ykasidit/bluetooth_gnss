// Review round "log 2" of the trace-log work (commit ca580d6): failure cases where the parser's
// diagnostics (diag.rs -> NativeParser.diag() -> the watch loop's lines) still say too much,
// the wrong thing, or nothing. Each test FAILS on ca580d6. Production code is not changed here.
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

// L2-R1  rust/src/lib.rs:131-134 (feed_guarded: the once-key is the first 60 chars of the panic
// text) with diag.rs:41-47 (diag_once) and :92-110 (clean masks only runs of 4+ digits).
// Scenario: the L1-R1 fix holds only when the panic text is identical every time. Rust's own
// panic texts carry the numbers of the data at hand: "index out of bounds: the len is 58 but
// the index is 61", "range end index 37 out of range for slice of length 20", "byte index 7 is
// not a char boundary". A receiver whose data trips such a panic on every read, with a length
// that varies (satellite count, packet length), makes every text a new key: one event per
// panic again until the 256-key set is full - 16 lines + "N more events not kept" per 10 s.
// One fault, one line (plus the count) is the rule.
#[test]
fn l2_r1_a_repeating_panic_whose_text_carries_a_changing_number_is_one_event() {
	let hook = std::panic::take_hook();
	std::panic::set_hook(Box::new(|_| {}));
	let mut s = State::new();
	for i in 0..100usize {
		let _ = crate::feed_guarded(&mut s, b"x", ProtocolHint::AutoDetectStream, move |_, _, _| {
			panic!("index out of bounds: the len is {} but the index is {}", 58 + i % 40, 59 + i % 40)
		});
	}
	std::panic::set_hook(hook);
	let (v, raw) = take(&mut s);
	assert_eq!(v["counts"]["panic"].as_u64(), Some(100), "{raw}");
	let n = events(&v).iter().filter(|e| e.contains("parser panic")).count() as u64 + v["events_dropped"].as_u64().unwrap_or(0);
	assert!(n <= 2, "the same index panic 100 times (only its numbers differ) gave {n} events in one take: {raw}");
}

// L2-R2  rust/src/gnss_parser.rs:80-83 (every Err of parse_nmea_pkt is a diag_first with
// error_kind) with diag.rs:69-87 (error_kind: anything unnamed is "nmea_unparsed").
// Scenario: a receiver indoors or just switched on - the most common "connected but no
// position". u-blox and MediaTek receivers then send, with correct checksums, "$GPGSV,1,1,00"
// (no satellites in view) and "$GPGLL,,,,,,V,N" (no position). The nmea crate refuses both, so
// the trace says "parser: first nmea_unparsed on GSV" / "... on GLL" and every heartbeat counts
// nmea_unparsed=N: the log points at the parser, and at a damaged link, for a receiver that is
// simply reporting "no sky". These are valid sentences; they must not be counted with the
// unparseable ones.
#[test]
fn l2_r2_valid_no_sky_sentences_are_not_reported_as_unparsed() {
	let mut s = State::new();
	for _ in 0..60 {
		for b in ["GPRMC,,V,,,,,,,,,,N", "GPGGA,,,,,,0,00,99.99,,,,,,", "GPGSA,A,1,,,,,,,,,,,,,99.99,99.99,99.99", "GPGSV,1,1,00", "GPGLL,,,,,,V,N"] {
			let _ = feed_and_parse(&mut s, ck(b).as_bytes(), ProtocolHint::AutoDetectStream);
		}
	}
	let (v, raw) = take(&mut s);
	let unparsed = v["counts"]["nmea_unparsed"].as_u64().unwrap_or(0);
	let ev = events(&v);
	assert!(
		unparsed == 0 && !ev.iter().any(|e| e.contains("nmea_unparsed")),
		"60 s of a receiver without sky view (valid sentences, good checksums) is reported as {unparsed} unparsed sentences, events {ev:?}: {raw}"
	);
}

// L2-R3  rust/src/gnss_parser.rs:73-79 (a parsed sentence is "nmea_ok", whatever it says).
// Scenario: the same receiver without a fix for a whole session (antenna unplugged, a tablet
// under a metallised windscreen). Every RMC is void (status V), every GGA has quality 0. The
// diagnostics are the parser's only words in the trace, and they read exactly like a healthy
// session: nmea_ok=N. Nothing in Rust counts "RMC without a valid fix", and (see the Java test
// l2_j7) nothing in Java writes it either, so the trace cannot tell "receiver had no fix" from
// "fixes arrived and Android did not take them". A count is enough (mechanism low).
#[test]
fn l2_r3_a_session_without_a_fix_is_told_apart_from_a_healthy_one() {
	let mut s = State::new();
	for i in 0..60 {
		let t = format!("1235{:02}.00", i);
		for b in [format!("GPRMC,{t},V,,,,,,,230394,,,N"), format!("GPGGA,{t},,,,,0,00,99.99,,,,,,")] {
			let _ = feed_and_parse(&mut s, ck(&b).as_bytes(), ProtocolHint::AutoDetectStream);
		}
	}
	let (v, raw) = take(&mut s);
	let named = v["counts"].as_object().unwrap().keys().any(|k| {
		let k = k.to_ascii_lowercase();
		k.contains("void") || k.contains("no_fix") || k.contains("nofix") || k.contains("invalid")
	}) || events(&v).iter().any(|e| {
		let e = e.to_ascii_lowercase();
		e.contains("void") || e.contains("no fix") || e.contains("no_fix")
	});
	assert!(named, "60 void RMC + 60 GGA with quality 0 and the diagnostics are those of a healthy session: {raw}");
}

// L2-R4  rust/src/parser.rs:38-48 (feed_qstarz_ble_chunk: "no packet" is counted only while
// four chunks are held) with :84-87 (parse_qstarz_pkt returned "" -> "[]", after the chunks
// were already taken out of the buffer).
// Scenario: L1-R2 named two cases; the fix covers one. When the chunk pattern matches but the
// assembled packet is one binrw refuses (a firmware whose middle chunk is shorter, a lost
// notification that leaves a short packet), the chunks are consumed, the buffer no longer holds
// four, and nothing is counted but qstarz_chunks: no event, no count of refused packets. The
// person sees "connected, no position" on a Qstarz BLE receiver and the trace has no line.
#[test]
fn l2_r4_a_qstarz_packet_the_parser_refuses_is_counted() {
	let mut s = State::new();
	let mut first = vec![0u8; 20];
	first[0] = 3; // fix status 3D: the pattern's first byte
	let second = vec![0u8; 2]; // short middle chunk: the assembled packet is too short to read
	let third = vec![0u8; 18]; // [16], [17] zero: a 3-chunk packet
	let mut out_all = String::new();
	for _ in 0..100 {
		for c in [&first, &second, &third] {
			out_all.push_str(&feed_and_parse(&mut s, c, ProtocolHint::QstarzBleChunk));
		}
	}
	let (v, raw) = take(&mut s);
	assert!(!out_all.contains("fix_status"), "premise: none of these packets parsed");
	assert!(v["counts"]["qstarz_chunks"].as_u64().unwrap_or(0) >= 300, "premise: the chunks were seen: {raw}");
	let told = v["counts"].as_object().unwrap().iter().any(|(k, n)| k != "qstarz_chunks" && n.as_u64().unwrap_or(0) > 0) || !events(&v).is_empty();
	assert!(told, "100 assembled Qstarz packets were refused and the diagnostics have neither a count nor an event for it: {raw}");
}
