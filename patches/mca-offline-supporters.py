"""Remove the unconditional preInit supporters request from the pack's MCA 6.1.0."""

import argparse
import hashlib
import shutil
import tempfile
from pathlib import Path
from zipfile import ZipFile


ORIGINAL_JAR = "d185cd5786527d37aaa068ae9d2d1845d98d1cf4111132d2aa94a2727c129b9b"
CLASS = "mca/core/MCA.class"
PATCHED_CLASS = "f05df3f17fb33409929540b0d6c8a826a6c41347af3ba69bff65153438cb2d7d"
# aload_0, ldc URL, httpGet, ldc delimiter, split, putfield supporters.
# NOP the whole assignment, retaining the constructor's empty array and stack maps.
ASSIGNMENT = bytes.fromhex("2a 12 ce b8 00 ad 12 d0 b6 00 d4 b5 00 47")


def patch(game):
    jar = game / "mods/MCA-1.12.2-6.1.0-universal.jar"
    backup = game.parent / "diagnostics/compat-backup" / jar.name
    with ZipFile(jar) as source:
        code = source.read(CLASS)
    if hashlib.sha256(code).hexdigest() == PATCHED_CLASS:
        return
    if hashlib.sha256(jar.read_bytes()).hexdigest() != ORIGINAL_JAR or code.count(ASSIGNMENT) != 1:
        raise ValueError(f"Unsupported MCA build: {jar}")
    if backup.exists() and hashlib.sha256(backup.read_bytes()).hexdigest() != ORIGINAL_JAR:
        raise ValueError(f"Unexpected MCA backup: {backup}")

    with tempfile.TemporaryDirectory(dir=jar.parent) as temp:
        output = Path(temp) / jar.name
        with ZipFile(jar) as source, ZipFile(output, "w") as target:
            for entry in source.infolist():
                data = source.read(entry)
                if entry.filename == CLASS:
                    data = data.replace(ASSIGNMENT, bytes(len(ASSIGNMENT)))
                target.writestr(entry, data)
        with ZipFile(output) as target:
            if target.testzip() or hashlib.sha256(target.read(CLASS)).hexdigest() != PATCHED_CLASS:
                raise ValueError(f"Failed to verify patched MCA: {output}")
        backup.parent.mkdir(parents=True, exist_ok=True)
        if not backup.exists():
            shutil.copy2(jar, backup)
        output.replace(jar)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("game", type=Path)
    patch(parser.parse_args().game)
