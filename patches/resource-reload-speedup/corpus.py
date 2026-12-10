"""Deterministic offline resource inventory; no game launch or timing claims.

All paths are relative to the repository. ZIP sizes/CRCs come from the real
central directories; folder sizes come from stat. No archives are modified.
The TSVs under tests/ are inputs for the Java ZipFile microbenchmark.
"""
from collections import Counter
import hashlib
import json
from pathlib import Path
import zipfile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
GAME = ROOT / "instance/game"


def relative(path):
    return path.relative_to(ROOT).as_posix()


def resource_parts(name, loose=False):
    parts = name.split("/")
    if len(parts) >= 3 and parts[0] == "assets" and parts[1]:
        return parts[1], "/".join(parts[2:])
    if loose and len(parts) >= 2 and parts[0] not in ("assets", "META-INF"):
        return parts[0], "/".join(parts[1:])
    return None


def inventory(path, kind, loose=False):
    archive = path.is_file()
    if archive:
        with zipfile.ZipFile(path) as source:
            infos = source.infolist()
            rows = [(item.filename, item.file_size, item.compress_size,
                     "{:08x}".format(item.CRC)) for item in infos if not item.is_dir()]
            entry_count = len(infos)
    else:
        rows = [(item.relative_to(path).as_posix(), item.stat().st_size, None, None)
                for item in sorted(path.rglob("*")) if item.is_file()]
        entry_count = len(rows)
    rows.sort()
    domains = Counter()
    lang, sounds, samples = [], [], []
    resource_bytes = 0
    for name, size, compressed, crc in rows:
        parts = resource_parts(name, loose)
        if not parts:
            continue
        domain, resource = parts
        domains[domain] += 1
        resource_bytes += size
        record = {"entry": name, "domain": domain, "resource": resource, "bytes": size}
        if archive:
            record.update(compressed_bytes=compressed, crc32=crc)
        if resource.endswith(".lang"):
            lang.append(record)
        elif resource == "sounds.json":
            sounds.append(record)
        samples.append((domain, resource, name, size))
    fingerprint = hashlib.sha256()
    for row in rows:
        fingerprint.update((json.dumps(row, ensure_ascii=False, separators=(",", ":")) + "\n").encode("utf-8"))
    result = {"path": relative(path), "kind": kind,
              "storage": "zip" if archive else "folder",
              "layout": "assets-and-loose-domains" if loose else "assets",
              "entry_count": entry_count, "file_entry_count": len(rows),
              "uncompressed_bytes": sum(row[1] for row in rows),
              "resource_entry_count": sum(domains.values()),
              "resource_bytes": resource_bytes,
              "domains": dict(sorted(domains.items())),
              "contains_minecraft": "minecraft" in domains,
              "minecraft_entries": domains["minecraft"],
              "lang_count": len(lang), "lang_bytes": sum(item["bytes"] for item in lang),
              "sounds_json_count": len(sounds),
              "sounds_json_bytes": sum(item["bytes"] for item in sounds),
              "lang": lang, "sounds_json": sounds,
              "entries_metadata_sha256": fingerprint.hexdigest()}
    if archive:
        result["archive_bytes"] = path.stat().st_size
        result["compressed_bytes"] = sum(row[2] for row in rows)
    return result, samples


def discovered_sources():
    sources = {}
    for path in sorted((GAME / "mods").rglob("*")):
        if path.is_file() and path.suffix.lower() == ".jar":
            sources[path] = ("mod", False)
    for path in sorted((GAME / "resourcepacks").iterdir()):
        if path.is_dir():
            sources[path] = ("resourcepack", False)
        elif path.suffix.lower() == ".zip":
            sources[path] = ("resourcepack", False)
    for name in ("resources", "oresources"):
        path = GAME / name
        if path.is_dir():
            sources[path] = ("resource-loader", True)
    # Config and Additions packs can exist without pack.mcmeta. Find assets roots
    # as well, and avoid counting any nested root twice.
    for name in ("config", "addons", "patchouli_books"):
        base = GAME / name
        if not base.exists():
            continue
        candidates = set()
        for path in sorted(base.rglob("*")):
            if path.is_dir() and path.name == "assets":
                candidates.add(path.parent)
            elif path.is_file() and path.name == "pack.mcmeta":
                candidates.add(path.parent)
            elif path.is_file() and path.suffix.lower() in (".zip", ".jar"):
                with zipfile.ZipFile(path) as source:
                    if any(item.filename == "pack.mcmeta" or item.filename.startswith("assets/")
                           for item in source.infolist()):
                        sources[path] = (name + "-resourcepack", False)
        selected = []
        for path in sorted(candidates, key=lambda item: (len(item.parts), item.as_posix())):
            if not any(parent == path or parent in path.parents for parent in selected):
                selected.append(path)
                sources[path] = (name + "-resourcepack", False)
    vanilla = ROOT / "instance/versions/1.12.2/1.12.2.jar"
    if vanilla.is_file():
        sources[vanilla] = ("vanilla", False)
    return sorted(sources.items(), key=lambda item: relative(item[0]))


