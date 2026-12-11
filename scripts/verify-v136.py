"""Strict, read-only acceptance checks and isolated QA for GreedyCraft v1.3.6.

JSON goes to stdout and a human report to stderr. --json-output saves JSON instead.
Log verification never writes into the evidence directory. Live QA reuses the
existing mixed-factory builder/copier and refuses to reuse a staging directory.
"""

import argparse
from collections import Counter, defaultdict
from datetime import datetime, timezone
import gzip
import json
import math
import os
from pathlib import Path
import re
import runpy
import shutil
import struct
import subprocess
import sys
import time
import uuid


REPO = Path(__file__).resolve().parents[1]
PROFILES = ("auto", "low", "low60", "balanced", "high")
LOG_NAMES = ("latest.log", "client.log", "smoke-client.log", "cleanmix.log",
             "crafttweaker.log", "client.log.stderr.log", "smoke-client.log.stderr.log")
SUMMARY_NAMES = ("menu-jfr-summary.json", "menu-only.json", "timing.json",
                 "machine-results.json", "qa-run.json")
DEFAULT_MAX_MENU_MS = 90000
DEFAULT_MAX_MEMORY_MIB = 6144
MEMORY = runpy.run_path(str(REPO / "benchmarks/mixed-factory/windows_memory.py"))
HEADER = re.compile(r"^\[(?P<time>\d{2}:\d{2}:\d{2}(?:\.\d+)?)\] \[(?P<thread>.*?)/(?P<level>TRACE|DEBUG|INFO|WARN|ERROR|FATAL)\] \[(?P<logger>[^]]+)\]: ?(?P<message>.*)$")
EXCEPTION = re.compile(r"(?:Exception in thread |(?:^|[ :])(?:[\w$]+\.)*[\w$]*(?:Exception|Error)(?::|$))")
STACK = re.compile(r"^\s*(?:at [\w.$]+\(|Caused by:|Suppressed:|\.\.\. \d+ more)")
SIGNATURE = re.compile(r"^The mod \S+ is expecting signature \S+ for source \S+\.jar, however there is no signature matching that description$")


def read_text(path):
    # Historical logs can contain native Windows stderr in the local code page.
    # Replacement is reported; it never hides ASCII severity markers.
    return path.read_bytes().decode("utf-8-sig", errors="replace")


def locations(root, name):
    return [p for p in (root / name, root / "logs" / name,
                        root / "instance/game" / name,
                        root / "instance/game/logs" / name) if p.is_file()]


def gate(report, name, passed, actual, expected):
    report["checks"].append(dict(name=name, passed=bool(passed), actual=actual, expected=expected))


def finish(report):
    report["passed"] = all(c["passed"] for c in report["checks"])
    report["failed_checks"] = [c["name"] for c in report["checks"] if not c["passed"]]
    return report


def numeric(value):
    return isinstance(value, (int, float)) and not isinstance(value, bool) and math.isfinite(value)


def parse_json(text):
    def reject_constant(token):
        raise ValueError("Non-JSON constant " + token)
    return json.loads(text, parse_constant=reject_constant)


def scan_events(text, source):
    """Keep ERROR/FATAL records with their complete stack; ignore caught TRACE stacks."""
    lines = text.splitlines()
    starts = [i for i, line in enumerate(lines) if HEADER.match(line)]
    if not starts or starts[0] != 0:
        starts.insert(0, 0)
    starts.append(len(lines))
    events = []
    index = 0
    while index < len(starts) - 1:
        start, end = starts[index:index + 2]
        index += 1
        if start == end:
            continue
        block = lines[start:end]
        match = HEADER.match(block[0])
        level = match["level"] if match else "UNCAUGHT"
        logger = match["logger"] if match else "stderr"
        message = match["message"] if match else block[0]
        if logger == "STDERR" and EXCEPTION.search(message):
            # Forge emits a header for each stack line; retain the whole trace.
            while index < len(starts) - 1:
                following = HEADER.match(lines[starts[index]])
                if not following or following["logger"] != "STDERR":
                    break
                end = starts[index + 1]
                index += 1
            block = lines[start:end]
        is_error = level in ("ERROR", "FATAL")
        has_stack = any(STACK.match(HEADER.match(line)["message"] if HEADER.match(line) else line)
                        for line in block[1:])
        has_exception = any(EXCEPTION.search(line) for line in block)
        uncaught = ((not match or logger == "STDERR") and has_exception and
                    (has_stack or any("Exception in thread " in line for line in block)))
        uncaught = uncaught or any("Exception in thread " in line for line in block)
        # Forge redirects individual stderr stack lines into separate INFO records.
        if logger == "STDERR" and has_exception:
            following = lines[start + 1:end + 2]
            uncaught = uncaught or any("\tat " in line or "Caused by:" in line for line in following)
        if not is_error and not uncaught:
            continue
        category = "runtime_error"
        if logger == "FML" and SIGNATURE.fullmatch(message):
            category = "forge_signature_notice"
        elif "cleanmix" in logger.lower():
            category = "cleanmix_critical"
        elif uncaught:
            category = "stderr_stack_trace" if logger == "STDERR" else "exception_stack_trace"
        events.append(dict(category=category, severity=level, logger=logger, message=message,
                           timestamp=match["time"] if match else None,
                           thread=match["thread"] if match else None,
                           record=block, location=dict(file=source, line=start + 1)))
    return events


