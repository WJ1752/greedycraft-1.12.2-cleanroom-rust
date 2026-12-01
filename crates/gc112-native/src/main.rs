//! Command-line entry point for the Cleanroom pre-flight scan.
#![forbid(unsafe_code)]

use gc112_native::warmer::{PreflightReport, preflight};
use std::env;
use std::fmt::Write as _;
use std::io::{self, Write as _};
use std::path::PathBuf;
use std::process::ExitCode;

const USAGE: &str =
    "Usage: gc112-preflight --game-dir <1.12.2-game-dir> [--threads N] [--json] [--verify-only]

  --threads N     Worker count (default: available CPUs, maximum 32).
  --json          Emit the full report, including hexadecimal FNV-1a64 digests.
  --verify-only   Scan JARs for ZIP structure and mod conflicts. Skip ZenScripts.
  --help          Show this help.

Exit codes: 0 completed, 1 argument or I/O error, 2 corrupt JARs found.";

fn json_string(value: &str) -> String {
    let mut result = String::with_capacity(value.len() + 2);
    result.push('"');
    for c in value.chars() {
        match c {
            '"' => result.push_str("\\\""),
            '\\' => result.push_str("\\\\"),
            '\n' => result.push_str("\\n"),
            '\r' => result.push_str("\\r"),
            '\t' => result.push_str("\\t"),
            '\0'..='\u{1f}' => write!(result, "\\u{:04x}", c as u32).unwrap(),
            _ => result.push(c),
        }
    }
    result.push('"');
    result
}

fn json_array(items: &[String]) -> String {
    let values: Vec<_> = items.iter().map(|s| json_string(s)).collect();
    format!("[{}]", values.join(","))
}

fn json(report: &PreflightReport) -> String {
    let duplicates: Vec<_> = report
        .duplicate_slugs
        .iter()
        .map(|(slug, paths)| format!("{}:{}", json_string(slug), json_array(paths)))
        .collect();
    let findings: Vec<_> = report
        .cleanroom_findings
        .iter()
        .map(|f| {
            format!(
                r#"{{"path":{},"slug":{},"severity":{},"recommendation":{}}}"#,
                json_string(&f.path),
                json_string(&f.slug),
                json_string(f.severity),
                json_string(f.recommendation)
            )
        })
        .collect();
    let digests: Vec<_> = report
        .digests
        .iter()
        .map(|(path, hash)| format!(r#"{}:"{hash:016x}""#, json_string(path)))
        .collect();
    format!(
        r#"{{
  "jars_scanned": {},
  "scripts_scanned": {},
  "total_bytes_warmed": {},
  "elapsed_ms": {},
  "throughput_mb_s": {:.3},
  "script_lines": {},
  "recipe_directives": {},
  "stage_directives": {},
  "corrupt_jars": {},
  "duplicate_slugs": {{{}}},
  "cleanroom_findings": [{}],
  "digests": {{{}}}
}}"#,
        report.jars_scanned,
        report.scripts_scanned,
        report.total_bytes_warmed,
        report.elapsed_ms,
        report.throughput_mb_s,
        report.script_lines,
        report.recipe_directives,
        report.stage_directives,
        json_array(&report.corrupt_jars),
        duplicates.join(","),
        findings.join(","),
        digests.join(",")
    )
}

fn table(report: &PreflightReport) -> String {
    let blockers = report
        .cleanroom_findings
        .iter()
        .filter(|f| f.severity == "blocker")
        .count();
    let cautions = report
        .cleanroom_findings
        .iter()
        .filter(|f| f.severity == "caution")
        .count();
    let mut output = format!(
        "Cleanroom 1.12.2 pre-flight\n\n\
         JARs / scripts         {} / {}\n\
         Bytes read             {}\n\
         Elapsed                {} ms\n\
         Read throughput        {:.2} MB/s ({:.3} GB/s)\n\
         Script lines           {}\n\
         Recipe / stage hits    {} / {}\n\
         Corrupt JARs           {}\n\
         Duplicate slugs        {}\n\
         Blockers / cautions    {} / {}",
        report.jars_scanned,
        report.scripts_scanned,
        report.total_bytes_warmed,
        report.elapsed_ms,
        report.throughput_mb_s,
        report.throughput_mb_s / 1000.0,
        report.script_lines,
        report.recipe_directives,
        report.stage_directives,
        report.corrupt_jars.len(),
        report.duplicate_slugs.len(),
        blockers,
        cautions
    );
    for path in &report.corrupt_jars {
        write!(output, "\n[corrupt] {path}").unwrap();
    }
    for (slug, paths) in &report.duplicate_slugs {
        write!(output, "\n[duplicate] {slug}: {}", paths.join(", ")).unwrap();
    }
    for f in &report.cleanroom_findings {
        write!(
            output,
            "\n[{}] {}: {}",
            f.severity, f.path, f.recommendation
        )
        .unwrap();
    }
    output
}

fn run() -> Result<ExitCode, String> {
    let mut args = env::args_os().skip(1);
    let mut game_dir = None;
    let mut threads = 0;
    let mut emit_json = false;
    let mut verify_only = false;
    while let Some(arg) = args.next() {
        match arg.to_str() {
            Some("--game-dir") => {
                game_dir = Some(PathBuf::from(
                    args.next().ok_or("--game-dir requires a directory")?,
                ));
            }
            Some("--threads") => {
                threads = args
                    .next()
                    .and_then(|n| n.to_str()?.parse::<usize>().ok())
                    .filter(|&n| n > 0)
                    .ok_or("--threads requires a positive integer")?;
            }
            Some("--json") => emit_json = true,
            Some("--verify-only") => verify_only = true,
            Some("--help" | "-h") => {
                println!("{USAGE}");
                return Ok(ExitCode::SUCCESS);
            }
            _ => {
                return Err(format!(
                    "Unknown argument {}\n{USAGE}",
                    arg.to_string_lossy()
                ));
            }
        }
    }
    let game_dir = game_dir.ok_or(USAGE)?;
    let report = preflight(&game_dir, threads, verify_only)
        .map_err(|e| format!("{}: {e}", game_dir.display()))?;
    let output = if emit_json {
        json(&report)
    } else {
        table(&report)
    };
    writeln!(io::stdout().lock(), "{output}").map_err(|e| e.to_string())?;
    Ok(if report.corrupt_jars.is_empty() {
        ExitCode::SUCCESS
    } else {
        ExitCode::from(2)
    })
}

fn main() -> ExitCode {
    run().unwrap_or_else(|error| {
        eprintln!("gc112-preflight: {error}");
        ExitCode::FAILURE
    })
}
