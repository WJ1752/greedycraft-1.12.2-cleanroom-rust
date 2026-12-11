// SPDX-License-Identifier: MIT
//! CLI-only metadata cache. The Rust/FFI warming APIs always perform a full scan.
#![forbid(unsafe_code)]

use crate::scan::{Scan, scan_file, warm_file};
use crate::warmer::{Job, PreflightReport, discover_jobs, finish_report, parallel_jobs, summarize};
use std::collections::BTreeMap;
use std::fs::{self, File, Metadata, OpenOptions};
use std::io::{self, Read, Write};
use std::path::{Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{Instant, SystemTime, UNIX_EPOCH};

// Increment this when scan/digest semantics change. Never reuse a partially read cache.
const MAGIC: &[u8; 8] = b"GC112C01";
const MAX_MANIFEST: u64 = 16 * 1024 * 1024;
const MAX_ENTRIES: usize = 100_000;
const MAX_NAME: usize = 1024 * 1024;
const BACKGROUND_READERS: usize = 4;
static NEXT_FILE: AtomicU64 = AtomicU64::new(0);

#[derive(Debug, Default)]
pub struct CacheOptions {
    pub threads: usize,
    pub verify_only: bool,
    pub cache_dir: Option<PathBuf>,
    /// Bypass both cache reads and writes; verify and warm every file synchronously.
    pub no_cache: bool,
    /// Verify cache misses now, then warm unchanged files in a detached child.
    pub async_warm: bool,
}

#[derive(Debug)]
pub struct CachedPreflight {
    pub report: PreflightReport,
    pub cache_hits: u64,
    pub cache_misses: u64,
    pub verified_bytes: u64,
    pub files_warmed: u64,
    pub background_warm_files: u64,
    /// Scheduled bytes, not bytes already read by the helper.
    pub background_warm_bytes: u64,
    pub warm_pid: Option<u32>,
    /// Tiny completion/error receipt from the detached helper, if scheduled.
    pub warm_status_file: Option<PathBuf>,
    pub cache_warning: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq)]
struct Stamp {
    len: u64,
    modified_ns: i128,
    created_ns: Option<i128>,
}

fn nanos(time: SystemTime) -> i128 {
    match time.duration_since(UNIX_EPOCH) {
        Ok(delta) => delta.as_nanos() as i128,
        Err(error) => -(error.duration().as_nanos() as i128),
    }
}

impl Stamp {
    fn from_metadata(meta: Metadata) -> io::Result<Self> {
        if !meta.is_file() {
            return Err(io::Error::new(
                io::ErrorKind::InvalidData,
                "input is not a file",
            ));
        }
        Ok(Self {
            len: meta.len(),
            modified_ns: nanos(meta.modified()?),
            created_ns: meta.created().ok().map(nanos),
        })
    }

    fn read(path: &Path) -> io::Result<Self> {
        Self::from_metadata(fs::metadata(path)?)
    }
}

#[derive(Clone, Debug)]
struct Entry {
    jar: bool,
    stamp: Stamp,
    scan: Scan,
    warm: bool,
}

#[derive(Debug)]
struct Manifest {
    // Encoded OS bytes are only compared, never decoded into a filesystem path.
    identity: Vec<u8>,
    verify_only: bool,
    entries: BTreeMap<String, Entry>,
}

fn invalid_cache() -> io::Error {
    io::Error::new(io::ErrorKind::InvalidData, "invalid preflight manifest")
}

fn checksum(bytes: &[u8]) -> u64 {
    bytes.iter().fold(0xcbf29ce484222325, |hash, &byte| {
        (hash ^ u64::from(byte)).wrapping_mul(0x100000001b3)
    })
}

fn put_bytes(output: &mut Vec<u8>, bytes: &[u8]) -> io::Result<()> {
    let len = u32::try_from(bytes.len()).map_err(|_| invalid_cache())?;
    output.extend_from_slice(&len.to_le_bytes());
    output.extend_from_slice(bytes);
    Ok(())
}

