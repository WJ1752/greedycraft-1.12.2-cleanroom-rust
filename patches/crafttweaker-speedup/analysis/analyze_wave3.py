#!/usr/bin/env python3
"""Read-only Wave3 CraftTweaker investigation; writes stay beside this script.

Run with Python 3.10+ and -B. This script never patches jars, compiles Java,
launches Minecraft, calls Git, or writes to the reference instance.
"""
from __future__ import annotations

import argparse
import collections
import concurrent.futures
from datetime import datetime, timezone
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
WAVE3 = REPO.parent / "launch-60s-qa/startup-wave3-final"
CT_NAME = "CraftTweaker2-1.12-4.1.20.647.jar"
CT_JAR = REPO / "instance/game/mods" / CT_NAME
LATEST_LOG = WAVE3 / "latest.log"
CT_LOG = WAVE3 / "instance/game/crafttweaker.log"
JDK_BIN = Path(os.environ.get("APPDATA", "")) / (
    "sunrise/launcher/minecraft/runtime/java-runtime-epsilon/"
    "windows-x64/java-runtime-epsilon/bin"
)

CT_CLASSES = (
    "crafttweaker.mc1120.CraftTweaker",
    "crafttweaker.CraftTweakerAPI",
    "crafttweaker.runtime.CrTTweaker",
    "crafttweaker.runtime.ITweaker",
    "crafttweaker.runtime.ScriptLoader",
    "crafttweaker.runtime.ScriptLoader$LoaderStage",
    "crafttweaker.api.logger.FileLogger",
    "crafttweaker.api.logger.MTLogger",
    "crafttweaker.mc1120.logger.MCLogger",
    "crafttweaker.mc1120.proxies.CommonProxy",
    "crafttweaker.mc1120.proxies.ClientProxy",
    "crafttweaker.mc1120.events.CommonEventHandler",
    "crafttweaker.mc1120.events.ActionApplyEvent",
    "crafttweaker.api.minecraft.CraftTweakerMC",
    "crafttweaker.zenscript.GlobalRegistry",
    "crafttweaker.zenscript.CrTCompileEnvironment",
    "crafttweaker.zenscript.CrTGlobalEnvironment",
    "crafttweaker.preprocessor.PreprocessorManager",
    "crafttweaker.mc1120.brackets.BracketHandlerItem",
    "crafttweaker.mc1120.brackets.BracketHandlerOre",
    "crafttweaker.mc1120.brackets.BracketHandlerLiquid",
    "crafttweaker.mc1120.item.MCItemStack",
    "crafttweaker.mc1120.oredict.MCOreDict",
    "crafttweaker.mc1120.oredict.MCOreDictEntry",
    "crafttweaker.mc1120.liquid.MCLiquidStack",
    "crafttweaker.mc1120.util.CraftTweakerHacks",
    "crafttweaker.mc1120.events.ScriptRunEvent",
    "crafttweaker.runtime.events.CrTLoaderLoadingEvent",
    "crafttweaker.runtime.events.CrTScriptLoadingEvent",
    "crafttweaker.util.EventList",
    "crafttweaker.api.event.IEventHandle",
    "crafttweaker.util.IEventHandler",
    "stanhebben.zenscript.ZenModule",
    "stanhebben.zenscript.ZenModule$MyClassLoader",
    "stanhebben.zenscript.ZenParsedFile",
    "stanhebben.zenscript.ZenTokener",
    "stanhebben.zenscript.parser.TokenStream",
    "stanhebben.zenscript.compiler.TypeRegistry",
    "stanhebben.zenscript.type.natives.JavaMethod",
)

STAGES = {
    "PREINITIALIZATION": "PREINIT", "INITIALIZATION": "INIT",
    "POSTINITIALIZATION": "POSTINIT", "AVAILABLE": "AVAILABLE",
}
CT_RECORD = re.compile(r"^\[([^]]+)\]\[([^]]+)\]\[([^]]+)\] (.*)$")
WALL_RECORD = re.compile(
    r"^\[(\d{2}:\d{2}:\d{2}(?:[.,]\d+)?)\] \[([^]]+)/([A-Z]+)\] \[([^]]+)\]: (.*)$"
)
ACTION_PREFIXES = (
    "Adding ", "Removing ", "Added ", "Removed ", "Renaming ",
    "Setting ", "Hiding ", "Making ", "Registering ", "Unregistering ",
    "Changing ", "Replacing ", "Disabling ", "Enabling ", "Mirroring ",
)


