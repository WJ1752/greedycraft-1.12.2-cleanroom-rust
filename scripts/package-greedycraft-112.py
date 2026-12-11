"""Package a committed Cleanroom instance with a portable Windows Java runtime."""

import argparse
from fnmatch import fnmatch
import hashlib
from io import BytesIO
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from zipfile import BadZipFile, ZipFile


DEFAULT_TAG = "v1.3.6"
EXPECTED_PRODUCTION_MODS = 515
EXPECTED_ATLAS_SHA256 = "b2f8647c3b9a4115a720cbd03d18972fc0d10c7946a86e2292378269ea4a5fdf"
RELEASE_PATHS = (
    "bin", "scripts", "patches", "*.bat", "README.md", "MIGRATION_LOG.md",
    "crates/gc112-native/LICENSE", "instance/assets", "instance/classpath.txt",
    "instance/libraries", "instance/natives", "instance/versions", "instance/cleanroom-cache",
)
ALLOWED_GC112_MODS = frozenset({
    "mods/gc112-abyssalcraft-startup-1.0.jar",
    "mods/gc112-modularmachinery-components-1.0.jar",
    "mods/gc112-resource-fastpath-1.0.jar",
    "mods/gc112-twilight-door-models-1.0.jar",
})


def git_command(repo):
    return ["git", "-C", str(repo), "-c", "core.autocrlf=false"]


def resolve_commit(repo, revision):
    return subprocess.check_output(git_command(repo) + [
        "rev-parse", "--verify", "--end-of-options", revision + "^{commit}"], text=True).strip()


class ReleaseTree:
    """Read files from a directory or an immutable Git tree, without exporting it."""

    def __init__(self, root, commit=None):
        self.root = Path(root)
        self.git = git_command(self.root)
        self.entries = None
        self.batch = None
        if commit is not None:
            listing = subprocess.check_output(self.git + ["ls-tree", "-r", "-t", "-z", commit])
            self.entries = {}
            for entry in listing.split(b"\0"):
                if entry:
                    metadata, name = entry.split(b"\t", 1)
                    self.entries[name.decode("utf-8")] = metadata.split()

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        if self.batch is not None:
            self.batch.stdin.close()
            self.batch.stdout.close()
            self.batch.wait()

    def paths(self, directory="", recursive=False):
        if self.entries is None:
            base = self.root / directory
            if not base.is_dir():
                return []
            paths = base.rglob("*") if recursive else base.iterdir()
            return sorted(path.relative_to(self.root).as_posix() for path in paths)
        prefix = directory + "/" if directory else ""
        return sorted(path for path in self.entries if path.startswith(prefix)
                      and (recursive or "/" not in path[len(prefix):]))

    def glob(self, pattern):
        if self.entries is None:
            return sorted(path.relative_to(self.root).as_posix() for path in self.root.glob(pattern))
        parts = pattern.split("/")
        return sorted(path for path in self.entries if len(path.split("/")) == len(parts)
                      and all(fnmatch(name, part) for name, part in zip(path.split("/"), parts)))

    def is_file(self, path):
        if self.entries is None:
            return (self.root / path).is_file()
        return path in self.entries and self.entries[path][1] == b"blob"

    def open(self, path):
        if self.entries is None:
            return (self.root / path).open("rb")
        if not self.is_file(path):
            raise FileNotFoundError(path)
        if self.batch is None:
            # One reader avoids launching Git once per production JAR. No files are written.
            self.batch = subprocess.Popen(self.git + ["cat-file", "--batch"],
                                          stdin=subprocess.PIPE, stdout=subprocess.PIPE)
        oid = self.entries[path][2]
        self.batch.stdin.write(oid + b"\n")
        self.batch.stdin.flush()
        header = self.batch.stdout.readline().split()
        if len(header) != 3 or header[:2] != [oid, b"blob"]:
            raise OSError(f"Cannot read committed release file: {path}")
        size = int(header[2])
        content = self.batch.stdout.read(size)
        if len(content) != size or self.batch.stdout.read(1) != b"\n":
            raise OSError(f"Incomplete committed release file: {path}")
        return BytesIO(content)

    def read_text(self, path, encoding="utf-8"):
        with self.open(path) as stream:
            return stream.read().decode(encoding)


