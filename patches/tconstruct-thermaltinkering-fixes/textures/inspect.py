"""Read local jars and Wave3 logs; keep all evidence in this patch directory."""

import hashlib
import json
from pathlib import Path
import re
import sys
import zipfile


HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
GAME = REPO / "instance/game"
LOG_ROOT = REPO.parent / "launch-60s-qa/startup-wave3-final"
TERMS = (
    "judah", "mana_flow", "mana_still", "purging", "pillar_base_d",
    "pillar_mid_d", "proximity_spawner", "untitled", "example_base",
    "framing/", "flare_gun", "/node", "/crystal",
    "furnace_front", "blocks/oak", "missingno",
)


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def save(name, data):
    (HERE / name).write_text(json.dumps(data, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def inventory():
    baseline = HERE / "resources-before.json"
    if not baseline.exists():
        save(baseline.name, {
            str(p.relative_to(GAME / "resources")).replace("\\", "/"): sha256(p.read_bytes())
            for p in sorted((GAME / "resources").rglob("*")) if p.is_file()
        })
    logs = {}
    missing = {}
    for name in ("latest.log", "smoke-client.log"):
        data = (LOG_ROOT / name).read_bytes()
        logs[name] = dict(sha256=sha256(data), bytes=len(data))
        for line_no, line in enumerate(data.decode("utf-8", errors="replace").splitlines(), 1):
            if "TextureMap" not in line:
                continue
            match = re.search(r"Using missing texture, unable to load ([^, ]+)", line)
            if match:
                missing.setdefault(match[1], []).append(dict(file=name, line=line_no))
    records = []
    refs = []
    jars = sorted((GAME / "mods").glob("*.jar"))
    jars += sorted((REPO / "instance/versions").rglob("*.jar"))
    for jar in jars:
        with zipfile.ZipFile(jar) as zf:
            for entry in zf.namelist():
                low = entry.lower()
                if low.endswith(".png") and any(t in low for t in TERMS):
                    data = zf.read(entry)
                    records.append(dict(jar=jar.relative_to(REPO).as_posix(), entry=entry,
                                        sha256=sha256(data), bytes=len(data)))
                if low.endswith((".json", ".obj", ".mtl")) and not low.endswith(".lang.json"):
                    data = zf.read(entry)
                    hits = [t for t in TERMS if t.encode() in data.lower()]
                    if hits:
                        refs.append(dict(jar=jar.relative_to(REPO).as_posix(), entry=entry,
                                         terms=hits, text=data.decode("utf-8", errors="replace")))
    save("inventory.json", dict(logs=logs, missing=missing, candidate_pngs=records, references=refs))
    print("Missing TextureMap paths:", len(missing))
    print("Jars inspected:", len(jars))
    print("Candidate PNGs:", len(records), "model references:", len(refs))
    for record in records:
        if any(t in record["entry"].lower() for t in TERMS[:11]):
            print(record["jar"], record["entry"])
    print("Evidence:", (HERE / "inventory.json").relative_to(REPO).as_posix())


if __name__ == "__main__":
    inventory()
