// Phase 3: the view-state vectors this repo records from its Dart code (test/vectors/view, written
// by test/view_vectors_test.dart) replay unchanged through the pinned engine's view module.
#[test]
fn view_vectors_replay_against_the_pinned_engine() {
	let dir = concat!(env!("CARGO_MANIFEST_DIR"), "/../test/vectors/view");
	let mut files: Vec<_> = std::fs::read_dir(dir).unwrap().filter_map(|e| e.ok()).map(|e| e.path()).filter(|p| p.to_string_lossy().ends_with(".ndjson.gz")).collect();
	files.sort();
	assert!(files.len() > 50, "{} files in {dir}", files.len());
	let mut fails = Vec::new();
	for f in &files {
		if let Err(e) = clearevo_engine::view_replay::replay_file(f) {
			fails.push(format!("{}: {e}", f.display()));
		}
	}
	assert!(fails.is_empty(), "{}", fails.join("\n\n"));
}
