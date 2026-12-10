#!/usr/bin/env python3
"""Read an existing Windows game process; never launch, GC, trim, or change it."""
import argparse
import csv
import ctypes
from ctypes import wintypes
import json
from pathlib import Path
import re
import time

HERE = Path(__file__).resolve().parent
LIMIT = 6 * 1024 ** 3

class ProcessMemoryCountersEx2(ctypes.Structure):
    _fields_ = [('cb', wintypes.DWORD), ('PageFaultCount', wintypes.DWORD),
                ('PeakWorkingSetSize', ctypes.c_size_t), ('WorkingSetSize', ctypes.c_size_t),
                ('QuotaPeakPagedPoolUsage', ctypes.c_size_t), ('QuotaPagedPoolUsage', ctypes.c_size_t),
                ('QuotaPeakNonPagedPoolUsage', ctypes.c_size_t), ('QuotaNonPagedPoolUsage', ctypes.c_size_t),
                ('PagefileUsage', ctypes.c_size_t), ('PeakPagefileUsage', ctypes.c_size_t),
                ('PrivateUsage', ctypes.c_size_t), ('PrivateWorkingSetSize', ctypes.c_size_t),
                ('SharedCommitUsage', ctypes.c_size_t)]

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--pid', type=int, required=True)
    parser.add_argument('--game-dir', type=Path, required=True, help='Actual running instance game folder')
    parser.add_argument('--phase', required=True, choices=['in-world', 'exploration', 'dimension-roundtrips'])
    parser.add_argument('--seconds', type=float, default=300)
    parser.add_argument('--interval', type=float, default=0.25)
    parser.add_argument('--name', required=True, help='Output name inside this patch directory')
    args = parser.parse_args()
    if not re.fullmatch(r'[A-Za-z0-9_-]+', args.name): parser.error('Use a simple output name')
    if args.seconds <= 0 or args.interval < 0.05: parser.error('seconds>0 and interval>=0.05 required')
    settings = (args.game_dir / 'options.txt').read_text(encoding='utf-8', errors='replace')
    if not re.search(r'^renderDistance:6\s*$', settings, re.M):
        parser.error('Running instance options.txt must specify renderDistance:6')
    # EX2 returns PrivateWorkingSetSize directly. PrivateUsage is private commit,
    # not Task Manager's private working set, and is never substituted for it.
    kernel = ctypes.WinDLL('kernel32', use_last_error=True)
    psapi = ctypes.WinDLL('psapi', use_last_error=True)
    kernel.OpenProcess.argtypes = [wintypes.DWORD, wintypes.BOOL, wintypes.DWORD]
    kernel.OpenProcess.restype = wintypes.HANDLE
    kernel.CloseHandle.argtypes = [wintypes.HANDLE]
    psapi.GetProcessMemoryInfo.argtypes = [wintypes.HANDLE, ctypes.c_void_p, wintypes.DWORD]
    psapi.GetProcessMemoryInfo.restype = wintypes.BOOL
    handle = kernel.OpenProcess(0x0400 | 0x0010, False, args.pid)
    if not handle: raise ctypes.WinError(ctypes.get_last_error())
    output = HERE / '.work' / args.name
    output.mkdir(parents=True, exist_ok=True)
    samples = []
    start = time.monotonic()
    try:
        with (output / 'windows-memory.csv').open('w', encoding='utf-8', newline='') as stream:
            fields = ['elapsed_s', 'working_set_bytes', 'private_working_set_bytes', 'private_commit_bytes']
            writer = csv.DictWriter(stream, fieldnames=fields)
            writer.writeheader()
            while True:
                counters = ProcessMemoryCountersEx2()
                counters.cb = ctypes.sizeof(counters)
                if not psapi.GetProcessMemoryInfo(handle, ctypes.byref(counters), counters.cb):
                    raise ctypes.WinError(ctypes.get_last_error())
                elapsed = time.monotonic() - start
                row = dict(zip(fields, [round(elapsed, 3), counters.WorkingSetSize,
                                       counters.PrivateWorkingSetSize, counters.PrivateUsage]))
                # A zero private WS with a nonzero total indicates an unsupported
                # EX2 query rather than evidence of zero private resident memory.
                if counters.WorkingSetSize and not counters.PrivateWorkingSetSize:
                    raise RuntimeError('Windows did not return EX2 PrivateWorkingSetSize; no PASS can be issued')
                writer.writerow(row)
                samples.append(row)
                if elapsed >= args.seconds: break
                time.sleep(min(args.interval, args.seconds - elapsed))
    finally:
        kernel.CloseHandle(handle)
    peak_ws = max(row['working_set_bytes'] for row in samples)
    peak_private = max(row['private_working_set_bytes'] for row in samples)
    report = {'pid': args.pid, 'phase': args.phase, 'sample_count': len(samples),
              'render_distance_chunks': 6, 'limit_bytes': LIMIT, 'sample_interval_seconds': args.interval,
              'peak_working_set_bytes': peak_ws, 'peak_private_working_set_bytes': peak_private,
              'sampled_memory_pass': peak_ws <= LIMIT and peak_private <= LIMIT,
              'gameplay_actions_observed': False, 'gc_thrashing_evaluated': False,
              'scope': 'Sampled process memory only; pair with gameplay, GC log, and frame-time evidence'}
    (output / 'summary.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(report, indent=2))

if __name__ == '__main__':
    main()
