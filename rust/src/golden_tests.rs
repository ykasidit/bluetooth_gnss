// batray_merge phase 0: the parser's whole output, pinned. The engine move (docs/batray_merge_plan.md
// phase 2) must leave every scenario's output unchanged, byte for byte after canonicalisation.
// Canonical form: one line per output object, keys sorted, wall-clock milliseconds masked.
// Regenerate only on purpose: GOLDEN_WRITE=1 cargo test golden -- then review the diff in rust/golden/.
use clearevo_engine::parser::feed_and_parse;
use clearevo_engine::protocol::ProtocolHint;
use clearevo_engine::State;
use serde_json::Value;
use std::fmt::Write as _;

const GOLDEN_DIR: &str = concat!(env!("CARGO_MANIFEST_DIR"), "/golden");

fn ck(body: &str) -> String {
	let c = body.bytes().fold(0u8, |a, b| a ^ b);
	format!("${body}*{c:02X}\r\n")
}

fn ubx(class: u8, id: u8, payload: &[u8]) -> Vec<u8> {
	let mut f = vec![0xB5, 0x62, class, id, (payload.len() & 0xff) as u8, (payload.len() >> 8) as u8];
	f.extend_from_slice(payload);
	let (mut a, mut b) = (0u8, 0u8);
	for x in &f[2..] {
		a = a.wrapping_add(*x);
		b = b.wrapping_add(a);
	}
	f.push(a);
	f.push(b);
	f
}

/// NAV-PVT, 92 bytes, as test_binary_position.java nav_pvt().
fn nav_pvt(lat: f64, lon: f64, fix_type: u8, flags: u8, hacc_mm: i32) -> Vec<u8> {
	let mut p = vec![0u8; 92];
	p[0..4].copy_from_slice(&123456000u32.to_le_bytes());
	p[4..6].copy_from_slice(&2026u16.to_le_bytes());
	p[6] = 12;
	p[7] = 9;
	p[8] = 10;
	p[9] = 11;
	p[10] = 12;
	p[11] = 0x07;
	p[20] = fix_type;
	p[21] = flags;
	p[23] = 14;
	p[24..28].copy_from_slice(&((lon * 1e7).round() as i32).to_le_bytes());
	p[28..32].copy_from_slice(&((lat * 1e7).round() as i32).to_le_bytes());
	p[32..36].copy_from_slice(&100500i32.to_le_bytes());
	p[36..40].copy_from_slice(&52500i32.to_le_bytes());
	p[40..44].copy_from_slice(&hacc_mm.to_le_bytes());
	p[44..48].copy_from_slice(&2500i32.to_le_bytes());
	p[60..64].copy_from_slice(&5000i32.to_le_bytes());
	p[64..68].copy_from_slice(&9000000i32.to_le_bytes());
	p[76..78].copy_from_slice(&150u16.to_le_bytes());
	ubx(0x01, 0x07, &p)
}

/// RTCM3 frame with a zero CRC (the parser frames it; content is not decoded here).
fn rtcm(msg: u16, len: usize) -> Vec<u8> {
	let mut f = vec![0xD3, ((len >> 8) & 0x03) as u8, (len & 0xff) as u8];
	let mut body = vec![0u8; len];
	if len >= 2 {
		body[0] = (msg >> 4) as u8;
		body[1] = ((msg & 0x0f) << 4) as u8;
	}
	f.extend_from_slice(&body);
	f.extend_from_slice(&crc24q(&f).to_be_bytes()[1..]);
	f
}

fn crc24q(data: &[u8]) -> u32 {
	let mut crc: u32 = 0;
	for b in data {
		crc ^= (*b as u32) << 16;
		for _ in 0..8 {
			crc <<= 1;
			if crc & 0x1000000 != 0 {
				crc ^= 0x1864CFB;
			}
		}
	}
	crc & 0xFFFFFF
}

