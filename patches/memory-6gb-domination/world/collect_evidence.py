"""Read supplied QA inputs and save exact, line-numbered evidence inside world/."""
import hashlib
import json
from pathlib import Path
import subprocess
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
QA = Path("F:/反重力项目/GCR/.cache/launch-60s-qa")
METRICS = Path("F:/反重力项目/GCR/.cache/greedycraft-1.12.2-cleanroom/diagnostics/boot-27-metrics.txt")


def sha(data):
    return hashlib.sha256(data).hexdigest()


def main():
    cases = []
    excerpt = []
    for name in ("v135-final-qa-01", "startup-wave3-final", "visible-functional-12"):
        source = QA / name / "latest.log"
        data = source.read_bytes()
        # Literal LF agrees with rg line numbers; splitlines also treats log control characters as separators.
        lines = data.decode("utf-8", errors="replace").split("\n")
        warnings = [dict(line=i+1, text=line.rstrip("\r")) for i, line in enumerate(lines)
                    if "[foamfix]" in line and ("Unloaded world <" in line or "world leak" in line)]
        record = dict(case=name, log=str(source), sha256=sha(data), lines=len(lines), foamfix=warnings)
        excerpt.append(str(source) + " SHA256=" + sha(data))
        excerpt.extend(str(row["line"]) + ":" + row["text"] for row in warnings)
        old = QA / name / "instance/game/mods/furniture-6.3.1-1.12.2.jar"
        if old.exists():
            with ZipFile(old) as jar:
                record.update(furniture_sha256=sha(old.read_bytes()),
                              mirror_lifecycle_sha256=sha(jar.read("com/mrcrayfish/furniture/client/MirrorWorldLifecycle.class")))
        rejected = QA / name / "NOT_ACCEPTED.txt"
        if rejected.exists():
            record["not_accepted"] = rejected.read_text(encoding="utf-8").strip()
            excerpt.append(str(rejected) + ":1:" + record["not_accepted"])
        cases.append(record)
    metrics_data = METRICS.read_bytes()
    metrics_lines = metrics_data.decode("utf-8", errors="replace").split("\n")
    excerpt.append(str(METRICS) + " SHA256=" + sha(metrics_data))
    excerpt.extend(str(i+1) + ":" + s.rstrip("\r") for i, s in enumerate(metrics_lines)
                   if any(k in s for k in ("before=", "pid=", "menu=", "sample=", "garbage-first heap")))
    inventory = subprocess.run(["rg", "--files", "--hidden", "--no-ignore", str(QA),
                                "-g", "*.hprof", "-g", "*.hprof.gz", "-g", "*heapdump*"],
                               stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    if inventory.returncode not in (0, 1):
        raise RuntimeError(inventory.stderr.decode(errors="replace"))
    result = dict(qa_root=str(QA), cases=cases, metrics_path=str(METRICS),
                  metrics_sha256=sha(metrics_data),
                  supplied_qa_heap_files=inventory.stdout.decode("utf-8", errors="replace").splitlines(),
                  gc_root_attribution="unproven; no heap dump analyzed",
                  ws_savings="not measured; boot-27 is historical menu-only evidence")
    (HERE / "qa-evidence.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    (HERE / "qa-excerpts.txt").write_text("\n".join(excerpt) + "\n", encoding="utf-8")
    print("Saved QA hashes, LF line numbers, historical boot-27 metrics and heap inventory")


if __name__ == "__main__":
    main()
