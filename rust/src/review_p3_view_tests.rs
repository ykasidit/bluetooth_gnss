// Phase 3 review (Fable): the review's vectors (test/vectors/view_review_p3, written by
// test/review_p3_view_test.dart from the Dart code) against the pinned engine's view module.
// P3-1..P3-7 fail today (the port and Dart disagree), the track ring at its cap passes.
fn replay(name: &str) {
	let p = std::path::PathBuf::from(concat!(env!("CARGO_MANIFEST_DIR"), "/../test/vectors/view_review_p3")).join(format!("{name}.ndjson.gz"));
	if let Err(e) = clearevo_engine::view_replay::replay_file(&p) {
		panic!("{name}: Dart gave another view state:\n{e}");
	}
}

#[test]
fn p3_1_sats_dups() {
	replay("p3_1_sats_dups");
}
#[test]
fn p3_2_param_retype() {
	replay("p3_2_param_retype");
}
#[test]
fn p3_3_fixq_blank() {
	replay("p3_3_fixq_blank");
}
#[test]
fn p3_4_hold_hex() {
	replay("p3_4_hold_hex");
}
#[test]
fn p3_5a_count_overflow() {
	replay("p3_5a_count_overflow");
}
#[test]
fn p3_5b_ts_overflow() {
	replay("p3_5b_ts_overflow");
}
#[test]
fn p3_6_nan_input() {
	replay("p3_6_nan_input");
}
#[test]
fn p3_7_by_sys_astral() {
	replay("p3_7_by_sys_astral");
}
#[test]
fn p3_8_track_wrap() {
	replay("p3_8_track_wrap");
}
