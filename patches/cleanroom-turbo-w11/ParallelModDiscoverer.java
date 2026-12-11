package net.minecraftforge.fml.common.discovery;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraftforge.fml.common.FMLLog;
import net.minecraftforge.fml.common.LoaderException;
import net.minecraftforge.fml.common.ModContainer;
import net.minecraftforge.fml.common.ModContainerFactory;

/** Candidate-local discovery; only the caller mutates the shared annotation table. */
public final class ParallelModDiscoverer {
    private ParallelModDiscoverer() {}

    public static List<ModContainer> identifyMods(List<ModCandidate> candidates,
            ASMDataTable dataTable, List<File> nonModLibs) {
        if (Boolean.getBoolean("gc112.disableParallelModDiscovery")
                || candidates == null || candidates.size() < 8) {
            List<ModContainer> mods = new ArrayList<ModContainer>();
            for (ModCandidate candidate : candidates) {
                try {
                    List<ModContainer> list = candidate.explore(dataTable);
                    if (list.isEmpty() && !candidate.isClasspath())
                        nonModLibs.add(candidate.getModContainer());
                    else mods.addAll(list);
                } catch (LoaderException error) {
                    warn(candidate, error);
                }
            }
            return mods;
        }
        ModContainerFactory.instance();
        ContainerType.values();
        int n = candidates.size();
        ASMDataTable[] tables = new ASMDataTable[n];
        @SuppressWarnings("unchecked")
        List<ModContainer>[] found = (List<ModContainer>[]) new List<?>[n];
        LoaderException[] loaderErrors = new LoaderException[n];
        Throwable[] failures = new Throwable[n];
        AtomicInteger next = new AtomicInteger();
        AtomicInteger names = new AtomicInteger();
        int workers = Math.min(8, Math.max(2, Runtime.getRuntime().availableProcessors()));
        ExecutorService executor = Executors.newFixedThreadPool(workers, task -> {
            Thread thread = new Thread(task, "gc112-mod-discover-" + names.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        Future<?>[] tasks = new Future<?>[workers];
        try {
            for (int worker = 0; worker < workers; worker++) {
                tasks[worker] = executor.submit(() -> {
                    for (int i = next.getAndIncrement(); i < n; i = next.getAndIncrement()) {
                        try {
                            ModCandidate candidate = candidates.get(i);
                            ASMDataTable local = new ASMDataTable();
                            tables[i] = local;
                            found[i] = candidate.explore(local);
                        } catch (LoaderException error) {
                            loaderErrors[i] = error;
                        } catch (Throwable error) {
                            failures[i] = error;
                        }
                    }
                });
            }
            // Future.get publishes all per-candidate results to the calling thread.
            for (Future<?> task : tasks) task.get();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            throw new LoaderException(error);
        } catch (ExecutionException error) {
            throw propagate(error.getCause());
        } finally {
            executor.shutdownNow();
        }
        List<ModContainer> mods = new ArrayList<ModContainer>();
        for (int i = 0; i < n; i++) {
            if (failures[i] != null) throw propagate(failures[i]);
            ModCandidate candidate = candidates.get(i);
            if (loaderErrors[i] != null) {
                warn(candidate, loaderErrors[i]);
                continue;
            }
            if (tables[i] != null) dataTable.gc112MergeFrom(tables[i]);
            List<ModContainer> list = found[i];
            if (list.isEmpty() && !candidate.isClasspath())
                nonModLibs.add(candidate.getModContainer());
            else mods.addAll(list);
        }
        return mods;
    }

    private static void warn(ModCandidate candidate, LoaderException error) {
        FMLLog.log.warn("Identified a problem with the mod candidate {}, ignoring this source",
                candidate.getModContainer(), error);
    }

    private static RuntimeException propagate(Throwable error) {
        if (error instanceof Error) throw (Error) error;
        if (error instanceof RuntimeException) return (RuntimeException) error;
        return new LoaderException(error);
    }
}