def collect_events(logs):
    grouped = {}
    raw = Counter()
    for source, text in logs.items():
        if Path(source).name == "crafttweaker.log":
            continue
        for event in scan_events(text, source):
            raw[source] += 1
            # Console abbreviation of net.minecraft.foo.Bar is minecraft/Bar.
            # DEBUG/TRACE lines between records also differ across appenders.
            logger = re.split(r"[./]", event["logger"])[-1]
            key = (event["category"], event["timestamp"], event["thread"],
                   event["severity"], logger, event["message"])
            if key not in grouped:
                grouped[key] = {k: v for k, v in event.items() if k != "location"}
                grouped[key]["locations"] = []
                grouped[key]["record_variants"] = []
            grouped[key]["locations"].append(event["location"])
            if event["record"] != grouped[key]["record"]:
                grouped[key]["record_variants"].append(dict(location=event["location"], record=event["record"]))
    events = list(grouped.values())
    for event in events:
        event["count"] = max(Counter(p["file"] for p in event["locations"]).values())
    return events, dict(raw)


def chisel_sprites(path):
    # Existing accept.py / StellarCore SCS1 holder format, rather than JAR inspection.
    with gzip.open(path, "rb") as stream:
        header = stream.read(24)
        if len(header) != 24:
            raise ValueError("Incomplete StellarCore atlas header")
        magic, version, _, _, holders, _ = struct.unpack(">4s5I", header)
        if magic != b"SCS1" or version != 1 or holders > 2_000_000:
            raise ValueError("Unexpected StellarCore atlas cache format")
        textures = set()
        for _ in range(holders):
            length_bytes = stream.read(2)
            if len(length_bytes) != 2:
                raise ValueError("Incomplete atlas holder length")
            length, = struct.unpack(">H", length_bytes)
            name = stream.read(length)
            if len(name) != length or len(stream.read(13)) != 13:
                raise ValueError("Incomplete atlas holder")
            if name.startswith(b"chisel:") and b"-ctm" in name:
                textures.add(name)
        return len(textures)


def render_settings(game):
    settings = []
    for name, key in (("options.txt", "renderDistance"), ("optionsof.txt", "ofRenderDistanceChunks")):
        path = game / name
        if not path.is_file():
            continue
        for line in read_text(path).splitlines():
            if line.partition(":")[0] == key:
                raw = line.partition(":")[2].strip()
                settings.append(dict(file=str(path), key=key, value=int(raw) if re.fullmatch(r"\d+", raw) else raw))
    values = [item["value"] for item in settings]
    primary = any(item["key"] == "renderDistance" for item in settings)
    distance = values[0] if primary and values and all(value == values[0] for value in values) else None
    return dict(render_distance_chunks=distance, render_distance_settings=settings)


def memory_gate(report, root, summaries, require_smoke, jvm_memory, max_memory_mib):
    evidence, invalid, raw_samples = [], [], []
    sample_files = locations(root, "memory-samples.json")
    for path in sample_files:
        relative = str(path.relative_to(root))
        try:
            data = parse_json(read_text(path))
            if not isinstance(data, dict) or not isinstance(data.get("samples"), list):
                raise ValueError("Memory evidence must contain a samples array")
            samples = data["samples"]
            for row in samples:
                if not isinstance(row, dict) or any(not numeric(row.get(key)) or row[key] < 0
                       for key in ("working_set_bytes", "private_working_set_bytes", "commit_bytes", "elapsed_ms")):
                    raise ValueError("Each memory sample needs nonnegative WS, PrivateWS, commit and elapsed_ms")
                if not row["working_set_bytes"] or not row["private_working_set_bytes"] or row["private_working_set_bytes"] > row["working_set_bytes"]:
                    raise ValueError("Unavailable or inconsistent EX2 private working set")
                for key in ("lifetime_peak_working_set_bytes", "lifetime_peak_commit_bytes"):
                    if key in row and (not numeric(row[key]) or row[key] < 0):
                        raise ValueError("Invalid lifetime peak counter")
            if not samples:
                raise ValueError("Memory sampling produced no process samples")
            raw_samples.extend(samples)
            stats = MEMORY["summarize"](samples)
            stats.update({key: data.get(key) for key in ("render_distance_chunks", "render_distance_settings")})
            evidence.append(dict(file=relative, **stats))
            if data.get("errors"):
                invalid.append(dict(file=relative, error="Incomplete Windows memory sampling", details=data["errors"]))
        except (OSError, ValueError, TypeError, KeyError) as error:
            invalid.append(dict(file=relative, error=str(error)))
    for name, data in summaries.items():
        metrics = data.get("memory", data)
        if isinstance(metrics, dict) and any(key.startswith("peak_") and "working_set" in key for key in metrics):
            evidence.append(dict(metrics, file=name))
    if not (require_smoke or sample_files or evidence):
        return
    settings = [render_settings(base) for base in (root, root / "instance/game")
                if (base / "options.txt").is_file() or (base / "optionsof.txt").is_file()]
    distances = [item.get("render_distance_chunks") for item in evidence + settings]
    distances.extend(row.get("render_distance") for row in jvm_memory)
    for item in evidence:
        render = item.get("render_distance_settings")
        if render is not None and (not isinstance(render, list) or
                                   any(not isinstance(setting, dict) for setting in render)):
            invalid.append(dict(file=item["file"], error="Invalid render_distance_settings array"))
        else:
            distances.extend(setting.get("value") for setting in (render or []))
    limit = max_memory_mib * 1024 ** 2
    budget_fields = ("peak_working_set_bytes", "peak_private_working_set_bytes")
    valid = bool(evidence) and all(all(numeric(item.get(key)) and 0 < item[key] <= limit
                                    for key in budget_fields) and
                                item["peak_private_working_set_bytes"] <= item["peak_working_set_bytes"]
                                for item in evidence)
    render_ok = bool(distances) and all(type(value) is int and value == 6 for value in distances)
    inworld = [row for row in raw_samples if row.get("phase") == "inworld"]
    inworld_observed = len({row["elapsed_ms"] for row in inworld}) >= 2
    passed = valid and render_ok and not invalid and (not require_smoke or inworld_observed)
    report["metrics"]["windows_memory"] = evidence
    report["metrics"]["jvm_memory"] = jvm_memory
    gate(report, "inworld_memory_6gib_budget", passed,
         dict(evidence=evidence, invalid=invalid, render_distances=distances,
              inworld_sample_count=len(inworld), limit_bytes=limit),
         f"peak_private_working_set_bytes <= {limit} AND peak_working_set_bytes <= {limit}; render_distance == 6"
         + ("; at least two real in-world samples" if require_smoke else ""))
    if require_smoke:
        required = ("heap_used", "heap_committed", "heap_max", "nonheap_used", "nonheap_committed",
                    "metaspace_used", "direct_buffer_used", "loaded_chunks", "dimension", "render_distance")
        valid_jvm = (len(jvm_memory) >= 2 and
                     all(numeric(row.get("elapsed_ms")) and row["elapsed_ms"] >= 0 and
                         all(numeric(row.get(key)) and (key == "dimension" or row[key] >= 0)
                             for key in required) for row in jvm_memory) and
                     len({row["elapsed_ms"] for row in jvm_memory}) >= 2)
        gate(report, "inworld_jvm_memory_telemetry", valid_jvm, jvm_memory,
             "periodic in-world heap/non-heap/metaspace/direct/chunk/dimension/render-distance telemetry")


