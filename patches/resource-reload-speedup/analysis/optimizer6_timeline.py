#!/usr/bin/env python3
"""Read two startup logs; write deterministic, line-accurate evidence reports.

Python 3.10+, standard library only. Run from any working directory:
    python -B <this-file> --check
No source timestamps are inherited by untimed lines. Output stays in analysis/.
"""

from __future__ import annotations

import argparse
from collections import Counter
import difflib
import hashlib
import json
from pathlib import Path
import re


HERE = Path(__file__).resolve().parent
DEFAULT_LOG_DIR = HERE.parents[2].parent / "launch-60s-qa" / "startup-wave3-final"
OUTPUT_STEM = "optimizer6_timeline"
LOG_NAMES = ("latest.log", "client.log")
TIMESTAMP = re.compile(
    r"^\[(?P<time>\d{2}:\d{2}:\d{2}(?:[.,]\d{1,3})?)\] "
    r"\[(?P<thread>.*)/(?P<level>TRACE|DEBUG|INFO|WARN|ERROR|FATAL)\] "
    r"\[(?P<logger>[^]]+)\]: ?(?P<message>.*)$"
)
FORWARDER = re.compile(r"^\[[^]]+\]:\s*")
STACK_FRAME = re.compile(
    r"^(?:at\s+[\w.$/<>]+\([^)]*\)|\.\.\. \d+ (?:more|common frames omitted))"
)
DURATION = re.compile(
    r"(?:took|time taken:|elapsed time (?:parsing|wrapping) font:|in approximately)"
    r"\s*(\d+(?:\.\d+)?)\s*(ms|seconds?|[\u03bc\u00b5u]s)\b", re.I
)
COMPONENT_RULES = {
    "ResourceManagerReload": r"Reloading ResourceManager:",
    "Audio": r"SoundSystem|SoundManager|SoundHandler|OpenAL|sound engine|audio system",
    "LanguageManager": r"LanguageManager",
    "FontRenderer": r"FontRenderer",
    "ModelLoader": r"ModelLoader",
    "TextureMap": r"TextureMap",
    "SearchTree": r"SearchTree|search tree",
    # Helpers are deliberately distinct from the vanilla listener classes.
    "LanguageResources": r"language_loading|LocaleParsing|Locale\.class|Loading language resources|Resource manager reload, new language:",
    "FontRuntime": r"McTTF|Kirino ICS|Kirino FreeType|font runtime|textures/font/|font download|font files|font textures|(?:parsing|wrapping) font",
    "TextureStitcher": r"StitcherCache|MixinStitcher",
    "ResourceCache": r"StellarCore-ResourceExistingCache",
    "TextureReload": r"\*\*\* Reloading (?:custom )?textures \*\*\*",
}
COMPILED_RULES = {key: re.compile(value, re.I) for key, value in COMPONENT_RULES.items()}
CANONICAL_LOGGERS = {
    "minecraft/SoundManager": "net.minecraft.client.audio.SoundManager",
    "minecraft/SoundHandler": "net.minecraft.client.audio.SoundHandler",
    "minecraft/TextureMap": "net.minecraft.client.renderer.texture.TextureMap",
}


def sha256(raw: bytes) -> str:
    return hashlib.sha256(raw).hexdigest()


def physical_lines(raw: bytes) -> list[str]:
    # splitlines()/universal newlines incorrectly count six embedded CRs here.
    lines = raw.decode("utf-8", errors="replace").split("\n")
    if lines and lines[-1] == "":
        lines.pop()
    return [line.removesuffix("\r") for line in lines]


def parse_timestamp(line: str) -> dict | None:
    match = TIMESTAMP.match(line)
    if not match:
        return None
    record = match.groupdict()
    time_parts = record["time"].replace(",", ".").split(".")
    hour, minute, second = map(int, time_parts[0].split(":"))
    if hour > 23 or minute > 59 or second > 59:
        return None
    fraction = time_parts[1] if len(time_parts) > 1 else ""
    record["clock_ms"] = ((hour * 60 + minute) * 60 + second) * 1000
    record["clock_ms"] += int(fraction.ljust(3, "0") or "0")
    record["precision_ms"] = 10 ** (3 - len(fraction))
    return record


def payload(message: str) -> str:
    while FORWARDER.match(message):
        message = FORWARDER.sub("", message, count=1)
    return message.lstrip()


