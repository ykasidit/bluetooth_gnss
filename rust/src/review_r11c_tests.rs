// Review round R11, reviewer C: the parser read with fresh eyes (nmea_parser, qstarz chunks,
// the JNI path). Each test failed on 14cb232 for the reason its comment gives.
use crate::nmea_parser::{PARAMS_MAX, SHAPE_KEYS_MAX};
use crate::parser::feed_and_parse;
use crate::protocol::ProtocolHint;
use crate::{feed_guarded, State};
use serde_json::Value;

fn ck(body: &str) -> String {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n")
}

fn feed(s: &mut State, text: &str) -> Vec<Value> {
	let out = feed_guarded(s, text.as_bytes(), ProtocolHint::AutoDetectStream, feed_and_parse);
	serde_json::from_str(&out).unwrap()
}

fn panics(s: &State) -> u64 {
	s.diag.counts.get("panic").copied().unwrap_or(0)
}

fn hex(h: &str) -> Vec<u8> {
	let c: String = h.chars().filter(|c| c.is_ascii_hexdigit()).collect();
	(0..c.len()).step_by(2).map(|i| u8::from_str_radix(&c[i..i + 2], 16).unwrap()).collect()
}

fn qstarz(s: &mut State, chunk: &[u8]) -> Vec<Value> {
	let out = feed_guarded(s, chunk, ProtocolHint::QstarzBleChunk, feed_and_parse);
	serde_json::from_str(&out).unwrap()
}

// ---- R11-C1: a Qstarz chunk window that starts mid-packet ----

// The no-fix capture of qstarz_parser.rs, its g-sensor z as 0x0103 (1.012 g, a unit lying flat).
const Q1: &str = "01547801 00000000 00000080 00000000 00000080";
const Q2: &str = "85f2de60 61a6fd3f 00000000 14aeca42 6800a9ff";
const Q3: &str = "03011400 00000000 00000000 0d00003c 00000000";
const Q4: &str = "05460300 3b000041 0c001300 00551100 b00000";

/// Notifications start at the packet's third chunk: the window [c3, c4, c1, c2] has 3 as its
/// first byte (the g-sensor's low byte) and zeros where the third chunk's padding is (the
/// longitude of a receiver without a fix). It was taken as a packet: "3D" at latitude 0.0,
/// and again for every packet while the sensor kept that value - the real packets never parsed.
#[test]
fn r11c1_a_window_that_starts_at_the_third_chunk_is_not_a_fix() {
	let mut s = State::new();
	let chunks = [hex(Q3), hex(Q4), hex(Q1), hex(Q2)];
	let mut out = Vec::new();
	for _ in 0..6 {
		for c in &chunks {
			out.extend(qstarz(&mut s, c));
		}
	}
	assert!(out.len() >= 5, "the real packets are parsed once the window lines up: {}", out.len());
	for o in &out {
		assert_eq!(o["fix_status"], 1, "the receiver has no fix: {o}");
		assert_eq!(o["battery_percent"], 60, "the real packet's own fields: {o}");
	}
}

/// The first chunk of a packet is lost: [c2, c3, c4, c1'] starts with the timestamp's low byte
/// (3 for one second in 256) and has the tail chunk third.
#[test]
fn r11c1_a_window_after_a_lost_first_chunk_is_not_a_fix() {
	let mut s = State::new();
	let c2 = hex("03f2de60 61a6fd3f 00000000 14aeca42 6800a9ff");
	let c4 = hex("05460300 3b000041 0c001300 00551100 000000"); // third satellite slot empty
	let mut out = Vec::new();
	for c in [&c2, &hex(Q3), &c4, &hex(Q1), &c2, &hex(Q3), &c4] {
		out.extend(qstarz(&mut s, c));
	}
	assert_eq!(out.len(), 1, "only the whole second packet: {out:?}");
	assert_eq!(out[0]["fix_status"], 1);
	assert_eq!(out[0]["battery_percent"], 60);
}

// ---- R11-C2: GNS altitude ----