def verify_logs(root, zero_errors=False, require_smoke=False, max_menu_ms=DEFAULT_MAX_MENU_MS,
                max_memory_mib=DEFAULT_MAX_MEMORY_MIB):
    root = root.resolve(strict=True)
    report = dict(schema_version=1, version="v1.3.6", mode="verify-logs",
                  source=str(root), checks=[], notes=[], metrics={})
    logs = {str(p.relative_to(root)): read_text(p) for name in LOG_NAMES for p in locations(root, name)}
    report["log_files"] = {name: dict(bytes=(root / name).stat().st_size,
                                      utf8_replacement_characters=text.count("\ufffd"))
                           for name, text in logs.items()}
    gate(report, "runtime_log_evidence", any(Path(n).name in ("latest.log", "client.log", "smoke-client.log")
                                             and t.strip() for n, t in logs.items()),
         list(logs), "nonempty runtime log")
    summaries = {}
    invalid = []
    for name in SUMMARY_NAMES:
        for path in locations(root, name):
            relative = str(path.relative_to(root))
            try:
                data = parse_json(path.read_text(encoding="utf-8"))
                if not isinstance(data, dict):
                    raise ValueError("Summary must be an object")
                summaries[relative] = data
            except (ValueError, UnicodeError) as error:
                invalid.append(dict(file=relative, error=str(error)))
    report["summaries"] = summaries
    gate(report, "summary_json", not invalid, invalid, "valid UTF-8 JSON objects")
    menu_times = [dict(file=n, value=s["launcher_to_menu_ms"]) for n, s in summaries.items()
                  if "launcher_to_menu_ms" in s]
    report["metrics"]["launcher_to_menu_ms"] = menu_times
    gate(report, "launcher_to_menu_ms", bool(menu_times) and all(numeric(m["value"]) and
         0 <= m["value"] <= max_menu_ms for m in menu_times), menu_times,
         f"0 <= launcher_to_menu_ms <= {max_menu_ms} (measured by launcher)")
    exits = [dict(file=n, value=s["launcher_exit"]) for n, s in summaries.items() if "launcher_exit" in s]
    gate(report, "launcher_exit", bool(exits) and all(type(m["value"]) is int and m["value"] == 0 for m in exits),
         exits, "observed exit code 0")
    crash_dirs = [root / "crash-reports", root / "logs/crash-reports", root / "instance/game/crash-reports"]
    crashes = [str(p.relative_to(root)) for d in crash_dirs if d.is_dir() for p in d.rglob("*") if p.is_file()]
    crashes.extend(str(p.relative_to(root)) for base in (root, root / "instance/game")
                   for p in base.glob("hs_err_pid*.log"))
    report["crash_report_files"] = sorted(set(crashes))
    gate(report, "crash_reports", not crashes, len(set(crashes)), 0)
    events, raw = collect_events(logs)
    report["error_events"] = events
    counts = Counter()
    for event in events:
        counts[event["category"]] += event["count"]
    report["error_counts"] = dict(counts)
    report["raw_error_events_per_file"] = raw
    report["notes"].append("Mirrored events are deduplicated by timestamp/thread/severity/logger suffix/message using the maximum per-file count. All file/line locations and differing records remain in error_events.")
    report["notes"].append("Forge missing-signature notices are classified separately; this does not establish JAR authenticity. --zero-errors includes them.")
    critical = counts["cleanmix_critical"]
    gate(report, "cleanmix_log_evidence", any(Path(n).name == "cleanmix.log" and t.strip() for n, t in logs.items()),
         [n for n in logs if Path(n).name == "cleanmix.log"], "nonempty cleanmix.log")
    gate(report, "cleanmix_critical", critical == 0, critical, 0)
    ct = {n: t for n, t in logs.items() if Path(n).name == "crafttweaker.log"}
    gate(report, "crafttweaker_log_evidence", bool(ct) and all(t.strip() for t in ct.values()), list(ct), "nonempty crafttweaker.log")
    ct_records = []
    ct_unique = {}
    for name, text in ct.items():
        for number, line in enumerate(text.splitlines(), 1):
            match = re.search(r"\[(ERROR|FATAL|WARNING|WARN)\]", line)
            if match:
                level = "errors" if match[1] in ("ERROR", "FATAL") else "warnings"
                record = dict(file=name, line=number, severity=level, message=line)
                ct_records.append(record)
                ct_unique.setdefault((level, line), Counter())[name] += 1
    report["crafttweaker_findings"] = ct_records
    for level in ("errors", "warnings"):
        count = sum(max(c.values()) for (kind, _), c in ct_unique.items() if kind == level)
        gate(report, "crafttweaker_" + level, count == 0, count, 0)
    real_errors = sum(v for k, v in counts.items() if k != "forge_signature_notice")
    gate(report, "runtime_errors", real_errors == 0, real_errors, 0)
    if zero_errors:
        total = sum(counts.values()) + sum(max(c.values()) for (kind, _), c in ct_unique.items() if kind == "errors")
        gate(report, "zero_errors", total == 0, total, "0 ERROR/FATAL/uncaught events including signature notices")
    sprite_counts = []
    for base in (root / "config", root / "instance/game/config"):
        path = base / "stellarcore_stitcher_cache_vanilla.dat"
        if path.is_file():
            try:
                sprite_counts.append(dict(file=str(path.relative_to(root)), count=chisel_sprites(path)))
            except (OSError, ValueError, EOFError, struct.error) as error:
                sprite_counts.append(dict(file=str(path.relative_to(root)), count=None, error=str(error)))
    for name, data in summaries.items():
        if "chisel_ctm_sprites" in data:
            sprite_counts.append(dict(file=name, count=data["chisel_ctm_sprites"]))
    report["metrics"]["chisel_ctm_sprites"] = sprite_counts
    gate(report, "chisel_ctm_sprites", bool(sprite_counts) and all(numeric(s["count"]) and s["count"] >= 420
         for s in sprite_counts), sprite_counts, ">= 420 actual CTM atlas holders")
    recipes, stitches, lag = [], [], []
    recipe_re = re.compile(r"Added (\d+) alloy smelter recipes to JEI")
    stitch_re = re.compile(r"Stitched (\d+) texture sprites.*cache state: ([A-Z_]+).*took (\d+)ms")
    lag_re = re.compile(r"Running (\d+)ms behind, skipping (\d+) tick")
    for name, text in logs.items():
        for number, line in enumerate(text.splitlines(), 1):
            match = recipe_re.search(line)
            if match:
                recipes.append(dict(file=name, line=number, count=int(match[1])))
            match = stitch_re.search(line)
            if match:
                stitches.append(dict(file=name, line=number, sprites=int(match[1]),
                                     state=match[2], elapsed_ms=int(match[3]),
                                     cache_hit="(cached +" in line and match[2] == "AVAILABLE"))
            match = lag_re.search(line)
            if match:
                lag.append(dict(file=name, line=number, behind_ms=int(match[1]), skipped_ticks=int(match[2])))
    report["metrics"].update(enderio_alloy_recipes=recipes, atlas_stitches=stitches, server_lag=lag)
    gate(report, "enderio_alloy_recipes", bool(recipes) and all(r["count"] == 1083 for r in recipes), recipes, 1083)
    main_stitches = [max((s for s in stitches if s["file"] == name), key=lambda s: s["sprites"])
                     for name in dict.fromkeys(s["file"] for s in stitches)]
    gate(report, "atlas_stitch_cache_hit", bool(main_stitches) and all(s["cache_hit"] for s in main_stitches),
         main_stitches, "main atlas cached, AVAILABLE (small auxiliary atlases reported separately)")
    machine_reports, frames, ticks, jvm_memory = [], [], [], []
    for path in locations(root, "mixed-factory-results.txt"):
        name = str(path.relative_to(root))
        lines = read_text(path).splitlines()
        machines = []
        for number, line in enumerate(lines, 1):
            if line.startswith("MEMORY "):
                values = dict(file=name, line=number)
                for key, value in re.findall(r"(\w+)=(-?\d+(?:\.\d+)?)", line):
                    values[key] = float(value) if "." in value else int(value)
                jvm_memory.append(values)
            match = re.match(r"MACHINE (\S+) (\S+)(?: (.*))?$", line)
            if match:
                machines.append(dict(id=match[1], status=match[2], evidence=match[3] or "", line=number))
            match = re.match(r"(FRAME|TICK) (\S+) (.*)$", line)
            if match:
                values = dict(file=name, line=number, phase=match[2])
                for key, val in re.findall(r"(\w+)=(-?\d+(?:\.\d+)?)", match[3]):
                    values[key] = float(val) if "." in val else int(val)
                if match[1] == "TICK" and values.get("mean", 0) > 0:
                    values["tps_capacity_estimate"] = min(20, 1000 / values["mean"])
                (frames if match[1] == "FRAME" else ticks).append(values)
        failures = [dict(line=i, message=s) for i, s in enumerate(lines, 1) if s.startswith("FAIL")]
        smoke = any(s.startswith(("menu_to_player_ms=", "MACHINE ", "SUITE ", "FRAME ", "TICK ")) for s in lines)
        mixed_validation = None
        if "PASS" in lines:
            try:
                runpy.run_path(str(REPO / "benchmarks/mixed-factory/run.py"))["validate"](path)
            except (OSError, ValueError) as error:
                mixed_validation = str(error)
        machine_reports.append(dict(file=name, machines=machines, failures=failures, smoke=smoke,
                                    end="END" in lines, suites_finished="SUITES_FINISHED" in lines,
                                    mixed_pass="PASS" in lines and mixed_validation is None,
                                    mixed_validation_error=mixed_validation))
    report["machine_reports"] = machine_reports
    report["metrics"].update(frames=frames, ticks=ticks)
    smoke_reports = [r for r in machine_reports if r["smoke"]]
    if require_smoke or smoke_reports:
        complete = bool(smoke_reports) and all(r["end"] and not r["failures"] and
            ((r["suites_finished"] and r["machines"] and all(m["status"] == "PASS" for m in r["machines"]))
             or (r["mixed_pass"] and not r["machines"])) for r in smoke_reports)
        gate(report, "smoke_suite", complete, smoke_reports, "END and every requested machine PASS, or complete mixed-factory PASS")
    else:
        report["notes"].append("Menu-only evidence: in-world machine coverage and frame/TPS acceptance have not been demonstrated.")
    report["notes"].append("TICK records measure tick work, not elapsed wall-clock TPS; tps_capacity_estimate is explicitly an estimate. No frame/TPS budget is invented when samples are absent.")
    memory_gate(report, root, summaries, require_smoke, jvm_memory, max_memory_mib)
    return finish(report)