def components(text: str) -> list[str]:
    return [name for name, pattern in COMPILED_RULES.items() if pattern.search(text)]


def metadata_listing(record: dict) -> bool:
    # Mod IDs such as soundsystemreloader/shutupmodelloader are not activity
    # of SoundSystem/ModelLoader. Keep their references as excluded context.
    return record["message"].startswith("Attempting connection with missing mods [")


def measured_duration(message: str) -> float | int | None:
    match = DURATION.search(message)
    if not match:
        return None
    value, unit = match.groups()
    scale = 1000 if unit.lower().startswith("second") else 1 if unit == "ms" else 0.001
    milliseconds = round(float(value) * scale, 6)
    return int(milliseconds) if milliseconds.is_integer() else milliseconds


def event_kind(record: dict, cats: list[str]) -> str:
    message = record["message"]
    lowered = message.lower()
    if "ResourceManagerReload" in cats:
        return "reload_start"
    for text, kind in (
        ("starting up soundsystem", "audio_start_requested"),
        ("initializing lwjgl openal", "openal_start"),
        ("openal initialized", "openal_ready"),
        ("sound engine started", "audio_ready"),
        ("soundsystem shutting down", "audio_shutdown_requested"),
    ):
        if text in lowered:
            return kind
    if any(word in lowered for word in ("transform", "applying", "spliced", "added return", "patched!", "added modelloader cleanup patch")):
        return "class_transform"
    if ("mixin" in lowered and "configuration" in lowered) or "mixin config" in lowered:
        return "mixin_configuration"
    if "finding method" in lowered or "found method" in lowered:
        return "class_inspection"
    if "injection complete" in lowered:
        return "injection_complete"
    if "registered model loader" in lowered:
        return "model_loader_registration"
    if "FontRuntime" in cats and lowered.startswith("starts "):
        return "font_helper_start"
    if measured_duration(message) is not None:
        return "self_reported_timing"
    if "textures-atlas" in lowered and "created:" in lowered:
        return "atlas_created"
    if record["level"] in ("WARN", "ERROR", "FATAL"):
        return "diagnostic"
    if "language" in lowered:
        return "language_observation"
    return "observation"


def ranges(numbers: list[int]) -> list[list[int]]:
    result = []
    for number in numbers:
        if result and result[-1][-1] + 1 == number:
            result[-1][-1] = number
        else:
            result.append([number, number])
    return result


def read_source(path: Path) -> dict:
    raw = path.read_bytes()
    lines = physical_lines(raw)
    records, events, untimed_refs, timed_stack, metadata_refs = [], [], [], [], []
    day_ms, previous_clock = 0, None
    for number, line in enumerate(lines, 1):
        record = parse_timestamp(line)
        if record is None:
            if components(line):
                untimed_refs.append(number)
            continue
        clock = record["clock_ms"]
        if previous_clock is not None and previous_clock - clock > 43_200_000:
            day_ms += 86_400_000
        previous_clock = clock
        record.update(ref=f"{path.name}:{number}", line=number, ms=clock + day_ms)
        records.append(record)
        cats = components(record["logger"] + " " + record["message"])
        if not cats:
            continue
        if STACK_FRAME.match(payload(record["message"])):
            timed_stack.append(number)
            continue
        if metadata_listing(record):
            metadata_refs.append(number)
            continue
        events.append({**record, "components": cats, "kind": event_kind(record, cats)})
    return {
        "path": path, "raw_sha256": sha256(raw), "bytes": len(raw), "lines": lines,
        "records": records, "events": events,
        "untimed_component_refs": untimed_refs, "timed_stack_refs": timed_stack,
        "metadata_refs": metadata_refs,
        "embedded_cr_lines": [i for i, line in enumerate(lines, 1) if "\r" in line],
    }


