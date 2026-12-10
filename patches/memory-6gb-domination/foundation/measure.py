#!/usr/bin/env python3
"""Measure the retained index graph once; this is not a Minecraft benchmark."""
import json
import os
from pathlib import Path
import struct
import subprocess
import zipfile

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
WORK = HERE / '.work'

def main():
    WORK.mkdir(exist_ok=True)
    classes = WORK / 'measure-classes'
    classes.mkdir(exist_ok=True)
    jdk = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon'
    subprocess.run([str(jdk / 'bin/javac.exe'), '--release', '8', '-g:none', '-encoding', 'UTF-8', '-d', str(classes), str(HERE / 'MeasureIndex.java')], check=True)
    data = (classes / 'MeasureIndex.class').read_bytes()
    assert struct.unpack_from('>H', data, 6)[0] == 52
    agent = WORK / 'measure-agent.jar'
    with zipfile.ZipFile(agent, 'w') as jar:
        jar.writestr('META-INF/MANIFEST.MF', 'Manifest-Version: 1.0\r\nPremain-Class: MeasureIndex\r\n\r\n')
        jar.writestr('MeasureIndex.class', data)
    cp = [classes]
    for line in (REPO / 'instance/classpath.txt').read_text(encoding='utf-8').splitlines():
        if line.strip(): cp.append(REPO / 'instance' / line.replace(chr(92), '/'))
    command = [str(jdk / 'bin/java.exe'), '-Xms128m', '-Xmx512m', '-javaagent:' + str(agent), '-Xverify:all']
    for package in ('java.lang', 'java.util', 'java.util.concurrent', 'java.net', 'java.io'):
        command.append('--add-opens=java.base/' + package + '=ALL-UNNAMED')
    command += ['-cp', os.pathsep.join(str(p.relative_to(REPO)) for p in cp), 'MeasureIndex', str(REPO)]
    result = subprocess.run(command, cwd=REPO, capture_output=True, text=True)
    (WORK / 'measurement.log').write_text(result.stdout + result.stderr, encoding='utf-8')
    if result.returncode: raise RuntimeError(result.stdout + result.stderr)
    metrics = dict(line.split('=', 1) for line in result.stdout.splitlines() if '=' in line)
    (HERE / 'memory-measurement.json').write_text(json.dumps(metrics, indent=2) + '\n', encoding='utf-8')
    print(result.stdout)

if __name__ == '__main__':
    main()
