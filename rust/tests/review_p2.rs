// Review of batray_merge phase 2 (the parsers moved to clearevo_engine; rust/ is JNI glue).
// Source checks only: a cdylib cannot be linked by an integration test. Each test FAILS on
// 9142264; the reason is beside it.
use std::path::Path;

const ROOT: &str = concat!(env!("CARGO_MANIFEST_DIR"), "/..");

fn read(rel: &str) -> String {
	std::fs::read_to_string(format!("{ROOT}/{rel}")).unwrap_or_else(|e| panic!("{rel}: {e}"))
}

fn shipped(src: &str) -> String {
	let cut = src.find("#[cfg(test)]").unwrap_or(src.len());
	src[..cut].lines().filter(|l| !l.trim_start().starts_with("//")).collect::<Vec<_>>().join("\n")
}

fn walk(dir: &Path, out: &mut Vec<std::path::PathBuf>) {
	for e in std::fs::read_dir(dir).unwrap() {
		let p = e.unwrap().path();
		if p.ends_with("node_modules") {
			continue;
		}
		if p.is_dir() {
			walk(&p, out);
		} else {
			out.push(p);
		}
	}
}

// P2-1. The glue is now the whole of this crate, and its tests scan it for prints only. The
// rule above the serial functions ("nothing here may panic across JNI") and CLAUDE.md's "Rust
// never panics across JNI" do not hold for feed_bytes: convert_byte_array(..).unwrap(),
// &byte_vec[0..nread as usize] and new_string(..).unwrap() sit outside feed_guarded, in an
// extern "C" function, where a panic aborts the process (seen: feed_bytes(new byte[4], 9, 0),
// nread -1 and a null array each end the JVM with SIGABRT). Same code as before the move; the
// old tests did not look either, and the function that guards the parse now lives in another
// repository than its only caller.
#[test]
fn p2_1_jni_entry_points_hold_nothing_that_can_panic() {
	let code = shipped(&read("rust/src/lib.rs"));
	let mut bad = Vec::new();
	for (i, l) in code.lines().enumerate() {
		if l.contains(".unwrap()") || l.contains(".expect(") || l.contains("[0..nread") {
			bad.push(format!("{}: {}", i + 1, l.trim()));
		}
	}
	assert!(bad.is_empty(), "lib.rs can panic across JNI (abort):\n{}", bad.join("\n"));
	assert!(code.contains("feed_guarded(&mut ctx, data, hint, feed_and_parse)"), "feed_bytes parses outside feed_guarded");
}

// P2-2. CLAUDE.md ("Rust glue"): serial_port.rs is "the only `unsafe`". frb_generated.rs had
// unsafe blocks too (phase 8 deleted flutter_rust_bridge: the claim is plain again, and true).
#[test]
fn p2_2_claude_md_only_unsafe_is_serial_port() {
	assert!(read("../clearevo_online_tools/CLAUDE.md").contains("`serial_port.rs` = the serial syscalls (the only `unsafe`"), "CLAUDE.md names serial_port.rs as the one file with unsafe");
	assert!(!std::path::Path::new(&format!("{ROOT}/rust/src/frb_generated.rs")).exists(), "no generated bridge code (phase 8)");
	let mut files = Vec::new();
	walk(Path::new(&format!("{ROOT}/rust/src")), &mut files);
	let with_unsafe: Vec<String> = files
		.iter()
		.filter(|p| !p.ends_with("serial_port.rs") && !p.to_string_lossy().ends_with("_tests.rs"))
		.filter(|p| shipped(&std::fs::read_to_string(p).unwrap()).contains("unsafe"))
		.map(|p| p.file_name().unwrap().to_string_lossy().into_owned())
		.collect();
	assert!(with_unsafe.is_empty(), "unsafe outside serial_port.rs: {with_unsafe:?}");
}

// P2-3. rust/Cargo.toml sends the reader to the README for the local [patch]; the README does
// not mention it (only CLAUDE.md does).
#[test]
fn p2_3_cargo_toml_pointer_to_readme_leads_somewhere() {
	assert!(read("rust/Cargo.toml").contains("(gitignored, see clearevo_online_tools CLAUDE.md \"Rust glue\")"), "Cargo.toml points to the rulebook");
	// the rules moved to clearevo_online_tools/CLAUDE.md (2026-12-20; bluetooth_gnss/CLAUDE.md imports it)
	let md = read("../clearevo_online_tools/CLAUDE.md");
	let glue = &md[md.find("**Rust glue**").expect("CLAUDE.md has the Rust glue part")..];
	assert!(glue[..glue.find("### ").unwrap_or(glue.len())].contains("rust/.cargo/config.toml"), "CLAUDE.md's Rust glue part describes rust/.cargo/config.toml");
}

// P2-4. README (public text): "The Rust GNSS parser in this repo (`rust/` crate ...". On this
// branch rust/ holds no parser (glue_tests::only_glue_files_in_src).
#[test]
fn p2_4_readme_does_not_place_the_parser_in_this_repo() {
	assert!(!Path::new(&format!("{ROOT}/rust/src/nmea_parser.rs")).exists(), "premise: the parser moved");
	assert!(!read("README.md").contains("The Rust GNSS parser in this repo (`rust/` crate"), "README still says the parser is this repo's rust/ crate");
}

// P2-5. Shipped Java / Dart sources point at Rust files that left this repository (the Dart screen went
// in phase 8: its port, panels/, is read instead).
#[test]
fn p2_5_sources_name_only_rust_files_that_exist() {
	let mut files = Vec::new();
	for d in ["android/app/src/main/java/com", "panels"] {
		walk(Path::new(&format!("{ROOT}/{d}")), &mut files);
	}
	let mut gone = Vec::new();
	for f in files {
		let Ok(text) = std::fs::read_to_string(&f) else { continue };
		for (i, l) in text.lines().enumerate() {
			let mut rest = l;
			while let Some(at) = rest.find("rust/src/") {
				let name: String = rest[at..].chars().take_while(|c| c.is_ascii_alphanumeric() || "/_.".contains(*c)).collect();
				let name = name.trim_end_matches('.');
				if name.ends_with(".rs") && !Path::new(&format!("{ROOT}/{name}")).exists() {
					gone.push(format!("{}:{}: {name}", f.strip_prefix(ROOT).unwrap().display(), i + 1));
				}
				rest = &rest[at + 9..];
			}
		}
	}
	assert!(gone.is_empty(), "pointers to files that moved to clearevo_engine:\n{}", gone.join("\n"));
}