def merge_events(sources: list[dict]) -> list[dict]:
    merged, by_key = [], {}
    # Pair duplicate source observations by occurrence; never collapse repeats
    # within a file, including the two same-second reload starts.
    for source in sources:
        occurrences = Counter()
        for raw in source["events"]:
            logger = CANONICAL_LOGGERS.get(raw["logger"], raw["logger"])
            identity = (raw["ms"], raw["thread"], raw["level"], logger, raw["message"])
            occurrences[identity] += 1
            key = identity + (occurrences[identity],)
            observation = {"ref": raw["ref"], "logger": raw["logger"]}
            if key in by_key:
                by_key[key]["observations"].append(observation)
                continue
            event = {
                "time": raw["time"], "precision_ms": raw["precision_ms"],
                "components": raw["components"], "kind": raw["kind"],
                "thread": raw["thread"], "level": raw["level"],
                "message": raw["message"], "observations": [observation], "_ms": raw["ms"],
            }
            duration = measured_duration(raw["message"])
            if duration is not None:
                event["reported_duration_ms"] = duration
            by_key[key] = event
            merged.append(event)
    return sorted(merged, key=lambda event: event["_ms"])


def marker(record: dict) -> dict:
    refs = [item["ref"] for item in record["observations"]] if "observations" in record else [record["ref"]]
    return {"time": record["time"], "refs": refs}


def marker_interval(start: dict, end: dict, meaning: str) -> dict:
    delta = end.get("_ms", end.get("ms")) - start.get("_ms", start.get("ms"))
    return {
        "start": marker(start), "end": marker(end),
        "timestamp_delta_s": delta / 1000, "meaning": meaning,
        "instrumented_duration_ms": None,
        "endpoint_elapsed_range_s": {
            "lower_inclusive": max(0, delta - start["precision_ms"]) / 1000,
            "upper_exclusive": (delta + end["precision_ms"]) / 1000,
            "assumption": "Same wall clock, no clock adjustment, timestamps identify their displayed time buckets.",
        },
    }


def describe_packs(events: list[dict]) -> list[dict]:
    snapshots, by_text, previous = [], {}, []
    for event in events:
        if event["kind"] != "reload_start":
            continue
        text = event["message"].split("Reloading ResourceManager: ", 1)[1]
        if text not in by_text:
            names = text.split(", ")
            snapshot = {"id": f"packs-{len(snapshots) + 1}", "display_entry_count": len(names),
                        "joined_display_names_sha256": sha256(text.encode("utf-8"))}
            if not snapshots:
                snapshot["display_names"] = names
            else:
                snapshot["base"] = snapshots[-1]["id"]
                edits, shift = [], 0
                for tag, i1, i2, j1, j2 in difflib.SequenceMatcher(None, previous, names, autojunk=False).get_opcodes():
                    if tag == "equal":
                        continue
                    edits.append({"at": i1 + shift, "remove": i2 - i1, "insert": names[j1:j2]})
                    shift += j2 - j1 - (i2 - i1)
                snapshot["edits"] = edits
                snapshot["added"] = list((Counter(names) - Counter(previous)).elements())
                snapshot["removed"] = list((Counter(previous) - Counter(names)).elements())
            snapshots.append(snapshot)
            by_text[text] = snapshot
            previous = names
        snapshot = by_text[text]
        event["pack_set"] = snapshot["id"]
        event["message"] = f"Reloading ResourceManager: {snapshot['id']} ({snapshot['display_entry_count']} display entries; full ordered list/delta in pack_sets)."
    return snapshots


def memory_evidence(sources: list[dict]) -> list[dict]:
    evidence = []
    memory = re.compile(r"^\s*Memory: (\d+) bytes \((\d+) MB\) / (\d+) bytes \((\d+) MB\) up to (\d+) bytes \((\d+) MB\)")
    for source in sources:
        for number, line in enumerate(source["lines"], 1):
            match = memory.match(line)
            if not match:
                continue
            before = [record for record in source["records"] if record["line"] < number][-1]
            after = next((record for record in source["records"] if record["line"] > number), None)
            values = list(map(int, match.groups()))
            flags = source["lines"][number] if number < len(source["lines"]) else ""
            evidence.append({
                "ref": f"{source['path'].name}:{number}", "text": line.strip(),
                "timestamp": None, "previous_timestamped_line": marker(before),
                "next_timestamped_line": marker(after) if after else None,
                "reported_bytes_in_print_order": values[::2], "log_labeled_MB_in_print_order": values[1::2],
                "flags_ref": f"{source['path'].name}:{number + 1}",
                "heap_flags": re.findall(r"-Xms\S+|-Xmx\S+|-XX:MaxDirectMemorySize=\S+", flags),
                "interpretation": "Untimed JVM System Details snapshot; the first value is not labeled used RAM. No process RSS, peak, or post-startup RAM measurement.",
            })
    return evidence


