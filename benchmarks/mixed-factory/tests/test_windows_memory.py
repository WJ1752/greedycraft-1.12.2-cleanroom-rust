"""Win32 ABI, live descendant sampling and deterministic failure-path checks."""
import ctypes
import os
from pathlib import Path
import runpy
import subprocess
import sys
import unittest
from unittest import mock


M = runpy.run_path(str(Path(__file__).resolve().parents[1] / 'windows_memory.py'))


def row(**changes):
    result = dict(working_set_bytes=100, private_working_set_bytes=80, commit_bytes=500,
                  elapsed_ms=1000, phase='inworld')
    result.update(changes)
    return result


class FakeApi:
    def __init__(self):
        self.entries = [(1, 0, 'launcher.exe'), (2, 1, 'java.exe'), (3, 1, 'javaw.exe'),
                        (4, 0, 'java.exe'), (5, 1, 'helper.exe'), (6, 5, 'JAVA.EXE')]
        self.closed, self.dead = [], set()
        self.births = {pid: pid * 10 for pid, _, _ in self.entries}
        self.commands = {2: 'java top.outlands.foundation.boot.Foundation', 3: 'java -version',
                         6: 'java top.outlands.foundation.boot.Foundation'}
        self.error_pid = None

    def open(self, pid):
        if pid == self.error_pid:
            raise OSError('access denied')
        return pid

    def close(self, handle):
        self.closed.append(handle)

    def created(self, handle):
        return self.births[handle]

    def alive(self, handle):
        return handle not in self.dead

    def command_line(self, handle):
        return self.commands[handle]

    def processes(self):
        return self.entries

    def read(self, handle):
        return dict(working_set_bytes=100, private_working_set_bytes=80, commit_bytes=500)


class SummaryTests(unittest.TestCase):
    def test_empty_summary_does_not_fabricate_zero_peaks(self):
        self.assertEqual(M['summarize']([]), dict(sample_count=0, inworld_sample_count=0))

    def test_peak_lifetime_and_steady_stats_are_separate(self):
        mib = 1024 ** 2
        samples = [row(phase='startup', working_set_bytes=900*mib, private_working_set_bytes=800*mib,
                       lifetime_peak_working_set_bytes=1000*mib, lifetime_peak_commit_bytes=2000*mib),
                   row(working_set_bytes=100*mib, private_working_set_bytes=80*mib),
                   row(working_set_bytes=200*mib, private_working_set_bytes=160*mib)]
        stats = M['summarize'](samples)
        self.assertEqual(stats['peak_working_set_bytes'], 1000*mib)
        self.assertEqual(stats['peak_private_working_set_bytes'], 800*mib)
        self.assertEqual(stats['peak_commit_bytes'], 2000*mib)
        self.assertEqual(stats['steady_working_set_mib'], 150)
        self.assertEqual(stats['steady_working_set_p95_mib'], 200)
        self.assertEqual(stats['steady_private_working_set_mib'], 120)
        self.assertEqual(stats['inworld_sample_count'], 2)

    def test_startup_only_has_no_steady_statistic(self):
        self.assertIsNone(M['summarize']([row(phase='startup')])['steady_working_set_mib'])

    def test_percentile_uses_nearest_rank(self):
        self.assertIsNone(M['percentile']([], .95))
        self.assertEqual(M['percentile']([5, 1, 3, 4, 2], .95), 5)
        self.assertEqual(M['percentile'](list(range(1, 101)), .95), 95)

    def test_descendants_exclude_root_unrelated_and_cycles(self):
        entries = [(1, 0, ''), (2, 1, ''), (3, 2, ''), (4, 99, ''), (5, 6, ''), (6, 5, '')]
        self.assertEqual(M['descendants'](entries, 1), {2, 3})