def record_check(checks, name, expected, actual, error=None):
    result = {"name": name, "ok": error is None and expected == actual,
              "expected": expected, "actual": actual}
    if error is not None:
        result["error"] = str(error)
    checks.append(result)


def require_checks(checks):
    failures = [check for check in checks if check["ok"] is False]
    if failures:
        raise ValueError("Release validation failed:\n" + "\n".join(
            f"{check['name']}: expected {check['expected']!r}, actual {check['actual']!r}"
            + (f" ({check['error']})" if "error" in check else "") for check in failures))


def build_preconditions(tag, runtime=None):
    checks = []
    record_check(checks, "release_tag", True, bool(re.fullmatch(r"v[A-Za-z0-9][A-Za-z0-9._-]*", tag)))
    record_check(checks, "git_available", True, shutil.which("git") is not None)
    record_check(checks, "seven_zip_available", True, bool(shutil.which("7z") or shutil.which("7z.exe")))
    if runtime is not None:
        record_check(checks, "windows_runtime", True, (runtime / "bin" / "java.exe").is_file())
        checks[-1]["path"] = str(runtime / "bin" / "java.exe")
    else:
        checks.append({"name": "windows_runtime", "ok": None, "expected": True, "actual": None,
                       "reason": "--runtime was not supplied; it is required when building"})
    return checks


def release_paths(tree):
    return [*RELEASE_PATHS, *(path for path in tree.paths("instance/game")
                              if path != "instance/game/mods-quarantine")]


def check_release_manifest(tree, paths):
    checks = []
    record_check(checks, "release_pathspecs", [], [path for path in paths if not tree.glob(path)])
    # These are also required by the release workflow before invoking the packager.
    required = ["bin/gc112-preflight.exe", "instance/game/optionsshaders.txt"]
    record_check(checks, "release_entrypoints", required, [path for path in required if tree.is_file(path)])
    return checks


