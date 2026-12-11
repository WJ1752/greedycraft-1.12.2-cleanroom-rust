"""Read archived QA evidence; write only this research directory. Never launch game."""
from collections import Counter
from datetime import datetime, timezone
import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import zipfile

OUT = Path(__file__).resolve().parent
REPO = OUT.parents[2]
QA = REPO.parent / "launch-60s-qa"


def load(path):
    data = path.read_bytes()
    return data, data.decode("utf-8-sig", errors="replace").split("\n")


def describe(path):
    data = path.read_bytes()
    description = {"path": str(path), "bytes": len(data),
                   "sha256": hashlib.sha256(data).hexdigest(),
                   "mtime_utc": datetime.fromtimestamp(path.stat().st_mtime, timezone.utc).isoformat()}
    if path.suffix not in (".jar", ".class", ".jfr"):
        description["lf_lines"] = data.count(b"\n") + (bool(data) and not data.endswith(b"\n"))
    return description


def metric_records(path):
    _, lines = load(path)
    out = {"source": describe(path), "frames": [], "ticks": [],
           "machines": [], "suites": [], "markers": [], "harness_failures": []}
    for number, raw in enumerate(lines, 1):
        line = raw.rstrip("\r")
        if line.startswith(("FRAME ", "TICK ")):
            kind, phase, *values = line.split()
            fields = dict(item.split("=", 1) for item in values)
            record = {"line": number, "raw": line, "phase": phase, "fields": fields}
            if kind == "FRAME":
                seconds = float(fields["sampledSeconds"])
                record["derived"] = {
                    "over50_fraction": int(fields["over50"]) / int(fields["n"]),
                    "over50_per_min_from_rounded_seconds": 60 * int(fields["over50"]) / seconds,
                    "mean_ms_from_rounded_seconds": seconds * 1000 / int(fields["n"]),
                }
            out["frames" if kind == "FRAME" else "ticks"].append(record)
        elif line.startswith("MACHINE "):
            # Same split convention as existing mixed-factory/run.py and accept.py.
            parts = line.split(maxsplit=3)
            evidence = parts[3] if len(parts) > 3 else ""
            out["machines"].append({"line": number, "id": parts[1],
                                    "status": parts[2], "evidence": evidence,
                                    "synthetic_missing": evidence == "requested case produced no result"})
        elif line.startswith("SUITE "):
            out["suites"].append({"line": number, "raw": line})
        elif line in ("END", "SUITES_FINISHED", "PASS") or line.startswith(("menu", "JEI_SEARCH", "client phase", "COVERAGE")):
            out["markers"].append({"line": number, "raw": line})
        elif line.startswith("FAIL "):
            out["harness_failures"].append({"line": number, "raw": line})
    out["status_counts"] = dict(Counter(row["status"] for row in out["machines"]))
    out["duplicate_ids"] = [key for key, count in Counter(row["id"] for row in out["machines"]).items() if count > 1]
    return out


def lag_records(path):
    _, lines = load(path)
    events = []
    for number, raw in enumerate(lines, 1):
        match = re.search(r"Running ([0-9]+)ms behind, skipping ([0-9]+) tick", raw)
        if match:
            events.append({"line": number, "raw": raw.rstrip("\r"),
                           "behind_ms": int(match[1]), "skipping_ticks": int(match[2])})
    return {"source": describe(path), "count": len(events),
            "maximum_behind_ms": max((row["behind_ms"] for row in events), default=None),
            "events": events}


reports = {}
for name in ("v135-final-qa-01", "startup-wave3-final"):
    base = QA / name
    reports[name] = {
        "root_results": metric_records(base / "mixed-factory-results.txt"),
        "instance_results": metric_records(base / "instance/game/mixed-factory-results.txt"),
        "client_lag": lag_records(base / "client.log"),
        "jfr_files": [str(path.relative_to(QA)) for path in base.rglob("*.jfr")],
    }
    if (base / "smoke-client.log").is_file():
        reports[name]["smoke_lag"] = lag_records(base / "smoke-client.log")
    if (base / "machine-results.json").is_file():
        machine = json.loads((base / "machine-results.json").read_text(encoding="utf-8-sig"))
        reports[name]["metadata"] = {key: value for key, value in machine.items() if key not in ("results", "failed")}
        expected = (base / "expected-selection.txt").read_text(encoding="utf-8-sig").splitlines()
        actual = [row["id"] for row in reports[name]["root_results"]["machines"]]
        reports[name]["independent_case_set_comparison"] = {
            "expected_count": len(expected), "recorded_count": len(actual),
            "missing": sorted(set(expected) - set(actual)), "extra": sorted(set(actual) - set(expected)),
        }
    if (base / "menu-jfr-summary.json").is_file():
        reports[name]["menu_metadata"] = json.loads((base / "menu-jfr-summary.json").read_text(encoding="utf-8-sig"))

