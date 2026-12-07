// Review round "log 22" of the trace-log work (commit 893a098), Rust side. L21 changed nothing
// here. Read for this round, for a way to logcat or to the trace that passes no scrubber:
// every println! / print! / eprintln! / dbg! (all inside #[cfg(test)] modules), Cargo.toml (no
// logging crate: the parser can only speak through NativeParser.diag()), lib.rs (feed_guarded:
// the text of a caught panic is the one free text that leaves the parser), diag.rs clean().
// No finding met the round's bar; the tests below PASS and record what was checked.

use crate::diag::diag_take;
use crate::protocol::ProtocolHint;
use crate::State;
use serde_json::Value;

/// The source without its unit-test module and without comment lines.
fn shipped(src: &str) -> String {
	let cut = src.find("#[cfg(test)]\nmod tests").unwrap_or(src.len());
	src[..cut].lines().filter(|l| !l.trim_start().starts_with("//")).collect::<Vec<_>>().join("\n")
}

// Checked: Rust has no way to write a line by itself. No shipped source prints (a print would
// be a sentence's text outside both scrubbers), and no logging crate is linked: what the
// parser has to say leaves as diag JSON that Java writes through Log.scrub.
#[test]
fn l22_checked_rust_writes_nothing_itself_no_print_and_no_logging_crate() {
	for (name, src) in [
		("lib.rs", include_str!("lib.rs")),
		("diag.rs", include_str!("diag.rs")),
		("utils.rs", include_str!("utils.rs")),
		("protocol.rs", include_str!("protocol.rs")),
		("unified_parser.rs", include_str!("unified_parser.rs")),
		("parser.rs", include_str!("parser.rs")),
		("gnss_parser.rs", include_str!("gnss_parser.rs")),
		("nmea_parser.rs", include_str!("nmea_parser.rs")),
		("ubx_parser.rs", include_str!("ubx_parser.rs")),
		("qstarz_parser.rs", include_str!("qstarz_parser.rs")),
		("api/simple.rs", include_str!("api/simple.rs")),
		("api/mod.rs", include_str!("api/mod.rs")),
	] {
		let code = shipped(src);
		for bad in ["println!", "print!(", "eprintln!", "eprint!(", "dbg!(", "__android_log", "io::stdout", "io::stderr"] {
			assert!(!code.contains(bad), "{name}: shipped code has {bad}");
		}
	}
	let toml = include_str!("../Cargo.toml");
	let deps = &toml[toml.find("[dependencies]").expect("Cargo.toml has dependencies")..];
	for bad in ["android_logger", "android_log", "env_logger", "\nlog ", "\nlog=", "tracing", "oslog"] {
		assert!(!deps.contains(bad), "Cargo.toml links a logging crate ({bad}): the parser must stay silent");
	}
}

// Checked: the one free text that leaves the parser is a caught panic's message, and Rust's own
// string panics QUOTE the string at hand ("byte index 9 is not a char boundary; it is inside
// ... of `$GNGGA,101530.00,4807.03812,N,...`", "byte index 80 is out of bounds of `...`") - for
// the parser that string is a sentence, with the time and the position. An hour of such a
// panic at 1 Hz, the receiver moving: the event carries no run of the time's, the latitude's or
// the longitude's digits, is cut at 120 characters, and the whole hour is one event per panic
// form plus a count (the key masks the numbers, so a moving position is not a new failure).
#[test]
fn l22_checked_a_panic_that_quotes_the_sentence_leaves_no_time_or_position_and_is_one_event() {
	let hook = std::panic::take_hook();
	std::panic::set_hook(Box::new(|_| {}));
	let mut s = State::new();
	let mut all = String::new();
	let mut events = 0u64;
	let mut panics = 0u64;
	let mut long_runs: Vec<String> = Vec::new();
	let mut too_long: Vec<String> = Vec::new();
	for i in 0..3600u32 {
		let t = format!("10{:02}{:02}.00", (i / 60) % 60, i % 60);
		let lat = format!("48{:02}.{:05}", 7 + i / 600, 3812 + i * 7);
		let lon = format!("011{:02}.{:05}", 31 + i / 900, 77 + i * 11);
		let sentence = format!("$GNGGA,{t},{lat},N,{lon},E,1,08,0.9,545.4,M,46.9,M,,*4F");
		let _ = crate::feed_guarded(&mut s, b"x", ProtocolHint::AutoDetectStream, move |_, _, _| {
			if i % 2 == 0 {
				panic!("byte index {} is not a char boundary; it is inside 'é' (bytes 8..10) of `{sentence}`", 9 + i % 5)
			}
			panic!("byte index {} is out of bounds of `{sentence}`", 80 + i % 9)
		});
		if i % 10 == 9 {
			// the watch loop takes the diagnostics every 10 s
			let raw = diag_take(&mut s.diag);
			let v: Value = serde_json::from_str(&raw).expect("diag is JSON");
			events += v["events"].as_array().map(|a| a.len() as u64).unwrap_or(0) + v["events_dropped"].as_u64().unwrap_or(0);
			panics += v["counts"]["panic"].as_u64().unwrap_or(0);
			for e in v["events"].as_array().unwrap() {
				let e = e.as_str().unwrap();
				if e.chars().count() > 120 {
					too_long.push(e.to_string());
				}
				let mut run = 0;
				for c in e.chars() {
					run = if c.is_ascii_digit() { run + 1 } else { 0 };
					if run == 4 {
						long_runs.push(e.to_string());
					}
				}
				all.push_str(e);
				all.push('\n');
			}
		}
	}
	std::panic::set_hook(hook);
	assert_eq!(panics, 3600, "premise: every panic was caught and counted");
	assert!(all.contains("parser panic: byte index"), "premise: the panic is named, so a developer can find it:\n{all}");
	assert!(too_long.is_empty(), "an event is cut at 120 characters: {too_long:?}");
	assert!(long_runs.is_empty(), "a run of 4+ digits (a time, a latitude or a longitude): {long_runs:?}");
	for bad in ["4807", "4808", "0113", "1015", "1030", "03812", "00077"] {
		assert!(!all.contains(bad), "a piece of the time or the position ({bad}) left the parser:\n{all}");
	}
	assert!(events <= 2, "an hour of two panic forms is two events and a count, not one per position: {events} events\n{all}");
}