struct Decoder<'a>(&'a [u8]);

impl<'a> Decoder<'a> {
    fn take(&mut self, len: usize) -> io::Result<&'a [u8]> {
        if len > self.0.len() {
            return Err(invalid_cache());
        }
        let (value, rest) = self.0.split_at(len);
        self.0 = rest;
        Ok(value)
    }

    fn number<const N: usize>(&mut self) -> io::Result<[u8; N]> {
        self.take(N)?.try_into().map_err(|_| invalid_cache())
    }

    fn u64(&mut self) -> io::Result<u64> {
        Ok(u64::from_le_bytes(self.number()?))
    }

    fn flag(&mut self) -> io::Result<bool> {
        match self.take(1)? {
            [0] => Ok(false),
            [1] => Ok(true),
            _ => Err(invalid_cache()),
        }
    }

    fn bytes(&mut self) -> io::Result<&'a [u8]> {
        let len = u32::from_le_bytes(self.number()?) as usize;
        if len > MAX_NAME {
            return Err(invalid_cache());
        }
        self.take(len)
    }
}

impl Manifest {
    fn encode(&self) -> io::Result<Vec<u8>> {
        let mut output = Vec::new();
        output.extend_from_slice(MAGIC);
        put_bytes(&mut output, &self.identity)?;
        output.push(u8::from(self.verify_only));
        output.extend_from_slice(&(self.entries.len() as u64).to_le_bytes());
        for (name, entry) in &self.entries {
            put_bytes(&mut output, name.as_bytes())?;
            output.push(u8::from(entry.jar));
            output.extend_from_slice(&entry.stamp.len.to_le_bytes());
            output.extend_from_slice(&entry.stamp.modified_ns.to_le_bytes());
            output.push(u8::from(entry.stamp.created_ns.is_some()));
            if let Some(created) = entry.stamp.created_ns {
                output.extend_from_slice(&created.to_le_bytes());
            }
            output.push(u8::from(entry.scan.corrupt));
            for value in [
                entry.scan.bytes,
                entry.scan.hash,
                entry.scan.lines,
                entry.scan.recipes,
                entry.scan.stages,
            ] {
                output.extend_from_slice(&value.to_le_bytes());
            }
            output.push(u8::from(entry.warm));
        }
        output.extend_from_slice(&checksum(&output).to_le_bytes());
        if output.len() as u64 > MAX_MANIFEST {
            return Err(invalid_cache());
        }
        Ok(output)
    }

    fn decode(bytes: &[u8]) -> io::Result<Self> {
        let split = bytes.len().checked_sub(8).ok_or_else(invalid_cache)?;
        let (payload, stored_hash) = bytes.split_at(split);
        if checksum(payload) != u64::from_le_bytes(stored_hash.try_into().unwrap()) {
            return Err(invalid_cache());
        }
        let mut input = Decoder(payload);
        if input.take(MAGIC.len())? != MAGIC {
            return Err(invalid_cache());
        }
        let identity = input.bytes()?.to_vec();
        let verify_only = input.flag()?;
        let count = usize::try_from(input.u64()?).map_err(|_| invalid_cache())?;
        // One-byte name and no creation timestamp is a valid 73-byte entry.
        if count > MAX_ENTRIES || count > input.0.len() / 73 {
            return Err(invalid_cache());
        }
        let mut entries = BTreeMap::new();
        for _ in 0..count {
            let name = String::from_utf8(input.bytes()?.to_vec()).map_err(|_| invalid_cache())?;
            let jar = input.flag()?;
            let stamp = Stamp {
                len: input.u64()?,
                modified_ns: i128::from_le_bytes(input.number()?),
                created_ns: if input.flag()? {
                    Some(i128::from_le_bytes(input.number()?))
                } else {
                    None
                },
            };
            let corrupt = input.flag()?;
            let scan = Scan {
                corrupt,
                bytes: input.u64()?,
                hash: input.u64()?,
                lines: input.u64()?,
                recipes: input.u64()?,
                stages: input.u64()?,
            };
            let warm = input.flag()?;
            if name.is_empty()
                || scan.bytes != stamp.len
                || (!jar && corrupt)
                || (jar && (scan.lines != 0 || scan.recipes != 0 || scan.stages != 0))
                || entries
                    .insert(
                        name,
                        Entry {
                            jar,
                            stamp,
                            scan,
                            warm,
                        },
                    )
                    .is_some()
            {
                return Err(invalid_cache());
            }
        }
        if !input.0.is_empty() {
            return Err(invalid_cache());
        }
        Ok(Self {
            identity,
            verify_only,
            entries,
        })
    }

