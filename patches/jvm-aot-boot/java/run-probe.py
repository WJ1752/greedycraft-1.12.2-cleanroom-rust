"""Bounded Foundation AOT experiment; writes only below java/.work and java/results."""
from __future__ import annotations

import argparse
import ctypes
from ctypes import wintypes
import json
import os
from pathlib import Path
import statistics
import subprocess
import time


HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
WORK = HERE / ".work"
RESULTS = HERE / "results"
RUN = WORK / "isolated"


def relative(path: Path) -> str:
    # Java's Windows @argfile decoder uses the local code page, not UTF-8.
    # ASCII paths relative to our fixed working directory avoid that mismatch.
    return Path(os.path.relpath(path, RUN)).as_posix()


def java_arg(value: str) -> str:
    return '"' + value.replace("\\", "\\\\").replace('"', '\\"').replace("\n", "\\n").replace("\r", "\\r") + '"'


class ProcessMemoryCounters(ctypes.Structure):
    _fields_ = [
        ("cb", wintypes.DWORD), ("PageFaultCount", wintypes.DWORD),
        ("PeakWorkingSetSize", ctypes.c_size_t), ("WorkingSetSize", ctypes.c_size_t),
        ("QuotaPeakPagedPoolUsage", ctypes.c_size_t), ("QuotaPagedPoolUsage", ctypes.c_size_t),
        ("QuotaPeakNonPagedPoolUsage", ctypes.c_size_t), ("QuotaNonPagedPoolUsage", ctypes.c_size_t),
        ("PagefileUsage", ctypes.c_size_t), ("PeakPagefileUsage", ctypes.c_size_t),
    ]


def execute(exe: Path, arguments: list[str], label: str, timeout: float = 30,
            kill_at_probe: bool = False) -> dict:
    out = WORK / (label + ".stdout.log")
    err = WORK / (label + ".stderr.log")
    started = time.perf_counter()
    peak_rss = 0
    rss_at_probe = None
    killed = False
    seen_probe = False
    memory = ProcessMemoryCounters()
    memory.cb = ctypes.sizeof(memory)
    psapi = ctypes.WinDLL("psapi", use_last_error=True)
    psapi.GetProcessMemoryInfo.argtypes = [wintypes.HANDLE, ctypes.c_void_p, wintypes.DWORD]
    psapi.GetProcessMemoryInfo.restype = wintypes.BOOL
    with out.open("wb") as stdout, err.open("wb") as stderr:
        process = subprocess.Popen([str(exe), *arguments], cwd=RUN, stdout=stdout, stderr=stderr,
                                   creationflags=subprocess.CREATE_NO_WINDOW)
        while process.poll() is None:
            if psapi.GetProcessMemoryInfo(wintypes.HANDLE(int(process._handle)), ctypes.byref(memory), memory.cb):
                peak_rss = max(peak_rss, memory.PeakWorkingSetSize)
                current_rss = memory.WorkingSetSize
            else:
                current_rss = None
            if b"GC112_AOT_PROBE=" in out.read_bytes():
                if not seen_probe:
                    rss_at_probe = current_rss
                    seen_probe = True
                if kill_at_probe:
                    process.kill()
                    killed = True
                    break
            if time.perf_counter() - started > timeout:
                process.kill()
                killed = True
                break
            time.sleep(0.01)
        process.wait(timeout=5)
    elapsed = (time.perf_counter() - started) * 1000
    stdout_text = out.read_text(encoding="utf-8", errors="replace")
    stderr_text = err.read_text(encoding="utf-8", errors="replace")
    probe = next((json.loads(line.split("GC112_AOT_PROBE=", 1)[1])
                  for line in stdout_text.splitlines() if "GC112_AOT_PROBE=" in line), None)
    return {"label": label, "exit_code": process.returncode, "wall_ms": round(elapsed, 3),
            "peak_working_set_bytes": peak_rss, "working_set_at_probe_bytes": rss_at_probe,
            "killed": killed, "probe": probe, "stdout": stdout_text, "stderr": stderr_text}


def run_java(java: Path, arguments: list[str], label: str, **kwargs) -> dict:
    argfile = WORK / (label + ".args")
    argfile.write_text("\n".join(java_arg(arg) for arg in arguments) + "\n", encoding="utf-8")
    return execute(java, ["@" + str(argfile)], label, **kwargs)


