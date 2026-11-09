package org.powernukkitx.profiler;

import org.powernukkitx.Server;
import org.powernukkitx.plugin.CompiledExecutor;
import org.powernukkitx.plugin.EventExecutor;
import org.powernukkitx.plugin.MethodEventExecutor;
import org.powernukkitx.plugin.Plugin;
import org.powernukkitx.event.Listener;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.Method;
import java.util.IdentityHashMap;

/**
 * Internal callback instrumentation. Probes may be shared between threads; their reusable
 * stacks belong to the executing thread. No world state is read by the publisher thread.
 */
@ApiStatus.Internal
public final class PulseProfiler {
    static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();
    private static final ThreadLocal<Context> CONTEXT = ThreadLocal.withInitial(Context::new);
    private static final Probe MAIN_TICK = probe("tick", "PNX", "Main loop", false);
    private static volatile PulseSession session;
    private static volatile PulseBridge bridge;

    private PulseProfiler() {
    }

    /**
     * Creates immutable probe metadata, outside the execution hot path.
     *
     * @param kind callback category, such as listener, task or tick
     * @param plugin owning plugin name, or PNX for core work
     * @param name callback identity
     * @param asynchronous whether this is a scheduled asynchronous task
     * @return a probe that is safe to share across execution threads
     */
    public static @NotNull Probe probe(@NotNull String kind, @NotNull String plugin,
                                       @NotNull String name, boolean asynchronous) {
        return new Probe(kind, plugin, name, asynchronous);
    }

    /**
     * Resolves a listener method once, including PNX's compiled executor implementation.
     * Custom executors are identified by their listener and executor classes.
     *
     * @param plugin owning plugin
     * @param listener registered listener instance
     * @param executor registered event executor
     * @return immutable metadata for this registration
     */
    public static @NotNull Probe listener(@NotNull Plugin plugin, @NotNull Listener listener,
                                          @NotNull EventExecutor executor) {
        Method method = executor instanceof CompiledExecutor compiled ? compiled.getOriginMethod()
                : executor instanceof MethodEventExecutor reflective ? reflective.getMethod() : null;
        String name = method == null || method.getParameterCount() == 0
                ? listener.getClass().getName() + " / " + executor.getClass().getName()
                : method.getDeclaringClass().getName() + "#" + method.getName()
                + "(" + method.getParameterTypes()[0].getSimpleName() + ")";
        return probe("listener", plugin.getName(), name, false);
    }

    /**
     * Starts the optional file bridge once. Call on the main loop before ticking starts.
     * Configuration lives in pnx-pulse.properties in the server data directory.
     *
     * @param server fully initialized server
     */
    public static synchronized void start(@NotNull Server server) {
        if (bridge == null) {
            bridge = PulseBridge.open(server);
        }
    }

    /** Stops capture and the publisher. Call on server shutdown; repeated calls are harmless. */
    public static synchronized void stop() {
        if (bridge != null) {
            bridge.close();
            bridge = null;
        }
        session = null;
    }

    /**
     * Records a completed main-loop tick and periodically copies main-thread telemetry.
     * Must only be called by the main loop. World ticks use separate probes.
     *
     * @param server current server
     * @param durationNanos elapsed tick duration, excluding inter-tick sleep
     */
    public static void tick(@NotNull Server server, long durationNanos) {
        MAIN_TICK.record(durationNanos);
        PulseBridge publisher = bridge;
        if (publisher != null) {
            publisher.sampleMain(server);
        }
    }

    static @Nullable PulseSession current() {
        return session;
    }

    static void capture(@NotNull String id, int durationSeconds, boolean cpu) {
        finish();
        session = new PulseSession(id, durationSeconds, cpu);
    }

    static void finish() {
        PulseSession current = session;
        if (current != null) {
            current.stop();
        }
    }

    /** Immutable callback identity; timings use the current thread, including level threads. */
    @ApiStatus.Internal
    public static final class Probe {
        final String kind;
        final String plugin;
        final String name;
        final boolean asynchronous;