/// A u-blox style multi-GNSS session: RMC/GGA/GSA/GSV for GPS, GLONASS, Galileo, BeiDou, GST, VTG, GLL,
/// PUBX,00, ZDA, a void epoch, junk between sentences, a bad checksum, a NAV-PVT and RTCM frames.
fn mixed_stream() -> Vec<u8> {
	let mut v = Vec::new();
	let mut t = |s: &str| v.extend_from_slice(ck(s).as_bytes());
	for i in 0..5u32 {
		let hhmmss = format!("1011{:02}.00", 10 + i);
		t(&format!("GNRMC,{hhmmss},A,4807.0380,N,01131.0000,E,0.{i},84.4,031226,,,A,V"));
		t(&format!("GNGGA,{hhmmss},4807.0380,N,01131.0000,E,1,12,0.9,545.4,M,46.9,M,,"));
		t("GNGSA,A,3,02,05,12,15,,,,,,,,,1.5,0.9,1.2,1");
		t("GNGSA,A,3,65,66,,,,,,,,,,,1.5,0.9,1.2,2");
		t("GNGSA,A,3,301,305,,,,,,,,,,,1.5,0.9,1.2,3");
		t("GNGSA,A,3,401,,,,,,,,,,,,1.5,0.9,1.2,4");
		t("GPGSV,2,1,05,02,45,120,40,05,30,200,35,12,60,045,42,15,10,300,20,1");
		t("GPGSV,2,2,05,20,05,100,,1");
		t("GPGSV,1,1,02,02,45,120,38,05,30,200,30,8");
		t("GLGSV,1,1,02,65,50,080,33,66,20,250,28,1");
		t("GAGSV,1,1,02,01,40,140,37,05,25,220,31,7");
		t("GBGSV,1,1,01,01,55,160,36,1");
		t(&format!("GNGST,{hhmmss},1.2,0.8,0.5,30.0,0.6,0.7,1.1"));
		t("GNVTG,84.4,T,,M,0.5,N,0.9,K,A");
		t(&format!("GNGLL,4807.0380,N,01131.0000,E,{hhmmss},A,A"));
		t(&format!("PUBX,00,{hhmmss},4807.03800,N,01131.00000,E,592.3,G3,2.1,3.4,0.9,84.4,0.0,,0.9,1.2,0.8,12,0,0"));
		t("GNZDA,101110.00,03,12,2026,00,00");
	}
	t("GNRMC,101120.00,V,,,,,,,031226,,,N,V");
	t("GNGGA,101120.00,,,,,0,00,99.99,,,,,,");
	v.extend_from_slice(b"\x00\xffjunk$GPXXX,broken\r\n");
	v.extend_from_slice(b"$GPRMC,101121.00,A,4807.0380,N,01131.0000,E,0.5,84.4,031226,,,A*00\r\n");
	v.extend_from_slice(&nav_pvt(48.1173, 11.5167, 3, 0x01, 900));
	v.extend_from_slice(&rtcm(1005, 19));
	v.extend_from_slice(&rtcm(1077, 40));
	v
}

/// Qstarz BLE notifications (qstarz_parser.rs test_qstarz_ble_packet_gps_fixed_w_gsv), one chunk each.
fn qstarz_chunks() -> Vec<Vec<u8>> {
	[
		"03549001faf202ec8b91a34069519fe42eadc740",
		"86f2de6040de4b40aec799435c8fd442480082ff",
		"52001100b81ee53fec51783f0d05013c00000000",
		"054603003b0000410c00130000551100b00000",
	]
	.iter()
	.map(|h| (0..h.len()).step_by(2).map(|i| u8::from_str_radix(&h[i..i + 2], 16).unwrap()).collect())
	.collect()
}

fn demo_track() -> Vec<u8> {
	std::fs::read(concat!(env!("CARGO_MANIFEST_DIR"), "/../assets/demo/demo_track.nmea")).expect("assets/demo/demo_track.nmea")
}

/// Wall-clock milliseconds (the parser stamps *_ts with the current time) -> "<now>".
fn mask(v: &Value) -> Value {
	match v {
		Value::Object(m) => {
			let mut out = serde_json::Map::new();
			let mut keys: Vec<&String> = m.keys().collect();
			keys.sort();
			for k in keys {
				out.insert(k.clone(), mask(&m[k]));
			}
			Value::Object(out)
		}
		Value::Array(a) => Value::Array(a.iter().map(mask).collect()),
		Value::Number(n) if n.as_f64().is_some_and(|x| x > 1.5e12 && x < 4.0e12) && n.as_f64().unwrap().fract() == 0.0 => Value::from("<now>"),
		_ => v.clone(),
	}
}

/// Sorted-key JSON text (serde_json's Map may keep insertion order).
fn canon(v: &Value) -> String {
	match v {
		Value::Object(m) => {
			let mut keys: Vec<&String> = m.keys().collect();
			keys.sort();
			let parts: Vec<String> = keys.iter().map(|k| format!("{}:{}", serde_json::to_string(k).unwrap(), canon(&m[*k]))).collect();
			format!("{{{}}}", parts.join(","))
		}
		Value::Array(a) => format!("[{}]", a.iter().map(canon).collect::<Vec<_>>().join(",")),
		_ => serde_json::to_string(v).unwrap(),
	}
}

