// SPDX-License-Identifier: MIT
#![forbid(unsafe_code)]

use crate::scan::{CHUNK, Scan, scan, scan_file};
use std::collections::BTreeMap;
use std::fs;
use std::io;
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicUsize, Ordering};
use std::thread;
use std::time::Instant;

#[derive(Debug, PartialEq, Eq)]
pub struct Finding {
    pub path: String,
    pub slug: String,
    pub severity: &'static str,
    pub recommendation: &'static str,
}

#[derive(Debug, Default)]
pub struct PreflightReport {
    pub jars_scanned: u64,
    pub scripts_scanned: u64,
    pub total_bytes_warmed: u64,
    pub corrupt_jars: Vec<String>,
    pub duplicate_slugs: BTreeMap<String, Vec<String>>,
    pub cleanroom_findings: Vec<Finding>,
    pub script_lines: u64,
    pub recipe_directives: u64,
    pub stage_directives: u64,
    pub digests: BTreeMap<String, u64>,
    pub elapsed_ms: u128,
    /// Decimal MB/s over discovery, reading, hashing and auditing.
    pub throughput_mb_s: f64,
}

fn normalized_slug(stem: &str) -> String {
    let lower = stem.to_ascii_lowercase();
    let mut slug = String::new();
    for token in lower
        .split(|c: char| !c.is_alphanumeric())
        .filter(|s| !s.is_empty())
    {
        let version = token.trim_start_matches("mc").trim_start_matches('v');
        if !slug.is_empty()
            && (version.starts_with(|c: char| c.is_ascii_digit())
                || ["r", "rv"].iter().any(|prefix| {
                    token
                        .strip_prefix(prefix)
                        .is_some_and(|s| s.starts_with(|c: char| c.is_ascii_digit()))
                }))
        {
            break;
        }
        slug.push_str(token);
    }
    slug
}

// Filename-based migration rules. Loader-suffixed distributions share a rule.
fn classify(slug: &str) -> Option<(&'static str, &'static str)> {
    let base = slug.strip_suffix("forge").unwrap_or(slug);
    Some(match base {
        "mixinbootstrap" | "mixincompat" | "mixinbooter" => (
            "blocker",
            "Remove the standalone legacy bootstrap and use Cleanroom's bundled Mixin support.",
        ),
        "vanillafix" => (
            "caution",
            "Check the VanillaFix build and overlapping mixins against the installed Fugue patches.",
        ),
        "betterfps" => (
            "caution",
            "Test without BetterFps before enabling its legacy JVM optimizations.",
        ),
        "foamfix" => (
            "caution",
            "Verify the FoamFix build and coremod settings against the installed Fugue patches.",
        ),
        "splashanimation" => (
            "caution",
            "Check splash-screen hooks with the Cleanroom loading screen.",
        ),
        "phosphor" => (
            "caution",
            "Validate lighting mixins with this Cleanroom and Fugue combination.",
        ),
        "surge" => (
            "caution",
            "Review Surge startup transformers for overlap with Cleanroom.",
        ),
        "optifine" => (
            "caution",
            "Verify this OptiFine build and its transformer with the installed Fugue version.",
        ),
        _ => return None,
    })
}

#[derive(Debug, PartialEq, Eq)]
pub(crate) struct Job {
    pub(crate) path: PathBuf,
    pub(crate) name: String,
    pub(crate) jar: bool,
}

fn discover(root: &Path, prefix: &str, jar: bool, jobs: &mut Vec<Job>) -> io::Result<()> {
    let mut dirs = vec![root.to_owned()];
    while let Some(dir) = dirs.pop() {
        for item in fs::read_dir(dir)? {
            let item = item?;
            let kind = item.file_type()?;
            let path = item.path();
            if kind.is_dir() {
                dirs.push(path);
            } else if kind.is_file()
                && path
                    .extension()
                    .and_then(|s| s.to_str())
                    .is_some_and(|s| s.eq_ignore_ascii_case(if jar { "jar" } else { "zs" }))
            {
                let relative = path.strip_prefix(root).expect("path discovered below root");
                let name = relative.to_str().ok_or_else(|| {
                    io::Error::new(io::ErrorKind::InvalidData, "file name is not UTF-8")
                })?;
                let name = format!("{prefix}/{}", name.replace(std::path::MAIN_SEPARATOR, "/"));
                jobs.push(Job { path, name, jar });
            }
        }
    }
    Ok(())
}

