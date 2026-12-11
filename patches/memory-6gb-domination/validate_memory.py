#!/usr/bin/env python3
"""Read an existing Windows game process; never launch, GC, trim, or change it."""
import argparse
import csv
import json
import math
from pathlib import Path
import re
import runpy
import time

HERE = Path(__file__).resolve().parent
LIMIT = 6 * 1024 ** 3

MEMORY = runpy.run_path(str(HERE.parents[1] / 'benchmarks/mixed-factory/windows_memory.py'))
ProcessMemoryCountersEx2 = MEMORY['ProcessMemoryCountersEx2']
VERIFY = runpy.run_path(str(HERE.parents[1] / 'scripts/verify-v136.py'))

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
    if not math.isfinite(args.seconds) or not math.isfinite(args.interval) or args.seconds <= 0 or args.interval < 0.05:
        parser.error('finite seconds>0 and interval>=0.05 required')
    settings = VERIFY['render_settings'](args.game_dir)
    if settings['render_distance_chunks'] != 6:
        parser.error('Running instance options.txt and any optionsof.txt distance must agree at 6')
    # EX2 returns PrivateWorkingSetSize directly. PrivateUsage is private commit,
    # not Task Manager's private working set, and is never substituted for it.
    api = MEMORY['WindowsMemory']()
    output = HERE / '.work' / args.name
    output.mkdir(parents=True, exist_ok=True)
    handle = api.open(args.pid)
    samples = []
    lifetime_peak_ws = 0
    start = time.monotonic()
    try:
        with (output / 'windows-memory.csv').open('w', encoding='utf-8', newline='') as stream:
            fields = ['elapsed_s', 'working_set_bytes', 'private_working_set_bytes', 'private_commit_bytes']
            writer = csv.DictWriter(stream, fieldnames=fields)
            writer.writeheader()
            while True:
                counters = api.read(handle)
                lifetime_peak_ws = max(lifetime_peak_ws, counters['lifetime_peak_working_set_bytes'])
                elapsed = time.monotonic() - start
                row = dict(zip(fields, [round(elapsed, 3), counters['working_set_bytes'],
                                       counters['private_working_set_bytes'], counters['commit_bytes']]))
                writer.writerow(row)
                samples.append(row)
                if elapsed >= args.seconds: break
                time.sleep(min(args.interval, args.seconds - elapsed))
    finally:
        api.close(handle)
    peak_ws = max(lifetime_peak_ws, max(row['working_set_bytes'] for row in samples))
    peak_private = max(row['private_working_set_bytes'] for row in samples)
    report = {'pid': args.pid, 'phase': args.phase, 'sample_count': len(samples),
              'render_distance_chunks': 6, 'limit_bytes': LIMIT, 'sample_interval_seconds': args.interval,
              'render_distance_settings': settings['render_distance_settings'],
              'peak_working_set_bytes': peak_ws, 'peak_private_working_set_bytes': peak_private,
              'sampled_memory_pass': peak_ws <= LIMIT and peak_private <= LIMIT,
              'gameplay_actions_observed': False, 'gc_thrashing_evaluated': False,
              'scope': 'Sampled process memory only; pair with gameplay, GC log, and frame-time evidence'}
    (output / 'summary.json').write_text(json.dumps(report, indent=2) + '\n', encoding='utf-8')
    print(json.dumps(report, indent=2))
    return 0 if report['sampled_memory_pass'] else 1

if __name__ == '__main__':
    raise SystemExit(main())