# Reuse installed javap: inspect archived code, never load/run the probe or game.
javap = shutil.which("javap")
bytecode = {}
if javap:
    for name in reports:
        jar = QA / name / "instance/game/mods/gc112-mixed-factory.jar"
        bytecode[name] = {"jar": describe(jar), "classes": {}}
        for cls in ("MachineSuite", "FlowQa"):
            result = subprocess.run([javap, "-p", "-c", "-constants", "-classpath", str(jar), "qa.flow." + cls],
                                    capture_output=True, check=True)
            dest = OUT / (name + "-" + cls + ".javap.txt")
            dest.write_bytes(result.stdout)
            with zipfile.ZipFile(jar) as archive:
                class_hash = hashlib.sha256(archive.read("qa/flow/" + cls + ".class")).hexdigest()
            bytecode[name]["classes"][cls] = {"class_sha256": class_hash, "disassembly": dest.name}

source_refs = {}
queries = {
    "benchmarks/mixed-factory/src/FlowQa.java": ["report(", "50_000_000", "sampledSeconds", "void frame", "sample(frames", "GC112_MACHINE_SUITE", "catalog.put", "machines.update", "sample(ticks", "String stage="],
    "benchmarks/mixed-factory/src/MachineSuite.java": ["GC112_MACHINE_CASES", "wanted", "Unknown machine suite", "requested case produced no result", "putIfAbsent", "origin =", "tick >= 40"],
    "benchmarks/mixed-factory/run.py": ["def validate", "GC112_MACHINE_CASES", "SUITES_FINISHED", "if any(line.split"],
    "benchmarks/mixed-factory/src/TechnicalFunctional.java": ["GROUP ="],
    "benchmarks/mixed-factory/src/TechnicalCoverage.java": ["GROUP ="],
}
for relative, needles in queries.items():
    path = REPO / relative
    _, lines = load(path)
    source_refs[relative] = {"source": describe(path), "matches": [
        {"line": number, "raw": line.rstrip("\r")}
        for number, line in enumerate(lines, 1) if any(needle in line for needle in needles)
    ]}

context = {}
for relative, needles in {
    "startup-wave3-final/instance/game/logs/latest.log": ["Starting integrated minecraft server", "Running 2055ms", "logged in with entity id"],
    "startup-wave3-final/smoke-client.log": ["[18:17:17]", "FTBLibAPI.reloadServer", "Universe.onServerStarted", "GL Error: Invalid enum", "Running 2055ms"],
    "startup-wave3-final/latest.log": ["Starting integrated minecraft server", "Running 2055ms", "logged in with entity id"],
}.items():
    path = QA / relative
    _, lines = load(path)
    context[relative] = {"source": describe(path), "matches": [
        {"line": number, "raw": line.rstrip("\r")}
        for number, line in enumerate(lines, 1) if any(needle in line for needle in needles)
    ]}

out = {"collected_utc": datetime.now(timezone.utc).isoformat(),
       "line_numbering": "LF-delimited, matching rg -n; embedded CR does not increment line number",
       "reports": reports, "archived_probe_bytecode": bytecode,
       "source_refs": source_refs, "startup_context": context}
(OUT / "evidence.json").write_text(json.dumps(out, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
summary = {name: {"cases": report["instance_results"]["status_counts"],
                  "frames": report["instance_results"]["frames"],
                  "lag_count": report.get("smoke_lag", report["client_lag"])["count"],
                  "jfr_files": report["jfr_files"]}
           for name, report in reports.items()}
print(json.dumps(summary, indent=2, ensure_ascii=False))
