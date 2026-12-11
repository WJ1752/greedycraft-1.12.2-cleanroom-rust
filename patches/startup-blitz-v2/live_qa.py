"""One isolated menu acceptance, no writes to the source instance or other workers."""
from pathlib import Path
from zipfile import ZipFile
import ctypes
import hashlib
import json
import os
import shutil
import subprocess
import time
import build

HERE, ROOT, BUILD = build.HERE, build.ROOT, build.BUILD
QA = BUILD / 'qa'
GAME = QA / 'instance/game'


def copy_tree(source, target):
    if not source.exists(): return
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copytree(source, target, dirs_exist_ok=True)


def prepare():
    if (QA / 'live-result.json').exists():
        raise RuntimeError('Acceptance already completed; do not repeat a full launch without a new reason')
    GAME.mkdir(parents=True, exist_ok=True)
    source = ROOT / 'instance/game'
    # Copy mutable resources/configs/scripts too: no links into another worker's files.
    excluded = {'logs', 'crash-reports', 'saves', 'screenshots', 'backups', 'journeymap', 'visualvm',
                'jfr', 'schematics', 'videos', 'dumps', 'test-results'}
    for p in source.iterdir():
        if p.name in excluded: continue
        if p.is_dir(): copy_tree(p, GAME / p.name)
        elif p.suffix.lower() not in {'.jfr', '.hprof', '.log'}: shutil.copy2(p, GAME / p.name)
    for directory in ['tmp', 'cleanroom-cache']:
        copy_tree(ROOT / 'instance' / directory, QA / 'instance' / directory)
    (QA / 'instance/tmp').mkdir(exist_ok=True)
    for jarname in build.JARS.values():
        shutil.copy2(build.OUT / jarname, GAME / 'mods' / jarname)
    classes = BUILD / 'probe-classes'
    build.compile_java(classes, [HERE / 'qa/StartupProbe.java'], build.ASM)
    agent = BUILD / 'startup-probe.jar'
    with ZipFile(agent, 'w') as archive:
        archive.writestr('META-INF/MANIFEST.MF',
                         'Manifest-Version: 1.0\r\nPremain-Class: net.minecraft.launchwrapper.blitz.StartupProbe\r\n\r\n')
        for p in classes.rglob('*.class'): archive.write(p, p.relative_to(classes).as_posix())
    return agent


class MemoryCounters(ctypes.Structure):
    _fields_ = [('cb', ctypes.c_ulong), ('PageFaultCount', ctypes.c_ulong),
                ('PeakWorkingSetSize', ctypes.c_size_t), ('WorkingSetSize', ctypes.c_size_t),
                ('QuotaPeakPagedPoolUsage', ctypes.c_size_t), ('QuotaPagedPoolUsage', ctypes.c_size_t),
                ('QuotaPeakNonPagedPoolUsage', ctypes.c_size_t), ('QuotaNonPagedPoolUsage', ctypes.c_size_t),
                ('PagefileUsage', ctypes.c_size_t), ('PeakPagefileUsage', ctypes.c_size_t)]


def main():
    agent = prepare()
    paths = []
    for line in (ROOT / 'instance/classpath.txt').read_text(encoding='utf-8-sig').splitlines():
        if line.strip(): paths.append(str(ROOT / 'instance' / line.strip()))
    paths.append(str(agent))
    java = build.JDK / 'bin/java.exe'
    args = [str(java), '-Xms3G', '-Xmx5G', '-XX:+UseG1GC', '-XX:+UseCompactObjectHeaders',
            '-XX:+UseStringDeduplication', '--enable-native-access=ALL-UNNAMED', '-Xverify:all',
            '-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8', '-Dstderr.encoding=UTF-8',
            '-Djava.io.tmpdir=' + str(QA / 'instance/tmp'),
            '-Djava.library.path=' + str(ROOT / 'instance/natives'),
            '-Dorg.lwjgl.librarypath=' + str(ROOT / 'instance/natives'),
            '-Dcleanroom.cache.root.global=' + str(QA / 'instance/cleanroom-cache'),
            '-Dcleanroom.cache.offline=true', '-Dsun.net.client.defaultConnectTimeout=2000',
            '-Dsun.net.client.defaultReadTimeout=2000', '-Dforge.logging.debugFile.level=info',
            '-Dforge.logging.console.level=info', '-javaagent:' + str(agent),
            '-cp', build.cp(paths), 'top.outlands.foundation.boot.Foundation',
            '--username', 'BlitzQA', '--version', 'Cleanroom-0.7.16-alpha', '--gameDir', str(GAME),
            '--assetsDir', str(ROOT / 'instance/assets'), '--assetIndex', '1.12',
            '--uuid', '53426cd50a6b39a8adba3ad7802a14e2', '--accessToken', '0',
            '--userType', 'legacy', '--tweakClass', 'net.minecraftforge.fml.common.launcher.FMLTweaker',
            '--versionType', 'Cleanroom']
    (QA / 'command.json').write_text(json.dumps(args, indent=2), encoding='utf-8')
    start = time.perf_counter(); samples = []
    with (QA / 'console.log').open('wb') as log:
        process = subprocess.Popen(args, cwd=GAME, stdout=log, stderr=subprocess.STDOUT,
                                   creationflags=subprocess.CREATE_NO_WINDOW)
        kernel = ctypes.windll.kernel32; psapi = ctypes.windll.psapi
        kernel.OpenProcess.restype = ctypes.c_void_p
        handle = kernel.OpenProcess(0x0400 | 0x0010, False, process.pid)
        try:
            while process.poll() is None and time.perf_counter() - start < 300:
                counters = MemoryCounters(); counters.cb = ctypes.sizeof(counters)
                if psapi.GetProcessMemoryInfo(ctypes.c_void_p(handle), ctypes.byref(counters), ctypes.sizeof(counters)):
                    samples.append([round(time.perf_counter() - start, 3), counters.WorkingSetSize, counters.PeakWorkingSetSize])
                time.sleep(.5)
            if process.poll() is None: process.terminate(); process.wait(timeout=15)
        finally:
            kernel.CloseHandle(ctypes.c_void_p(handle))
    text = (QA / 'console.log').read_text(encoding='utf-8', errors='replace')
    result = {'seconds': time.perf_counter() - start, 'exit_code': process.returncode,
              'menu_reached': 'ACCEPTANCE MENU_REACHED' in text,
              'peak_working_set_mib': max((s[2] for s in samples), default=0) / 1048576,
              'candidate_sha256': {n: hashlib.sha256((GAME / 'mods' / n).read_bytes()).hexdigest()
                                   for n in build.JARS.values()},
              'instrumentation_failed': 'INSTRUMENTATION_FAILED' in text,
              'timings_include_Xverify_all_and_probe_overhead': True}
    (QA / 'memory-samples.json').write_text(json.dumps(samples), encoding='utf-8')
    (QA / 'live-result.json').write_text(json.dumps(result, indent=2), encoding='utf-8')
    (HERE / 'live-qa-results.json').write_text(json.dumps(result, indent=2), encoding='utf-8')
    (HERE / 'probe-results.txt').write_text('\n'.join(l for l in text.splitlines() if '[BLITZ-PROBE' in l) + '\n', encoding='utf-8')
    print(json.dumps(result, indent=2), flush=True)
    print('\n'.join(text.splitlines()[-15:]), flush=True)
    if not result['menu_reached'] or process.returncode != 0: raise SystemExit(1)


if __name__ == '__main__':
    main()