    fn load(path: &Path) -> io::Result<Self> {
        let mut bytes = Vec::new();
        File::open(path)?
            .take(MAX_MANIFEST + 1)
            .read_to_end(&mut bytes)?;
        if bytes.len() as u64 > MAX_MANIFEST {
            return Err(invalid_cache());
        }
        Self::decode(&bytes)
    }
}

fn unique_file(dir: &Path, kind: &str) -> PathBuf {
    dir.join(format!(
        "{kind}-{}-{}-{}",
        std::process::id(),
        nanos(SystemTime::now()),
        NEXT_FILE.fetch_add(1, Ordering::Relaxed)
    ))
}

fn write_atomic(path: &Path, bytes: &[u8]) -> io::Result<()> {
    let parent = path.parent().ok_or_else(invalid_cache)?;
    fs::create_dir_all(parent)?;
    let temporary = unique_file(parent, "write").with_extension("tmp");
    let result = (|| {
        let mut output = OpenOptions::new()
            .write(true)
            .create_new(true)
            .open(&temporary)?;
        output.write_all(bytes)?;
        output.flush()?;
        drop(output);
        fs::rename(&temporary, path)
    })();
    if result.is_err() {
        let _ = fs::remove_file(&temporary);
    }
    result
}

/// The default lives beside `game`, not inside its mods/scripts trees.
pub fn default_cache_dir(game_dir: &Path) -> PathBuf {
    game_dir
        .parent()
        .unwrap_or(game_dir)
        .join("tmp/cache/gc112-preflight")
}

fn manifest_path(cache_dir: &Path, verify_only: bool) -> PathBuf {
    cache_dir.join(if verify_only {
        "manifest-v1-verify.bin"
    } else {
        "manifest-v1-full.bin"
    })
}

fn jobs(game: &Path, verify_only: bool) -> io::Result<Vec<Job>> {
    let scripts = (!verify_only).then(|| game.join("scripts"));
    discover_jobs(&game.join("mods"), scripts.as_deref())
}

fn stamps(jobs: &[Job]) -> io::Result<Vec<Stamp>> {
    jobs.iter().map(|job| Stamp::read(&job.path)).collect()
}

fn changed() -> io::Error {
    io::Error::new(
        io::ErrorKind::WouldBlock,
        "inputs changed during preflight; rerun before launch",
    )
}

fn check_stamp(file: &File, job: &Job, expected: &Stamp) -> io::Result<()> {
    if Stamp::from_metadata(file.metadata()?)? != *expected || Stamp::read(&job.path)? != *expected
    {
        return Err(changed());
    }
    Ok(())
}

fn stable_scan(job: &Job, expected: &Stamp, buffer: &mut [u8]) -> io::Result<Scan> {
    let mut file = File::open(&job.path)?;
    check_stamp(&file, job, expected)?;
    let scan = scan_file(&mut file, job.jar, false, buffer)?;
    check_stamp(&file, job, expected)?;
    if scan.bytes != expected.len {
        return Err(changed());
    }
    Ok(scan)
}

fn stable_warm(job: &Job, expected: &Stamp, buffer: &mut [u8]) -> io::Result<u64> {
    let mut file = File::open(&job.path)?;
    check_stamp(&file, job, expected)?;
    let bytes = warm_file(&mut file, buffer)?;
    check_stamp(&file, job, expected)?;
    if bytes != expected.len {
        return Err(changed());
    }
    Ok(bytes)
}

