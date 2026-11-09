package org.powernukkitx.profiler;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;

import static org.junit.jupiter.api.Assertions.*;

@Execution(ExecutionMode.SAME_THREAD)
class PulseProfilerTest {
    @AfterEach
    void clearCapture() {
        PulseProfiler.stop();
    }

    @Test
    void inactiveProbesDoNotCreateMeasurements() {
        var probe = PulseProfiler.probe("listener", "Example", "onMove", false);
        assertEquals(0, probe.begin());
        probe.end(0);
        assertNull(PulseProfiler.current());
    }

    @Test
    void nestedCallbacksSubtractTheirTimeFromTheParent() {
        PulseProfiler.capture("nested", 15, false);
        var outer = PulseProfiler.probe("task", "Outer", "run", false);
        var inner = PulseProfiler.probe("listener", "Inner", "onEvent", false);
        long outerToken = outer.begin();
        long innerToken = inner.begin();
        inner.end(innerToken);
        outer.end(outerToken);
        PulseProfiler.finish();
        var rows = PulseProfiler.current().snapshot();
        var parent = rows.stream().filter(row -> row.get("plugin").equals("Outer")).findFirst().orElseThrow();
        var child = rows.stream().filter(row -> row.get("plugin").equals("Inner")).findFirst().orElseThrow();
        double parentTotal = ((Number) parent.get("totalMs")).doubleValue();
        double parentSelf = ((Number) parent.get("selfMs")).doubleValue();
        double childTotal = ((Number) child.get("totalMs")).doubleValue();
        assertEquals(parentTotal - childTotal, parentSelf, 0.000001);
        assertEquals(1L, parent.get("calls"));
        assertEquals(1L, child.get("calls"));
    }

    @Test
    void depthLimitDoesNotCorruptTheStack() {
        PulseProfiler.capture("depth", 15, false);
        var probe = PulseProfiler.probe("listener", "Example", "recursive", false);
        long[] tokens = new long[65];
        for (int index = 0; index < tokens.length; index++) {
            tokens[index] = probe.begin();
        }
        assertEquals(0, tokens[64]);
        for (int index = tokens.length - 1; index >= 0; index--) {
            probe.end(tokens[index]);
        }
        assertEquals(64L, PulseProfiler.current().snapshot().getFirst().get("calls"));
        assertEquals(1, PulseProfiler.current().dropped.sum());
        long token = probe.begin();
        assertNotEquals(0, token);
        probe.end(token);
    }

    @Test
    void aNewCaptureDoesNotReceiveAnOldInFlightCallback() {
        PulseProfiler.capture("before", 15, false);
        var probe = PulseProfiler.probe("task", "Example", "run", true);
        long token = probe.begin();
        PulseProfiler.capture("after", 15, false);
        probe.end(token);
        assertTrue(PulseProfiler.current().snapshot().isEmpty());
        token = probe.begin();
        probe.end(token);
        assertEquals(1L, PulseProfiler.current().snapshot().getFirst().get("calls"));
    }

    @Test
    void aCaptureKeepsABoundedNumberOfRows() {
        var session = new PulseSession("bounded", 15, false);
        for (int index = 0; index < PulseSession.MAX_ROWS; index++) {
            assertNotNull(session.register(PulseProfiler.probe("task", "Example", "task-" + index, false),
                    Thread.currentThread()));
        }
        assertNull(session.register(PulseProfiler.probe("task", "Example", "overflow", false),
                Thread.currentThread()));
        assertEquals(PulseSession.MAX_ROWS, session.snapshot().size());
        assertEquals(1, session.dropped.sum());
    }

    @Test
    void identicalCallbacksOnDifferentThreadsHaveSeparateRows() {
        var session = new PulseSession("threads", 15, false);
        var probe = PulseProfiler.probe("listener", "Example", "onMove", false);
        var first = session.register(probe, new Thread("level-a"));
        var second = session.register(probe, new Thread("level-b"));
        assertNotSame(first, second);
        first.record(20_000, 12_000, 10_000, 5_000);
        second.record(30_000, 30_000, -1, -1);
        assertEquals(2, session.snapshot().size());
    }
}