def self_check() -> list[str]:
    sample = "[18:13:18] [Sound Library Loader/INFO] [net.minecraft.client.audio.SoundManager]: Starting up SoundSystem..."
    assert parse_timestamp(sample)["precision_ms"] == 1000
    assert parse_timestamp("\tat net.minecraft.client.model.ModelLoader.load(ModelLoader.java:1)") is None
    assert parse_timestamp("Starting up SoundSystem...") is None
    assert STACK_FRAME.match(payload("[owner:method:7]: \tat net.minecraft.client.model.ModelLoader.load(ModelLoader.java:1)"))
    assert physical_lines(b"first\r\nembedded\r\r\nlast\r\n") == ["first", "embedded\r", "last"]
    assert measured_duration("Loaded 7524 block models, took 1142ms.") == 1142
    assert measured_duration("Transforming Minecraft.FontRenderer") is None
    assert measured_duration("McTTF font runtime reloaded. Time taken: 73ms") == 73
    assert metadata_listing({"message": "Attempting connection with missing mods [soundsystemreloader, shutupmodelloader]"})
    left, right = parse_timestamp(sample), parse_timestamp(sample.replace("18:13:18", "18:13:19"))
    left.update(ms=left["clock_ms"], ref="fixture:1")
    right.update(ms=right["clock_ms"], ref="fixture:2")
    interval = marker_interval(left, right, "test")
    assert interval["instrumented_duration_ms"] is None
    assert interval["endpoint_elapsed_range_s"]["upper_exclusive"] == 2
    duplicate = {**left, "components": ["Audio"], "kind": "audio_start_requested", "line": 1}
    merged = merge_events([{"events": [duplicate, {**duplicate, "ref": "fixture:2"}]},
                           {"events": [{**duplicate, "ref": "other:1"}]}])
    assert len(merged) == 2 and len(merged[0]["observations"]) == 2
    return ["strict timestamps", "untimed/frame rejection", "physical LF lines",
            "self-reported timing only", "quantized marker intervals", "occurrence-aware source deduplication"]