/// Scan the JAR tree and optional scripts tree. Verification mode skips ZenScripts.
pub fn preflight(
    game_dir: &Path,
    threads: usize,
    verify_only: bool,
) -> io::Result<PreflightReport> {
    run(
        &game_dir.join("mods"),
        (!verify_only).then(|| game_dir.join("scripts")),
        threads,
    )
}

/// Scan only the given mods directory. Zero selects available parallelism.
pub fn warm_mods(mods_dir: &Path, threads: usize) -> io::Result<PreflightReport> {
    run(mods_dir, None, threads)
}

pub fn fnv1a64_file(path: &Path) -> io::Result<u64> {
    Ok(scan(path, false, true)?.hash)
}

fn run(mods: &Path, scripts: Option<PathBuf>, threads: usize) -> io::Result<PreflightReport> {
    let start = Instant::now();
    let jobs = discover_jobs(mods, scripts.as_deref())?;
    let results = parallel_jobs(&jobs, threads, |_, job, buffer| {
        scan_file(&mut fs::File::open(&job.path)?, job.jar, false, buffer)
    })?;
    let mut report = summarize(&jobs, results);
    finish_report(&mut report, start);
    Ok(report)
}

pub(crate) fn discover_jobs(mods: &Path, scripts: Option<&Path>) -> io::Result<Vec<Job>> {
    let mut jobs = Vec::new();
    discover(mods, "mods", true, &mut jobs)?;
    if let Some(dir) = scripts
        && dir.try_exists()?
    {
        discover(dir, "scripts", false, &mut jobs)?;
    }
    jobs.sort_unstable_by(|a, b| a.name.cmp(&b.name));
    Ok(jobs)
}

/// Shared bounded scanner/warming scheduler; each worker reuses its read buffer.
pub(crate) fn parallel_jobs<T: Send>(
    jobs: &[Job],
    threads: usize,
    process: impl Fn(usize, &Job, &mut [u8]) -> io::Result<T> + Sync,
) -> io::Result<Vec<T>> {
    let limit = if threads == 0 {
        thread::available_parallelism().map_or(1, usize::from)
    } else {
        threads
    };
    let next = AtomicUsize::new(0);
    let process = &process;
    let mut results = thread::scope(|scope| -> io::Result<Vec<_>> {
        let mut workers = Vec::new();
        for _ in 0..limit.clamp(1, 32).min(jobs.len()) {
            workers.push(thread::Builder::new().spawn_scoped(
                scope,
                || -> io::Result<Vec<_>> {
                    let mut finished = Vec::new();
                    let mut buffer = vec![0; CHUNK];
                    loop {
                        let i = next.fetch_add(1, Ordering::Relaxed);
                        let Some(job) = jobs.get(i) else { break };
                        let result = process(i, job, &mut buffer)
                            .map_err(|e| io::Error::new(e.kind(), format!("{}: {e}", job.name)))?;
                        finished.push((i, result));
                    }
                    Ok(finished)
                },
            )?);
        }
        let mut all = Vec::with_capacity(jobs.len());
        for worker in workers {
            all.extend(
                worker
                    .join()
                    .map_err(|_| io::Error::other("scan worker panicked"))??,
            );
        }
        Ok(all)
    })?;
    results.sort_unstable_by_key(|(i, _)| *i);
    Ok(results.into_iter().map(|(_, result)| result).collect())
}