def check_production_game(tree, game="instance/game"):
    checks = []
    game = game.rstrip("/") + "/" if game else ""
    mods = [path for path in tree.paths(game + "mods")
            if tree.is_file(path) and Path(path).suffix.lower() == ".jar"]
    record_check(checks, "production_mod_count", EXPECTED_PRODUCTION_MODS, len(mods))
    qa_artifact = re.compile(r"(?:^|[/_.-])(?:qa|benchmark|mixed[-_]factory)(?:[/_.-]|$)|(?:^|/)gc112[-_]", re.I)
    template_data = [path[len(game):] for path in [*tree.paths(game.rstrip("/")),
                     *tree.paths(game + "config", recursive=True)]
                     if qa_artifact.search(path[len(game):]) or Path(path).suffix.lower() in (".tmp", ".temp")]
    record_check(checks, "qa_or_temporary_template_data", [], template_data)
    probes, qa_classes, invalid_archives = [], [], []
    layout_package = "github/kasuminova/stellarcore/client/texture/"
    atlas_entry = layout_package + "gc112-default-atlas.dat"
    required_entries = {
        game + "mods/BetterFoliage-MC1.12-2.3.2.jar": [
            "mixins.betterfoliage.optirefine.json",
            "mods/betterfoliage/mixin/optirefine/RenderChunkMixin.class"],
        game + "mods/StellarCore-1.6.11.jar": [
            layout_package + "BundledAtlasLayout.class",
            "github/kasuminova/stellarcore/client/model/vanillacache/PortableModelFingerprint.class",
            atlas_entry],
    }
    found_entries = {}
    atlas_hash, atlas_error = None, "The required bundled atlas entry is missing"
    for mod in tree.paths(game + "mods", recursive=True):
        relative = mod[len(game):]
        if relative not in ALLOWED_GC112_MODS and (
                qa_artifact.search(relative) or re.search(r"(?:^|[-_.])probe(?:[-_.]|$)", Path(mod).name, re.I)):
            probes.append(relative)
        if tree.is_file(mod) and Path(mod).suffix.lower() in (".jar", ".zip"):
            # Check namespaces too, so renaming the existing probe does not bypass isolation.
            try:
                with tree.open(mod) as stream, ZipFile(stream) as jar:
                    names = jar.namelist()
                    if any(entry.lower().startswith(("qa/", "gc112/", "gc112qa/")) for entry in names):
                        qa_classes.append(relative)
                    if mod in required_entries:
                        found_entries[mod] = [entry for entry in required_entries[mod] if entry in names]
                    if mod == game + "mods/StellarCore-1.6.11.jar" and atlas_entry in names:
                        atlas_hash = hashlib.sha256(jar.read(atlas_entry)).hexdigest()
                        atlas_error = None
            except (OSError, BadZipFile, KeyError, ValueError, RuntimeError, EOFError) as error:
                invalid_archives.append({"path": relative, "error": str(error)})
    record_check(checks, "qa_probe_names", [], probes)
    record_check(checks, "qa_class_namespaces", [], qa_classes)
    record_check(checks, "readable_mod_archives", [], invalid_archives)
    for name, expected in (
            ("customloadingscreen.cfg", {"B:use_custom": "true", "S:screen_config": "greedycraft/custom"}),
            ("splash.properties", {"enabled": "true"})):
        try:
            lines = tree.read_text(game + "config/" + name, encoding="utf-8-sig").splitlines()
            read_error = None
        except (OSError, UnicodeError) as error:
            lines, read_error = [], error
        for key, value in expected.items():
            values = [line.partition("=")[2].strip() for line in lines
                      if line.partition("=")[0].strip() == key]
            record_check(checks, f"config/{name}:{key}", [value], values, read_error)
    for path, entries in required_entries.items():
        record_check(checks, path[len(game):] + ":required_entries", entries, found_entries.get(path, []))
    player_data = []
    for pattern in ("usercache.json", "usernamecache.json", ".ReAuth.cfg", "saves", "servers.dat*",
                    "backups", "config-backup-standard", ".config-backup-standard-*",
                    "logs", "crash-reports", "screenshots", "XaeroWaypoints*",
                    "XaeroWorldMap", "CustomSkinLoader/ProfileCache", "CustomSkinLoader/caches",
                    "CustomSkinLoader/*ClientID", "CustomSkinLoader/*.log", "local/client/rtdata.json"):
        player_data.extend(path[len(game):] for path in tree.glob(game + pattern))
    record_check(checks, "player_data", [], sorted(set(player_data)))
    try:
        ichun = tree.read_text(game + "config/ichunutil.cfg")
        acknowledgements = [line.partition("=")[2].strip() for line in ichun.splitlines()
                            if line.strip().startswith("S:eulaAcknowledged=") and line.partition("=")[2].strip()]
        record_check(checks, "player_eula_acknowledgement", [], acknowledgements)
    except (OSError, UnicodeError) as error:
        record_check(checks, "player_eula_acknowledgement", [], None, error)
    record_check(checks, "stellarcore_atlas_sha256", EXPECTED_ATLAS_SHA256, atlas_hash, atlas_error)
    return checks


def validate_production_game(game):
    with ReleaseTree(game) as tree:
        checks = check_production_game(tree, game="")
    require_checks(checks)
    return checks


def precheck(repo, tag=DEFAULT_TAG, revision="HEAD", working_tree=False, runtime=None):
    """Return the shared release checks; never create archives or change the template."""
    checks = build_preconditions(tag, runtime)
    report = {"ok": False, "tag": tag, "source": "working-tree" if working_tree else "commit",
              "revision": None if working_tree else revision, "commit": None, "checks": checks,
              "manifest": {}, "pins": [], "stale_pins": []}
    try:
        commit = None if working_tree else resolve_commit(repo, revision)
        report["commit"] = commit
        with ReleaseTree(repo, commit) as tree:
            paths = release_paths(tree)
            report["manifest"] = {"pathspecs": paths, "excluded": ["instance/game/mods-quarantine"],
                                  "allowed_gc112_mods": sorted(ALLOWED_GC112_MODS)}
            checks.extend(check_release_manifest(tree, paths))
            checks.extend(check_production_game(tree))
    except (OSError, subprocess.SubprocessError, ValueError) as error:
        record_check(checks, "release_source", True, False, error)
    pin_manifest = {
        "production_mod_count": (EXPECTED_PRODUCTION_MODS, "instance/game/mods"),
        "stellarcore_atlas_sha256": (EXPECTED_ATLAS_SHA256, "instance/game/mods/StellarCore-1.6.11.jar!/"
                                   "github/kasuminova/stellarcore/client/texture/gc112-default-atlas.dat"),
    }
    by_name = {check["name"]: check for check in checks}
    for name, (expected, path) in pin_manifest.items():
        pin = by_name.get(name, {"name": name, "ok": False, "expected": expected, "actual": None,
                                 "error": "The release source could not be inspected"})
        report["pins"].append(dict(pin, path=path))
    report["stale_pins"] = [pin for pin in report["pins"] if not pin["ok"]]
    report["ok"] = all(check["ok"] is not False for check in checks)
    report["build_ready"] = report["ok"] if runtime is not None else None
    return report


