"""One offline verification pass; fixtures and temporary outputs stay in this directory."""

import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import shutil
import subprocess
from zipfile import ZipFile

PATCH = Path(__file__).resolve().parent
REPO = PATCH.parents[1]
WORK = PATCH / '.work'
LOADER = 'github/kasuminova/stellarcore/mixin/StellarCoreEarlyMixinLoader.class'


def verify(original, candidate, jdk):
    fixture = WORK / 'fixtures'
    classes = WORK / 'test-classes'
    fixture.mkdir(exist_ok=True)
    classes.mkdir(exist_ok=True)
    sources = {
        'net/minecraftforge/fml/relauncher/IFMLLoadingPlugin.java':
            'package net.minecraftforge.fml.relauncher; public interface IFMLLoadingPlugin {}',
        'com/cleanroommc/boot/Main.java':
            'package com.cleanroommc.boot; public final class Main {}',
        'github/kasuminova/stellarcore/common/util/StellarEnvironment.java':
            'package github.kasuminova.stellarcore.common.util; '
            'public final class StellarEnvironment { public static void init() {} }',
        'github/kasuminova/stellarcore/common/config/StellarCoreConfig.java':
            'package github.kasuminova.stellarcore.common.config; '
            'import github.kasuminova.stellarcore.common.config.category.Performance; '
            'public final class StellarCoreConfig { public static final Performance PERFORMANCE = new Performance(); }',
        'org/apache/logging/log4j/Logger.java':
            'package org.apache.logging.log4j; public interface Logger { '
            'void info(String text, Object value); void warn(String text, Object value); }',
        'github/kasuminova/stellarcore/common/util/StellarLog.java':
            'package github.kasuminova.stellarcore.common.util; '
            'import org.apache.logging.log4j.Logger; public final class StellarLog { '
            'public static final Logger LOG = new Logger() { '
            'public void info(String text, Object value) {} '
            'public void warn(String text, Object value) {} }; }',
        'org/spongepowered/asm/mixin/Mixins.java':
            'package org.spongepowered.asm.mixin; public final class Mixins { '
            'public static final java.util.List<String> CONFIGS = new java.util.ArrayList<String>(); '
            'public static void addConfiguration(String name) { CONFIGS.add(name); } }',
    }
    java_sources = []
    for name, text in sources.items():
        file = fixture / name
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(text + '\n')
        java_sources.append(file)
    output = []

    def run(arguments):
        result = subprocess.run(list(map(str, arguments)), cwd=WORK, capture_output=True, text=True,
                                encoding='utf-8', errors='replace')
        output.append(result.stdout)
        if result.stderr:
            output.append(result.stderr)
        if result.returncode:
            raise RuntimeError('Command failed:\n' + ''.join(output))

    run([jdk / 'bin/javac.exe', '--release', '8', '-Xlint:-options', '-proc:none', '-cp', candidate,
         '-d', classes, *java_sources, PATCH / 'TestCleanMixGate.java'])
    for jar, patched in ((original, 'false'), (candidate, 'true')):
        run([jdk / 'bin/java.exe', '-Xverify:all', '-cp', classes,
             'TestCleanMixGate', jar, classes, patched])

    # Cleanroom supplies the real installed ConfigAnytime before the standalone mod JAR.
    cleanroom = REPO / 'instance/libraries/com/cleanroommc/cleanroom/0.7.16-alpha/cleanroom-0.7.16-alpha-universal.jar'
    libraries = sorted((REPO / 'instance/libraries').rglob('*.jar'))
    classpath = os.pathsep.join(os.path.relpath(p, WORK) for p in [cleanroom, candidate, *libraries])
    argfile = WORK / 'compile-config.args'
    args = ['--release', '8', '-Xlint:-options', '-proc:none', '-cp', classpath,
            '-d', 'test-classes', '../ConfigProbe.java']
    argfile.write_text('\n'.join('"' + value.replace('\\', '/') + '"' for value in args) + '\n')
    run([jdk / 'bin/javac.exe', '@' + str(argfile)])
    # Keep test doubles off the real framework classpath.
    probe_classes = WORK / 'probe-classes'
    probe_classes.mkdir(exist_ok=True)
    shutil.copy2(classes / 'ConfigProbe.class', probe_classes / 'ConfigProbe.class')
    classpath = os.pathsep.join(os.path.relpath(p, WORK) for p in [probe_classes, cleanroom, candidate, *libraries])
    for enabled in ('false', 'true'):
        game = WORK / ('config-' + enabled)
        (game / 'config').mkdir(parents=True, exist_ok=True)
        config = (REPO / 'instance/game/config/stellar_core.cfg').read_bytes()
        config = config.replace(b'B:ASMModParserImprovements=false', ('B:ASMModParserImprovements=' + enabled).encode())
        (game / 'config/stellar_core.cfg').write_bytes(config)
        argfile = WORK / ('run-config-' + enabled + '.args')
        args = ['-Xverify:all', '-cp', classpath, 'ConfigProbe', game.name, enabled]
        argfile.write_text('\n'.join('"' + value.replace('\\', '/') + '"' for value in args) + '\n')
        run([jdk / 'bin/java.exe', '@' + str(argfile)])

    baseline = json.loads((PATCH / 'baseline-sha256.json').read_text())
    with ZipFile(candidate) as result:
        assert result.testzip() is None
        entries = {n: sha256(result.read(n)).hexdigest() for n in result.namelist()}
        assert entries.keys() == baseline['entries'].keys()
        changed = [n for n in entries if entries[n] != baseline['entries'][n]]
        assert changed == [LOADER], changed
        assert result.read(LOADER)[6:8] == b'\x00\x34'
    for name, expected in baseline['protected_sources'].items():
        assert sha256((REPO / name).read_bytes()).hexdigest() == expected, name
    output.append('PASS all 1326 other JAR entries unchanged, all 7 protected sources unchanged, loader version 52\n')
    (PATCH / 'test-results.txt').write_text(''.join(output), encoding='utf-8')
    print(''.join(output))


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--original', type=Path, default=WORK / 'StellarCore.before.jar')
    parser.add_argument('--candidate', type=Path, default=WORK / 'StellarCore.candidate.jar')
    parser.add_argument('--jdk', type=Path, required=True)
    args = parser.parse_args()
    verify(args.original.resolve(), args.candidate.resolve(), args.jdk.resolve())