def command(args, cwd, timeout=180):
    result = subprocess.run([str(a) for a in args], cwd=cwd, stdout=subprocess.PIPE,
                            stderr=subprocess.STDOUT, timeout=timeout)
    return dict(exit_code=result.returncode, output=result.stdout.decode("utf-8-sig", errors="replace"))


def modified_text_files(repo):
    paths = set()
    for args in (("diff", "--name-only", "-z", "--diff-filter=ACMR", "HEAD"),
                 ("ls-files", "--others", "--exclude-standard", "-z")):
        result = subprocess.check_output(["git", "-C", str(repo), *args])
        paths.update(p.decode("utf-8") for p in result.split(b"\0") if p)
    return sorted(p for p in paths if Path(p).suffix.lower() in (".json", ".cfg", ".zs"))


def check_static(repo, java=None):
    report = dict(schema_version=1, version="v1.3.6", mode="check-static", source=str(repo),
                  checks=[], notes=[], commands={})
    exe = repo / "bin/gc112-preflight.exe"
    if exe.is_file():
        result = command([exe, "--game-dir", repo / "instance/game", "--json"], repo)
        try:
            preflight = json.loads(result["output"])
        except ValueError:
            preflight = {}
        report["commands"]["rust_preflight"] = result
        report["preflight"] = preflight
        blockers = [f for f in preflight.get("cleanroom_findings", []) if f.get("severity") == "blocker"]
        gate(report, "rust_preflight", result["exit_code"] == 0 and bool(preflight) and
             not preflight.get("corrupt_jars") and not blockers,
             dict(exit_code=result["exit_code"], blockers=blockers, corrupt=preflight.get("corrupt_jars"),
                  duplicate_slug_advisories=preflight.get("duplicate_slugs")),
             "Rust preflight succeeds with no corrupt/blocker mods")
        report["notes"].append("Rust duplicate_slugs are advisory name matches, including split coremod/loader JARs; they are preserved rather than promoted to a corruption failure.")
    else:
        gate(report, "rust_preflight", False, "missing " + str(exe), "bin/gc112-preflight.exe")
    checked, invalid = [], []
    for relative in modified_text_files(repo):
        path = repo / relative
        try:
            raw = path.read_bytes()
            if raw.startswith(b"\xef\xbb\xbf"):
                raise ValueError("UTF-8 BOM is forbidden")
            text = raw.decode("utf-8", errors="strict")
            if "\0" in text:
                raise ValueError("NUL in text file")
            if path.suffix.lower() == ".json":
                parse_json(text)
            checked.append(relative)
        except (OSError, ValueError, UnicodeError) as error:
            invalid.append(dict(file=relative, error=str(error)))
    report["modified_text_files"] = checked
    gate(report, "modified_utf8_no_bom", not invalid, dict(checked=len(checked), invalid=invalid),
         "every modified/untracked JSON/CFG/ZS decodes as UTF-8 without BOM; JSON parses")
    report["notes"].append("CFG/ZS checks validate encoding only. Rust preflight scans scripts; CraftTweaker runtime logs remain the authoritative ZenScript compilation gate.")
    shells = []
    for name in ("powershell.exe", "pwsh.exe"):
        shell = shutil.which(name)
        if shell and shell not in shells:
            shells.append(shell)
    gate(report, "powershell_available", bool(shells), shells, "PowerShell installed")
    for shell in shells:
        for profile in PROFILES:
            args = [shell, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File",
                    repo / "scripts/launch-greedycraft-112.ps1", "-DryRun", "-Profile", profile]
            if java:
                args.extend(["-JavaExe", java])
            result = command(args, repo, timeout=60)
            name = Path(shell).name + ":" + profile
            report["commands"][name] = result
            gate(report, "launcher_dry_run:" + name, result["exit_code"] == 0 and
                 "top.outlands.foundation.boot.Foundation" in result["output"], result["exit_code"], 0)
    package_args = [sys.executable, "-B", repo / "scripts/package-greedycraft-112.py", "--check", "--json"]
    runtime_java = java
    if not runtime_java:
        for result in report["commands"].values():
            found = re.search(r"Java \d+ \((.+)\) \| working directory:", result["output"])
            if found:
                runtime_java = Path(found[1])
                break
    if runtime_java:
        package_args.extend(["--runtime", Path(runtime_java).resolve().parent.parent])
    result = command(package_args, repo)
    report["commands"]["package_precheck"] = result
    package = parse_json(result["output"])
    report["package_precheck"] = package
    gate(report, "package_precheck", result["exit_code"] == 0 and package.get("ok") is True,
         dict(source=package.get("source"), commit=package.get("commit"), stale_pins=package.get("stale_pins"),
              failed=[c for c in package.get("checks", []) if c.get("ok") is False]),
         "all shared v1.3.6 prechecks pass for the committed snapshot used by actual builds")
    working = command([*package_args, "--working-tree"], repo)
    report["commands"]["package_working_tree_audit"] = working
    working_package = parse_json(working["output"])
    report["package_working_tree_audit"] = working_package
    checks = working_package.get("checks", [])
    # The raw working directory includes ignored player caches. They are still
    # reported by the packager's stricter directory audit, but cannot enter the
    # immutable Git archive. Every other release invariant must already hold.
    unresolved = [c for c in checks if c.get("ok") is False and c["name"] != "player_data"]
    private = next((c.get("actual", []) for c in checks if c["name"] == "player_data"), [])
    tracked = subprocess.check_output(["git", "-C", str(repo), "ls-files", "-z"])
    tracked_names = [p.decode("utf-8") for p in tracked.split(b"\0") if p]
    tracked_private = [p for p in private if any(t == "instance/game/" + p or
                       t.startswith("instance/game/" + p + "/") for t in tracked_names)]
    gate(report, "package_working_tree_invariants", working_package.get("ok") is not None and
         not unresolved and not tracked_private,
         dict(stale_pins=working_package.get("stale_pins"), failed=unresolved, tracked_player_data=tracked_private),
         "current v1.3.6 pins and production checks pass; no tracked player data")
    if private:
        report["notes"].append("Raw package --working-tree audit reports local player data: " +
                               ", ".join(private) + ". Committed-archive and tracked-player-data checks above determine release contamination.")
    return finish(report)