def build(repo, runtime, output, tag, revision="HEAD"):
    require_checks(build_preconditions(tag, runtime))
    seven_zip = shutil.which("7z") or shutil.which("7z.exe")
    git = git_command(repo)
    # Resolve once: every tree lookup and the archive must use the same release commit.
    commit = resolve_commit(repo, revision)
    with ReleaseTree(repo, commit) as tree:
        paths = release_paths(tree)
        require_checks(check_release_manifest(tree, paths))
    print(f"Packaging {tag} from commit {commit} ({revision})", flush=True)
    output.mkdir(parents=True, exist_ok=True)
    name = f"GreedyCraft-1.12.2-Cleanroom-Rust-{tag}-Windows-x64"

    with tempfile.TemporaryDirectory(prefix="gc112-release-", dir=output) as temp:
        work = Path(temp)
        package = work / name
        package.mkdir()
        snapshot = work / "source.zip"
        subprocess.run(git + ["archive", "--format=zip", "-0", "--output", str(snapshot),
                              commit, "--", *paths], check=True)
        # Git marks non-ASCII ZIP names as UTF-8, independent of the Windows code page.
        with ZipFile(snapshot) as source:
            source.extractall(package)
        game = package / "instance" / "game"
        validate_production_game(game)
        for cache in (game / "config").glob("stellarcore_stitcher_cache_*.dat"):
            cache.unlink()
        shutil.copytree(runtime, package / "runtime" / "java-25")
        archive = work / (name + ".7z")
        subprocess.run([seven_zip, "a", "-t7z", "-mx=5", "-bso0", str(archive), name],
                       cwd=work, check=True)
        subprocess.run([seven_zip, "t", "-bso0", str(archive)], check=True)
        digest = hashlib.sha256()
        with archive.open("rb") as stream:
            for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                digest.update(chunk)
        line = f"{digest.hexdigest()}  {archive.name}\n"
        manifest = work / (archive.name + ".sha256")
        manifest.write_bytes(line.encode("utf-8"))
        os.replace(archive, output / archive.name)
        os.replace(manifest, output / manifest.name)
        print(line.strip())


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--runtime", type=Path, help="Portable Windows Java runtime (required when building)")
    parser.add_argument("--output", type=Path, help="Archive output directory (required when building)")
    parser.add_argument("--tag", default=DEFAULT_TAG)
    parser.add_argument("--revision", default="HEAD",
                        help="Release commit/ref to archive (default: checked-out HEAD, resolved once to a commit SHA)")
    parser.add_argument("--check", action="store_true",
                        help="Check all release preconditions without building; --runtime is optional")
    parser.add_argument("--working-tree", action="store_true",
                        help="With --check, inspect local files including untracked/ignored data instead of a commit")
    parser.add_argument("--json", action="store_true", help="With --check, emit the structured report on stdout")
    args = parser.parse_args(argv)
    repo = Path(__file__).resolve().parents[1]
    if args.check:
        report = precheck(repo, args.tag, args.revision, args.working_tree,
                          args.runtime.resolve() if args.runtime else None)
        if args.json:
            print(json.dumps(report, indent=2))
        else:
            print(f"Release precheck {'passed' if report['ok'] else 'failed'}: {args.tag} ({report['source']})")
            for check in report["checks"]:
                status = "SKIP" if check["ok"] is None else "PASS" if check["ok"] else "FAIL"
                print(f"{status} {check['name']}: expected {check['expected']!r}, actual {check['actual']!r}"
                      + (f" ({check['error']})" if "error" in check else ""))
        return 0 if report["ok"] else 1
    if args.working_tree or args.json:
        parser.error("--working-tree and --json require --check; builds always use a committed snapshot")
    if args.runtime is None or args.output is None:
        parser.error("--runtime and --output are required when building")
    build(repo, args.runtime.resolve(), args.output.resolve(), args.tag, args.revision)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
