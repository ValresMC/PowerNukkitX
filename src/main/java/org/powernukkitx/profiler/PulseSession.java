package org.powernukkitx.profiler;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.LongAccumulator;
import java.util.concurrent.atomic.LongAdder;

final class PulseSession {
    static final int MAX_ROWS = 2048;
    final String id;
    final long startedAt = System.currentTimeMillis();
    final long startedNanos = System.nanoTime();
    final long deadlineNanos;
    final boolean cpu;
    final LongAdder dropped = new LongAdder();
    volatile boolean full;
    private final Map<Key, Stats> rows = new LinkedHashMap<>();
    private volatile long stoppedNanos;

    PulseSession(String id, int durationSeconds, boolean cpu) {
        this.id = id;
        this.deadlineNanos = startedNanos + TimeUnit.SECONDS.toNanos(durationSeconds);
        this.cpu = cpu;
    }

    boolean accepting() {
        return stoppedNanos == 0 && System.nanoTime() < deadlineNanos;
    }

    void stop() {
        if (stoppedNanos == 0) {
            stoppedNanos = Math.min(System.nanoTime(), deadlineNanos);
        }
    }

    long elapsedNanos() {
        long end = stoppedNanos == 0 ? Math.min(System.nanoTime(), deadlineNanos) : stoppedNanos;
        return Math.max(1, end - startedNanos);
    }

    synchronized Stats register(PulseProfiler.Probe probe, Thread thread) {
        Key key = new Key(probe.kind, probe.plugin, probe.name, probe.asynchronous, thread.threadId());
        Stats stats = rows.get(key);
        if (stats == null) {
            if (rows.size() >= MAX_ROWS) {
                dropped.increment();
                return null;
            }
            stats = new Stats(rows.size() + 1, key, thread.getName());
            rows.put(key, stats);
            full = rows.size() == MAX_ROWS;
        }
        return stats;
    }

    synchronized List<Map<String, Object>> snapshot() {
        List<Map<String, Object>> result = new ArrayList<>(rows.size());
        for (Stats stats : rows.values()) {
            result.add(stats.snapshot());
        }
        result.sort(Comparator.comparingDouble(row -> -((Number) row.get("selfMs")).doubleValue()));
        return result;
    }

    private record Key(String kind, String plugin, String name, boolean asynchronous, long threadId) {
    }

    static final class Stats {
        private final int id;
        private final Key key;
        private final String thread;
        private final LongAdder calls = new LongAdder();
        private final LongAdder wall = new LongAdder();
        private final LongAdder self = new LongAdder();
        private final LongAdder cpu = new LongAdder();
        private final LongAdder selfCpu = new LongAdder();
        private final LongAccumulator max = new LongAccumulator(Long::max, 0);

        Stats(int id, Key key, String thread) {
            this.id = id;
            this.key = key;
            this.thread = thread;
        }

        void record(long wallNanos, long selfNanos, long cpuNanos, long selfCpuNanos) {
            wall.add(wallNanos);
            self.add(selfNanos);
            if (cpuNanos >= 0) {
                cpu.add(cpuNanos);
                selfCpu.add(selfCpuNanos);
            }
            max.accumulate(wallNanos);
            calls.increment();
        }

        Map<String, Object> snapshot() {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", id);
            row.put("kind", key.kind);
            row.put("plugin", key.plugin);
            row.put("name", key.name);
            row.put("async", key.asynchronous);
            row.put("threadId", key.threadId);
            row.put("thread", thread);
            row.put("calls", calls.sum());
            row.put("totalMs", wall.sum() / 1_000_000d);
            row.put("selfMs", self.sum() / 1_000_000d);
            row.put("cpuMs", cpu.sum() / 1_000_000d);
            row.put("selfCpuMs", selfCpu.sum() / 1_000_000d);
            row.put("maxMs", max.get() / 1_000_000d);
            return row;
        }
    }
}