/// Feeds `chunks` in order through one State; the canonical text of every output object, then diag().
fn run(chunks: &[Vec<u8>], hint: ProtocolHint) -> String {
	let mut s = State::new();
	let mut out = String::new();
	for c in chunks {
		let r = feed_and_parse(&mut s, c, hint);
		let v: Value = serde_json::from_str(&r).unwrap_or_else(|e| panic!("output is JSON: {e}: {r}"));
		match v {
			Value::Array(a) => {
				for o in a {
					writeln!(out, "{}", canon(&mask(&o))).unwrap();
				}
			}
			other => panic!("output is an array: {other}"),
		}
	}
	writeln!(out, "diag {}", canon(&mask(&serde_json::from_str::<Value>(&clearevo_engine::diag::diag_take(&mut s.diag)).unwrap()))).unwrap();
	out
}

fn split(bytes: &[u8], sizes: &[usize]) -> Vec<Vec<u8>> {
	let mut out = Vec::new();
	let (mut i, mut k) = (0, 0);
	while i < bytes.len() {
		let n = sizes[k % sizes.len()].min(bytes.len() - i);
		out.push(bytes[i..i + n].to_vec());
		i += n;
		k += 1;
	}
	out
}

fn check(name: &str, got: &str) {
	let path = format!("{GOLDEN_DIR}/{name}.txt");
	if std::env::var("GOLDEN_WRITE").is_ok() {
		std::fs::create_dir_all(GOLDEN_DIR).unwrap();
		std::fs::write(&path, got).unwrap();
		return;
	}
	let want = std::fs::read_to_string(&path).unwrap_or_else(|_| panic!("{path} missing: GOLDEN_WRITE=1 cargo test golden"));
	if want != got {
		let fail = format!("{}/target/golden_{name}.got.txt", env!("CARGO_MANIFEST_DIR"));
		std::fs::write(&fail, got).unwrap();
		let line = want.lines().zip(got.lines()).position(|(a, b)| a != b).unwrap_or(want.lines().count().min(got.lines().count()));
		panic!("{name}: parser output changed at line {} (got written to {fail}; diff it against {path})", line + 1);
	}
}

#[test]
fn golden_demo_track() {
	check("demo_track", &run(&[demo_track()], ProtocolHint::AutoDetectStream));
}

#[test]
fn golden_mixed_stream() {
	check("mixed_stream", &run(&[mixed_stream()], ProtocolHint::AutoDetectStream));
}

#[test]
fn golden_qstarz_ble() {
	check("qstarz_ble", &run(&qstarz_chunks(), ProtocolHint::QstarzBleChunk));
}

/// The reads a link delivers are cut anywhere: the output must not depend on where (the pipes
/// change of phase 5 and the engine move cut differently).
#[test]
fn golden_output_does_not_depend_on_read_sizes() {
	for (name, bytes) in [("demo_track", demo_track()), ("mixed_stream", mixed_stream())] {
		let whole = run(&[bytes.clone()], ProtocolHint::AutoDetectStream);
		for sizes in [&[1usize][..], &[7, 3, 64], &[512], &[4096, 1, 2]] {
			assert_eq!(whole, run(&split(&bytes, sizes), ProtocolHint::AutoDetectStream), "{name} cut in {sizes:?}");
		}
	}
}

/// The version keys the outputs carry: a change is a contract change for every reader.
#[test]
fn golden_version_keys() {
	let mixed = run(&[mixed_stream()], ProtocolHint::AutoDetectStream);
	for (k, v) in [("\"status_keys_v\":1", "status_keys_v"), ("\"sats_keys_v\":2", "sats_keys_v"), ("\"used_prns_v\":1", "used_prns_v"), ("\"pvt_keys_v\":1", "pvt_keys_v")] {
		assert!(mixed.contains(k), "{v} missing or changed in the mixed stream output");
	}
}

/// The JNI reset (lib.rs NativeParser_reset): State::reset, then the byte buffer, then a diag session.
fn jni_reset(s: &mut State) {
	s.reset();
	s.buffer.clear();
	clearevo_engine::diag::diag_session(&mut s.diag);
}

/// The JNI reset empties the byte buffer: half a sentence before it never joins bytes after it.
/// (State::reset alone keeps the buffer: the JNI entry clears it; the engine move must keep both.)
#[test]
fn golden_reset_drops_a_held_partial() {
	let mut s = State::new();
	let line = ck("GPRMC,101110.00,A,4807.0380,N,01131.0000,E,0.5,84.4,031226,,,A");
	let (a, b) = line.as_bytes().split_at(20);
	assert_eq!(feed_and_parse(&mut s, a, ProtocolHint::AutoDetectStream), "[]");
	jni_reset(&mut s);
	let r = feed_and_parse(&mut s, b, ProtocolHint::AutoDetectStream);
	assert!(!r.contains("\"status\""), "the tail alone is no sentence: {r}");
	let whole = feed_and_parse(&mut s, line.as_bytes(), ProtocolHint::AutoDetectStream);
	assert!(whole.contains("\"lat\":48.1173"), "a whole sentence after reset parses: {whole}");
}