fn check_snapshot(
    game: &Path,
    verify_only: bool,
    before: &[Job],
    metadata: &[Stamp],
) -> io::Result<()> {
    let after = jobs(game, verify_only)?;
    if after != before || stamps(&after)? != metadata {
        return Err(changed());
    }
    Ok(())
}

fn append_warning(warning: &mut Option<String>, error: impl std::fmt::Display) {
    match warning {
        Some(text) => {
            text.push_str("; ");
            text.push_str(&error.to_string());
        }
        None => *warning = Some(error.to_string()),
    }
}

/// CLI preflight: fresh discovery/auditing, metadata cache, and optional detached warming.
pub fn preflight(game_dir: &Path, options: &CacheOptions) -> io::Result<CachedPreflight> {
    let game = fs::canonicalize(game_dir)?;
    let cache_dir = options
        .cache_dir
        .clone()
        .unwrap_or_else(|| default_cache_dir(&game));
    let path = manifest_path(&cache_dir, options.verify_only);
    let result = run(&game, &cache_dir, &path, options);
    if result.is_err() && !options.no_cache {
        // A transient input/I/O failure must never leave a usable prior result.
        let _ = fs::remove_file(&path);
    }
    result
}

fn run(
    game: &Path,
    cache_dir: &Path,
    path: &Path,
    options: &CacheOptions,
) -> io::Result<CachedPreflight> {
    let start = Instant::now();
    let jobs = jobs(game, options.verify_only)?;
    let metadata = stamps(&jobs)?;
    let identity = game.as_os_str().as_encoded_bytes();
    let previous = (!options.no_cache)
        .then(|| Manifest::load(path).ok())
        .flatten()
        .filter(|cache| cache.identity == identity && cache.verify_only == options.verify_only);
    let hits: Vec<_> = jobs
        .iter()
        .zip(&metadata)
        .map(|(job, stamp)| {
            previous
                .as_ref()?
                .entries
                .get(&job.name)
                .filter(|entry| entry.jar == job.jar && entry.stamp == *stamp)
        })
        .collect();
    let scans = parallel_jobs(&jobs, options.threads, |index, job, buffer| {
        if let Some(cached) = hits[index] {
            if !options.async_warm {
                stable_warm(job, &metadata[index], buffer)?;
            }
            Ok(cached.scan.clone())
        } else {
            stable_scan(job, &metadata[index], buffer)
        }
    })?;
    check_snapshot(game, options.verify_only, &jobs, &metadata)?;
    let cache_hits = hits.iter().filter(|hit| hit.is_some()).count() as u64;
    let verified_bytes = scans
        .iter()
        .zip(&hits)
        .filter(|(_, hit)| hit.is_none())
        .map(|(scan, _)| scan.bytes)
        .sum();
    let mut manifest = Manifest {
        identity: identity.to_vec(),
        verify_only: options.verify_only,
        entries: jobs
            .iter()
            .zip(metadata)
            .zip(&scans)
            .map(|((job, stamp), scan)| {
                (
                    job.name.clone(),
                    Entry {
                        jar: job.jar,
                        stamp,
                        scan: scan.clone(),
                        warm: false,
                    },
                )
            })
            .collect(),
    };
    let mut report = summarize(&jobs, scans);
    let mut outcome = CachedPreflight {
        cache_hits,
        cache_misses: jobs.len() as u64 - cache_hits,
        verified_bytes,
        files_warmed: jobs.len() as u64,
        background_warm_files: 0,
        background_warm_bytes: 0,
        warm_pid: None,
        warm_status_file: None,
        cache_warning: None,
        report: PreflightReport::default(),
    };
    let same_manifest = previous
        .as_ref()
        .is_some_and(|cache| cache.entries.len() == jobs.len() && cache_hits == jobs.len() as u64);
    if !options.no_cache && !same_manifest {
        if let Err(error) = manifest
            .encode()
            .and_then(|bytes| write_atomic(path, &bytes))
        {
            append_warning(
                &mut outcome.cache_warning,
                format!("cache not saved: {error}"),
            );
        }
    }
    if options.async_warm && cache_hits != 0 {
        for (job, hit) in jobs.iter().zip(&hits) {
            manifest.entries.get_mut(&job.name).unwrap().warm = hit.is_some();
        }
        match spawn_warmer(game, cache_dir, options.threads, &manifest) {
            Ok((pid, status)) => {
                outcome.warm_pid = Some(pid);
                outcome.warm_status_file = Some(status);
                outcome.background_warm_files = cache_hits;
                outcome.background_warm_bytes = report.total_bytes_warmed - verified_bytes;
                outcome.files_warmed -= cache_hits;
                report.total_bytes_warmed = verified_bytes;
            }
            Err(error) => {
                // Missing executable/unwritable request storage: keep the synchronous contract.
                append_warning(
                    &mut outcome.cache_warning,
                    format!("background warm unavailable; warmed synchronously: {error}"),
                );
                parallel_jobs(
                    &jobs,
                    options.threads.clamp(1, BACKGROUND_READERS),
                    |index, job, buffer| {
                        if hits[index].is_some() {
                            stable_warm(job, &manifest.entries[&job.name].stamp, buffer)?;
                        }
                        Ok(())
                    },
                )?;
                let metadata: Vec<_> = jobs
                    .iter()
                    .map(|job| manifest.entries[&job.name].stamp.clone())
                    .collect();
                check_snapshot(game, options.verify_only, &jobs, &metadata)?;
            }
        }
    }
    finish_report(&mut report, start);
    outcome.report = report;
    Ok(outcome)
}

