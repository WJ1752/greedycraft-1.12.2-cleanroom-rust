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


def build(repo, runtime, output, tag):
    if not re.fullmatch(r"v[A-Za-z0-9][A-Za-z0-9._-]*", tag):
        raise ValueError("Invalid release tag")
    if not (runtime / "bin" / "java.exe").is_file():
        raise ValueError("Expected the portable Windows Java runtime directory")
    seven_zip = shutil.which("7z") or shutil.which("7z.exe")
    if not seven_zip:
        raise FileNotFoundError("7-Zip is required")
    output.mkdir(parents=True, exist_ok=True)
    name = f"GreedyCraft-1.12.2-Cleanroom-Rust-{tag}-Windows-x64"
    git = ["git", "-C", str(repo), "-c", "core.autocrlf=false"]
    paths = ["bin", "scripts", "patches", "*.bat", "README.md", "MIGRATION_LOG.md",
             "crates/gc112-native/LICENSE", "instance/assets", "instance/classpath.txt",
             "instance/libraries", "instance/natives", "instance/versions", "instance/cleanroom-cache"]
    game_files = subprocess.check_output(git + ["ls-tree", "-z", "--name-only", "HEAD:instance/game"])
    paths.extend("instance/game/" + entry.decode("utf-8") for entry in game_files.split(b"\0")
                 if entry and entry != b"mods-quarantine")

    with tempfile.TemporaryDirectory(prefix="gc112-release-", dir=output) as temp:
        work = Path(temp)
        package = work / name
        package.mkdir()
        snapshot = work / "source.zip"
        subprocess.run(git + ["archive", "--format=zip", "-0", "--output", str(snapshot),
                              "HEAD", "--", *paths], check=True)
        # Git marks non-ASCII ZIP names as UTF-8, independent of the Windows code page.
        with ZipFile(snapshot) as source:
            source.extractall(package)
        game = package / "instance" / "game"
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
    parser.add_argument("--tag", default="v1.3.2")
    args = parser.parse_args()
    build(Path(__file__).resolve().parents[1], args.runtime.resolve(), args.output.resolve(), args.tag)
