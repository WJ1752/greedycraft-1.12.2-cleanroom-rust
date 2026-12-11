#!/usr/bin/env python3
"""Compile the isolated Java 8 fixtures, or run one real-bytecode differential round."""
import argparse
import os
from pathlib import Path
import subprocess

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[2]
BUILD = HERE / "build"


def dependencies():
    jars = [
        ROOT / "instance/game/mods/Mantle-1.12-1.3.3.55.jar",
        ROOT / "instance/game/mods/TConstruct-1.12.2-2.13.0.183.jar",
    ]
    libraries = ROOT / "instance/libraries"
    for relative in [
        "com/google/guava/guava/21.0/guava-21.0.jar",
        "org/apache/commons/commons-lang3/3.5/commons-lang3-3.5.jar",
        "org/apache/logging/log4j/log4j-api/2.8.1/log4j-api-2.8.1.jar",
        "org/ow2/asm/asm/9.10.1/asm-9.10.1.jar",
        "org/ow2/asm/asm-tree/9.10.1/asm-tree-9.10.1.jar",
        "org/ow2/asm/asm-util/9.10.1/asm-util-9.10.1.jar",
        "org/ow2/asm/asm-analysis/9.10.1/asm-analysis-9.10.1.jar",
    ]:
        jars.append(libraries / relative)
    for jar in jars:
        if not jar.is_file():
            raise FileNotFoundError(jar)
    return jars


def java_bin(name):
    explicit = os.environ.get("JAVA_HOME")
    roots = [Path(explicit)] if explicit else []
    roots.append(Path(os.environ.get("APPDATA", "")) /
                 "sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon")
    for root in roots:
        executable = root / "bin" / (name + (".exe" if os.name == "nt" else ""))
        if executable.is_file():
            return str(executable)
    return name


def compile_sources(include_harness):
    BUILD.mkdir(exist_ok=True)
    classes = BUILD / ("classes" if include_harness else "fixture-classes")
    classes.mkdir(exist_ok=True)
    sources = sorted(HERE.rglob("*.java"))
    if not include_harness:
        sources = [source for source in sources if source.parent != HERE]
    else:
        sources.append(HERE.parent / "OredictMeltingIndex.java")
    classpath = os.pathsep.join(map(str, dependencies()))
    subprocess.run([java_bin("javac"), "--release", "8", "-encoding", "UTF-8",
                    "-implicit:none", "-cp", classpath, "-d", str(classes)] +
                   list(map(str, sources)), check=True, cwd=ROOT)
    result = os.pathsep.join([str(classes), classpath])
    (BUILD / ("classpath.txt" if include_harness else "fixture-classpath.txt")).write_text(
        result, encoding="utf-8")
    print("Compiled Java 8 " + ("harness" if include_harness else "fixtures") + ": " + str(classes))
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--compile-fixtures", action="store_true")
    parser.add_argument("original_jar", type=Path, nargs="?")
    parser.add_argument("patched_jar", type=Path, nargs="?")
    args = parser.parse_args()
    if args.compile_fixtures:
        compile_sources(False)
        return
    if args.original_jar is None or args.patched_jar is None:
        parser.error("provide original_jar patched_jar, or --compile-fixtures")
    classpath = compile_sources(True)
    subprocess.run([java_bin("java"), "-Xmx1g", "-cp", classpath,
                    "MeltingDifferentialTest", str(args.original_jar.resolve()),
                    str(args.patched_jar.resolve())], check=True, cwd=ROOT)


if __name__ == "__main__":
    main()