fn background_threads(threads: usize) -> usize {
    let threads = if threads == 0 {
        std::thread::available_parallelism().map_or(1, usize::from)
    } else {
        threads
    };
    threads.clamp(1, BACKGROUND_READERS)
}

fn spawn_warmer(
    game: &Path,
    cache_dir: &Path,
    threads: usize,
    manifest: &Manifest,
) -> io::Result<(u32, PathBuf)> {
    fs::create_dir_all(cache_dir)?;
    let cache_dir = fs::canonicalize(cache_dir)?;
    let request = unique_file(&cache_dir, "warm").with_extension("request");
    let status = request.with_extension("status");
    write_atomic(&request, &manifest.encode()?)?;
    let result = (|| {
        write_atomic(&status, b"scheduled\n")?;
        let executable = std::env::current_exe()?;
        #[cfg(unix)]
        let mut command = {
            use std::os::unix::process::CommandExt;
            let mut command = Command::new("nice");
            command.args(["-n", "10"]).arg(&executable);
            command.process_group(0);
            command
        };
        #[cfg(not(unix))]
        let mut command = Command::new(executable);
        #[cfg(windows)]
        {
            use std::os::windows::process::CommandExt;
            // DETACHED_PROCESS, CREATE_NEW_PROCESS_GROUP, BELOW_NORMAL_PRIORITY_CLASS.
            // Do not combine DETACHED_PROCESS with the incompatible CREATE_NO_WINDOW.
            command.creation_flags(0x0000_0008 | 0x0000_0200 | 0x0000_4000);
        }
        command
            .arg("--game-dir")
            .arg(game)
            .arg("--cache-dir")
            .arg(&cache_dir)
            .arg("--warm-helper")
            .arg(&request)
            .arg("--threads")
            .arg(background_threads(threads).to_string())
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null());
        if manifest.verify_only {
            command.arg("--verify-only");
        }
        let child = command.spawn()?;
        // Dropping Child never terminates it. No foreground thread owns its work.
        Ok((child.id(), status.clone()))
    })();
    if result.is_err() {
        let _ = fs::remove_file(request);
        let _ = fs::remove_file(status);
    }
    result
}