def file_metadata(paths: list[Path]) -> list[dict]:
    return [{"path": str(path.relative_to(REPO)), "size": path.stat().st_size,
             "mtime_ns": path.stat().st_mtime_ns} for path in paths]


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--java", type=Path, default=Path(os.environ["APPDATA"]) /
                        "sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin/java.exe")
    parser.add_argument("--pairs", type=int, default=5)
    options = parser.parse_args()
    if options.pairs < 1 or options.pairs > 10:
        parser.error("--pairs must be between 1 and 10")
    for directory in (WORK, RESULTS, RUN, RUN / "tmp", RUN / "cache", RUN / "assets", WORK / "classes"):
        directory.mkdir(parents=True, exist_ok=True)
    java = options.java.resolve(strict=True)
    cp_paths = [(REPO / "instance" / entry.strip()).resolve(strict=True)
                for entry in (REPO / "instance/classpath.txt").read_text(encoding="utf-8-sig").splitlines()
                if entry.strip()]
    initial_metadata = file_metadata(cp_paths)
    foundation = next(path for path in cp_paths if path.name == "foundation-0.22.2.jar")
    compile_result = execute(java.with_name("javac.exe"), ["-cp", str(foundation), "-d", str(WORK / "classes"),
                             *map(str, sorted((HERE / "src").rglob("*.java")))], "compile-probe")
    if compile_result["exit_code"]:
        raise RuntimeError(compile_result["stderr"])
    probe_jar = WORK / "foundation-aot-probe.jar"
    jar_result = execute(java.with_name("jar.exe"), ["--create", "--file", str(probe_jar),
                         "-C", str(WORK / "classes"), "."], "jar-probe")
    if jar_result["exit_code"]:
        raise RuntimeError(jar_result["stderr"])
    # Console only: Foundation normally inherits the game's rolling-file Log4j configuration.
    log_config = WORK / "log4j2-probe.xml"
    log_config.write_text('<Configuration status="ERROR"><Appenders><Console name="Console" target="SYSTEM_OUT">'
                          '<PatternLayout pattern="%level %logger: %msg%n"/></Console></Appenders>'
                          '<Loggers><Root level="warn"><AppenderRef ref="Console"/></Root></Loggers>'
                          '</Configuration>', encoding="utf-8")
    flags = ["-Xms1536M", "-Xmx5G", "-XX:MaxDirectMemorySize=1024M", "-XX:+UnlockExperimentalVMOptions",
             "-XX:ReservedCodeCacheSize=160M", "-XX:CICompilerCount=4", "-XX:ParallelGCThreads=6",
             "-XX:ConcGCThreads=2", "-XX:G1ConcRefinementThreads=4", "-XX:+UseG1GC", "-XX:+UseCompressedOops",
             "-XX:+ParallelRefProcEnabled", "-XX:+ExplicitGCInvokesConcurrent", "-XX:MinHeapFreeRatio=5",
             "-XX:MaxHeapFreeRatio=20", "-XX:G1PeriodicGCInterval=60000", "-XX:MaxGCPauseMillis=45",
             "-XX:G1HeapRegionSize=8M", "-XX:G1MaxNewSizePercent=40", "-XX:G1ReservePercent=15",
             "-XX:InitiatingHeapOccupancyPercent=45", "-XX:MinMetaspaceFreeRatio=15", "-XX:MaxMetaspaceFreeRatio=30",
             "-XX:+UseCompactObjectHeaders", "-XX:+UseStringDeduplication", "--enable-native-access=ALL-UNNAMED",
             "-Djava.io.tmpdir=" + relative(RUN / "tmp"), "-Djava.library.path=" + relative(REPO / "instance/natives"),
             "-Dcleanroom.cache.root.global=" + relative(RUN / "cache"), "-Dcleanroom.cache.offline=true",
             "-Dsun.net.client.defaultConnectTimeout=2000", "-Dsun.net.client.defaultReadTimeout=2000",
             "-Dforge.logging.debugFile.level=info", "-Dforge.logging.console.level=warn",
             "-Dlog4j2.configurationFile=" + relative(log_config), "-Djava.awt.headless=true",
             "-Dgc112.aot.probe.root=" + relative(RUN)]
    target = ["-cp", os.pathsep.join(map(relative, [*cp_paths, probe_jar])),
              "top.outlands.foundation.boot.Foundation", "--gameDir", relative(RUN), "--assetsDir", relative(RUN / "assets"),
              "--version", "Cleanroom-AOT-bootstrap-probe", "--tweakClass", "top.outlands.foundation.aotprobe.ProbeTweaker"]
    version = execute(java, ["-version"], "java-version")
    cache = WORK / "foundation-probe.aot"
    for stale in (cache, Path(str(cache) + ".aotconf")):
        stale.unlink(missing_ok=True)
    runs = []
    baseline = run_java(java, [*flags, "-XX:AOTMode=off", "-Xlog:aot=info,cds=info", *target], "baseline-smoke")
    runs.append(baseline)
    if baseline["exit_code"] or not baseline["probe"]:
        (RESULTS / "probe-results.json").write_text(json.dumps({"version": version, "runs": runs}, indent=2), encoding="utf-8")
        raise RuntimeError("Foundation probe failed; inspect java/.work/baseline-smoke logs")
    record = run_java(java, [*flags, "-XX:AOTCacheOutput=" + relative(cache), "-Xlog:aot=info,cds=info", *target], "record")
    runs.append(record)
    if record["exit_code"] == 0 and cache.exists() and cache.stat().st_size > 0:
        runs.append(run_java(java, [*flags, "-XX:AOTMode=on", "-XX:AOTCache=" + relative(cache),
                                   "-Xlog:aot=info,cds=info", *target], "load-strict"))
        if runs[-1]["exit_code"] == 0 and runs[-1]["probe"]:
            for index in range(options.pairs):
                # Alternate order to reduce a consistent OS-cache/order advantage.
                for mode in (["baseline", "aot"] if index % 2 == 0 else ["aot", "baseline"]):
                    mode_args = ["-XX:AOTMode=off"] if mode == "baseline" else ["-XX:AOTMode=on", "-XX:AOTCache=" + relative(cache)]
                    runs.append(run_java(java, [*flags, *mode_args, *target], f"timing-{index + 1}-{mode}"))
            for label, override, mode in [
                ("coh-mismatch-strict", ["-XX:-UseCompactObjectHeaders"], "on"),
                ("coh-mismatch-auto", ["-XX:-UseCompactObjectHeaders"], "auto"),
                ("heap-smaller-strict", ["-Xms256M", "-Xmx1G"], "on"),
                ("dedup-off-strict", ["-XX:-UseStringDeduplication"], "on"),
                ("gc-mismatch-strict", ["-XX:-UseG1GC", "-XX:+UseSerialGC"], "on"),
            ]:
                runs.append(run_java(java, [*flags, *override, "-XX:AOTMode=" + mode, "-XX:AOTCache=" + relative(cache),
                                           "-Xlog:aot=info,cds=info", *target], label))
            runs.append(run_java(java, [*flags, "-XX:AOTMode=auto", "-XX:AOTCache=" + relative(WORK / "missing.aot"),
                                       "-Xlog:aot=info,cds=info", *target], "missing-cache-auto"))
    interrupted = WORK / "interrupted-probe.aot"
    interrupted.unlink(missing_ok=True)
    killed = run_java(java, [*flags, "-Dgc112.aot.probe.holdMillis=5000", "-XX:AOTCacheOutput=" + relative(interrupted),
                            "-Xlog:aot=info,cds=info", *target], "record-forced-termination", kill_at_probe=True)
    killed["cache_exists_after_kill"] = interrupted.exists()
    runs.append(killed)
    summary = {}
    for mode in ("baseline", "aot"):
        samples = [run for run in runs if run["label"].startswith("timing-") and run["label"].endswith("-" + mode)
                   and run["exit_code"] == 0 and run["probe"]]
        if samples:
            summary[mode] = {"n": len(samples), "median_wall_ms": statistics.median(run["wall_ms"] for run in samples),
                             "median_uptime_ms": statistics.median(run["probe"]["uptime_ms"] for run in samples),
                             "median_peak_working_set_bytes": statistics.median(run["peak_working_set_bytes"] for run in samples),
                             "median_metaspace_used_bytes": statistics.median(run["probe"]["metaspace_used_bytes"] for run in samples),
                             "median_compressed_class_space_used_bytes": statistics.median(run["probe"]["compressed_class_space_used_bytes"] for run in samples)}
    result = {"scope": "Foundation entry point plus built-in classloader/ASM bootstrap; no FML, mods, or game",
              "java_executable": str(java), "version": version["stderr"].strip(), "version_exit_code": version["exit_code"],
              "os": os.name, "logical_cpus": os.cpu_count(), "jdk_release": java.parents[1].joinpath("release").read_text(),
              "working_directory": str(RUN), "java_flags": flags, "target_arguments": target,
              "classpath_metadata_before": initial_metadata,
              "classpath_unchanged": initial_metadata == file_metadata(cp_paths),
              "archive_bytes": cache.stat().st_size if cache.exists() else 0, "summary": summary, "runs": runs}
    (RESULTS / "probe-results.json").write_text(json.dumps(result, indent=2), encoding="utf-8")
    (RESULTS / "record-load.log").write_text("\n".join("=== " + run["label"] + " (exit " + str(run["exit_code"]) + ") ===\n"
                                                + run["stdout"] + run["stderr"] for run in runs
                                                if not run["label"].startswith("timing-")), encoding="utf-8")
    print(json.dumps({"java": str(java), "archive_bytes": result["archive_bytes"], "summary": summary,
                      "classpath_unchanged": result["classpath_unchanged"],
                      "outcomes": [{"label": run["label"], "exit": run["exit_code"], "probe": bool(run["probe"])} for run in runs]}, indent=2))


if __name__ == "__main__":
    main()