class SamplerTests(unittest.TestCase):
    def setUp(self):
        self.api = FakeApi()
        self.sampler = M['DescendantMemorySampler'](1, api=self.api)
        self.addCleanup(self.sampler.close)

    def test_selection_filters_name_ancestry_and_command(self):
        rows = self.sampler.sample(1000, 'inworld', 'memorySteady')
        self.assertEqual({r['pid'] for r in rows}, {2, 6})
        self.assertTrue(all(r['phase'] == 'inworld' and r['stage'] == 'memorySteady' for r in rows))
        self.assertEqual(self.sampler.errors, [])
        self.assertIn(3, self.api.closed)
        self.assertIn(5, self.api.closed)
        self.assertEqual(len(self.sampler.poll_overhead_ms), 1)

    def test_root_exit_stops_discovery(self):
        self.api.dead.add(1)
        self.assertEqual(self.sampler.sample(1), [])
        self.assertEqual(self.sampler.processes, [])

    def test_dead_descendant_handle_is_closed(self):
        self.sampler.sample(1)
        self.api.dead.add(2)
        self.sampler.sample(2)
        self.assertNotIn(2, self.sampler.handles)
        self.assertIn(2, self.api.closed)

    def test_older_child_and_recycled_ancestor_are_rejected(self):
        self.api.births[2] = 5
        self.api.births[5] = 70
        self.assertEqual(self.sampler.sample(1), [])
        self.assertEqual(self.sampler.errors, [])

    def test_open_failure_is_recorded(self):
        self.api.error_pid = 2
        rows = self.sampler.sample(1)
        self.assertEqual({r['pid'] for r in rows}, {6})
        self.assertEqual(self.sampler.errors[0]['pid'], 2)

    def test_ancestor_older_than_launcher_cannot_adopt_new_child(self):
        # A stale parent PID can refer to the launcher's previous incarnation.
        self.api.births[5] = 5
        rows = self.sampler.sample(1)
        self.assertEqual({r['pid'] for r in rows}, {2})
        self.assertNotIn(6, self.sampler.handles)

    def test_transient_missing_process_is_not_reported_as_sampling_failure(self):
        original = self.api.open
        def disappearing(pid):
            if pid == 2:
                error = OSError('process disappeared')
                error.winerror = 87
                raise error
            return original(pid)
        self.api.open = disappearing
        self.sampler.sample(1)
        self.assertEqual(self.sampler.errors, [])

    def test_snapshot_and_read_errors_are_preserved(self):
        with mock.patch.object(self.api, 'processes', side_effect=OSError('snapshot failed')):
            self.assertEqual(self.sampler.sample(1), [])
        with mock.patch.object(self.api, 'read', side_effect=OSError('read failed')):
            self.sampler.sample(2)
        self.assertEqual(len(self.sampler.errors), 3)

    def test_close_is_idempotent_and_releases_selected_handles(self):
        self.sampler.sample(1)
        self.sampler.close()
        before = self.api.closed.copy()
        self.sampler.close()
        self.assertEqual(self.api.closed, before)
        self.assertIn(1, before)
        self.assertIn(2, before)
        self.assertIn(6, before)

    def test_constructor_failure_closes_root_handle(self):
        with mock.patch.object(self.api, 'created', side_effect=OSError('creation failed')):
            with self.assertRaises(OSError):
                M['DescendantMemorySampler'](1, api=self.api)
        self.assertIn(1, self.api.closed)


@unittest.skipUnless(os.name == 'nt', 'requires real Windows API')
class LiveWindowsTests(unittest.TestCase):
    def test_ex2_native_layout(self):
        pointer = ctypes.sizeof(ctypes.c_void_p)
        self.assertEqual(ctypes.sizeof(M['ProcessMemoryCountersEx2']), 8 + 11 * pointer)
        self.assertEqual(M['ProcessMemoryCountersEx2'].PrivateWorkingSetSize.offset, 8 + 9 * pointer)

    def child(self, marker):
        code = 'import sys; data=bytearray(32*1024*1024); print("ready",flush=True); sys.stdin.readline()'
        process = subprocess.Popen([sys.executable, '-B', '-c', code, marker], stdin=subprocess.PIPE,
                                   stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        def cleanup():
            if process.poll() is None:
                process.terminate()
            process.communicate(timeout=10)
        self.addCleanup(cleanup)
        self.assertEqual(process.stdout.readline().strip(), 'ready')
        return process

    def test_live_dummy_child_ex2_counters_and_descendant_selection(self):
        child = self.child('w4-4b-memory-probe')
        other = self.child('unrelated-version-probe')
        api = M['WindowsMemory']()
        handle = api.open(child.pid)
        self.addCleanup(api.close, handle)
        self.assertTrue(api.alive(handle))
        self.assertGreater(api.created(handle), 0)
        self.assertIn('w4-4b-memory-probe', api.command_line(handle))
        counters = api.read(handle)
        self.assertGreater(counters['working_set_bytes'], 16*1024**2)
        self.assertGreater(counters['private_working_set_bytes'], 16*1024**2)
        self.assertLessEqual(counters['private_working_set_bytes'], counters['working_set_bytes'])
        self.assertGreater(counters['commit_bytes'], 0)
        sampler = M['DescendantMemorySampler'](os.getpid(),
                    executable_names=[Path(sys.executable).name], command_fragment='w4-4b-memory-probe')
        self.addCleanup(sampler.close)
        for elapsed in (1000, 2000):
            rows = sampler.sample(elapsed, 'inworld', 'dummy')
            self.assertEqual({r['pid'] for r in rows}, {child.pid})
        self.assertNotIn(other.pid, sampler.handles)
        self.assertEqual(sampler.errors, [])
        stats = M['summarize'](sampler.samples)
        self.assertEqual(stats['inworld_sample_count'], 2)
        self.assertGreater(stats['peak_private_working_set_bytes'], 0)
        print('Live EX2 dummy child: WS=%d PrivateWS=%d commit=%d bytes' %
              (counters['working_set_bytes'], counters['private_working_set_bytes'], counters['commit_bytes']))


if __name__ == '__main__':
    unittest.main()