        private Probe(String kind, String plugin, String name, boolean asynchronous) {
            this.kind = bounded(kind);
            this.plugin = bounded(plugin);
            this.name = bounded(name);
            this.asynchronous = asynchronous;
        }

        private static String bounded(String value) {
            return value.length() > 512 ? value.substring(0, 512) : value;
        }

        /**
         * Enters a callback on the calling thread; no per-invocation object is allocated.
         *
         * @return an opaque token, or zero when capture is disabled or a bound is reached
         */
        public long begin() {
            PulseSession current = session;
            if (current == null || !current.accepting()) {
                return 0;
            }
            Context context = CONTEXT.get();
            if (context.depth == context.frames.length) {
                current.dropped.increment();
                return 0;
            }
            PulseSession.Stats stats = context.stats(current, this);
            if (stats == null) {
                return 0;
            }
            Frame frame = context.frames[context.depth];
            if (frame == null) {
                frame = new Frame();
                context.frames[context.depth] = frame;
            }
            frame.session = current;
            frame.probe = this;
            frame.stats = stats;
            frame.childWall = 0;
            frame.childCpu = 0;
            frame.cpuStart = current.cpu ? THREADS.getCurrentThreadCpuTime() : -1;
            frame.start = System.nanoTime();
            context.depth++;
            return frame.start;
        }

        /**
         * Ends the matching invocation on the same thread. Call from a finally block,
         * including when the callback throws. A zero token is ignored.
         *
         * @param token token returned by this probe's begin method
         */
        public void end(long token) {
            if (token == 0) {
                return;
            }
            long now = System.nanoTime();
            Context context = CONTEXT.get();
            if (context.depth == 0) {
                return;
            }
            Frame frame = context.frames[context.depth - 1];
            if (frame.probe != this || frame.start != token) {
                return;
            }
            context.depth--;
            long wall = Math.max(0, now - token);
            long cpu = frame.cpuStart < 0 ? -1
                    : Math.max(0, THREADS.getCurrentThreadCpuTime() - frame.cpuStart);
            if (context.depth > 0) {
                Frame parent = context.frames[context.depth - 1];
                if (parent.session == frame.session) {
                    parent.childWall += wall;
                    parent.childCpu += Math.max(0, cpu);
                }
            }
            if (frame.session.accepting()) {
                frame.stats.record(wall, Math.max(0, wall - frame.childWall), cpu,
                        cpu < 0 ? -1 : Math.max(0, cpu - frame.childCpu));
            }
            frame.session = null;
            frame.stats = null;
            frame.probe = null;
        }

        /**
         * Records a whole tick without nesting it into callback attribution. Call only
         * after the tick completes on its owning thread. CPU is unavailable for these rows.
         *
         * @param durationNanos elapsed duration, excluding inter-tick sleep
         */
        public void record(long durationNanos) {
            PulseSession current = session;
            if (current != null && current.accepting()) {
                PulseSession.Stats stats = CONTEXT.get().stats(current, this);
                if (stats != null) {
                    stats.record(durationNanos, durationNanos, -1, -1);
                }
            }
        }
    }

    private static final class Context {
        final Frame[] frames = new Frame[64];
        final IdentityHashMap<Probe, PulseSession.Stats> cache = new IdentityHashMap<>();
        PulseSession cachedSession;
        int depth;

        PulseSession.Stats stats(PulseSession current, Probe probe) {
            if (cachedSession != current) {
                cache.clear();
                cachedSession = current;
            }
            PulseSession.Stats stats = cache.get(probe);
            if (stats == null) {
                if (current.full) {
                    current.dropped.increment();
                    return null;
                }
                stats = current.register(probe, Thread.currentThread());
                if (stats != null && cache.size() < PulseSession.MAX_ROWS) {
                    cache.put(probe, stats);
                }
            }
            return stats;
        }
    }

    private static final class Frame {
        PulseSession session;
        Probe probe;
        PulseSession.Stats stats;
        long start;
        long cpuStart;
        long childWall;
        long childCpu;
    }
}