/// Internal CLI child mode. Revalidate the parent's snapshot, warm only cache hits.
pub fn warm_helper(
    game_dir: &Path,
    cache_dir: &Path,
    request: &Path,
    threads: usize,
    verify_only: bool,
) -> io::Result<()> {
    let cache_dir = fs::canonicalize(cache_dir)?;
    let request = fs::canonicalize(request)?;
    if request.parent() != Some(cache_dir.as_path())
        || request.extension().is_none_or(|ext| ext != "request")
    {
        return Err(invalid_cache());
    }
    let status = request.with_extension("status");
    let result = (|| {
        let game = fs::canonicalize(game_dir)?;
        let manifest = Manifest::load(&request)?;
        if manifest.identity != game.as_os_str().as_encoded_bytes()
            || manifest.verify_only != verify_only
        {
            return Err(invalid_cache());
        }
        let jobs = jobs(&game, verify_only)?;
        let metadata = stamps(&jobs)?;
        if manifest.entries.len() != jobs.len()
            || jobs.iter().zip(&metadata).any(|(job, stamp)| {
                manifest
                    .entries
                    .get(&job.name)
                    .is_none_or(|entry| entry.jar != job.jar || entry.stamp != *stamp)
            })
        {
            return Err(changed());
        }
        let warmed = parallel_jobs(&jobs, background_threads(threads), |index, job, buffer| {
            if manifest.entries[&job.name].warm {
                stable_warm(job, &metadata[index], buffer).map(|bytes| (1u64, bytes))
            } else {
                Ok((0, 0))
            }
        })?;
        check_snapshot(&game, verify_only, &jobs, &metadata)?;
        let (files, bytes) = warmed
            .into_iter()
            .fold((0, 0), |(files, bytes), (f, b)| (files + f, bytes + b));
        write_atomic(
            &status,
            format!(
                "complete\nfiles={files}\nbytes={bytes}\nreaders={}\n",
                background_threads(threads)
            )
            .as_bytes(),
        )
    })();
    if let Err(error) = &result {
        let _ = fs::remove_file(manifest_path(&cache_dir, verify_only));
        let _ = write_atomic(&status, format!("failed\n{error}\n").as_bytes());
    }
    let _ = fs::remove_file(request);
    result
}

#[cfg(test)]
mod tests {
    use super::*;

    struct Fixture(PathBuf);

    impl Fixture {
        fn new() -> Self {
            let root = unique_file(
                &Path::new(env!("CARGO_MANIFEST_DIR")).join("target"),
                "cache-test",
            );
            fs::create_dir_all(root.join("game/mods")).unwrap();
            fs::create_dir_all(root.join("game/scripts")).unwrap();
            fs::write(root.join("game/mods/sample.jar"), b"not a valid jar").unwrap();
            fs::write(root.join("game/scripts/main.zs"), b"recipes.add(x);").unwrap();
            Self(root)
        }

        fn options(&self) -> CacheOptions {
            CacheOptions {
                threads: 2,
                cache_dir: Some(self.0.join("cache")),
                ..CacheOptions::default()
            }
        }

        fn run(&self, options: &CacheOptions) -> CachedPreflight {
            preflight(&self.0.join("game"), options).unwrap()
        }
    }