def digest(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def write_text(relative: str, text: str) -> None:
    path = HERE / relative
    if not path.resolve().is_relative_to(HERE):
        raise ValueError("Output must stay inside the assigned analysis directory")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8", newline="\n")


def read_lines(path: Path) -> tuple[bytes, list[str]]:
    data = path.read_bytes()
    return data, data.decode("utf-8-sig", errors="replace").splitlines()


def script_inventory(directory: Path) -> dict:
    files = []
    for path in sorted(directory.rglob("*.zs")):
        data, lines = read_lines(path)
        files.append({
            "path": path.relative_to(directory).as_posix(),
            "bytes": len(data),
            "physical_lines": len(lines),
            "lf_bytes": data.count(b"\n"),
            "sha256": digest(data),
        })
    return {
        "directory": str(directory),
        "exists": directory.exists(),
        "count": len(files),
        "physical_lines": sum(f["physical_lines"] for f in files),
        "lf_bytes": sum(f["lf_bytes"] for f in files),
        "bytes": sum(f["bytes"] for f in files),
        "files": files,
    }


def bracket_inventory(directory: Path) -> dict:
    """Conservative static bracket-text survey, not a ZenScript parse or runtime profile.

    Skip comments, quoted strings and preprocessor lines with a small lexical
    scanner. Require a colon inside angle brackets, excluding generic types and
    '<*>'; keep a separate count for the special any-ingredient bracket.
    """
    counts, locations = collections.Counter(), {}
    for path in sorted(directory.rglob("*.zs")):
        text = path.read_text(encoding="utf-8-sig", errors="strict")
        masked = list(text)
        i = 0
        while i < len(text):
            start = i
            if text.startswith("//", i) or text[i] == "#" and not text[text.rfind("\n", 0, i) + 1:i].strip():
                end = text.find("\n", i)
                i = len(text) if end < 0 else end
            elif text.startswith("/*", i):
                end = text.find("*/", i + 2)
                i = len(text) if end < 0 else end + 2
            elif text[i] in ("'", '"'):
                quote = text[i]
                i += 1
                while i < len(text):
                    if text[i] == chr(92):
                        i += 2
                    elif text[i] == quote:
                        i += 1
                        break
                    else:
                        i += 1
            else:
                i += 1
                continue
            for j in range(start, min(i, len(text))):
                if masked[j] != "\n":
                    masked[j] = " "
        code = "".join(masked)
        for match in re.finditer(r"<([^<>\r\n]+)>", code):
            value = match.group(1).strip()
            if ":" not in value and value != "*":
                continue
            counts[value] += 1
            locations.setdefault(value, {"script": path.relative_to(directory).as_posix(),
                                         "line": text.count("\n", 0, match.start()) + 1})
    groups, unique_groups = collections.Counter(), collections.Counter()
    for value, count in counts.items():
        prefix = value.split(":", 1)[0]
        group = "ore" if prefix == "ore" else "liquid" if prefix in ("liquid", "fluid") else "any" if value == "*" else "item_or_other"
        groups[group] += count
        unique_groups[group] += 1
    ore_wildcards = {k: v for k, v in counts.items() if k.startswith("ore:") and "*" in k}
    return {
        "definition": "Static colon-bearing angle-bracket text outside comments, strings and preprocessor lines, plus <*>. A conservative lexical survey; includes disabled/conditional script code, is not a full ZenScript parse and is not runtime call frequency.",
        "occurrences": sum(counts.values()), "distinct_texts": len(counts),
        "occurrences_by_group": dict(groups), "distinct_texts_by_group": dict(unique_groups),
        "ore_wildcard_occurrences": sum(ore_wildcards.values()),
        "ore_wildcard_texts": ore_wildcards,
        "top_repeated_texts": [{"text": k, "occurrences": v, **locations[k]}
                                for k, v in counts.most_common(25)],
    }


def file_metadata(path: Path, data: bytes) -> dict:
    stat = path.stat()
    return {
        "path": str(path), "bytes": len(data), "sha256": digest(data),
        "decimal_MB": len(data) / 1_000_000, "binary_MiB": len(data) / 1_048_576,
        "mtime_utc": datetime.fromtimestamp(stat.st_mtime, timezone.utc).isoformat(),
    }


def wall_summary(path: Path) -> dict:
    data, lines = read_lines(path)
    levels = collections.Counter()
    records = []
    ct_logger_records = []
    anchors = []
    for number, line in enumerate(lines, 1):
        match = WALL_RECORD.match(line)
        if not match:
            continue
        timestamp, thread, level, logger, message = match.groups()
        record = {"line": number, "timestamp": timestamp, "thread": thread,
                  "level": level, "logger": logger, "text": line}
        levels[level] += 1
        records.append(record)
        if "crafttweaker" in logger.lower() or logger.lower() in ("minetweaker", "zenscript"):
            ct_logger_records.append(record)
        if len(line) < 1000 and (
                "Completed script loading in:" in line
                or "Loading scripts for loader" in line
                or "CraftTweaker" in line or "crafttweaker" in line):
            anchors.append(record)
    def seconds(value):
        h, m, s = value.split(":")
        return int(h) * 3600 + int(m) * 60 + float(s.replace(",", "."))
    first, last = records[0], records[-1]
    delta = (seconds(last["timestamp"]) - seconds(first["timestamp"])) % 86400
    return {
        **file_metadata(path, data), "physical_lines": len(lines),
        "timestamped_records": len(records), "levels": dict(levels),
        "first_timestamped_record": first, "last_timestamped_record": last,
        "printed_timestamp_delta_seconds": int(delta) if delta.is_integer() else delta,
        "timestamp_granularity": "whole seconds" if not any(
            re.search(r"[.,]\d", r["timestamp"]) for r in records) else "fractional seconds",
        "duration_caveat": "Difference of displayed times across this entire log; not attributable CraftTweaker time. No date or zone is printed in these timestamp fields.",
        "crafttweaker_named_logger_records": ct_logger_records,
        "crafttweaker_mentions": anchors,
        "explicit_ct_loader_boundary_records": [r for r in records if
            any(s in r["text"] for s in ("Completed script loading in:",
                                           "Loading scripts for loader"))],
    }


def ct_summary(path: Path) -> dict:
    data, lines = read_lines(path)
    raw_lines = data.splitlines(keepends=True)
    levels, stages, stage_bytes = collections.Counter(), {}, collections.Counter()
    runs, current_run, previous, position = [], None, None, 0
    categories, action_counts = collections.Counter(), collections.Counter()
    markers, problems, script_loads, unmatched = [], [], [], []
    message_prefix_groups = collections.Counter()
    selected_prefixes = ("Renaming staged items ", "Setting localization for the key:",
                         "Adding to item stage ", "no fix recipe book preprocessor is found",
                         "Hiding item in JEI:")
    message_samples = {}
    active_loader = None
    for number, (line, raw) in enumerate(zip(lines, raw_lines), 1):
        match = CT_RECORD.match(line)
        if not match:
            unmatched.append({"line": number, "text": line})
            if current_run is not None:
                current_run["physical_lines"] += 1
                current_run["bytes"] += len(raw)
                current_run["last_line"] = number
                current_run["end_byte_exclusive"] = position + len(raw)
            position += len(raw)
            continue
        stage, side, level, message = match.groups()
        key = (stage, side)
        if key != previous:
            current_run = {"stage": stage, "short_stage": STAGES.get(stage, stage),
                           "side": side, "first_line": number, "last_line": number,
                           "start_byte": position, "end_byte_exclusive": position,
                           "physical_lines": 0, "records": 0, "bytes": 0,
                           "first_record": line, "last_record": line}
            runs.append(current_run)
            previous = key
        current_run["last_line"] = number
        current_run["end_byte_exclusive"] = position + len(raw)
        current_run["physical_lines"] += 1
        current_run["records"] += 1
        current_run["bytes"] += len(raw)
        current_run["last_record"] = line
        position += len(raw)
        summary = stages.setdefault(stage, {"records": 0, "levels": collections.Counter(),
                                            "action_like_records": 0})
        summary["records"] += 1
        summary["levels"][level] += 1
        levels[level] += 1
        stage_bytes[stage] += len(raw)
        category = " ".join(message.split()[:4])
        categories[category] += 1
        for selected in selected_prefixes:
            if message.startswith(selected):
                message_prefix_groups[selected] += 1
        message_samples.setdefault(category, {"line": number, "text": line})
        if level == "INFO" and message.startswith(ACTION_PREFIXES):
            prefix = message.split(" ", 1)[0]
            action_counts[prefix] += 1
            summary["action_like_records"] += 1
        if level in ("ERROR", "WARNING", "WARN", "FATAL"):
            problems.append({"line": number, "stage": stage, "level": level, "text": line})
        if message.startswith("Loading scripts for loader with names "):
            active_loader = message.removeprefix("Loading scripts for loader with names ")
            markers.append({"line": number, "stage": stage, "type": "loader_start",
                            "loader": active_loader, "text": line})
        duration = re.fullmatch(r"Completed script loading in: (\d+)ms", message)
        if duration:
            markers.append({"line": number, "stage": stage, "type": "loader_completed",
                            "loader_from_preceding_start": active_loader,
                            "reported_elapsed_ms": int(duration.group(1)), "text": line})
            active_loader = None
        script_load = re.search(r"Loading Script: (.*)$", message)
        if script_load:
            script_loads.append({"line": number, "stage": stage, "text": line,
                                 "script": script_load.group(1)})
    completed = [m for m in markers if m["type"] == "loader_completed"]
    return {
        **file_metadata(path, data), "physical_lines": len(lines),
        "lf_bytes": data.count(b"\n"), "crlf_pairs": data.count(b"\r\n"),
        "records": sum(levels.values()), "levels": dict(levels),
        "error_records": levels["ERROR"],
        "warning_records": levels["WARNING"] + levels["WARN"],
        "unprefixed_physical_lines": len(unmatched),
        "unprefixed_examples": unmatched[:12],
        "timestamped_records": sum(bool(WALL_RECORD.match(s)) for s in lines),
        "timestamp_granularity": "none; lifecycle state only",
        "stage_runs": runs, "stages": stages, "stage_prefixed_bytes": dict(stage_bytes),
        "loader_markers": markers, "reported_loader_elapsed_sum_ms": sum(
            m["reported_elapsed_ms"] for m in completed),
        "script_loading_records": script_loads,
        "script_loading_record_count": len(script_loads),
        "distinct_script_loading_descriptions": len({s["script"] for s in script_loads}),
        "script_loading_records_by_stage": dict(collections.Counter(s["stage"] for s in script_loads)),
        "action_like_log_records": sum(action_counts.values()),
        "action_prefix_counts": dict(action_counts),
        "action_count_definition": "INFO messages starting with one of the exact case-sensitive prefixes listed in action_prefixes; descriptive records, not measured IAction.apply invocations.",
        "action_prefixes": list(ACTION_PREFIXES),
        "exact_runtime_action_count": None,
        "exact_runtime_action_count_reason": "No unique action IDs/counters. IAction.describe can be empty or arbitrary; mods also log directly and deferred actions may log twice.",
        "problem_records": problems,
        "selected_message_prefix_counts": dict(message_prefix_groups),
        "top_message_prefixes": [{"prefix": k, "count": v, **message_samples[k]}
                                 for k, v in categories.most_common(35)],
    }


def jar_survey() -> dict:
    result = {}
    for label, jar in (("repository", CT_JAR), ("wave3", WAVE3 / "instance/game/mods" / CT_NAME)):
        data = jar.read_bytes()
        with zipfile.ZipFile(jar) as archive:
            names = archive.namelist()
            result[label] = {**file_metadata(jar, data), "entries": len(names),
                             "ZenRuntime_named_entries": [n for n in names if "ZenRuntime" in n]}
    candidates = []
    for jar in sorted((REPO / "instance/game/mods").glob("*.jar")):
        with zipfile.ZipFile(jar) as archive:
            names = [n for n in archive.namelist()
                     if n.endswith(".class") and n.rsplit("/", 1)[-1].startswith("ZenRuntime")]
            if names:
                candidates.append({"jar": str(jar), "entries": names})
    result["ZenRuntime_class_name_survey"] = candidates
    result["matching_repository_wave3_sha256"] = result["repository"]["sha256"] == result["wave3"]["sha256"]
    result["ct_related_classes"] = []
    with zipfile.ZipFile(CT_JAR) as archive:
        result["ct_related_classes"] = [n for n in archive.namelist() if n.endswith(".class") and
            n.startswith("crafttweaker/") and any(s in n for s in ("Registry", "EventHandler", "Proxy"))]
    zenutils = REPO / "instance/game/mods/zenutils-1.8.1.jar"
    with zipfile.ZipFile(zenutils) as archive:
        result["zenutils_runtime_related_classes"] = [n for n in archive.namelist()
            if n.endswith(".class") and any(s in n.lower() for s in
            ("runtime", "script", "load", "bracket", "cache"))]
    return result


def collect() -> None:
    repository_scripts = script_inventory(REPO / "instance/game/scripts")
    reference_scripts = script_inventory(WAVE3 / "instance/game/scripts")
    ct, wall = ct_summary(CT_LOG), wall_summary(LATEST_LOG)
    report = {
        "schema_version": 1,
        "scope": "Analysis only; no Minecraft launch, no target jar writes, no Git commands, no Java compilation. All output is inside patches/crafttweaker-speedup/analysis.",
        "reference_ct_log_resolution": "The repository instance has no crafttweaker.log. The supplied relative instance/game/crafttweaker.log is resolved under the Wave3 snapshot.",
        "crafttweaker_log": ct, "latest_log": wall,
        "repository_scripts": repository_scripts, "reference_scripts": reference_scripts,
        "matching_script_inventory": repository_scripts["files"] == reference_scripts["files"],
        "static_bracket_inventory": bracket_inventory(WAVE3 / "instance/game/scripts"),
        "jar_survey": jar_survey(),
        "premise_check": {
            "151_scripts": reference_scripts["count"] == 151,
            "111335_lines": {"matches_ct_log": ct["physical_lines"] == 111335,
                              "script_source_lines": reference_scripts["physical_lines"],
                              "matches_script_source": reference_scripts["physical_lines"] == 111335},
            "16_5_MB": {"matches_decimal_MB_round_to_1dp": round(ct["decimal_MB"], 1) == 16.5,
                           "exact_log_bytes": ct["bytes"],
                           "decimal_MB": ct["decimal_MB"], "binary_MiB": ct["binary_MiB"]},
        },
        "provenance_limit": {
            "ct_log_modified_after_latest_log_seconds": int((Path(CT_LOG).stat().st_mtime - Path(LATEST_LOG).stat().st_mtime)),
            "ct_has_server_records": any(r["side"] == "SERVER" for r in ct["stage_runs"]),
            "cross_log_stage_wallclock_mapping": None,
            "reason": "CT has no timestamps or run ID; its file mtime is later than the supplied latest.log, and it includes integrated-server lifecycle records. File mtimes are provenance signals, not execution timing. Do not assume the millisecond loader totals belong to the same invocation as latest.log.",
        },
    }
    write_text("wave3-evidence.json", json.dumps(report, indent=2, ensure_ascii=False) + "\n")
    print(json.dumps({"ct_log_bytes": ct["bytes"], "ct_log_lines": ct["physical_lines"],
                      "ct_levels": ct["levels"], "action_like_records": ct["action_like_log_records"],
                      "action_prefix_counts": ct["action_prefix_counts"],
                      "stages": ct["stage_runs"], "loader_markers": ct["loader_markers"],
                      "script_loads": ct["script_loading_record_count"],
                      "top_prefixes": ct["top_message_prefixes"][:16],
                      "provenance": report["provenance_limit"],
                      "jar_survey": report["jar_survey"]}, indent=2, ensure_ascii=False))


def probe() -> None:
    for path in (LATEST_LOG, CT_LOG, REPO / "instance/game/crafttweaker.log"):
        print("PATH", path, "exists", path.exists())
        if not path.exists():
            continue
        data, lines = read_lines(path)
        print("BYTES", len(data), "LINES", len(lines), "SHA256", digest(data))
        for i, line in enumerate(lines[:10], 1):
            print(f"{i}: {line[:600]}")
        if path == CT_LOG:
            for i, line in enumerate(lines[-12:], len(lines) - 11):
                print(f"{i}: {line[:600]}")
    for directory in (REPO / "instance/game/scripts", WAVE3 / "instance/game/scripts"):
        print("SCRIPTS", json.dumps({k: v for k, v in script_inventory(directory).items()
                                     if k != "files"}, ensure_ascii=False))
    _, lines = read_lines(LATEST_LOG)
    pattern = re.compile(r"CraftTweaker|crafttweaker|PREINIT|POSTINIT|\bAVAILABLE\b|SCRIPT LOADING")
    for i, line in enumerate(lines, 1):
        if len(line) < 1000 and pattern.search(line):
            print(f"{i}: {line}")
    if CT_LOG.exists():
        _, lines = read_lines(CT_LOG)
        previous = None
        for i, line in enumerate(lines, 1):
            prefix = re.match(r"^\[([^]]+)\]\[([^]]+)\]\[([^]]+)\] (.*)$", line)
            if prefix:
                stage, side, level, message = prefix.groups()
                if (stage, side) != previous:
                    print(f"CT STAGE {i}: {line[:500]}")
                    previous = (stage, side)
                if re.search(r"loading scripts|scripts loaded|completed|took |finished|error|warning|parsing|compil|execut|loadtime", message, re.I) and len(message) < 550:
                    if not re.search(r"removing|adding|added|removed|ingredient|recipe|JEI|GameStages|GameStage", message, re.I):
                        print(f"CT MARKER {i}: {line[:650]}")


def disassemble() -> None:
    javap = JDK_BIN / "javap.exe"
    if not javap.is_file():
        raise FileNotFoundError(javap)
    targets = []
    jars = [(CT_JAR, CT_CLASSES)]
    for jar, classes in jars:
        with zipfile.ZipFile(jar) as archive:
            names = set(archive.namelist())
            for name in classes:
                entry = name.replace(".", "/") + ".class"
                if entry not in names:
                    print("ABSENT", jar.name, name)
                    continue
                data = archive.read(entry)
                targets.append((jar, name, {
                    "jar": str(jar), "class": name,
                    "class_major": int.from_bytes(data[6:8], "big"),
                    "entry_sha256": digest(data),
                    "entry_bytes": len(data),
                }))
    def run(target):
        jar, name, metadata = target
        command = [str(javap), "-J-Duser.language=en", "-c", "-p", "-s",
                   "-classpath", str(jar), name]
        result = subprocess.run(command, capture_output=True, timeout=45, check=True)
        output = result.stdout.decode("utf-8", errors="replace").replace("\r\n", "\n")
        relative = "bytecode/" + name + ".javap.txt"
        write_text(relative, output)
        metadata["evidence"] = relative
        metadata["command"] = command
        return metadata
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as executor:
        results = list(executor.map(run, targets))
    write_text("bytecode-index.json", json.dumps(results, indent=2, ensure_ascii=False) + "\n")
    print("DISASSEMBLED", len(results), "classes; no Java compilation or game launch")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--probe", action="store_true")
    parser.add_argument("--bytecode", action="store_true")
    parser.add_argument("--collect", action="store_true")
    args = parser.parse_args()
    if args.probe:
        probe()
    if args.bytecode:
        disassemble()
    if args.collect:
        collect()
    if not (args.probe or args.bytecode or args.collect):
        parser.error("Specify --probe, --bytecode, or --collect")


if __name__ == "__main__":
    main()
