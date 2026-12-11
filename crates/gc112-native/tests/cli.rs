use std::fs;
use std::path::PathBuf;
use std::process::{Command, Output};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

struct Fixture(PathBuf);

impl Fixture {
    fn new() -> Self {
        let root = PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("target")
            .join(format!(
                "cli-test-{}-{}",
                std::process::id(),
                SystemTime::now()
                    .duration_since(UNIX_EPOCH)
                    .unwrap()
                    .as_nanos()
            ));
        fs::create_dir_all(root.join("game/mods")).unwrap();
        fs::create_dir_all(root.join("game/scripts")).unwrap();
        fs::write(root.join("game/scripts/recipe.zs"), b"recipes.add(x);").unwrap();
        Self(root)
    }

    fn run(&self, extra: &[&str]) -> Output {
        Command::new(env!("CARGO_BIN_EXE_gc112-preflight"))
            .arg("--game-dir")
            .arg(self.0.join("game"))
            .arg("--cache-dir")
            .arg(self.0.join("cache"))
            .args(extra)
            .output()
            .unwrap()
    }
}

impl Drop for Fixture {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

#[test]
fn cli_cache_background_helper_completion_and_exit_codes() {
    let fixture = Fixture::new();
    assert!(fixture.run(&["--json"]).status.success());
    let cached = fixture.run(&["--json", "--async-warm"]);
    assert!(
        cached.status.success(),
        "{}",
        String::from_utf8_lossy(&cached.stderr)
    );
    let json = String::from_utf8(cached.stdout).unwrap();
    assert!(json.contains("\"cache_hits\": 1"));
    assert!(json.contains("\"background_warm_files\": 1"));
    assert!(json.contains("\"total_bytes_warmed\": 0"));
    assert!(!json.contains("\"warm_pid\": null"));
    let deadline = Instant::now() + Duration::from_secs(10);
    loop {
        let receipts: Vec<_> = fs::read_dir(fixture.0.join("cache"))
            .unwrap()
            .map(|item| item.unwrap().path())
            .filter(|path| path.extension().is_some_and(|ext| ext == "status"))
            .collect();
        if receipts
            .iter()
            .any(|path| fs::read_to_string(path).unwrap().starts_with("complete\n"))
        {
            break;
        }
        assert!(
            Instant::now() < deadline,
            "detached helper failed to complete"
        );
        std::thread::sleep(Duration::from_millis(20));
    }
    fs::write(fixture.0.join("game/mods/broken.jar"), b"broken").unwrap();
    let corrupt = fixture.run(&["--json"]);
    assert_eq!(corrupt.status.code(), Some(2));
    assert!(
        String::from_utf8(corrupt.stdout)
            .unwrap()
            .contains("mods/broken.jar")
    );
    let invalid = fixture.run(&["--threads", "0"]);
    assert_eq!(invalid.status.code(), Some(1));
}