    impl Drop for Fixture {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    #[test]
    fn cache_hits_invalidate_edits_additions_deletions_and_preserve_reports() {
        let fixture = Fixture::new();
        let options = fixture.options();
        let first = fixture.run(&options);
        assert_eq!((first.cache_hits, first.cache_misses), (0, 2));
        let cached = fixture.run(&options);
        assert_eq!(
            (
                cached.cache_hits,
                cached.cache_misses,
                cached.verified_bytes
            ),
            (2, 0, 0)
        );
        assert_eq!(cached.report.digests, first.report.digests);
        assert_eq!(cached.report.corrupt_jars, ["mods/sample.jar"]);
        assert_eq!(
            cached.report.total_bytes_warmed,
            first.report.total_bytes_warmed
        );
        let script = fixture.0.join("game/scripts/main.zs");
        // Same length, changed timestamp: contents and directive count must be rescanned.
        fs::write(&script, b"stages.add (x);").unwrap();
        let future = SystemTime::now() + std::time::Duration::from_secs(10);
        File::options()
            .write(true)
            .open(&script)
            .unwrap()
            .set_times(fs::FileTimes::new().set_modified(future))
            .unwrap();
        let changed = fixture.run(&options);
        assert_eq!((changed.cache_hits, changed.cache_misses), (1, 1));
        assert_ne!(
            changed.report.digests["scripts/main.zs"],
            first.report.digests["scripts/main.zs"]
        );
        assert_eq!(
            (
                changed.report.recipe_directives,
                changed.report.stage_directives
            ),
            (0, 1)
        );
        fs::write(fixture.0.join("game/scripts/extra.zs"), b"recipes.add(y);").unwrap();
        assert_eq!(fixture.run(&options).cache_misses, 1);
        fs::remove_file(&script).unwrap();
        let deleted = fixture.run(&options);
        assert_eq!(
            (
                deleted.cache_hits,
                deleted.cache_misses,
                deleted.report.scripts_scanned
            ),
            (2, 0, 1)
        );
        fs::rename(
            fixture.0.join("game/mods/sample.jar"),
            fixture.0.join("game/mods/renamed.jar"),
        )
        .unwrap();
        let renamed = fixture.run(&options);
        assert_eq!(renamed.cache_misses, 1);
        assert_eq!(renamed.report.corrupt_jars, ["mods/renamed.jar"]);
    }

    #[test]
    fn malformed_cache_falls_back_and_no_cache_neither_reads_nor_writes() {
        let fixture = Fixture::new();
        let options = fixture.options();
        let expected = fixture.run(&options).report.digests;
        let manifest = manifest_path(options.cache_dir.as_ref().unwrap(), false);
        fs::write(&manifest, b"truncated").unwrap();
        let rebuilt = fixture.run(&options);
        assert_eq!((rebuilt.cache_hits, rebuilt.cache_misses), (0, 2));
        assert_eq!(rebuilt.report.digests, expected);
        let saved = fs::read(&manifest).unwrap();
        let bypass = fixture.run(&CacheOptions {
            no_cache: true,
            ..fixture.options()
        });
        assert_eq!((bypass.cache_hits, bypass.cache_misses), (0, 2));
        assert_eq!(fs::read(&manifest).unwrap(), saved);
        let verify = fixture.run(&CacheOptions {
            verify_only: true,
            ..fixture.options()
        });
        assert_eq!(
            (
                verify.report.jars_scanned,
                verify.report.scripts_scanned,
                verify.cache_hits
            ),
            (1, 0, 0)
        );
        let cached_verify = fixture.run(&CacheOptions {
            verify_only: true,
            ..fixture.options()
        });
        assert_eq!(cached_verify.cache_hits, 1);
        assert!(fixture.run(&options).cache_warning.is_none());
    }

    #[test]
    fn manifest_roundtrip_without_creation_time_and_corruption_rejected() {
        let manifest = Manifest {
            identity: b"game".to_vec(),
            verify_only: false,
            entries: BTreeMap::from([(
                "x".into(),
                Entry {
                    jar: false,
                    stamp: Stamp {
                        len: 1,
                        modified_ns: 0,
                        created_ns: None,
                    },
                    scan: Scan {
                        bytes: 1,
                        hash: 123,
                        ..Scan::default()
                    },
                    warm: false,
                },
            )]),
        };
        let encoded = manifest.encode().unwrap();
        let decoded = Manifest::decode(&encoded).unwrap();
        assert_eq!(decoded.entries["x"].scan, manifest.entries["x"].scan);
        for length in 0..encoded.len() {
            assert!(Manifest::decode(&encoded[..length]).is_err());
        }
        let mut changed = encoded.clone();
        changed[10] ^= 1;
        assert!(Manifest::decode(&changed).is_err());
    }
}