def build_report(sources: list[dict], checks: list[str]) -> dict:
    events = merge_events(sources)
    pack_sets = describe_packs(events)
    reloads = [event for event in events if event["kind"] == "reload_start"]
    latest = sources[0]
    startup = [record for record in latest["records"] if "The game loaded in approximately" in record["message"]]
    shutdown = [record for record in latest["records"] if record["message"] == "Stopping!"]
    intervals = []
    if startup:
        intervals.append(marker_interval(latest["records"][0], startup[0], "First captured log to Surge loaded marker; not a process-start timer."))
    intervals.append(marker_interval(latest["records"][0], latest["records"][-1], "Observed latest.log span, including shutdown; not startup duration."))
    audio_start = next((event for event in events if event["kind"] == "audio_start_requested"), None)
    audio_ready = next((event for event in events if event["kind"] == "audio_ready"), None)
    if audio_start and audio_ready:
        intervals.append(marker_interval(audio_start, audio_ready, "Audio start-request to engine-started markers; asynchronous, second-resolution; not a SoundHandler reload measurement."))
    if reloads:
        for phrase in ("textures-atlas", "Cleaning up ModelLoader"):
            milestone = next((event for event in events if phrase in event["message"] and event["_ms"] >= reloads[-1]["_ms"]), None)
            if milestone:
                intervals.append(marker_interval(reloads[-1], milestone, "Last reload start to observed " + phrase + " marker; no resource-manager completion is instrumented."))
    windows = []
    for index, event in enumerate(reloads):
        boundary = reloads[index + 1] if index + 1 < len(reloads) else latest["records"][-1]
        windows.append({
            "index": index + 1, "start": marker(event), "pack_set": event["pack_set"],
            "window": marker_interval(event, boundary, "Observation window to next reload start." if index + 1 < len(reloads) else "Observation window to end of latest.log."),
            "completion": None, "reload_duration_ms": None,
        })
    coverage = {}
    for category in COMPONENT_RULES:
        matching = [event for event in events if category in event["components"]]
        coverage[category] = {"logical_events": len(matching),
                              "source_lines": sum(len(event["observations"]) for event in matching)}
    # Independent raw-line inventory verifies every matching timestamped non-frame
    # observation was retained, including duplicate source lines.
    expected = set()
    for source in sources:
        for number, line in enumerate(source["lines"], 1):
            record = parse_timestamp(line)
            if record and components(record["logger"] + " " + record["message"]) and not STACK_FRAME.match(payload(record["message"])) and not metadata_listing(record):
                expected.add(f"{source['path'].name}:{number}")
    actual = [item["ref"] for event in events for item in event["observations"]]
    assert set(actual) == expected and len(actual) == len(expected), "Incomplete or duplicated line inventory"
    recovered = {}
    for snapshot in pack_sets:
        names = snapshot.get("display_names", recovered.get(snapshot.get("base"), []).copy())
        for edit in snapshot.get("edits", []):
            names[edit["at"]:edit["at"] + edit["remove"]] = edit["insert"]
        assert len(names) == snapshot["display_entry_count"]
        assert sha256(", ".join(names).encode("utf-8")) == snapshot["joined_display_names_sha256"]
        recovered[snapshot["id"]] = names
    source_info = {}
    for source in sources:
        assert sha256(source["path"].read_bytes()) == source["raw_sha256"], "Source changed during analysis"
        source_info[source["path"].name] = {
            "path": str(source["path"]), "sha256": source["raw_sha256"], "bytes": source["bytes"],
            "physical_LF_lines": len(source["lines"]), "timestamped_records": len(source["records"]),
            "first_timestamp": marker(source["records"][0]), "last_timestamp": marker(source["records"][-1]),
            "embedded_CR_lines": source["embedded_cr_lines"],
            "reload_start_lines": [event["line"] for event in source["events"] if event["kind"] == "reload_start"],
            "excluded_untimed_component_references": {"count": len(source["untimed_component_refs"]), "inclusive_line_ranges": ranges(source["untimed_component_refs"])},
            "excluded_timestamped_stack_frames": {"count": len(source["timed_stack_refs"]), "inclusive_line_ranges": ranges(source["timed_stack_refs"])},
            "excluded_incidental_mod_ID_listings": {"count": len(source["metadata_refs"]), "inclusive_line_ranges": ranges(source["metadata_refs"])},
        }
    for event in events:
        event["seconds_from_first_latest_log"] = (event.pop("_ms") - latest["records"][0]["ms"]) / 1000
    return {
        "schema_version": 1,
        "method": {
            "inputs": "Only latest.log and client.log; no JAR/source/config inference.",
            "line_numbers": "1-based physical LF lines; remove one CRLF terminator, preserve embedded CR.",
            "decoding": "UTF-8 with replacement for undecodable non-ASCII bytes; raw-byte SHA-256 and physical line references are retained.",
            "event_policy": "Require an anchored timestamped logger record and a named-component match; exclude bare/forwarded stack frames and incidental mod-ID listings.",
            "duplicates": "Pair identical cross-log records by occurrence with minecraft logger alias normalization; preserve repeats within each source.",
            "time": "No calendar date in records. Second-resolution times are marker observations, never exact listener durations.",
            "pack_counts": "Counts are comma-space-delimited display entries, not verified distinct pack objects; display names are not escaped. Example ambiguity: FMLFileResourcePack:Bigger Packets, please !. Reconstruct lists by applying zero-based slice edits sequentially.",
        },
        "sources": source_info, "coverage": coverage,
        "summary": {
            "reload_starts": len(reloads), "explicit_reload_completions": 0,
            "startup_reported": [{**marker(record), "reported_seconds": measured_duration(record["message"]) / 1000, "text": record["message"]} for record in startup],
            "shutdown_markers": [marker(record) for record in shutdown],
            "audio_start_requests": sum(event["kind"] == "audio_start_requested" for event in events),
            "audio_ready_markers": sum(event["kind"] == "audio_ready" for event in events),
            "audio_shutdown_requests": sum(event["kind"] == "audio_shutdown_requested" for event in events),
            "sound_listener_duration_ms": None, "language_manager_duration_ms": None,
            "font_renderer_reload_duration_ms": None, "search_tree_rebuild_duration_ms": None,
            "peak_process_RAM_bytes": None,
        },
        "pack_sets": pack_sets, "reload_observation_windows": windows,
        "marker_intervals": intervals, "memory_evidence": memory_evidence(sources),
        "events": events,
        "validation": {"passed": checks + ["complete timestamped component-line inventory", "lossless ordered pack-delta reconstruction", "input SHA-256 unchanged"],
                       "event_observations": len(actual), "logical_events": len(events)},
    }


