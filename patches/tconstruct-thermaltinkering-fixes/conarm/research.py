"""Read-only scan of shipped model assets; writes evidence only beside this file."""
import hashlib
import json
import re
import subprocess
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[3]
OUT = Path(__file__).resolve().parent / "evidence"
LOGS = ROOT.parent / "launch-60s-qa" / "startup-wave3-final"
PATTERN = re.compile(r"java\.io\.FileNotFoundException: conarm:models/item/modifiers/([^\s]+)_armor\.json")


def main():
    OUT.mkdir(exist_ok=True)
    logs = {}
    traits = set()
    for name in ("latest.log", "smoke-client.log"):
        path = LOGS / name
        content = path.read_text(encoding="utf-8", errors="replace")
        matches = PATTERN.findall(content)
        logs[name] = {"path": str(path), "sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
                      "occurrences": len(matches), "traits": sorted(set(matches))}
        traits.update(matches)
    names = {trait + "_armor.json" for trait in traits}
    names.update(trait + ".json" for trait in traits)
    names.update(trait.rsplit(".", 1)[-1] + suffix for trait in traits
                 for suffix in (".json", "_armor.json"))
    inventory = subprocess.run(["rg", "--files", "--hidden", "-g", "*.jar", "instance"],
                               cwd=str(ROOT), check=True, capture_output=True, text=True).stdout.splitlines()
    packs = list((ROOT / "instance/game/resourcepacks").rglob("*.zip"))
    assets, all_modifiers, classes, registrations, samples = [], [], [], [], []
    for path in sorted([ROOT / name for name in inventory] + packs):
        with zipfile.ZipFile(path) as jar:
            entries = jar.namelist()
            for entry in entries:
                if entry.startswith("assets/") and entry.endswith(".json"):
                    record = {"jar": str(path.relative_to(ROOT)), "entry": entry}
                    if "/modifiers/" in entry:
                        all_modifiers.append(record)
                    if entry.rsplit("/", 1)[-1] in names:
                        assets.append(record)
                        if "/models/" in entry:
                            samples.append(dict(record, text=jar.read(entry).decode("utf-8", errors="replace")))
                if path.parent.name == "mods" and entry.endswith(".class") and any(
                        fragment in path.name.lower() for fragment in ("conarm", "tconevo", "plustic", "armory")):
                    data = jar.read(entry)
                    if b"registerModifierModel" in data or b"registerModifierFile" in data:
                        registrations.append({"jar": str(path.relative_to(ROOT)), "class": entry})
            if path.name.startswith("conarm-"):
                classes.extend(entry for entry in entries if "ClientProxy" in entry or "modifier" in entry.lower())
    loose = []
    for base in ("resources", "oresources", "resourcepacks"):
        for path in (ROOT / "instance/game" / base).rglob("*.json"):
            if path.name in names:
                loose.append(str(path.relative_to(ROOT)))
    result = {"logs": logs, "trait_count": len(traits), "traits": sorted(traits),
              "jar_count": len(inventory), "pack_zip_count": len(packs),
              "matching_assets": assets, "loose_matching_assets": loose,
              "modifier_assets": all_modifiers, "conarm_classes": classes,
              "registration_classes": registrations, "matching_model_contents": samples}
    (OUT / "asset-scan.json").write_text(json.dumps(result, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print(json.dumps({"logs": {name: row["occurrences"] for name, row in logs.items()},
                      "traits": len(traits), "jars": len(inventory), "pack_zips": len(packs),
                      "matching_models": samples, "loose_assets": loose,
                      "registration_classes": registrations}, indent=2, ensure_ascii=False))


if __name__ == "__main__":
    main()