fn epoch(s: &mut State, i: u32, gns_alt: &str) -> Value {
	feed(s, &ck(&format!("GNGGA,12351{i}.00,4807.03800,N,01131.00000,E,1,08,0.9,1100.5,M,46.9,M,,")));
	feed(s, &ck(&format!("GNGNS,12351{i}.00,4807.03800,N,01131.00000,E,AA,08,0.9,{gns_alt},46.9,,")));
	let o = feed(s, &ck(&format!("GNRMC,12351{i}.00,A,4807.03800,N,01131.00000,E,022.4,084.4,230394,,,A")));
	o.last().expect("the RMC").get("state").expect("its state").clone()
}

/// GNS is merged into the same parser state as GGA (nmea 0.7 merge_gns_data), after it when the
/// receiver sends it after: its altitude went out unchecked. "1100.5" with "00" dropped by the
/// link keeps the checksum and read 11.5 m.
#[test]
fn r11c2_a_spliced_gns_altitude_is_not_sent() {
	let mut s = State::new();
	for i in 0..4 {
		assert_eq!(epoch(&mut s, i, "1100.5")["alt"], 1100.5);
	}
	let st = epoch(&mut s, 4, "11.5");
	assert_ne!(st["alt"], 11.5, "a lone jump of 1089 m in one second");
	assert!(st["alt"].is_null() || st["alt"] == 1100.5, "unknown or the last good one: {}", st["alt"]);
	assert_eq!(st["lat"], 48.1173, "the fix itself is never withheld");
	// the next clean epoch is taken again
	assert_eq!(epoch(&mut s, 5, "1100.7")["alt"], 1100.7_f32 as f64);
}

#[test]
fn r11c2_gns_numbers_keep_the_strict_format() {
	let mut s = State::new();
	for alt in ["1e400", "inf", "nan", "+5", "5e2", "0x10"] {
		let o = feed(&mut s, &ck(&format!("GNGNS,123519.00,4807.03800,N,01131.00000,E,AA,08,0.9,{alt},46.9,,")));
		assert!(o.is_empty(), "altitude {alt} is not a GNS number: {o:?}");
	}
	// a real one, also without a fix (empty position)
	assert_eq!(feed(&mut s, &ck("GNGNS,123519.00,4807.03800,N,01131.00000,E,AA,08,0.9,-12.5,46.9,,")).len(), 1);
	assert_eq!(feed(&mut s, &ck("GNGNS,123520.00,,,,,NN,00,99.99,,,,")).len(), 1);
	assert_eq!(panics(&s), 0);
}

// ---- R11-C3: one line that reset the parser ----

const RMC: &str = "GNRMC,123519.00,A,4807.03800,N,01131.00000,E,022.4,084.4,230394,,,A";

/// nmea 0.7 keeps 18 satellite ids of a GSA and unwraps the push of the 19th: a panic, caught,
/// and the whole parser state (counts, shape locks, tracks, satellites) was reset.
#[test]
fn r11c3_a_gsa_with_more_than_18_satellite_fields_resets_nothing() {
	let mut s = State::new();
	feed(&mut s, &ck(RMC));
	let ids = |n: usize| (1..=n).map(|i| format!("{i:02}")).collect::<Vec<_>>().join(",");
	for n in [19, 20, 40] {
		let o = feed(&mut s, &ck(&format!("GNGSA,A,3,{},1.5,0.9,1.2,1", ids(n))));
		assert!(o.is_empty(), "{n} ids are refused: {o:?}");
		// empty fields count as well
		feed(&mut s, &ck(&format!("GNGSA,A,3,01,02{}1.5,0.9,1.2,1", ",".repeat(n))));
	}
	assert_eq!(panics(&s), 0);
	assert_eq!(s.params["GN_RMC_count"], 1, "the state is still there");
	// 18, the most the crate holds, and the usual 12 are still read
	assert_eq!(feed(&mut s, &ck(&format!("GNGSA,A,3,{},1.5,0.9,1.2,1", ids(18)))).len(), 1);
	assert_eq!(feed(&mut s, &ck("GNGSA,A,3,01,02,03,04,05,06,07,08,,,,,1.5,0.9,1.2,1")).len(), 1);
	assert_eq!(s.params["GP_n_sats_used"], 8);
}

