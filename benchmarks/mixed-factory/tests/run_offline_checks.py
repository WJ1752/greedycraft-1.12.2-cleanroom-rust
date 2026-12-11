"""Check an already built probe with JDK 25; never copy or launch the game."""
import argparse
import os
from pathlib import Path
import runpy
import subprocess
import tempfile
import unittest


HERE = Path(__file__).resolve().parent
B = runpy.run_path(str(HERE.parent / 'run.py'))


class ReportValidation(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.report = Path(self.temp.name) / 'mixed-factory-results.txt'
        self.lines = ['menu_to_player_ms=1 framebuffer=1920x1080', 'PASS', 'END']
        for phase, count in B['PHASE_TICKS'].items():
            self.lines.extend([f'TICK {phase} n={count} mean=1', f'FRAME {phase} n=1 mean=1'])

    def validate(self, lines):
        self.report.write_text('\n'.join(lines) + '\n', encoding='utf-8')
        B['validate'](self.report)

    def test_complete_existing_mixed_factory_contract(self):
        self.validate(self.lines)

    def test_missing_or_failed_evidence_is_rejected(self):
        for index in range(len(self.lines)):
            with self.subTest(missing=self.lines[index]), self.assertRaises(ValueError):
                self.validate(self.lines[:index] + self.lines[index + 1:])
        with self.assertRaises(ValueError):
            self.validate(self.lines + ['FAIL deliberate offline failure'])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--build', type=Path, required=True)
    parser.add_argument('--jdk', type=Path, required=True)
    args = parser.parse_args()
    repo = HERE.parents[2]
    build = args.build.resolve(strict=True)
    jdk = B['full_jdk'](args.jdk, repo)
    _, _, _, mods, libs = B['inputs'](repo)
    # The compile reference supplies the same SRG names as the actual build.
    classpath = os.pathsep.join(path.as_posix() for path in
                               [build / 'classes', build / 'compile-client-srg.jar', *mods, *libs])
    with tempfile.TemporaryDirectory(prefix='w4-offline-', dir=build.parent) as work:
        root = Path(work)
        def invoke(executable, flags, **kwargs):
            argfile = root / (executable.stem + '.args')
            argfile.write_text('\n'.join('"' + str(flag).replace('"', '\\"') + '"' for flag in flags),
                               encoding='utf-8')
            subprocess.run([executable, '@' + str(argfile)], check=True, **kwargs)

        invoke(jdk / 'javac.exe', ['--release', '8', '-Xlint:-options', '-proc:none', '-encoding', 'UTF-8',
                                 '-cp', classpath, '-d', root.as_posix(),
                                 (HERE / 'OfflineMemoryChecks.java').as_posix()])
        env = {key: value for key, value in os.environ.items()
               if not key.startswith(('GC112_FACTORY_', 'GC112_MACHINE_', 'GC112_QA_'))}
        runtime_libs = [(repo / 'instance' / line.strip().replace('\\', '/')).resolve()
                        for line in (repo / 'instance/classpath.txt').read_text(encoding='utf-8-sig').splitlines()
                        if line.strip()]
        runtime_cp = os.pathsep.join(str(path) for path in
                                    [root, build / 'classes', build / 'compile-client-srg.jar',
                                     repo / 'instance/game/mods/*', *runtime_libs])
        subprocess.run([jdk / 'java.exe', '-Xverify:all', '-cp', runtime_cp,
                        'qa.flow.OfflineMemoryChecks'], cwd=root, env=env, check=True)
    result = unittest.TextTestRunner(verbosity=2).run(unittest.defaultTestLoader.loadTestsFromTestCase(ReportValidation))
    return 0 if result.wasSuccessful() else 1


if __name__ == '__main__':
    raise SystemExit(main())