def select_queries(samples, limit=256):
    # Include all real sounds manifests and en_us/zh_cn language files, followed
    # by a stable spread of other resources. No invented resource names.
    selected = {item for item in samples
                if item[1] == "sounds.json" or item[1].lower().endswith(("/en_us.lang", "/zh_cn.lang"))}
    rest = [item for item in samples if item not in selected]
    slots = min(max(0, limit - len(selected)), len(rest))
    for index in range(slots):
        selected.add(rest[index * len(rest) // slots])
    return sorted(selected)


def main():
    records, queries = [], []
    for path, (kind, loose) in discovered_sources():
        record, samples = inventory(path, kind, loose)
        records.append(record)
        if record["storage"] == "zip":
            for domain, resource, name, size in select_queries(samples):
                queries.append((record["path"], domain, resource, name, str(size)))
    mods = [item for item in records if item["kind"] == "mod"]
    packs = [item for item in records if item["kind"] == "resourcepack"]
    totals = {"mods_top_level": sum(Path(item["path"]).parent.as_posix() == "instance/game/mods" for item in mods),
              "mods_recursive": len(mods),
              "resourcepacks_zip": sum(item["storage"] == "zip" for item in packs),
              "resourcepacks_folder": sum(item["storage"] == "folder" for item in packs),
              "sources": len(records),
              "archives": sum(item["storage"] == "zip" for item in records),
              "folders": sum(item["storage"] == "folder" for item in records),
              "lang_count": sum(item["lang_count"] for item in records),
              "lang_bytes": sum(item["lang_bytes"] for item in records),
              "sounds_json_count": sum(item["sounds_json_count"] for item in records),
              "sounds_json_bytes": sum(item["sounds_json_bytes"] for item in records),
              "resource_entries": sum(item["resource_entry_count"] for item in records),
              "file_entries": sum(item["file_entry_count"] for item in records),
              "minecraft_sources": sum(item["contains_minecraft"] for item in records),
              "queries": len(queries)}
    domains = Counter()
    for item in records:
        domains.update(item["domains"])
    output = {"schema_version": 1, "root": "../..",
              "description": "All current recursive mod jars, all resourcepacks, resource-loader roots, config/addons asset packs, and vanilla; inventory is not an enabled-pack list.",
              "reproduce": "python patches/resource-reload-speedup/corpus.py",
              "fingerprint": "SHA-256 of sorted [entry, size, compressed size, CRC32] JSON lines; folder entries use null compressed size and CRC. Not a full archive content hash.",
              "historical_mod_count": 531, "historical_mod_count_is_current": False,
              "totals": totals, "domains": dict(sorted(domains.items())),
              "minecraft_sources": [item["path"] for item in records if item["contains_minecraft"]],
              "sources": records}
    (HERE / "corpus.json").write_text(json.dumps(output, indent=2, ensure_ascii=False) + "\n", encoding="utf-8", newline="\n")
    tests = HERE / "tests"
    tests.mkdir(exist_ok=True)
    archives = [(item["path"], str(item["file_entry_count"]), str(item["resource_entry_count"]))
                for item in records if item["storage"] == "zip"]
    for filename, header, rows in (("corpus-archives.tsv", "archive\tfile_entries\tresource_entries", archives),
                                   ("corpus-queries.tsv", "archive\tdomain\tpath\tentry\tbytes", queries)):
        if any(any("\t" in cell or "\n" in cell or "\r" in cell for cell in row) for row in rows):
            raise ValueError("TSV field contains a delimiter")
        (tests / filename).write_text(header + "\n" + "".join("\t".join(row) + "\n" for row in rows), encoding="utf-8", newline="\n")
    print("CORPUS " + json.dumps(totals, sort_keys=True))
    return output


if __name__ == "__main__":
    main()
