"""Independent sampler gates, using fake counters rather than allocating 6 GiB."""
import contextlib
import io
import json
from pathlib import Path
import runpy
import sys
import tempfile
import unittest
from unittest import mock


V = runpy.run_path(str(Path(__file__).resolve().parents[1] / 'validate_memory.py'))
LIMIT = 6 * 1024 ** 3


class ValidateMemoryTests(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.game = self.root / 'game'
        self.game.mkdir()
        (self.game / 'options.txt').write_text('renderDistance:6\n', encoding='utf-8')
        self.api = mock.Mock()
        self.api.read.return_value = dict(working_set_bytes=LIMIT, private_working_set_bytes=LIMIT,
                                         commit_bytes=LIMIT + 1, lifetime_peak_working_set_bytes=LIMIT)

    def invoke(self, *extra):
        argv = ['validate_memory.py', '--pid', '123', '--game-dir', str(self.game),
                '--phase', 'exploration', '--seconds', '0.1', '--name', 'test', *extra]
        clock = mock.Mock()
        clock.monotonic.side_effect = [0, .1]
        with mock.patch.object(sys, 'argv', argv), \
                mock.patch.dict(V['main'].__globals__, HERE=self.root,
                                MEMORY={'WindowsMemory': lambda: self.api}, time=clock), \
                contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()):
            return V['main']()

    def test_exact_six_gib_pass_and_commit_is_separate(self):
        self.assertEqual(self.invoke(), 0)
        report = json.loads((self.root / '.work/test/summary.json').read_text())
        self.assertTrue(report['sampled_memory_pass'])
        self.assertFalse(report['gameplay_actions_observed'])
        self.assertFalse(report['gc_thrashing_evaluated'])
        self.api.close.assert_called_once_with(self.api.open.return_value)

    def test_lifetime_peak_above_limit_sets_failure_exit(self):
        self.api.read.return_value['lifetime_peak_working_set_bytes'] = LIMIT + 1
        self.assertEqual(self.invoke(), 1)
        report = json.loads((self.root / '.work/test/summary.json').read_text())
        self.assertEqual(report['peak_working_set_bytes'], LIMIT + 1)
        self.assertFalse(report['sampled_memory_pass'])

    def test_optifine_conflict_rejected_before_opening_process(self):
        (self.game / 'optionsof.txt').write_text('ofRenderDistanceChunks:8\n', encoding='utf-8')
        with self.assertRaises(SystemExit):
            self.invoke()
        self.api.open.assert_not_called()

    def test_duplicate_primary_distance_cannot_hide_conflict(self):
        (self.game / 'options.txt').write_text('renderDistance:6\nrenderDistance:8\n', encoding='utf-8')
        with self.assertRaises(SystemExit):
            self.invoke()
        self.api.open.assert_not_called()

    def test_nonfinite_timing_and_unsafe_names_rejected(self):
        for args in (['--seconds', 'nan'], ['--seconds', 'inf'], ['--interval', 'nan'],
                     ['--interval', 'inf'], ['--interval', '0.01'], ['--seconds', '0'],
                     ['--name', '../escape']):
            with self.subTest(args=args), self.assertRaises(SystemExit):
                self.invoke(*args)
        self.api.open.assert_not_called()

    def test_read_failure_releases_process_handle(self):
        self.api.read.side_effect = OSError('sample failed')
        with self.assertRaises(OSError):
            self.invoke()
        self.api.close.assert_called_once_with(self.api.open.return_value)


if __name__ == '__main__':
    unittest.main()