/// A talker of two 3-byte characters put byte 6 of the line inside the second one: the slice
/// for the shape key panicked (caught, parser reset).
#[test]
fn r11c3_a_talker_that_is_not_ascii_resets_nothing() {
	let mut s = State::new();
	feed(&mut s, &ck(RMC));
	for body in [
		"\u{20ac}\u{20ac}RMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W",
		"G\u{20ac}RMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W",
		"G\u{20ac}GGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,",
		"G\u{20ac}GST,123519,1.0,2.0,3.0,4.0,5.0,6.0,7.0",
		"G\u{20ac}GNS,123519.00,4807.03800,N,01131.00000,E,AA,08,0.9,5.0,46.9,,",
	] {
		feed(&mut s, &ck(body));
	}
	assert_eq!(panics(&s), 0);
	assert_eq!(s.params["GN_RMC_count"], 1);
}

// ---- R11-C4: state that grew with every new talker / sentence id ----

/// Every talker + id pair seen added keys to `params`, which goes out whole with every RMC,
/// and every RMC / GGA talker added entries to the shape and track maps: no bound.
#[test]
fn r11c4_new_talkers_and_ids_do_not_grow_the_state_without_bound() {
	let mut s = State::new();
	for a in b'A'..=b'Z' {
		for b in b'A'..=b'Z' {
			let t = format!("{}{}", a as char, b as char);
			feed(&mut s, &ck(&format!("{t}TXT,01,01,02,x")));
			feed(&mut s, &ck(&format!("{t}GLL,4807.03800,N,01131.00000,E,123519.00,A,A")));
			feed(&mut s, &ck(&format!("{t}GGA,123519.00,4807.03800,N,01131.00000,E,1,08,0.9,545.4,M,46.9,M,,")));
			feed(&mut s, &ck(&format!("{t}RMC,123519.00,A,4807.03800,N,01131.00000,E,022.4,084.4,230394,,,A")));
		}
	}
	assert!(s.params.len() <= PARAMS_MAX + 64, "params holds {} keys", s.params.len());
	assert!(s.shapes.keys() <= SHAPE_KEYS_MAX, "shape maps hold {} keys", s.shapes.keys());
	assert_eq!(panics(&s), 0);
	// a receiver's own talker is still read, its fix sent, and its time is the one Java reads
	let o = feed(&mut s, &ck("GNRMC,123520.00,A,4807.03800,N,01131.00000,E,022.4,084.4,230394,,,A"));
	let st = &o.last().expect("the RMC")["state"];
	assert_eq!(st["lat"], 48.1173);
	assert_eq!(st["ANY_rmc_ts"], 764426120000u64);
}

/// The usual talkers of one receiver are far below the bound: nothing of theirs is left out.
#[test]
fn r11c4_a_full_receiver_keeps_every_key() {
	let mut s = State::new();
	for t in ["GP", "GL", "GA", "GB", "GQ", "GI", "GN"] {
		for body in [
			format!("{t}GGA,123519.00,4807.03800,N,01131.00000,E,1,08,0.9,545.4,M,46.9,M,,"),
			format!("{t}GSA,A,3,01,02,03,04,05,06,07,08,,,,,1.5,0.9,1.2"),
			format!("{t}RMC,123519.00,A,4807.03800,N,01131.00000,E,022.4,084.4,230394,,,A"),
		] {
			assert_eq!(feed(&mut s, &ck(&body)).len(), 1, "{body}");
		}
		assert_eq!(s.params[&format!("{t}_RMC_count")], 1);
		assert_eq!(s.params[&format!("{t}_rmc_ts")], 764426119000u64);
		assert!(s.params.contains_key(&format!("{t}_fix_quality")));
	}
	assert!(s.params.len() < PARAMS_MAX / 2, "{}", s.params.len());
}

// ---- no finding: mutated sentences with a valid checksum reach the crate's parsers ----

fn rng(seed: &mut u64) -> u64 {
	*seed ^= *seed << 13;
	*seed ^= *seed >> 7;
	*seed ^= *seed << 17;
	*seed
}