def write_json(path, data):
    path.write_text(json.dumps(data, indent=2, ensure_ascii=False, allow_nan=False) + "\n", encoding="utf-8")


def cache_inventory(output, game):
    files = list((output / "instance/cleanroom-cache").glob("*.aot"))
    files.extend((game / "config").glob("stellarcore_stitcher_cache*"))
    return [dict(file=str(path.relative_to(output)), bytes=path.stat().st_size,
                 modified_ns=path.stat().st_mtime_ns) for path in sorted(files) if path.is_file()]


def qa_launch_command(output, shell, jdk, args, log_name):
    # -File cannot reliably bind repeated native arguments to a PowerShell
    # string[] on Windows PowerShell 5.1. Pass JSON as data, then splat the
    # existing launcher's ExtraJvmArgs array without eval or shell interpolation.
    config = dict(launcher=str(output / "scripts/launch-greedycraft-112.ps1"),
                  java=str(jdk / "java.exe"), profile=args.profile,
                  log=str(output / log_name), visible=args.visible_window, extra=args.extra_jvm_arg)
    write_json(output / "qa-launch-arguments.json", config)
    wrapper = output / "qa-launch.ps1"
    wrapper.write_text("$ErrorActionPreference = 'Stop'\n"
                       "$data = Get-Content -Raw -LiteralPath (Join-Path $PSScriptRoot 'qa-launch-arguments.json') -Encoding UTF8 | ConvertFrom-Json\n"
                       "$launchArgs = @{ JavaExe = $data.java; Profile = $data.profile; Wait = $true; LogOut = $data.log; ExtraJvmArgs = @($data.extra) }\n"
                       "if ($data.visible) { $launchArgs.VisibleWindow = $true }\n"
                       "& $data.launcher @launchArgs\nexit $LASTEXITCODE\n", encoding="utf-8")
    return [shell, "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "Bypass", "-File", str(wrapper)]


def run_qa_launch(args, output, game, shell, jdk, env, launch_kind):
    log_name = "client.log" if args.run_menu_qa else "smoke-client.log"
    launch = qa_launch_command(output, shell, jdk, args, log_name)
    started = datetime.now(timezone.utc).isoformat()
    before = time.perf_counter_ns()
    menu_ms, timed_out, sampler = None, False, None
    marker = game / "mixed-factory-results.txt"
    phase, stage, position, next_sample = "startup", "startup", 0, 0
    caches_before = cache_inventory(output, game)
    settings_before = render_settings(game)
    sampling_errors = []
    with (output / "launcher.log").open("wb") as stream:
        process = subprocess.Popen(launch, cwd=output, env=env, stdout=stream, stderr=subprocess.STDOUT)
        try:
            sampler = MEMORY["DescendantMemorySampler"](process.pid)
            while True:
                elapsed = (time.perf_counter_ns() - before) / 1e9
                if marker.is_file():
                    try:
                        with marker.open(encoding="utf-8", errors="replace") as records:
                            records.seek(position)
                            for line in iter(records.readline, ""):
                                if line.startswith("menu framebuffer=") and menu_ms is None:
                                    menu_ms = round(elapsed * 1000)
                                if line.startswith("menu_to_player_ms="):
                                    phase, stage = "inworld", "arrival"
                                if line.startswith(("client phase ", "server phase ")):
                                    stage = line.split()[2]
                            position = records.tell()
                    except PermissionError:
                        pass
                if process.poll() is not None:
                    break
                if elapsed >= next_sample:
                    sampler.sample(elapsed * 1000, phase, stage)
                    next_sample = elapsed + 1.0
                if elapsed > args.timeout:
                    timed_out = True
                    break
                time.sleep(0.05 if menu_ms is None else 0.1)
        except OSError as error:
            sampling_errors.append(dict(error=str(error)))
        finally:
            if process.poll() is None:
                # Terminate only this invocation's process tree, including on
                # sampler failure. No global Java matching or memory trimming.
                subprocess.run(["taskkill.exe", "/PID", str(process.pid), "/T", "/F"],
                               stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False)
                process.wait(timeout=30)
            if sampler:
                sampler.close()
    samples = sampler.samples if sampler else []
    settings = render_settings(game)
    settings["render_distance_settings"] = settings_before["render_distance_settings"] + settings["render_distance_settings"]
    stats = dict(MEMORY["summarize"](samples), **settings)
    overhead = sampler.poll_overhead_ms if sampler else []
    stats["sampling_overhead_ms"] = dict(p95=MEMORY["percentile"](overhead, .95), max=max(overhead, default=None))
    memory = dict(schema_version=1, source="Windows GetProcessMemoryInfo / PROCESS_MEMORY_COUNTERS_EX2",
                  launcher_pid=process.pid, process_selection="launcher descendants with Foundation main class only",
                  sample_interval_seconds=1.0, processes=sampler.processes if sampler else [],
                  errors=sampling_errors + (sampler.errors if sampler else []), samples=samples,
                  **stats)
    write_json(output / "memory-samples.json", memory)
    summary = dict(launcher_to_menu_ms=menu_ms, launcher_exit=process.returncode,
                   started_utc=started, finished_utc=datetime.now(timezone.utc).isoformat(),
                   timed_out=timed_out, mode="menu" if args.run_menu_qa else "smoke", launch_kind=launch_kind,
                   suite=args.suite, requested_cases=args.case, isolated_instance=str(game),
                   jfr_exists=False, max_menu_ms=args.max_menu_ms, max_memory_mib=args.max_memory_mib,
                   extra_jvm_args=args.extra_jvm_arg, caches_before=caches_before,
                   caches_after=cache_inventory(output, game), **stats)
    write_json(output / "menu-jfr-summary.json", summary)
    write_json(output / "qa-run.json", summary)
    report = verify_logs(output, args.zero_errors, require_smoke=args.run_smoke_qa or args.require_smoke,
                         max_menu_ms=args.max_menu_ms, max_memory_mib=args.max_memory_mib)
    gate(report, "qa_timeout", not timed_out, timed_out, False)
    gate(report, "windows_memory_sampling", bool(samples) and not memory["errors"],
         dict(samples=len(samples), errors=memory["errors"], processes=memory["processes"]),
         "real Windows samples of this launcher's Minecraft descendant")
    return summary, finish(report)


def archive_cold_evidence(output, game):
    archive = output / "cold-run"
    archive.mkdir()
    # Preserve the complete cold evidence before the same instance is reopened.
    for name in dict.fromkeys((*LOG_NAMES, *SUMMARY_NAMES, "memory-samples.json", "launcher.log", "mixed-factory-results.txt")):
        for path in locations(output, name):
            target = archive / path.relative_to(output)
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(path, target)
            path.unlink()
    target_game = archive / "instance/game"
    target_game.mkdir(parents=True, exist_ok=True)
    for name in ("options.txt", "optionsof.txt", "config/stellarcore_stitcher_cache_vanilla.dat"):
        source = game / name
        if source.is_file():
            target = target_game / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(source, target)
    return archive


def run_qa(args):
    install = args.install.resolve(strict=True)
    reference = REPO.parent / "launch-60s-qa"
    output = (args.staging_dir or REPO / "benchmarks/mixed-factory/runs" /
              (datetime.now().strftime("%Y%m%d-%H%M%S-") + uuid.uuid4().hex[:8])).resolve()
    world = args.world.resolve(strict=True) if args.world else None
    if output.exists() or output.is_relative_to(install / "instance") or install.is_relative_to(output):
        raise ValueError("Choose a new staging directory outside the source instance and its ancestors")
    if output == reference or output.is_relative_to(reference):
        raise ValueError("The reference QA directory is read-only; choose a different staging directory")
    if world and (not (world / "level.dat").is_file() or output.is_relative_to(world) or world.is_relative_to(output)):
        raise ValueError("--world must be a separate save containing level.dat")
    if args.run_menu_qa and args.case:
        raise ValueError("--case applies to --run-smoke-qa only")
    # Catch the Wave 3 cross-suite artifact before spending minutes launching.
    if args.suite != "all" and any(not case.startswith(args.suite + "/") for case in args.case):
        raise ValueError("Every --case must belong to --suite, or select --suite all")
    helper = install / "benchmarks/mixed-factory/run.py"
    if not helper.is_file():
        helper = REPO / "benchmarks/mixed-factory/run.py"
    sys.dont_write_bytecode = True
    benchmark = runpy.run_path(str(helper))
    jdk = benchmark["full_jdk"](args.jdk, install)
    benchmark["inputs"](install)
    shell = shutil.which("pwsh.exe") or shutil.which("powershell.exe")
    if not shell:
        raise ValueError("PowerShell is required")
    output.mkdir(parents=True, exist_ok=False)
    build = output / "build"
    build.mkdir()
    print("Building existing mixed-factory probe and copying isolated instance: " + str(output), file=sys.stderr, flush=True)
    # Use the existing builder in a child so its Java/compiler output cannot
    # contaminate our machine-readable stdout. No alternate probe is introduced.
    with (output / "probe-build.log").open("wb") as build_log:
        builder = ("import runpy,sys; from pathlib import Path; h=runpy.run_path(sys.argv[1]); "
                   "h['build'](Path(sys.argv[2]),Path(sys.argv[3]),h['inputs'](Path(sys.argv[4])))")
        subprocess.run([sys.executable, "-B", "-c", builder, str(helper), str(build), str(jdk), str(install)],
                       stdout=build_log, stderr=subprocess.STDOUT, check=True)
    probe = build / "gc112-mixed-factory.jar"
    game = benchmark["copy_instance"](install, output, world, probe)
    # Do not inherit selectors/gates from another QA session.
    env = {k: v for k, v in os.environ.items() if not k.startswith(("GC112_MACHINE_", "GC112_QA_"))}
    env.update(GC112_FACTORY_BENCHMARK="1", GC112_QA_MENU_ONLY="1" if args.run_menu_qa else "0",
               GC112_QA_GAMEPLAY_MEMORY="1" if args.run_smoke_qa else "0",
               GC112_MACHINE_SUITE=args.suite, GC112_MACHINE_CASES=",".join(args.case))
    cold_summary, cold_report = run_qa_launch(args, output, game, shell, jdk, env, "cold")
    report = cold_report
    if args.warm_rerun:
        archive = archive_cold_evidence(output, game)
        write_json(archive / "acceptance.json", cold_report)
        print("Cold evidence saved; launching the same isolated instance again for warm QA", file=sys.stderr, flush=True)
        warm_summary, report = run_qa_launch(args, output, game, shell, jdk, env, "warm")
        write_json(output / "warm-menu-summary.json",
                   dict(cold=cold_summary, warm=warm_summary, cold_passed=cold_report["passed"],
                        warm_passed=report["passed"], cold_evidence=str(archive),
                        cache_scope="First and second invocation in the same isolated copy; inherited caches are inventoried, not erased or fabricated."))
        report["checks"].extend(dict(check, name="cold:" + check["name"]) for check in cold_report["checks"])
        report["runs"] = dict(cold=cold_summary, warm=warm_summary)
    else:
        report["runs"] = dict(cold=cold_summary)
    return finish(report)


def human_report(report):
    lines = ["v1.3.6 acceptance: " + ("PASS" if report["passed"] else "FAIL"),
             "Mode: " + report["mode"], "Source: " + report["source"]]
    for check in report["checks"]:
        actual = json.dumps(check["actual"], ensure_ascii=False)
        if len(actual) > 320:
            actual = actual[:317] + "..."
        if check["name"].endswith(("launcher_to_menu_ms", "inworld_memory_6gib_budget")):
            actual += "; expected: " + str(check["expected"])
        lines.append(("PASS " if check["passed"] else "FAIL ") + check["name"] + ": " + actual)
    if report.get("error_events"):
        lines.append("Error breakdown (full records and every location are in JSON):")
        groups = defaultdict(list)
        for event in report["error_events"]:
            groups[(event["category"], event["severity"], event["logger"], event["message"])].append(event)
        for (category, severity, logger, message), events in groups.items():
            location = events[0]["locations"][0]
            count = sum(e["count"] for e in events)
            lines.append(f"  {count}x {category} [{severity}] [{logger}] {message} ({location['file']}:{location['line']})")
    for kind in ("frames", "ticks"):
        for metric in report.get("metrics", {}).get(kind, []):
            lines.append(kind + " " + json.dumps(metric, ensure_ascii=False))
    lines.extend("Note: " + note for note in report.get("notes", []))
    return "\n".join(lines) + "\n"


def parse_args(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_mutually_exclusive_group(required=True)
    modes.add_argument("--check-static", action="store_true")
    modes.add_argument("--verify-logs", type=Path, metavar="DIR")
    modes.add_argument("--run-menu-qa", action="store_true")
    modes.add_argument("--run-smoke-qa", action="store_true")
    parser.add_argument("--zero-errors", action="store_true", help="also reject Forge missing-signature notices")
    parser.add_argument("--require-smoke", action="store_true", help="require completed in-world machine coverage")
    parser.add_argument("--max-menu-ms", type=int, default=DEFAULT_MAX_MENU_MS,
                        help="inclusive launcher-to-menu limit in milliseconds (default: 90000)")
    parser.add_argument("--max-memory-mib", type=int, default=DEFAULT_MAX_MEMORY_MIB,
                        help="inclusive limit for BOTH total and private working set (default: 6144 MiB)")
    parser.add_argument("--install", type=Path, default=REPO)
    parser.add_argument("--java", type=Path, help="Java executable for static launcher checks")
    parser.add_argument("--jdk", type=Path, help="full Java 25 JDK root for isolated QA")
    parser.add_argument("--profile", choices=PROFILES, default="low")
    parser.add_argument("--staging-dir", type=Path, help="new directory; never an existing reference run")
    parser.add_argument("--world", type=Path, help="save to copy; source is never opened by Minecraft")
    parser.add_argument("--suite", default="technical-coverage", help="existing mixed-factory suite name")
    parser.add_argument("--case", action="append", default=[], help="full suite/case ID, repeatable")
    parser.add_argument("--timeout", type=int, default=600, help="deadline for each cold/warm QA launch in seconds")
    parser.add_argument("--extra-jvm-arg", action="append", default=[], metavar="ARG",
                        help="repeatable launcher ExtraJvmArgs; use --extra-jvm-arg=-XX:...")
    parser.add_argument("--warm-rerun", action="store_true",
                        help="launch twice in the same staging instance and save warm-menu-summary.json")
    parser.add_argument("--visible-window", action="store_true")
    parser.add_argument("--json", action="store_true", help="JSON is always the stdout format")
    parser.add_argument("--json-output", type=Path, help="save JSON here instead of stdout")
    parser.add_argument("--report-output", type=Path, help="also save the human report here")
    args = parser.parse_args(argv)
    if args.timeout <= 0:
        parser.error("--timeout must be positive")
    if args.max_menu_ms <= 0 or args.max_memory_mib <= 0:
        parser.error("--max-menu-ms and --max-memory-mib must be positive")
    if (args.warm_rerun or args.extra_jvm_arg) and not (args.run_menu_qa or args.run_smoke_qa):
        parser.error("--warm-rerun and --extra-jvm-arg apply to live QA launches")
    protected = [REPO.parent / "launch-60s-qa"]
    if args.verify_logs:
        protected.append(args.verify_logs.resolve())
    for path in (args.json_output, args.report_output):
        if path and any(path.resolve() == base.resolve() or path.resolve().is_relative_to(base.resolve())
                        for base in protected):
            parser.error("Reports must be written outside the read-only evidence directory")
    return args


def main(argv=None):
    args = parse_args(argv)
    try:
        if args.check_static:
            report = check_static(args.install.resolve(strict=True), args.java)
        elif args.verify_logs:
            report = verify_logs(args.verify_logs, args.zero_errors, args.require_smoke,
                                 max_menu_ms=args.max_menu_ms, max_memory_mib=args.max_memory_mib)
        else:
            report = run_qa(args)
    except (OSError, ValueError, subprocess.SubprocessError, KeyError) as error:
        report = finish(dict(schema_version=1, version="v1.3.6", mode="execution-error",
                             source=str(args.verify_logs or args.install), notes=[],
                             checks=[dict(name="execution", passed=False, actual=str(error),
                                          expected="complete acceptance evidence")]))
    rendered = human_report(report)
    print(rendered, file=sys.stderr, end="")
    payload = json.dumps(report, indent=2, ensure_ascii=False, allow_nan=False) + "\n"
    for path, data in ((args.json_output, payload), (args.report_output, rendered)):
        if path:
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(data, encoding="utf-8")
    if not args.json_output:
        print(payload, end="")
    return 0 if report["passed"] else 1


if __name__ == "__main__":
    sys.exit(main())
