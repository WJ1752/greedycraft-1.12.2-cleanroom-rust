"""Read genuine Windows process memory; no GC, working-set trimming or mutations.

The EX2 layout is shared by the QA harness and the offline memory audit. Private
commit is never used as a substitute for Task Manager's private working set.
"""
import ctypes
from ctypes import wintypes
import math
import os
from pathlib import Path
import statistics
import time

MIB = 1024 ** 2


class ProcessMemoryCountersEx2(ctypes.Structure):
    _fields_ = [('cb', wintypes.DWORD), ('PageFaultCount', wintypes.DWORD),
                ('PeakWorkingSetSize', ctypes.c_size_t), ('WorkingSetSize', ctypes.c_size_t),
                ('QuotaPeakPagedPoolUsage', ctypes.c_size_t), ('QuotaPagedPoolUsage', ctypes.c_size_t),
                ('QuotaPeakNonPagedPoolUsage', ctypes.c_size_t), ('QuotaNonPagedPoolUsage', ctypes.c_size_t),
                ('PagefileUsage', ctypes.c_size_t), ('PeakPagefileUsage', ctypes.c_size_t),
                ('PrivateUsage', ctypes.c_size_t), ('PrivateWorkingSetSize', ctypes.c_size_t),
                ('SharedCommitUsage', ctypes.c_size_t)]


class ProcessEntry32(ctypes.Structure):
    _fields_ = [('dwSize', wintypes.DWORD), ('cntUsage', wintypes.DWORD),
                ('th32ProcessID', wintypes.DWORD), ('th32DefaultHeapID', ctypes.c_size_t),
                ('th32ModuleID', wintypes.DWORD), ('cntThreads', wintypes.DWORD),
                ('th32ParentProcessID', wintypes.DWORD), ('pcPriClassBase', wintypes.LONG),
                ('dwFlags', wintypes.DWORD), ('szExeFile', wintypes.WCHAR * 260)]


class UnicodeString(ctypes.Structure):
    _fields_ = [('Length', wintypes.USHORT), ('MaximumLength', wintypes.USHORT),
                ('Buffer', ctypes.c_void_p)]


def descendants(entries, root_pid):
    """Resolve only the current snapshot's parent links, never global Java names."""
    parents = {pid: parent for pid, parent, _ in entries}
    found = set()
    for pid in parents:
        current, seen = pid, set()
        while current != root_pid and current in parents and current not in seen:
            seen.add(current)
            current = parents[current]
        if pid != root_pid and current == root_pid:
            found.add(pid)
    return found


