// The Live data rows the page gets (docs/live_data_spec.md): made by the pinned engine from a few epochs of the golden
// stream, a damaged line, junk, corrections and a sent command, kept in test/vectors/live_rows.json and read by
// panels/test/live_rows_contract.test.mjs. LIVE_ROWS_WRITE=1 cargo test live_rows, then review the diff.
use clearevo_engine::inspect;
use clearevo_engine::parser::feed_and_parse;
use clearevo_engine::protocol::ProtocolHint;
use clearevo_engine::State;

#[test]
fn live_rows_for_the_page_are_the_kept_ones() {
	let golden = include_str!("../golden/mixed_stream.txt");
	let mut st = State::new();
	st.diag.insp = Some(Box::default());
	let mut ring = inspect::Ring::default();
	let mut t = 1_798_000_000_000u64;
	let mut feed = |st: &mut State, ring: &mut inspect::Ring, b: &[u8]| {
		t += 20;
		if let Some(p) = st.diag.insp.as_mut() {
			p.now_ms = t;
		}
		feed_and_parse(st, b, ProtocolHint::AutoDetectStream);
		if let Some(p) = st.diag.insp.as_mut() {
			inspect::ring_add(ring, inspect::take(p));
		}
	};
	let lines: Vec<String> = golden
		.lines()
		.filter_map(|l| serde_json::from_str::<serde_json::Value>(l).ok())
		.filter_map(|v| v["nmea"].as_str().map(|s| format!("{s}\r\n")))
		.take(48)
		.collect();
	assert_eq!(lines.len(), 48, "premise");
	for l in &lines {
		feed(&mut st, &mut ring, l.as_bytes());
	}
	feed(&mut st, &mut ring, b"$GNGGA,101113.00,4807.0380,N,01131.0000,E,1,12,0.9,999.4,M,46.9,M,,*00\r\n");
	feed(&mut st, &mut ring, b"\x01\x02junk\r\n");
	feed(&mut st, &mut ring, b"$XXABC,1,2*00\r\n");
	for l in &lines[..16] {
		feed(&mut st, &mut ring, l.as_bytes());
	}
	let out = inspect::ring_rows(&ring, -1, 0, 1000);
	let text = serde_json::to_string(&out).unwrap().replace("],[", "],\n[") + "\n";
	let path = concat!(env!("CARGO_MANIFEST_DIR"), "/../test/vectors/live_rows.json");
	if std::env::var_os("LIVE_ROWS_WRITE").is_some() {
		std::fs::write(path, &text).unwrap();
	}
	assert_eq!(std::fs::read_to_string(path).unwrap_or_default(), text, "LIVE_ROWS_WRITE=1 cargo test live_rows, then review the diff");
}
