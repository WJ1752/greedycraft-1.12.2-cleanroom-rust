"""Offline acceptance regressions; all evidence is temporary and synthetic."""
import contextlib
import gzip
import io
import json
from pathlib import Path
import runpy
import struct
import tempfile
import unittest


REPO = Path(__file__).resolve().parents[2]
V = runpy.run_path(str(REPO / 'scripts/verify-v136.py'))
LIMIT = 6 * 1024 ** 3


def sample(**changes):
    row = dict(elapsed_ms=1000, phase='inworld', working_set_bytes=LIMIT,
               private_working_set_bytes=LIMIT, commit_bytes=LIMIT + 1024)
    row.update(changes)
    return row


def telemetry(**changes):
    row = dict(elapsed_ms=1000, heap_used=100, heap_committed=200, heap_max=300,
               nonheap_used=20, nonheap_committed=40, metaspace_used=10,
               direct_buffer_used=5, loaded_chunks=169, dimension=-1, render_distance=6)
    row.update(changes)
    return row


class MemoryGateTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def evaluate(self, rows=None, smoke=False, jvm=None, errors=None, distance=6, summaries=None, **extra):
        if rows is not None:
            data = dict(samples=rows, errors=errors or [], render_distance_chunks=distance, **extra)
            (self.root / 'memory-samples.json').write_text(json.dumps(data), encoding='utf-8')
        report = dict(checks=[], metrics={})
        V['memory_gate'](report, self.root, summaries or {}, smoke,
                         jvm if jvm is not None else [telemetry(), telemetry(elapsed_ms=3000)], 6144)
        return {check['name']: check for check in report['checks']}

    def test_exact_six_gib_inclusive_and_commit_is_not_private_ws(self):
        self.assertTrue(self.evaluate([sample()])['inworld_memory_6gib_budget']['passed'])

    def test_either_working_set_over_limit_fails(self):
        for changes in (dict(working_set_bytes=LIMIT + 1),
                        dict(working_set_bytes=LIMIT + 1, private_working_set_bytes=LIMIT + 1)):
            with self.subTest(changes=changes):
                self.assertFalse(self.evaluate([sample(**changes)])['inworld_memory_6gib_budget']['passed'])

    def test_summary_private_ws_over_limit_fails_independently(self):
        metrics = dict(peak_working_set_bytes=LIMIT, peak_private_working_set_bytes=LIMIT + 1,
                       render_distance_chunks=6)
        self.assertFalse(self.evaluate(summaries={'timing.json': metrics})['inworld_memory_6gib_budget']['passed'])

    def test_lifetime_ws_peak_cannot_be_hidden_by_low_current_ws(self):
        checks = self.evaluate([sample(working_set_bytes=100, private_working_set_bytes=50,
                                      lifetime_peak_working_set_bytes=LIMIT + 1)])
        self.assertFalse(checks['inworld_memory_6gib_budget']['passed'])

    def test_invalid_sample_values_fail_closed(self):
        for key, value in [('working_set_bytes', 0), ('private_working_set_bytes', 0),
                           ('working_set_bytes', True), ('private_working_set_bytes', -1),
                           ('commit_bytes', '100'), ('elapsed_ms', None),
                           ('working_set_bytes', float('nan')), ('commit_bytes', float('inf')),
                           ('lifetime_peak_commit_bytes', -1), ('private_working_set_bytes', LIMIT + 1)]:
            with self.subTest(key=key, value=value):
                self.assertFalse(self.evaluate([sample(**{key: value})])['inworld_memory_6gib_budget']['passed'])

    def test_empty_and_malformed_samples_fail(self):
        for rows in ([], [None], [1], [{}], ['not a sample']):
            with self.subTest(rows=rows):
                self.assertFalse(self.evaluate(rows)['inworld_memory_6gib_budget']['passed'])

    def test_sampling_errors_reject_otherwise_valid_samples(self):
        checks = self.evaluate([sample()], errors=[dict(error='access denied')])
        self.assertFalse(checks['inworld_memory_6gib_budget']['passed'])

    def test_distance_must_be_integer_six(self):
        for value in (5, 7, '6', 6.0, True, None):
            with self.subTest(value=value):
                self.assertFalse(self.evaluate([sample()], distance=value)['inworld_memory_6gib_budget']['passed'])

    def test_conflicting_runtime_distance_fails(self):
        checks = self.evaluate([sample()], jvm=[telemetry(render_distance=8)])
        self.assertFalse(checks['inworld_memory_6gib_budget']['passed'])

    def test_conflicting_before_after_settings_fail(self):
        checks = self.evaluate([sample()], render_distance_settings=[dict(value=6), dict(value=8)])
        self.assertFalse(checks['inworld_memory_6gib_budget']['passed'])

    def test_malformed_settings_are_reported_without_crashing(self):
        for value in ('six', {}, [None], [6]):
            with self.subTest(value=value):
                checks = self.evaluate([sample()], render_distance_settings=value)
                self.assertFalse(checks['inworld_memory_6gib_budget']['passed'])

    def test_real_inworld_times_required_for_smoke(self):
        for rows in ([sample()], [sample(), sample()],
                     [sample(phase='startup'), sample(elapsed_ms=2000, phase='startup')]):
            with self.subTest(rows=rows):
                self.assertFalse(self.evaluate(rows, smoke=True)['inworld_memory_6gib_budget']['passed'])
        checks = self.evaluate([sample(), sample(elapsed_ms=2000)], smoke=True)
        self.assertTrue(all(check['passed'] for check in checks.values()))

    def test_jvm_telemetry_needs_distinct_times_and_valid_counters(self):
        for jvm in ([], [telemetry()], [telemetry(), telemetry()],
                    [telemetry(), telemetry(elapsed_ms=3000, loaded_chunks=-1)],
                    [telemetry(), telemetry(elapsed_ms=3000, heap_used=True)],
                    [telemetry(), telemetry(elapsed_ms=None)]):
            with self.subTest(jvm=jvm):
                checks = self.evaluate([sample(), sample(elapsed_ms=2000)], smoke=True, jvm=jvm)
                self.assertFalse(checks['inworld_jvm_memory_telemetry']['passed'])

    def test_missing_smoke_evidence_fails(self):
        checks = self.evaluate(smoke=True)
        self.assertFalse(checks['inworld_memory_6gib_budget']['passed'])

    def test_menu_without_memory_makes_no_inworld_claim(self):
        self.assertEqual(self.evaluate(jvm=[]), {})

    def test_nested_summary_metrics(self):
        metrics = dict(peak_working_set_bytes=LIMIT, peak_private_working_set_bytes=LIMIT,
                       render_distance_chunks=6)
        self.assertTrue(self.evaluate(summaries={'qa-run.json': {'memory': metrics}})
                        ['inworld_memory_6gib_budget']['passed'])


class AcceptanceTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def put(self, name, text):
        path = self.root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding='utf-8')
        return path

    def parse(self, *args):
        with contextlib.redirect_stderr(io.StringIO()):
            return V['parse_args'](list(args))

    def test_cli_defaults_explicit_90000_and_warm_rerun(self):
        defaults = self.parse('--run-menu-qa')
        self.assertEqual((defaults.max_menu_ms, defaults.max_memory_mib, defaults.warm_rerun), (90000, 6144, False))
        args = self.parse('--run-smoke-qa', '--max-menu-ms', '90000', '--warm-rerun',
                          '--extra-jvm-arg=-XX:+UseG1GC')
        self.assertTrue(args.warm_rerun)
        self.assertEqual(args.extra_jvm_arg, ['-XX:+UseG1GC'])
        self.assertEqual(args.max_menu_ms, 90000)

    def test_cli_rejects_invalid_limits_and_mode_combinations(self):
        for args in ([], ['--check-static', '--run-menu-qa'], ['--check-static', '--warm-rerun'],
                     ['--check-static', '--extra-jvm-arg=-Xmx4G'],
                     ['--run-menu-qa', '--max-menu-ms', '0'], ['--run-menu-qa', '--max-memory-mib', '-1'],
                     ['--run-menu-qa', '--timeout', '0']):
            with self.subTest(args=args), self.assertRaises(SystemExit):
                self.parse(*args)

    def test_cli_protects_readonly_evidence_outputs(self):
        with self.assertRaises(SystemExit):
            self.parse('--verify-logs', str(self.root), '--json-output', str(self.root / 'report.json'))

    def test_menu_time_inclusive_gate(self):
        self.put('latest.log', '[12:00:00] [Client thread/INFO] [test]: Ready\n')
        for value, passed in ((90000, True), (90001, False), (None, False), (-1, False), (True, False)):
            with self.subTest(value=value):
                self.put('timing.json', json.dumps(dict(launcher_to_menu_ms=value, launcher_exit=0)))
                report = V['verify_logs'](self.root, max_menu_ms=90000)
                check = next(c for c in report['checks'] if c['name'] == 'launcher_to_menu_ms')
                self.assertEqual(check['passed'], passed)

    def test_render_settings_agreement_and_duplicates(self):
        self.put('options.txt', 'renderDistance:6\n')
        self.assertEqual(V['render_settings'](self.root)['render_distance_chunks'], 6)
        self.put('optionsof.txt', 'ofRenderDistanceChunks:6\n')
        self.assertEqual(V['render_settings'](self.root)['render_distance_chunks'], 6)
        for text in ('ofRenderDistanceChunks:8\n', 'ofRenderDistanceChunks:six\n',
                     'ofRenderDistanceChunks:6\nofRenderDistanceChunks:8\n'):
            self.put('optionsof.txt', text)
            self.assertIsNone(V['render_settings'](self.root)['render_distance_chunks'])

    def test_optifine_distance_alone_is_insufficient(self):
        self.put('optionsof.txt', 'ofRenderDistanceChunks:6\n')
        self.assertIsNone(V['render_settings'](self.root)['render_distance_chunks'])

    def test_json_rejects_nonfinite_constants(self):
        for token in ('NaN', 'Infinity', '-Infinity'):
            with self.subTest(token=token), self.assertRaises(ValueError):
                V['parse_json']('{"x":' + token + '}')

    def test_stack_trace_and_mirrored_errors(self):
        text = ('[12:00:00] [Client thread/ERROR] [mod.Test]: broken\n'
                'java.lang.IllegalStateException: boom\n\tat mod.Test.run(Test.java:3)\n')
        events, raw = V['collect_events']({'latest.log': text, 'client.log': text})
        self.assertEqual(len(events), 1)
        self.assertEqual(events[0]['count'], 1)
        self.assertEqual(len(events[0]['locations']), 2)
        self.assertEqual(raw, {'latest.log': 1, 'client.log': 1})
        self.assertIn('\tat mod.Test.run(Test.java:3)', events[0]['record'])

    def test_caught_trace_is_not_runtime_failure(self):
        text = '[12:00:00] [Client thread/TRACE] [mod.Test]: caught\njava.lang.Exception: handled\n\tat mod.Test.run(Test.java:3)\n'
        self.assertEqual(V['scan_events'](text, 'latest.log'), [])

    def test_forge_signature_notice_classification(self):
        text = '[12:00:00] [Client thread/ERROR] [FML]: The mod test is expecting signature abc for source test.jar, however there is no signature matching that description\n'
        self.assertEqual(V['scan_events'](text, 'latest.log')[0]['category'], 'forge_signature_notice')

    def test_chisel_cache_counts_unique_ctm_and_rejects_truncation(self):
        path = self.root / 'cache.dat'
        names = [b'chisel:stone-ctm', b'chisel:stone-ctm', b'minecraft:stone', b'chisel:dirt']
        payload = struct.pack('>4s5I', b'SCS1', 1, 0, 0, len(names), 0)
        payload += b''.join(struct.pack('>H', len(name)) + name + bytes(13) for name in names)
        with gzip.open(path, 'wb') as stream:
            stream.write(payload)
        self.assertEqual(V['chisel_sprites'](path), 1)
        with gzip.open(path, 'wb') as stream:
            stream.write(payload[:-1])
        with self.assertRaises(ValueError):
            V['chisel_sprites'](path)

    def test_cold_archive_preserves_options_caches_and_isolates_evidence(self):
        game = self.root / 'instance/game'
        self.put('client.log', 'cold')
        self.put('instance/game/logs/latest.log', 'cold game')
        self.put('instance/game/options.txt', 'renderDistance:6\n')
        self.put('instance/game/config/stellarcore_stitcher_cache_vanilla.dat', 'cache')
        archive = V['archive_cold_evidence'](self.root, game)
        self.assertEqual((archive / 'client.log').read_text(), 'cold')
        self.assertFalse((self.root / 'client.log').exists())
        self.assertEqual((archive / 'instance/game/logs/latest.log').read_text(), 'cold game')
        self.assertTrue((game / 'options.txt').exists())
        self.assertTrue((game / 'config/stellarcore_stitcher_cache_vanilla.dat').exists())

    def test_execution_errors_produce_json_and_nonzero_exit(self):
        with contextlib.redirect_stderr(io.StringIO()), contextlib.redirect_stdout(io.StringIO()) as out:
            code = V['main'](['--verify-logs', str(self.root / 'missing')])
        self.assertEqual(code, 1)
        self.assertEqual(json.loads(out.getvalue())['mode'], 'execution-error')

    def test_complete_smoke_evidence_cli_integration(self):
        self.put('latest.log', '[12:00:00] [Client thread/INFO] [JEI]: Added 1083 alloy smelter recipes to JEI\n'
                 '[12:00:01] [Client thread/INFO] [StellarCore]: Stitched 500 texture sprites (cached +0), cache state: AVAILABLE, took 12ms\n')
        self.put('cleanmix.log', 'No critical mixin failures\n')
        self.put('crafttweaker.log', '[INFO] Scripts compiled\n')
        self.put('timing.json', json.dumps(dict(launcher_to_menu_ms=90000, launcher_exit=0, chisel_ctm_sprites=420)))
        self.put('options.txt', 'renderDistance:6\n')
        self.put('optionsof.txt', 'ofRenderDistanceChunks:6\n')
        self.put('memory-samples.json', json.dumps(dict(render_distance_chunks=6,
                 samples=[sample(), sample(elapsed_ms=2000)], errors=[])))
        lines = ['menu_to_player_ms=100 framebuffer=1920x1080', 'MACHINE technical/probe PASS real_fixture',
                 'SUITES_FINISHED', 'END']
        lines += ['MEMORY ' + ' '.join(f'{key}={value}' for key, value in telemetry(elapsed_ms=elapsed).items())
                  for elapsed in (1000, 2000)]
        self.put('mixed-factory-results.txt', '\n'.join(lines) + '\n')
        with contextlib.redirect_stderr(io.StringIO()), contextlib.redirect_stdout(io.StringIO()) as out:
            code = V['main'](['--verify-logs', str(self.root), '--require-smoke', '--max-menu-ms', '90000'])
        result = json.loads(out.getvalue())
        self.assertEqual(code, 0, result['failed_checks'])
        self.assertTrue(result['passed'])
        self.assertEqual(len(result['metrics']['jvm_memory']), 2)


if __name__ == '__main__':
    unittest.main()
