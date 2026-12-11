#!/usr/bin/env python3
"""Compile and run the standalone W1-1 FML differential verifier (never launches MC).

Example:
    python patches/fml-transformer-fastpath/verify.py --jdk JDK_HOME \
        --jar PATCHED.jar --baseline ORIGINAL.jar --report report.json

All generated files, including compiler/JVM argument files, stay in .work/.
The two input JARs, classpath, and production mods are opened read-only.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import time
import zipfile


HERE = Path(__file__).resolve().parent


def java_arg(value: object) -> str:
    # Java argfiles use their own quoting rules, not shell quoting.
    return '"' + str(value).replace('\\', '/').replace('"', '\"') + '"'


def digest(path: Path) -> str:
    result = hashlib.sha256()
    with path.open('rb') as stream:
        for chunk in iter(lambda: stream.read(1024 * 1024), b''):
            result.update(chunk)
    return result.hexdigest()


def run_logged(command: list[str], log: Path, cwd: Path, timeout: int) -> None:
    # Inherit the console so long scans report progress immediately. Capture the
    # exact same output without shell redirection (also works with Chinese paths).
    with log.open('w', encoding='utf-8') as stream:
        process = subprocess.Popen(
            command, cwd=cwd, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
            text=True, encoding='utf-8', errors='replace',
        )
        import threading

        expired = threading.Event()

        def terminate() -> None:
            expired.set()
            process.kill()

        timer = threading.Timer(timeout, terminate)
        timer.daemon = True
        timer.start()
        try:
            assert process.stdout is not None
            for line in process.stdout:
                stream.write(line)
                stream.flush()
                print(line, end='', flush=True)
            status = process.wait()
        except BaseException:
            process.kill()
            process.wait()
            raise
        finally:
            timer.cancel()
        if expired.is_set():
            raise RuntimeError(f'Verifier exceeded {timeout}s; see {log}')
        if status:
            raise RuntimeError(f'Command exited {status}; see {log}')


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--jdk', type=Path, required=True, help='JDK 25 home containing bin/java and bin/javac')
    parser.add_argument('--jar', type=Path, required=True, help='Patched Cleanroom JAR (read-only)')
    parser.add_argument('--baseline', type=Path, required=True, help='Unpatched Cleanroom JAR (read-only)')
    parser.add_argument('--repo', type=Path, default=HERE.parents[1])
    parser.add_argument('--report', type=Path, help='Optional JSON destination; default .work/verification-report.json')
    parser.add_argument('--min-classes', type=int, default=15000)
    parser.add_argument('--benchmark-classes', type=int, default=4096)
    parser.add_argument('--benchmark-rounds', type=int, default=3)
    parser.add_argument('--heap', default='4g', help='Verifier JVM maximum heap')
    parser.add_argument('--timeout', type=int, default=1800, help='JVM timeout in seconds')
    parser.add_argument('--compile-only', action='store_true', help='Compile verifier without opening a JVM test session')
    parser.add_argument('--resume-after-deobf', action='store_true',
                        help='Reuse completed deobf/all-mod proof for identical input SHA-256s; run supplemental stages only')
    args = parser.parse_args()
    if args.min_classes < 15000:
        parser.error('--min-classes must be at least 15000')
    if args.benchmark_classes < 256 or args.benchmark_rounds < 2:
        parser.error('Use at least 256 benchmark classes and two alternating timing rounds')
    args.repo = args.repo.resolve()
    args.jar = args.jar.resolve()
    args.baseline = args.baseline.resolve()
    args.jdk = args.jdk.resolve()
    suffix = '.exe' if os.name == 'nt' else ''
    java = args.jdk / 'bin' / ('java' + suffix)
    javac = args.jdk / 'bin' / ('javac' + suffix)
    for path in (java, javac, args.jar, args.baseline, args.repo / 'instance/classpath.txt'):
        if not path.is_file():
            parser.error(f'Missing required file: {path}')
    if not args.compile_only and args.jar == args.baseline:
        parser.error('--jar and --baseline must be different files')
    version = subprocess.check_output([str(java), '-version'], stderr=subprocess.STDOUT, text=True, encoding='utf-8')
    if 'version "25' not in version and 'openjdk 25' not in version:
        parser.error('This corpus contains major-69 classes; run with the specified JDK 25')

    work = HERE / '.work'
    work.mkdir(exist_ok=True)
    classes = work / 'verify-classes'
    classes.mkdir(exist_ok=True)
    instance = args.repo / 'instance'
    dependencies = []
    for line in (instance / 'classpath.txt').read_text(encoding='utf-8-sig').splitlines():
        if line.strip():
            path = Path(line.strip().replace('\\', '/'))
            path = path if path.is_absolute() else instance / path
            path = path.resolve()
            if not path.is_file():
                parser.error(f'Missing classpath entry: {path}')
            dependencies.append(path)
    asm = [path for path in dependencies if '/org/ow2/asm/' in path.as_posix() and 'asm-deprecated' not in path.name]
    if not any(path.name.startswith('asm-util-') for path in asm):
        parser.error('ASM core/tree/util must be present in instance/classpath.txt')
    # Only ASM is visible to the verifier parent loader. All FML, Foundation,
    # Guava, remapper and event caches live in independent child worlds.
    runtime_classpath = os.pathsep.join(map(str, [classes] + asm))
    javac_args = ['-encoding', 'UTF-8', '--release', '8', '-Xlint:-options', '-cp', os.pathsep.join(map(str, asm)),
                  '-d', str(classes), str(HERE / 'VerifyFastTransformers.java')]
    compile_file = work / 'verify-javac.args'
    compile_file.write_text('\n'.join(map(java_arg, javac_args)) + '\n', encoding='utf-8')
    run_logged([str(javac), '-J-Duser.language=en', '-J-Dstdout.encoding=UTF-8', '-J-Dstderr.encoding=UTF-8',
                '@' + str(compile_file)], work / 'verify-compile.log', args.repo, 120)
    if args.compile_only:
        print(f'Compiled Java 8 verifier: {classes}', flush=True)
        return 0

    names = ['DeobfuscationTransformer', 'EventSubscriptionTransformer', 'SideTransformer']
    versions = {}
    for label, path in [('baseline', args.baseline), ('patched', args.jar)]:
        with zipfile.ZipFile(path) as archive:
            versions[label] = {}
            for name in names:
                data = archive.read(f'net/minecraftforge/fml/common/asm/transformers/{name}.class')
                versions[label][name] = int.from_bytes(data[6:8], 'big')
            if label == 'patched':
                archive.getinfo('net/minecraftforge/fml/common/asm/transformers/FastTransformerGuards.class')
    if versions['baseline'] != versions['patched']:
        raise RuntimeError(f'Transformer classfile versions changed: {versions}')
    hashes = {'baseline': digest(args.baseline), 'patched': digest(args.jar)}
    classpath_file = work / 'verify-classpath.txt'
    classpath_file.write_text('\n'.join(map(str, dependencies)) + '\n', encoding='utf-8')
    report = (args.report or work / 'verification-report.json').resolve()
    report.parent.mkdir(parents=True, exist_ok=True)
    # A failed run must not leave a previous successful report looking current.
    raw_report = work / 'verification-java.json'
    prior = {}
    if args.resume_after_deobf:
        if not raw_report.is_file():
            parser.error('No completed deobf checkpoint exists')
        prior = json.loads(raw_report.read_text(encoding='utf-8'))
        if prior.get('input_sha256') != hashes:
            parser.error('Checkpoint input SHA-256s do not match both current JARs')
        if (prior.get('deobfuscation', {}).get('real_class_entries', 0) < args.min_classes
                or prior.get('all_mod_skip_rate', {}).get('mod_jars') != 514):
            parser.error('Checkpoint does not contain complete deobf and all-514-mod results')
        (work / 'verification-deobf-checkpoint.json').write_text(
            json.dumps(prior, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    if raw_report.exists():
        raw_report.unlink()
    log_config = work / 'verify-log4j2.xml'
    log_config.write_text(
        '<Configuration status="WARN"><Appenders><Console name="console" target="SYSTEM_ERR">'
        '<PatternLayout pattern="%level %logger: %msg%n"/></Console></Appenders>'
        '<Loggers><Root level="warn"><AppenderRef ref="console"/></Root></Loggers></Configuration>\n',
        encoding='utf-8',
    )
    sandbox = work / 'verify-sandbox'
    sandbox.mkdir(exist_ok=True)
    java_args = ['-Xverify:all', '-Xmx' + args.heap, '-Dfile.encoding=UTF-8', '-Dstdout.encoding=UTF-8',
                 '-Dstderr.encoding=UTF-8', '-Dlog4j.configurationFile=' + log_config.as_uri(),
                 '-cp', runtime_classpath, 'VerifyFastTransformers', '--repo', str(args.repo),
                 '--jar', str(args.jar), '--baseline', str(args.baseline),
                 '--classpath-file', str(classpath_file), '--report', str(raw_report),
                 '--min-classes', str(args.min_classes), '--benchmark-classes', str(args.benchmark_classes),
                 '--benchmark-rounds', str(args.benchmark_rounds)]
    if args.resume_after_deobf:
        java_args += ['--supplemental', 'true']
    # Windows java.exe reads @argfiles in the native code page before JVM
    # properties take effect. CreateProcessW arguments preserve Chinese paths.
    # The runtime classpath contains only five ASM JARs, so it fits comfortably.
    run_file = work / 'verify-java-command.json'
    run_file.write_text(json.dumps([str(java)] + java_args, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
    started = time.perf_counter()
    print('Running isolated bytecode tests only; production mods and both JAR inputs are read-only.', flush=True)
    try:
        run_logged([str(java)] + java_args, work / 'verify.log', sandbox, args.timeout)
    except RuntimeError:
        if raw_report.is_file():
            partial = {**prior, **json.loads(raw_report.read_text(encoding='utf-8'))}
            if digest(args.baseline) == hashes['baseline'] and digest(args.jar) == hashes['patched']:
                partial['input_sha256'] = hashes
                raw_report.write_text(json.dumps(partial, ensure_ascii=False, indent=2) + '\n', encoding='utf-8')
        raise
    result = {**prior, **json.loads(raw_report.read_text(encoding='utf-8'))}
    result.pop('error', None)
    if args.resume_after_deobf:
        result['resumed_completed_phases'] = ['all_mod_skip_rate', 'deobfuscation', 'adversarial']
    for label, path in [('baseline', args.baseline), ('patched', args.jar)]:
        if digest(path) != hashes[label]:
            raise RuntimeError(f'{label} JAR changed during verification; rerun against stable artifacts')
    result.update({'jdk': version.strip(), 'input_sha256': hashes, 'classfile_major_versions': versions,
                   'runner_wall_seconds': round(time.perf_counter() - started, 3),
                   'baseline_jar': str(args.baseline), 'patched_jar': str(args.jar)})
    report.write_text(json.dumps(result, indent=2, ensure_ascii=False) + '\n', encoding='utf-8')
    if not result.get('passed'):
        raise RuntimeError(f'Differential verification failed; see {report}')
    print(f'JSON report: {report}', flush=True)
    deobf = result['deobfuscation']
    allmods = result['all_mod_skip_rate']
    timing = result['deobfuscation_benchmark']
    print(f"PASS: {deobf['real_class_entries']} differential inputs, "
          f"{allmods['skipped']}/{allmods['physical_class_entries']} all-mod skips "
          f"({allmods['skip_percent']:.6f}%), {timing['speedup']:.3f}x warmed speedup; 0 mismatches", flush=True)
    return 0


if __name__ == '__main__':
    try:
        raise SystemExit(main())
    except (OSError, RuntimeError, subprocess.SubprocessError, zipfile.BadZipFile, KeyError) as exc:
        print(f'ERROR: {exc}', file=sys.stderr)
        raise SystemExit(1)
