"""Run a Java 25 cache creation/reuse probe without launching or writing game state."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import time
from zipfile import ZipFile, ZIP_DEFLATED

HERE = Path(__file__).resolve().parent
WORK = HERE / 'benchmarks/fixtures/aot'
SOURCE = '''import java.net.*;
import java.nio.file.*;
import java.util.*;
public class AotProbe {
    public static void main(String[] args) throws Exception {
        Map<String,Integer> map = new TreeMap<String,Integer>();
        for (int i=0; i<2000; i++) map.put("value-"+i,i);
        try(URLClassLoader loader = new URLClassLoader(new URL[]{Paths.get("probe.jar").toUri().toURL()},null)) {
            Class<?> payload = Class.forName("AotPayload",true,loader);
            Object result = payload.getMethod("value").invoke(null);
            if (!result.equals(25)) throw new AssertionError(result);
            System.out.println("PASS application_entries="+map.size()+" custom_loader_payload="+result);
        }
    }
}'''
PAYLOAD = 'public class AotPayload { public static int value(){return 25;} }'


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--jdk', type=Path, default=Path(os.environ['APPDATA']) /
                        'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon')
    args = parser.parse_args()
    WORK.mkdir(parents=True, exist_ok=True)
    jdk = args.jdk.resolve()
    (WORK / 'AotProbe.java').write_text(SOURCE, encoding='utf-8')
    (WORK / 'AotPayload.java').write_text(PAYLOAD, encoding='utf-8')
    subprocess.run([str(jdk / 'bin/javac.exe'), '--release', '8', '-encoding', 'UTF-8',
                    'AotProbe.java', 'AotPayload.java'], cwd=WORK, check=True, capture_output=True)
    with ZipFile(WORK / 'probe.jar', 'w', compression=ZIP_DEFLATED) as jar:
        for name in ['AotProbe.class', 'AotPayload.class']: jar.write(WORK / name, name)
    flags = ['-Xms64m', '-Xmx512m', '-XX:+UseG1GC', '-XX:+UseCompactObjectHeaders']
    samples = []

    def run(name, extra, cp='probe.jar'):
        command = [str(jdk / 'bin/java.exe'), *flags, *extra, '-cp', cp, 'AotProbe']
        start = time.perf_counter()
        result = subprocess.run(command, cwd=WORK, capture_output=True, text=True, encoding='utf-8', errors='replace')
        elapsed = (time.perf_counter() - start) * 1000
        (WORK / (name + '.stdout.log')).write_text(result.stdout, encoding='utf-8')
        (WORK / (name + '.stderr.log')).write_text(result.stderr, encoding='utf-8')
        row = dict(name=name, exit_code=result.returncode, wall_ms=round(elapsed, 3),
                   command=command, stdout=result.stdout.strip(), stderr=result.stderr.strip())
        samples.append(row)
        print(name, result.returncode, round(elapsed, 3), result.stdout.splitlines()[-1:] or result.stderr.splitlines()[-2:], flush=True)
        return result

    baseline = run('baseline', [])
    trained = run('train', ['-XX:AOTCacheOutput=probe.aot', '-Xlog:aot=info:file=train-aot.log'])
    loaded = run('reuse', ['-XX:AOTMode=on', '-XX:AOTCache=probe.aot', '-Xlog:aot=debug:file=reuse-aot.log',
                            '-Xlog:class+load=info:file=reuse-classes.log']) if trained.returncode == 0 else None
    if loaded is not None and loaded.returncode == 0:
        for sample in range(3):
            run('baseline-' + str(sample), [])
            run('reuse-' + str(sample), ['-XX:AOTMode=on', '-XX:AOTCache=probe.aot'])
    # Record how this JDK handles an extra application class-path entry.
    with ZipFile(WORK / 'extra.jar', 'w') as jar: jar.writestr('marker.txt', b'changed classpath')
    mismatch = run('classpath-change', ['-XX:AOTMode=on', '-XX:AOTCache=probe.aot'],
                   'extra.jar' + os.pathsep + 'probe.jar') if loaded is not None and loaded.returncode == 0 else None
    class_log = (WORK / 'reuse-classes.log').read_text(encoding='utf-8', errors='replace') if (WORK / 'reuse-classes.log').exists() else ''
    cached_classes = [line for line in class_log.splitlines() if 'AotProbe' in line or 'AotPayload' in line]
    aot_log = (WORK / 'reuse-aot.log').read_text(encoding='utf-8', errors='replace') if (WORK / 'reuse-aot.log').exists() else ''
    mapped = 'Opened AOT cache probe.aot.' in aot_log and 'Using AOT-linked classes: true' in aot_log
    passed = baseline.returncode == trained.returncode == 0 and loaded is not None and loaded.returncode == 0 and mapped
    value = dict(status='PASS' if passed else 'FAIL', jdk=str(jdk), flags=flags,
                 scope='Java 25 application JAR and custom URLClassLoader probe; no game launch or startup claim',
                 cache_created=(WORK / 'probe.aot').is_file(), cache_mapped_and_linked=mapped,
                 cache_sha256=hashlib.sha256((WORK / 'probe.aot').read_bytes()).hexdigest() if (WORK / 'probe.aot').exists() else None,
                 application_and_custom_class_sources=cached_classes,
                 changed_classpath_exit=mismatch.returncode if mismatch else None, samples=samples)
    (HERE / 'benchmarks/aot-viability.json').write_text(json.dumps(value, indent=2) + chr(10), encoding='utf-8')
    if not passed: raise SystemExit('AOT probe failed; see benchmarks/aot-viability.json')


if __name__ == '__main__': main()
