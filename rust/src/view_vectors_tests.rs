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

/// The web screen's words (panels/view-text.js) are checked by node against the Dart screen's: this
/// writes the pairs (the view state's mock_line and send state, the text Dart showed for them) to
/// test/vectors/view_text.json, and fails when the file is not what the vectors give.
#[test]
fn view_text_pairs_for_the_web_screen() {
	let dir = concat!(env!("CARGO_MANIFEST_DIR"), "/../test/vectors/view");
	let mut files: Vec<_> = std::fs::read_dir(dir).unwrap().filter_map(|e| e.ok()).map(|e| e.path()).filter(|p| p.to_string_lossy().ends_with(".ndjson.gz")).collect();
	files.sort();
	let mut pairs = std::collections::BTreeSet::new();
	for f in &files {
		clearevo_engine::view_replay::replay_file_with(f, |v, out| {
			let j = clearevo_engine::view::view_json(v);
			let line = serde_json::json!({"mock_line": j["mock_line"], "dart_mock_line": out["mock_line"], "state": j["send"]["state"], "dart_state": out["send"]["state"]});
			pairs.insert(line.to_string());
		})
		.unwrap();
	}
	let text = format!("[\n{}\n]\n", pairs.into_iter().collect::<Vec<_>>().join(",\n"));
	let path = concat!(env!("CARGO_MANIFEST_DIR"), "/../test/vectors/view_text.json");
	if std::env::var("VIEW_TEXT_WRITE").is_ok() {
		std::fs::write(path, &text).unwrap();
	}
	assert_eq!(std::fs::read_to_string(path).unwrap_or_default(), text, "VIEW_TEXT_WRITE=1 cargo test view_text, then review the diff");
}