def markdown(report: dict) -> str:
    lines = [
        "# Optimizer #6: startup-wave3-final resource timeline", "",
        "Reproduce (Python 3.10+, no dependencies):", "",
        "```powershell",
        "python -B patches/resource-reload-speedup/analysis/optimizer6_timeline.py --check",
        "```", "",
        "Only the two named logs are read; outputs stay in this analysis directory. JSON contains complete messages, hashes, exclusions, and lossless ordered pack lists/deltas. Times have no logged calendar date. Line references count physical LF lines; each log has six embedded CRs that would shift naive splitlines() references by six.", "",
        "## Critical findings", "",
        f"- **{report['summary']['reload_starts']} resource-manager start markers**, all in latest.log; client.log contains no reload-start INFO records. No matching resource-manager completion markers or individual vanilla listener timers are logged.",
    ]
    for observation in report["summary"]["startup_reported"]:
        lines.append(f"- Surge reports **approximately {observation['reported_seconds']} s** at {', '.join(observation['refs'])} ({observation['time']}). First captured log to this marker is a different interval; this marker does not establish main-menu presentation time.")
    lines += [
        "- One SoundSystem start request (18:13:18), one engine-started marker (18:13:19), and one shutdown request (18:14:25). Their 1 s startup timestamp difference is quantized; exact audio initialization, complete sound reload, and shutdown durations are **unknown**. Six resource reloads do not imply six sound restarts.",
        "- **LanguageManager: no direct event/timer.** Language loading/configuration and Gendustry zh_cn notifications are separate observations. **FontRenderer:** only class transforms are logged, not reload callbacks. Kirino McTTF helper timers (73, 67, 61, 58, 63 ms; later refresh 78 ms) measure that helper, not all font work.",
        "- **SearchTree:** class transformations and JEI injection messages do not measure rebuild duration. ModelLoader reports block load 1142 ms, item load 903 ms, bake 1549 ms, and cache cleanup 23 ms. The final reload-to-atlas and reload-to-cleanup spans include uninstrumented work and must not be reported as those task durations.",
    ]
    for item in report["memory_evidence"]:
        lines.append(f"- **RAM:** {item['ref']} is untimed: `{item['text']}`. {item['flags_ref']} logs `{' '.join(item['heap_flags'])}`. The first Memory value is not labeled used RAM; no peak RSS or post-startup RAM is evidenced. Nearby timestamped lines are context only.")
    lines += ["", "## Reload starts, packs, and observation boundaries", "",
              "Window ends below are indexing boundaries, not measured completion/latency or guaranteed duration upper bounds; nested calls are not instrumented. Even same-second starts are preserved. Pack counts are logged display entries split on comma-space, with delimiter ambiguity such as `FMLFileResourcePack:Bigger Packets, please !`.", "",
              "| # | Start / reference | Pack set / entries | Window boundary | Timestamp delta |",
              "|---|---|---|---|---|"]
    packs = {item["id"]: item for item in report["pack_sets"]}
    for item in report["reload_observation_windows"]:
        window = item["window"]
        lines.append(f"| {item['index']} | {item['start']['time']} / {', '.join(item['start']['refs'])} | {item['pack_set']} / {packs[item['pack_set']]['display_entry_count']} | {window['end']['time']} / {', '.join(window['end']['refs'])} | {window['timestamp_delta_s']:g} s |")
    lines += ["", "Pack changes (ordered lists are reproducible from JSON):", ""]
    for item in report["pack_sets"]:
        if "display_names" in item:
            external = [name for name in item["display_names"] if not name.startswith("FMLFileResourcePack:")]
            lines.append(f"- {item['id']}: {item['display_entry_count']} entries. Initial entries without the FML prefix (includes any ambiguous split suffix): " + "; ".join(external) + ".")
        else:
            lines.append(f"- {item['id']}: {item['display_entry_count']} entries; added " + "; ".join(item["added"]) + "; removed " + ("; ".join(item["removed"]) or "none") + ".")
    lines += ["", "## Measured timings and observed intervals", "",
              "Only explicit `took`/`Time taken` values are self-reported task durations. Do not sum timers into a reload or startup total: scopes differ and work can overlap.", "",
              "| Measured scope / message | Self-reported ms | Reference |", "|---|---|---|"]
    for event in report["events"]:
        if "reported_duration_ms" in event:
            message = event["message"].replace("|", "\|")
            lines.append(f"| {message} | {event['reported_duration_ms']:g} | {', '.join(item['ref'] for item in event['observations'])} |")
    lines += ["", "| Observed marker interval | Timestamp delta | Endpoint quantization range | References |",
              "|---|---|---|---|"]
    for interval in report["marker_intervals"]:
        bounds = interval["endpoint_elapsed_range_s"]
        lines.append(f"| {interval['meaning']} | {interval['timestamp_delta_s']:g} s | [{bounds['lower_inclusive']:g}, {bounds['upper_exclusive']:g}) s | {', '.join(interval['start']['refs'])} -> {', '.join(interval['end']['refs'])} |")
    lines += ["", "Ranges describe elapsed time between displayed timestamp buckets under a shared stable clock; they are not exact listener timers or proven reload completion bounds. Sound/lang/FontRenderer/SearchTree exact durations remain null in JSON.",
              "", "## Coverage and excluded evidence", "",
              "| Component | Logical events | Source-line observations |", "|---|---|---|"]
    for category, counts in report["coverage"].items():
        lines.append(f"| {category} | {counts['logical_events']} | {counts['source_lines']} |")
    lines.append("")
    for name, source in report["sources"].items():
        lines.append(f"- {name}: {source['physical_LF_lines']} physical lines; SHA-256 `{source['sha256']}`; excluded {source['excluded_untimed_component_references']['count']} untimed component references, {source['excluded_timestamped_stack_frames']['count']} timestamped forwarded stack frames, and {source['excluded_incidental_mod_ID_listings']['count']} incidental mod-ID lists. Inclusive exclusion line ranges are in JSON.")
    lines += ["", "## Every timestamped component event", "",
              "Cross-log copies share a row with both references. Repeated records within a source retain separate rows. Long messages are shortened here; the JSON retains their full message. Helper/configuration/transform events are explicitly typed and are not listener timing evidence.", "",
              "| Time | Component | Kind | Reference(s) | Message |",
              "|---|---|---|---|---|"]
    for event in report["events"]:
        message = event["message"]
        if len(message) > 210:
            message = message[:207] + "..."
        message = message.replace("|", "\|").replace("\r", "\\r")
        refs = ", ".join(item["ref"] for item in event["observations"])
        lines.append(f"| {event['time']} | {', '.join(event['components'])} | {event['kind']} | {refs} | {message} |")
    lines += ["", "Validation: " + "; ".join(report["validation"]["passed"]) + ".", ""]
    return "\n".join(lines)


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--log-dir", type=Path, default=DEFAULT_LOG_DIR)
    parser.add_argument("--output-dir", type=Path, default=HERE)
    parser.add_argument("--check", action="store_true", help="Run small in-memory parser checks, then one real-log validation pass.")
    args = parser.parse_args()
    output_dir = args.output_dir.resolve()
    if not output_dir.is_relative_to(HERE):
        parser.error("All writes must remain under this analysis directory.")
    checks = self_check() if args.check else []
    sources = [read_source(args.log_dir.resolve() / name) for name in LOG_NAMES]
    report = build_report(sources, checks)
    output_dir.mkdir(parents=True, exist_ok=True)
    outputs = {"json": json.dumps(report, ensure_ascii=False, indent=2) + "\n", "md": markdown(report)}
    for extension, content in outputs.items():
        target = output_dir / f"{OUTPUT_STEM}.{extension}"
        temporary = target.with_suffix(target.suffix + ".tmp")
        temporary.write_bytes(content.encode("utf-8"))
        temporary.replace(target)
    print(json.dumps({"written": [str(output_dir / f"{OUTPUT_STEM}.{ext}") for ext in outputs],
                      "reload_starts": report["summary"]["reload_starts"],
                      "logical_events": report["validation"]["logical_events"],
                      "source_observations": report["validation"]["event_observations"],
                      "checks_passed": len(report["validation"]["passed"])}, ensure_ascii=True))


if __name__ == "__main__":
    main()
