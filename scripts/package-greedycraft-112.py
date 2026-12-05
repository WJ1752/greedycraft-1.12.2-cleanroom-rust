"""Package a committed Cleanroom instance with a portable Windows Java runtime."""

import argparse
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from zipfile import ZipFile


ALLOWED_GC112_MODS = frozenset({
    "mods/gc112-abyssalcraft-startup-1.0.jar",
    "mods/gc112-modularmachinery-components-1.0.jar",
    "mods/gc112-twilight-door-models-1.0.jar",
})


def validate_production_game(game):
    mods_dir = game / "mods"
    mods = [mod for mod in mods_dir.iterdir() if mod.is_file() and mod.suffix.lower() == ".jar"]
    if len(mods) != 514:
        raise ValueError(f"Expected 514 top-level production mod JARs, found {len(mods)}")
    qa_artifact = re.compile(r"(?:^|[/_.-])(?:qa|benchmark|mixed[-_]factory)(?:[/_.-]|$)|(?:^|/)gc112[-_]", re.I)
    for path in [*game.iterdir(), *(game / "config").rglob("*")]:
        relative = path.relative_to(game).as_posix()
        if qa_artifact.search(relative) or path.suffix.lower() in (".tmp", ".temp"):
            raise ValueError(f"QA or temporary data in the committed release template: {relative}")
    for mod in mods_dir.rglob("*"):
        relative = mod.relative_to(game).as_posix()
        if relative not in ALLOWED_GC112_MODS and (
                qa_artifact.search(relative) or re.search(r"(?:^|[-_.])probe(?:[-_.]|$)", mod.name, re.I)):
            raise ValueError(f"QA probe in the committed release template: {relative}")
        if mod.is_file() and mod.suffix.lower() in (".jar", ".zip"):
            # Check namespaces too, so renaming the existing probe does not bypass isolation.
            with ZipFile(mod) as jar:
                if any(entry.lower().startswith(("qa/", "gc112/", "gc112qa/")) for entry in jar.namelist()):
                    raise ValueError(f"QA classes in the committed release template: {relative}")
    for name, expected in (
            ("customloadingscreen.cfg", {"B:use_custom": "true", "S:screen_config": "greedycraft/custom"}),
            ("splash.properties", {"enabled": "true"})):
        lines = (game / "config" / name).read_text(encoding="utf-8-sig").splitlines()
        for key, value in expected.items():
            values = [line.partition("=")[2].strip() for line in lines
                      if line.partition("=")[0].strip() == key]
            if values != [value]:
                raise ValueError(f"Expected production loading screen setting {key}={value} in config/{name}")


def build(repo, runtime, output, tag, revision="HEAD"):
    if not re.fullmatch(r"v[A-Za-z0-9][A-Za-z0-9._-]*", tag):
        raise ValueError("Invalid release tag")
    if not (runtime / "bin" / "java.exe").is_file():
        raise ValueError("Expected the portable Windows Java runtime directory")
    seven_zip = shutil.which("7z") or shutil.which("7z.exe")
    if not seven_zip:
        raise FileNotFoundError("7-Zip is required")
    git = ["git", "-C", str(repo), "-c", "core.autocrlf=false"]
    # Resolve once: every tree lookup and the archive must use the same release commit.
    commit = subprocess.check_output(git + ["rev-parse", "--verify", "--end-of-options",
                                            revision + "^{commit}"], text=True).strip()
    print(f"Packaging {tag} from commit {commit} ({revision})", flush=True)
    output.mkdir(parents=True, exist_ok=True)
    name = f"GreedyCraft-1.12.2-Cleanroom-Rust-{tag}-Windows-x64"
    paths = ["bin", "scripts", "patches", "*.bat", "README.md", "MIGRATION_LOG.md",
             "crates/gc112-native/LICENSE", "instance/assets", "instance/classpath.txt",
             "instance/libraries", "instance/natives", "instance/versions", "instance/cleanroom-cache"]
    game_files = subprocess.check_output(git + ["ls-tree", "-z", "--name-only", f"{commit}:instance/game"])
    paths.extend("instance/game/" + entry.decode("utf-8") for entry in game_files.split(b"\0")
                 if entry and entry != b"mods-quarantine")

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
        # Both the old and fixed JAR have the same filename and pass ZIP integrity checks.
        with ZipFile(game / "mods" / "BetterFoliage-MC1.12-2.3.2.jar") as foliage:
            for entry in ("mixins.betterfoliage.optirefine.json",
                          "mods/betterfoliage/mixin/optirefine/RenderChunkMixin.class"):
                if entry not in foliage.namelist():
                    raise ValueError(f"Missing Better Foliage world-rendering fix: {entry}")
        for pattern in ("usercache.json", "usernamecache.json", ".ReAuth.cfg", "saves", "servers.dat*",
                        "backups", "config-backup-standard", ".config-backup-standard-*",
                        "logs", "crash-reports", "screenshots", "XaeroWaypoints*",
                        "XaeroWorldMap", "CustomSkinLoader/ProfileCache", "CustomSkinLoader/caches",
                        "CustomSkinLoader/*ClientID", "CustomSkinLoader/*.log", "local/client/rtdata.json"):
            if any(game.glob(pattern)):
                raise ValueError(f"Player data in the committed release template: {pattern}")
        ichun = (game / "config" / "ichunutil.cfg").read_text(encoding="utf-8")
        if any(line.partition("=")[2].strip() for line in ichun.splitlines()
               if line.strip().startswith("S:eulaAcknowledged=")):
            raise ValueError("The template contains a player's EULA acknowledgement")
        layout_package = "github/kasuminova/stellarcore/client/texture/"
        with ZipFile(game / "mods" / "StellarCore-1.6.11.jar") as stellar:
            stellar.getinfo(layout_package + "BundledAtlasLayout.class")
            stellar.getinfo("github/kasuminova/stellarcore/client/model/vanillacache/PortableModelFingerprint.class")
            layout = stellar.read(layout_package + "gc112-default-atlas.dat")
            if hashlib.sha256(layout).hexdigest() != "cc3aad7334afeecdfde9f0bd4b13a0e78e501e865cb314b7a5d19acfbfa75d6d":
                raise ValueError("The bundled StellarCore atlas layout does not match the verified layout")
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


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--runtime", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--tag", default="v1.3.5")
    parser.add_argument("--revision", default="HEAD",
                        help="Release commit/ref to archive (default: checked-out HEAD, resolved once to a commit SHA)")
    args = parser.parse_args()
    build(Path(__file__).resolve().parents[1], args.runtime.resolve(), args.output.resolve(), args.tag, args.revision)
