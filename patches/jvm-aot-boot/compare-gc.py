"""One bounded Java 25 allocation/uncommit comparison; never launches Minecraft."""
from pathlib import Path
import ctypes
from ctypes import wintypes
import importlib.util
import json
import os
import subprocess
import sys
import time

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORK = HERE / 'build/gc-comparison'
JDK = Path(os.environ['APPDATA']) / 'sunrise/launcher/minecraft/runtime/java-runtime-epsilon/windows-x64/java-runtime-epsilon/bin'
SOURCE = '''import java.lang.management.*;
import java.util.*;
public final class GcBudgetProbe {
    static volatile Object retained;
    static volatile Object temporary;
    static void status(String phase, long elapsed) {
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        System.out.println(phase + " elapsed_ms=" + elapsed + " heap_used=" + heap.getUsed() + " heap_committed=" + heap.getCommitted());
        System.out.flush();
    }
    static byte[][] blocks(int mib) {
        byte[][] values = new byte[mib * 16][];
        for (int i = 0; i < values.length; i++) {
            byte[] b = new byte[65536];
            for (int k = 0; k < b.length; k += 4096) b[k] = (byte) i;
            values[i] = b;
        }
        return values;
    }
    public static void main(String[] args) throws Exception {
        long start = System.nanoTime();
        retained = blocks(192);
        ArrayList<String> names = new ArrayList<String>();
        for (int i = 0; i < 300000; i++) names.add("ingredient tooltip " + i);
        retained = new Object[] {retained, names};
        temporary = blocks(2304);
        status("PEAK", (System.nanoTime() - start) / 1000000L);
        Thread.sleep(250);
        temporary = null;
        // Same explicit concurrent collection in both collectors, followed by real idle uncommit.
        System.gc();
        for (int i = 0; i < 20; i++) { Thread.sleep(1000); status("IDLE", i + 1); }
    }
}'''

def main():
    WORK.mkdir(parents=True, exist_ok=True)
    (WORK / 'GcBudgetProbe.java').write_text(SOURCE, encoding='utf-8')
    subprocess.run([str(JDK / 'javac.exe'), '--release', '8', '-encoding', 'UTF-8', 'GcBudgetProbe.java'], cwd=WORK, check=True, capture_output=True)
    # Reuse the project's EX2 API; private commit is never mislabeled as private working set.
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location('gc112_windows_memory', ROOT / 'benchmarks/mixed-factory/windows_memory.py')
    memory_module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(memory_module)
    api = memory_module.WindowsMemory()
    common = ['-Xms2G', '-Xmx4224M', '-XX:MaxDirectMemorySize=320M', '-XX:ReservedCodeCacheSize=160M',
              '-XX:+UseStringDeduplication', '-XX:+UseCompactObjectHeaders', '-Xverify:all']
    g1 = ['-XX:+UseG1GC', '-XX:+ExplicitGCInvokesConcurrent', '-XX:MinHeapFreeRatio=5', '-XX:MaxHeapFreeRatio=12',
          '-XX:G1PeriodicGCInterval=15000', '-XX:+G1PeriodicGCInvokesConcurrent', '-XX:G1PeriodicGCSystemLoadThreshold=0']
    cases = [('g1-4m-ihop55', common + g1 + ['-XX:G1HeapRegionSize=4M', '-XX:InitiatingHeapOccupancyPercent=55']),
             ('g1-8m-ihop60', common + g1 + ['-XX:G1HeapRegionSize=8M', '-XX:InitiatingHeapOccupancyPercent=60']),
             ('zgc', common + ['-XX:+UseZGC', '-XX:+ZUncommit', '-XX:ZUncommitDelay=15', '-XX:SoftMaxHeapSize=3584M'])]
    results = []
    for name, flags in cases:
        print('Starting ' + name, flush=True)
        with (WORK / (name + '.stdout.log')).open('wb') as out, (WORK / (name + '.stderr.log')).open('wb') as err:
            started = time.perf_counter()
            process = subprocess.Popen([str(JDK / 'java.exe'), *flags, '-Xlog:gc*=info:file=' + name + '-gc.log', '-cp', '.', 'GcBudgetProbe'],
                cwd=WORK, stdout=out, stderr=err, creationflags=subprocess.CREATE_NO_WINDOW)
            samples = []
            handle = api.open(process.pid)
            try:
                while process.poll() is None:
                    if time.perf_counter() - started > 55:
                        process.kill()
                        raise TimeoutError(name)
                    sample = api.read(handle)
                    sample['elapsed_s'] = round(time.perf_counter() - started, 3)
                    samples.append(sample)
                    time.sleep(0.1)
                process.wait()
            finally:
                api.close(handle)
        text = (WORK / (name + '.stdout.log')).read_text(encoding='utf-8', errors='replace')
        diagnostics = (WORK / (name + '.stderr.log')).read_text(encoding='utf-8', errors='replace')
        flag_probe = subprocess.run([str(JDK / 'java.exe'), *flags, '-XX:+PrintFlagsFinal', '-version'], cwd=WORK, capture_output=True)
        actual_flags = (flag_probe.stdout + flag_probe.stderr).decode('utf-8', 'replace')
        (WORK / (name + '-flags.txt')).write_text(actual_flags, encoding='utf-8')
        peak = {key: max(s[key] for s in samples) for key in ['working_set_bytes', 'private_working_set_bytes', 'commit_bytes']}
        row = dict(name=name, flags=flags, exit_code=process.returncode, stdout=text, stderr=diagnostics,
                   peak=peak, idle_last=samples[-1], samples=samples,
                   relevant_flags=[line.strip() for line in actual_flags.splitlines() if any(k in line for k in
                       ['UseCompactObjectHeaders ', 'UseCompressedOops ', 'UseZGC ', 'G1HeapRegionSize ', 'G1UseAdaptiveIHOP ', 'InitiatingHeapOccupancyPercent ', 'ZUncommitDelay '])])
        results.append(row)
        print(name + ' exit=' + str(process.returncode) + ' peak=' + str(peak) + ' idle=' + str(row['idle_last']), flush=True)
        (HERE / 'gc-comparison.json').write_text(json.dumps(dict(scope='Synthetic allocation + explicit concurrent GC + 20-second idle; not game acceptance', cases=results), indent=2), encoding='utf-8')
        assert process.returncode == 0 and 'PEAK ' in text and 'IDLE elapsed_ms=20' in text, diagnostics

if __name__ == '__main__': main()