class WindowsMemory:
    def __init__(self):
        if os.name != 'nt':
            raise OSError('Real Windows memory sampling requires Windows')
        self.kernel = ctypes.WinDLL('kernel32', use_last_error=True)
        self.psapi = ctypes.WinDLL('psapi', use_last_error=True)
        self.ntdll = ctypes.WinDLL('ntdll')
        signatures = {
            'OpenProcess': ([wintypes.DWORD, wintypes.BOOL, wintypes.DWORD], wintypes.HANDLE),
            'CloseHandle': ([wintypes.HANDLE], wintypes.BOOL),
            'CreateToolhelp32Snapshot': ([wintypes.DWORD, wintypes.DWORD], wintypes.HANDLE),
            'Process32FirstW': ([wintypes.HANDLE, ctypes.POINTER(ProcessEntry32)], wintypes.BOOL),
            'Process32NextW': ([wintypes.HANDLE, ctypes.POINTER(ProcessEntry32)], wintypes.BOOL),
            'GetProcessTimes': ([wintypes.HANDLE] + [ctypes.POINTER(wintypes.FILETIME)] * 4, wintypes.BOOL),
            'GetExitCodeProcess': ([wintypes.HANDLE, ctypes.POINTER(wintypes.DWORD)], wintypes.BOOL),
        }
        for name, (args, result) in signatures.items():
            function = getattr(self.kernel, name)
            function.argtypes, function.restype = args, result
        self.psapi.GetProcessMemoryInfo.argtypes = [wintypes.HANDLE, ctypes.c_void_p, wintypes.DWORD]
        self.psapi.GetProcessMemoryInfo.restype = wintypes.BOOL
        self.ntdll.NtQueryInformationProcess.argtypes = [wintypes.HANDLE, wintypes.ULONG,
                                                       ctypes.c_void_p, wintypes.ULONG,
                                                       ctypes.POINTER(wintypes.ULONG)]
        self.ntdll.NtQueryInformationProcess.restype = wintypes.LONG

    def open(self, pid):
        handle = self.kernel.OpenProcess(0x1000 | 0x0010, False, pid)
        if not handle:
            raise ctypes.WinError(ctypes.get_last_error())
        return handle

    def close(self, handle):
        self.kernel.CloseHandle(handle)

    def alive(self, handle):
        code = wintypes.DWORD()
        if not self.kernel.GetExitCodeProcess(handle, ctypes.byref(code)):
            raise ctypes.WinError(ctypes.get_last_error())
        return code.value == 259

    def created(self, handle):
        stamps = [wintypes.FILETIME() for _ in range(4)]
        if not self.kernel.GetProcessTimes(handle, *(ctypes.byref(stamp) for stamp in stamps)):
            raise ctypes.WinError(ctypes.get_last_error())
        return (stamps[0].dwHighDateTime << 32) | stamps[0].dwLowDateTime

    def command_line(self, handle):
        # Native ProcessCommandLineInformation (60) avoids a WMI/PowerShell
        # subprocess and excludes the launcher's java -version/AOT helpers.
        needed = wintypes.ULONG()
        self.ntdll.NtQueryInformationProcess(handle, 60, None, 0, ctypes.byref(needed))
        if not needed.value or needed.value > 1024 * 1024:
            raise OSError('Windows did not expose the descendant process command line')
        buffer = ctypes.create_string_buffer(needed.value)
        status = self.ntdll.NtQueryInformationProcess(handle, 60, buffer, len(buffer), ctypes.byref(needed))
        if status < 0:
            raise OSError('ProcessCommandLineInformation failed: 0x%08x' % (status & 0xffffffff))
        value = ctypes.cast(buffer, ctypes.POINTER(UnicodeString)).contents
        return ctypes.wstring_at(value.Buffer, value.Length // 2) if value.Length else ''

    def processes(self):
        handle = self.kernel.CreateToolhelp32Snapshot(0x00000002, 0)
        if handle == ctypes.c_void_p(-1).value:
            raise ctypes.WinError(ctypes.get_last_error())
        try:
            entry = ProcessEntry32()
            entry.dwSize = ctypes.sizeof(entry)
            entries = []
            ok = self.kernel.Process32FirstW(handle, ctypes.byref(entry))
            if not ok:
                raise ctypes.WinError(ctypes.get_last_error())
            while ok:
                entries.append((entry.th32ProcessID, entry.th32ParentProcessID, entry.szExeFile))
                ok = self.kernel.Process32NextW(handle, ctypes.byref(entry))
            error = ctypes.get_last_error()
            if error != 18:  # ERROR_NO_MORE_FILES
                raise ctypes.WinError(error)
            return entries
        finally:
            self.close(handle)

    def read(self, handle):
        before = time.perf_counter_ns()
        counters = ProcessMemoryCountersEx2()
        counters.cb = ctypes.sizeof(counters)
        if not self.psapi.GetProcessMemoryInfo(handle, ctypes.byref(counters), counters.cb):
            raise ctypes.WinError(ctypes.get_last_error())
        if (not counters.WorkingSetSize or not counters.PrivateWorkingSetSize or
                counters.PrivateWorkingSetSize > counters.WorkingSetSize):
            raise OSError('EX2 private working set unavailable or inconsistent')
        return dict(working_set_bytes=counters.WorkingSetSize,
                    private_working_set_bytes=counters.PrivateWorkingSetSize,
                    commit_bytes=counters.PrivateUsage,
                    lifetime_peak_working_set_bytes=counters.PeakWorkingSetSize,
                    lifetime_peak_commit_bytes=counters.PeakPagefileUsage,
                    read_overhead_ms=(time.perf_counter_ns() - before) / 1e6)


class DescendantMemorySampler:
    def __init__(self, launcher_pid, executable_names=('java.exe', 'javaw.exe'),
                 command_fragment='top.outlands.foundation.boot.Foundation', api=None):
        self.api = api or WindowsMemory()
        self.launcher_pid = launcher_pid
        self.names = {name.lower() for name in executable_names}
        self.command_fragment = command_fragment
        self.root_handle = self.api.open(launcher_pid)
        try:
            self.root_created = self.api.created(self.root_handle)
        except BaseException:
            self.api.close(self.root_handle)
            raise
        self.handles = {}
        self.samples, self.errors, self.poll_overhead_ms = [], [], []
        self.processes = []

    def sample(self, elapsed_ms, phase='startup', stage='startup'):
        before = time.perf_counter_ns()
        try:
            if not self.api.alive(self.root_handle):
                return []
            # Holding the launcher handle and checking creation times prevents
            # a recycled parent PID from adopting an unrelated Java process.
            entries = self.api.processes()
            children = descendants(entries, self.launcher_pid)
            for pid, parent, name in entries:
                if pid not in children or name.lower() not in self.names or pid in self.handles:
                    continue
                handle = None
                try:
                    handle = self.api.open(pid)
                    created = self.api.created(handle)
                    if created < self.root_created or not self.api.alive(handle):
                        continue
                    # Check each current ancestor's birth time as well. A
                    # stale Toolhelp parent link alone does not prove ancestry.
                    ancestors = {entry[0]: entry[1] for entry in entries}
                    ancestor, valid = parent, True
                    while ancestor != self.launcher_pid:
                        ancestor_handle = self.api.open(ancestor)
                        try:
                            parent_created = self.api.created(ancestor_handle)
                        finally:
                            self.api.close(ancestor_handle)
                        if parent_created < self.root_created or parent_created > created:
                            valid = False
                            break
                        created = parent_created
                        ancestor = ancestors[ancestor]
                    if not valid:
                        continue
                    if self.command_fragment and self.command_fragment not in self.api.command_line(handle):
                        continue
                    self.handles[pid] = handle
                    self.processes.append(dict(pid=pid, parent_pid=parent, executable=name,
                                               creation_time_100ns=self.api.created(handle)))
                    handle = None
                except OSError as error:
                    # A short-lived version probe can disappear during discovery.
                    if getattr(error, 'winerror', None) not in (87, 1168):
                        self.errors.append(dict(elapsed_ms=elapsed_ms, pid=pid, error=str(error)))
                finally:
                    if handle is not None:
                        self.api.close(handle)
            rows = []
            for pid, handle in list(self.handles.items()):
                if not self.api.alive(handle):
                    self.api.close(handle)
                    del self.handles[pid]
                    continue
                try:
                    row = dict(elapsed_ms=round(elapsed_ms, 3), phase=phase, stage=stage,
                               pid=pid, **self.api.read(handle))
                    self.samples.append(row)
                    rows.append(row)
                except OSError as error:
                    if self.api.alive(handle):
                        self.errors.append(dict(elapsed_ms=elapsed_ms, pid=pid, error=str(error)))
            return rows
        except OSError as error:
            self.errors.append(dict(elapsed_ms=elapsed_ms, error=str(error)))
            return []
        finally:
            self.poll_overhead_ms.append((time.perf_counter_ns() - before) / 1e6)

    def close(self):
        for handle in self.handles.values():
            self.api.close(handle)
        self.handles.clear()
        if self.root_handle is not None:
            self.api.close(self.root_handle)
            self.root_handle = None


def percentile(values, fraction):
    return sorted(values)[max(0, math.ceil(len(values) * fraction) - 1)] if values else None


def summarize(samples):
    result = dict(sample_count=len(samples), inworld_sample_count=0)
    if not samples:
        return result
    for field, lifetime in (('working_set', 'lifetime_peak_working_set_bytes'),
                            ('private_working_set', None), ('commit', 'lifetime_peak_commit_bytes')):
        peak = max(max(row[field + '_bytes'], row.get(lifetime, 0)) for row in samples)
        result['peak_' + field + '_bytes'] = peak
        result['peak_' + field + '_mib'] = round(peak / MIB, 3)
    steady = [row for row in samples if row.get('phase') == 'inworld']
    result['inworld_sample_count'] = len(steady)
    for field in ('working_set', 'private_working_set'):
        values = [row[field + '_bytes'] / MIB for row in steady]
        median = round(statistics.median(values), 3) if values else None
        p95 = round(percentile(values, .95), 3) if values else None
        result['steady_' + field + '_mib'] = median
        result['steady_' + field + '_p95_mib'] = p95
        result['steady_' + field + '_mib_stats'] = dict(median=median, p95=p95)
    result['peak_private_working_set_scope'] = 'sampled EX2 PrivateWorkingSetSize; not a lifetime OS counter'
    result['peak_working_set_scope'] = 'includes OS lifetime PeakWorkingSetSize'
    return result
