"""Decode installed Cleanroom inputs; all output stays in the patch workspace."""
import hashlib
import io
import subprocess
import zipfile
from pathlib import Path


def prepare(jdk, build, root, cleanroom, optifine):
    work = Path(__file__).resolve().parent
    subprocess.run([str(jdk / "javac.exe"), "--release", "8", "-d", str(build / "classes"),
                    str(work / "DecodeBinPatch.java")], check=True)
    names = {"ou", "bxm", "brx", "buy", "bxn"}
    selected = []
    with zipfile.ZipFile(cleanroom) as cr, zipfile.ZipFile(root / "instance/versions/1.12.2/1.12.2.jar") as vanilla:
        active = False
        for line in cr.read("deobf_data-1.12.2.tsrg").decode().splitlines():
            if line and not line[0].isspace():
                active = line.split()[0] in names | {"bxr", "bxl", "bxo", "amu", "axw", "fq", "vg", "bib", "et"}
            if active:
                selected.append(line)
        (work / "evidence/mappings.tsrg").write_text(chr(10).join(selected), encoding="utf-8")
        with zipfile.ZipFile(io.BytesIO(cr.read("binpatches.zip"))) as patches:
            for name in sorted(names):
                source = build / "fixtures" / ("vanilla-" + name + ".class")
                source.write_bytes(vanilla.read(name + ".class"))
                bp = patches.read("binpatch/client/" + name + ".class.binpatch")
                assert hashlib.sha256(source.read_bytes()).digest() == bp[:32]
                delta = build / (name + ".delta")
                delta.write_bytes(bp[32:])
                output = build / "fixtures" / ("cleanroom-" + name + ".class")
                subprocess.run([str(jdk / "java.exe"), "-cp", str(build / "classes") + ";" + str(cleanroom),
                                "DecodeBinPatch", str(source), str(delta), str(output)], check=True)
                with (work / "evidence" / ("cleanroom-" + name + ".txt")).open("wb") as log:
                    subprocess.run([str(jdk / "javap.exe"), "-J-Duser.language=en", "-p", "-c", "-s", str(output)],
                                   stdout=log, check=True)
    # The installed log proves SRG names reached the limiter; it does not print
    # a complete transformer ordering. Verify both naming stages independently.
    log = (root / "instance/game/logs/latest.log").read_text(encoding="utf-8", errors="replace")
    evidence = [line for line in log.splitlines() if any(s in line for s in
                ("Calling tweak ChunkGenLimiterCoremod", "Finding method func_72693_b", "OptiRefine hijacked"))]
    (work / "evidence/transformer-order.txt").write_text(chr(10).join(evidence), encoding="utf-8")
