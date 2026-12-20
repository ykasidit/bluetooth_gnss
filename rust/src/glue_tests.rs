// The glue stays glue (batray_merge phase 2): the parsers live in clearevo_engine, pinned by a
// git revision; nothing here parses, prints or links a logger.
fn shipped(src: &str) -> String {
    src.lines()
        .filter(|l| !l.trim_start().starts_with("//"))
        .collect::<Vec<_>>()
        .join("\n")
}

#[test]
fn glue_writes_nothing_itself() {
    for (name, src) in [
        ("lib.rs", include_str!("lib.rs")),
        ("serial_port.rs", include_str!("serial_port.rs")),
        ("api/simple.rs", include_str!("api/simple.rs")),
        ("api/mod.rs", include_str!("api/mod.rs")),
    ] {
        let code = shipped(src);
        for bad in [
            "println!",
            "print!(",
            "eprintln!",
            "eprint!(",
            "dbg!(",
            "__android_log",
            "io::stdout",
            "io::stderr",
        ] {
            assert!(!code.contains(bad), "{name}: shipped code has {bad}");
        }
    }
}

#[test]
fn only_glue_files_in_src() {
    let dir = concat!(env!("CARGO_MANIFEST_DIR"), "/src");
    let allowed = [
        "lib.rs",
        "frb_generated.rs",
        "serial_port.rs",
        "serial_port_tests.rs",
        "serial_port_path_tests.rs",
        "golden_tests.rs",
        "glue_tests.rs",
        "view_vectors_tests.rs",
        "review_p3_view_tests.rs",
        "api",
    ];
    for e in std::fs::read_dir(dir).unwrap() {
        let n = e.unwrap().file_name().into_string().unwrap();
        assert!(
            allowed.contains(&n.as_str()),
            "src/{n}: parser code belongs in clearevo_engine"
        );
    }
}

#[test]
fn engine_is_pinned_by_git_revision() {
    let toml = include_str!("../Cargo.toml");
    let deps = &toml[toml.find("[dependencies]").unwrap()..];
    let line = deps
        .lines()
        .find(|l| l.starts_with("clearevo_engine"))
        .expect("clearevo_engine dependency");
    assert!(
        line.contains("git = \"https://github.com/ykasidit/clearevo_online_tools\""),
        "{line}"
    );
    assert!(
        !line.contains("path"),
        "a local path goes in .cargo/config.toml, never in Cargo.toml: {line}"
    );
    let rev = line
        .split("rev = \"")
        .nth(1)
        .and_then(|r| r.split('"').next())
        .expect("rev = \"...\"");
    assert!(
        rev.len() == 40 && rev.bytes().all(|c| c.is_ascii_hexdigit()),
        "a full commit id: {rev}"
    );
    for parser_dep in ["\nnmea", "\nbinrw", "\nanyhow"] {
        assert!(
            !deps.contains(parser_dep),
            "{parser_dep} is the engine's dependency"
        );
    }
}

// A build under a local [patch] rewrites the lock without the git source: that lock must not be
// committed, or the next checkout builds an engine nobody pinned.
#[test]
fn lock_holds_the_pinned_revision() {
    let toml = include_str!("../Cargo.toml");
    let rev = toml
        .split("rev = \"")
        .nth(1)
        .and_then(|r| r.split('"').next())
        .unwrap();
    let lock = include_str!("../Cargo.lock");
    let entry = &lock[lock
        .find("name = \"clearevo_engine\"")
        .expect("engine in Cargo.lock")..];
    let source = entry.lines().nth(2).unwrap_or("");
    assert_eq!(
        source,
        format!(
            "source = \"git+https://github.com/ykasidit/clearevo_online_tools?rev={rev}#{rev}\""
        )
    );
}

// The dev-dependency that brings the vectors' replay must name the same engine.
#[test]
fn every_engine_line_names_the_same_revision() {
    let toml = include_str!("../Cargo.toml");
    let revs: Vec<&str> = toml
        .lines()
        .filter(|l| l.starts_with("clearevo_engine"))
        .filter_map(|l| l.split("rev = \"").nth(1))
        .filter_map(|r| r.split('"').next())
        .collect();
    assert_eq!(revs.len(), 2, "{revs:?}");
    assert_eq!(revs[0], revs[1]);
}

/// R3-T1: every saved map can be open at once (offline_tiles lists them through a reader each).
#[test]
fn every_saved_map_fits_the_open_readers() {
    let java = std::fs::read_to_string(concat!(
        env!("CARGO_MANIFEST_DIR"),
        "/../android/app/src/main/java/com/clearevo/bluetooth_gnss/offline_map_logic.java"
    ))
    .unwrap();
    let at = java
        .find("FILES_MAX = ")
        .expect("FILES_MAX in offline_map_logic.java");
    let n: usize = java[at + 12..]
        .chars()
        .take_while(|c| c.is_ascii_digit())
        .collect::<String>()
        .parse()
        .unwrap();
    assert!(
        super::PMR_OPEN_MAX > n,
        "PMR_OPEN_MAX {} must be above FILES_MAX {n}",
        super::PMR_OPEN_MAX
    );
}