pub(crate) fn summarize(jobs: &[Job], results: Vec<Scan>) -> PreflightReport {
    let mut report = PreflightReport::default();
    for (job, result) in jobs.iter().zip(results) {
        report.total_bytes_warmed += result.bytes;
        report.digests.insert(job.name.clone(), result.hash);
        if job.jar {
            report.jars_scanned += 1;
            if result.corrupt {
                report.corrupt_jars.push(job.name.clone());
            }
            let slug = normalized_slug(
                job.path
                    .file_stem()
                    .and_then(|s| s.to_str())
                    .unwrap_or_default(),
            );
            if let Some((severity, recommendation)) = classify(&slug) {
                report.cleanroom_findings.push(Finding {
                    path: job.name.clone(),
                    slug: slug.clone(),
                    severity,
                    recommendation,
                });
            }
            if !slug.is_empty() {
                report
                    .duplicate_slugs
                    .entry(slug)
                    .or_default()
                    .push(job.name.clone());
            }
        } else {
            report.scripts_scanned += 1;
            report.script_lines += result.lines;
            report.recipe_directives += result.recipes;
            report.stage_directives += result.stages;
        }
    }
    report.duplicate_slugs.retain(|_, paths| paths.len() > 1);
    report
}

pub(crate) fn finish_report(report: &mut PreflightReport, start: Instant) {
    let elapsed = start.elapsed();
    report.elapsed_ms = elapsed.as_millis();
    if !elapsed.is_zero() {
        report.throughput_mb_s = report.total_bytes_warmed as f64 / 1e6 / elapsed.as_secs_f64();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn classifies_legacy_distributions() {
        for name in [
            "[___MixinCompat-0.8___]",
            "MixinBootstrap-1.0",
            "mixinbooter-9.1",
        ] {
            assert_eq!(classify(&normalized_slug(name)).unwrap().0, "blocker");
        }
        for name in [
            "phosphor-forge-mc1.12.2",
            "OptiFine_1.12.2_HD_U_G5",
            "VanillaFix",
            "BetterFps",
            "foamfix",
            "SplashAnimation",
            "Surge",
        ] {
            assert_eq!(classify(&normalized_slug(name)).unwrap().0, "caution");
        }
        assert!(classify(&normalized_slug("FoamFixHelper-1.0")).is_none());
    }

    #[test]
    fn parallel_scan_preserves_counts_paths_and_hashes() {
        let root = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("target")
            .join(format!("warm-test-{}", std::process::id()));
        let mods = root.join("mods");
        let scripts = root.join("scripts/sub");
        fs::create_dir_all(&mods).unwrap();
        fs::create_dir_all(&scripts).unwrap();
        for name in ["My-Mod-v1.jar", "my_mod-2.JAR"] {
            fs::write(mods.join(name), b"hello").unwrap();
        }
        let script = b"recipes.remove(x);\nItemStages.addItemStage(y);";
        fs::write(scripts.join("nested.zs"), script).unwrap();
        let report = preflight(&root, 4, false).unwrap();
        let serial = preflight(&root, 1, false).unwrap();
        assert_eq!(report.digests, serial.digests);
        assert_eq!(report.digests["mods/My-Mod-v1.jar"], 0xa430d84680aabd0b);
        assert_eq!(report.total_bytes_warmed, 10 + script.len() as u64);
        assert_eq!(
            (
                report.jars_scanned,
                report.scripts_scanned,
                report.script_lines
            ),
            (2, 1, 2)
        );
        assert_eq!((report.recipe_directives, report.stage_directives), (1, 1));
        assert_eq!(
            report.corrupt_jars,
            ["mods/My-Mod-v1.jar", "mods/my_mod-2.JAR"]
        );
        assert_eq!(report.duplicate_slugs["mymod"], report.corrupt_jars);
        assert_eq!(preflight(&root, 0, true).unwrap().scripts_scanned, 0);
        fs::remove_dir_all(root).unwrap();
    }
}