#[test]
fn r11c_mutated_sentences_with_a_valid_checksum_never_panic() {
	let bodies = [
		"GNGGA,123519.00,4807.03800,N,01131.00000,E,1,08,0.9,545.4,M,46.9,M,1.2,0101",
		"GNRMC,123519.00,A,4807.03800,N,01131.00000,E,022.4,084.4,230394,003.1,W,A,V",
		"GNGSA,A,3,01,02,03,04,05,06,07,08,,,,,1.5,0.9,1.2,1",
		"GPGSV,3,1,12,02,30,352,41,05,67,295,38,06,18,039,28,09,03,049,37,1",
		"GNVTG,084.4,T,,M,0.206,N,0.382,K,A",
		"GNGLL,4807.03800,N,01131.00000,E,123519.00,A,A",
		"GNGNS,123519.00,4807.03800,N,01131.00000,E,AA,08,0.9,545.4,46.9,,",
		"GNGST,123519.00,1.2,0.5,0.4,45.0,0.6,0.7,1.1",
		"GNZDA,123519.00,23,03,1994,00,00",
		"PUBX,00,035231.00,0641.64673,N,10137.05675,E,19.144,G3,1.2,2.2,0.015,0.00,0.037,,0.51,0.93,0.58,26,0,0",
		"GNTXT,01,01,02,hello",
		"GNGBS,123519.00,1.1,1.2,1.3,,,,",
		"PGRMZ,2282,f,3",
	];
	let alphabet = b"0123456789.,-+eEnaifNSEWAV*$ M\xe2\x82\xac";
	let mut seed = 0x1234_5678_9abc_def1u64;
	let mut s = State::new();
	let t0 = std::time::Instant::now();
	for _ in 0..200_000u32 {
		let mut b = bodies[(rng(&mut seed) % bodies.len() as u64) as usize].as_bytes().to_vec();
		for _ in 0..1 + rng(&mut seed) % 3 {
			let i = (rng(&mut seed) % b.len() as u64) as usize;
			match rng(&mut seed) % 4 {
				0 => b[i] = alphabet[(rng(&mut seed) % alphabet.len() as u64) as usize],
				1 if b.len() > 1 => {
					b.remove(i);
				}
				2 => b.insert(i, alphabet[(rng(&mut seed) % alphabet.len() as u64) as usize]),
				_ => {
					let d = b[i];
					for _ in 0..rng(&mut seed) % 40 {
						b.insert(i, d);
					}
				}
			}
		}
		let c = b.iter().fold(0u8, |a, x| a ^ x);
		let mut line = vec![b'$'];
		line.extend_from_slice(&b);
		line.extend_from_slice(format!("*{c:02X}\r\n").as_bytes());
		let out = feed_guarded(&mut s, &line, ProtocolHint::AutoDetectStream, feed_and_parse);
		assert_eq!(panics(&s), 0, "panic on {:?}", String::from_utf8_lossy(&line));
		let v: Value = serde_json::from_str(&out).expect("JSON out");
		// what goes to Java as a position is finite and in range, or absent
		for o in v.as_array().into_iter().flatten() {
			for k in ["lat", "lon"] {
				let x = &o["state"][k];
				assert!(x.is_null() || x.as_f64().is_some_and(|f| f.abs() <= 180.0), "{k} {x}");
			}
		}
		assert!(s.buffer.len() <= 1100, "bytes held: {}", s.buffer.len());
	}
	assert!(s.params.len() <= PARAMS_MAX + 64, "{}", s.params.len());
	assert!(s.shapes.keys() <= SHAPE_KEYS_MAX);
	assert!(t0.elapsed().as_secs() < 60, "{:?}", t0.elapsed());
}

/// Random chunks under the Qstarz hint, chunk lengths as a BLE link gives them: never a panic,
/// never more than four chunks held.
#[test]
fn r11c_random_qstarz_chunks_never_panic() {
	let mut seed = 0x0bad_5eed_1234_5678u64;
	let mut s = State::new();
	for _ in 0..200_000u32 {
		let len = [0usize, 1, 17, 18, 19, 20, 20, 20, 244][(rng(&mut seed) % 9) as usize];
		let mut c: Vec<u8> = (0..len).map(|_| rng(&mut seed) as u8).collect();
		if len > 0 && rng(&mut seed) % 2 == 0 {
			c[0] = 1 + (rng(&mut seed) % 3) as u8;
		}
		if len >= 20 && rng(&mut seed) % 2 == 0 {
			c[16..20].fill(0);
		}
		let out = feed_guarded(&mut s, &c, ProtocolHint::QstarzBleChunk, feed_and_parse);
		assert!(serde_json::from_str::<Value>(&out).is_ok());
		assert!(s.qstarz_buf.len() <= 4);
	}
	assert_eq!(panics(&s), 0);
}
