package org.powernukkitx.profiler;

import org.powernukkitx.Server;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import lombok.extern.slf4j.Slf4j;

import java.io.IOException;
import java.io.Reader;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

@Slf4j
final class PulseBridge {
    private static final Gson GSON = new Gson();
    private final Path directory;
    private final String bootId = UUID.randomUUID().toString();
    private final boolean cpu;
    private final ScheduledExecutorService publisher;
    private volatile Telemetry telemetry;
    private long nextTelemetryNanos;
    private String lastRequestId;
    private String commandError;
    private boolean ioFailed;

    private PulseBridge(Server server, Path directory, boolean cpu) {
        this.directory = directory;
        this.cpu = cpu;
        sampleMain(server);
        publisher = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "PNX Pulse Publisher");
            thread.setDaemon(true);
            return thread;
        });
        publisher.scheduleWithFixedDelay(this::publishSafely, 0, 1, TimeUnit.SECONDS);
    }

    static PulseBridge open(Server server) {
        Path config = Path.of(server.getDataPath(), "pnx-pulse.properties");
        if (!Files.isRegularFile(config)) {
            return null;
        }
        Properties properties = new Properties();
        try (Reader reader = Files.newBufferedReader(config, StandardCharsets.UTF_8)) {
            properties.load(reader);
            if (!Boolean.parseBoolean(properties.getProperty("enabled", "false"))) {
                return null;
            }
            boolean cpu = Boolean.parseBoolean(properties.getProperty("cpu-timing", "false"));
            if (cpu) {
                try {
                    cpu = PulseProfiler.THREADS.isCurrentThreadCpuTimeSupported();
                    if (cpu && !PulseProfiler.THREADS.isThreadCpuTimeEnabled()) {
                        PulseProfiler.THREADS.setThreadCpuTimeEnabled(true);
                    }
                } catch (SecurityException | UnsupportedOperationException exception) {
                    cpu = false;
                    log.warn("PNX Pulse CPU timings are unavailable", exception);
                }
            }
            Path directory = Path.of(server.getDataPath(), "pnx-pulse");
            Files.createDirectories(directory);
            log.info("PNX Pulse bridge enabled; capture is idle until requested from the panel");
            return new PulseBridge(server, directory, cpu);
        } catch (IOException | IllegalArgumentException exception) {
            log.warn("Could not start PNX Pulse; profiling remains disabled", exception);
            return null;
        }
    }

    void sampleMain(Server server) {
        long now = System.nanoTime();
        if (now >= nextTelemetryNanos) {
            nextTelemetryNanos = now + TimeUnit.SECONDS.toNanos(1);
            long[] ticks = server.getTickDurationsNanos();
            long count = 0;
            double sum = 0;
            for (long tick : ticks) {
                if (tick > 0) {
                    count++;
                    sum += tick;
                }
            }
            telemetry = new Telemetry(System.currentTimeMillis(), server.getTicksPerSecond(),
                    count == 0 ? 0 : sum / count / 1_000_000d, server.getNanosPerTick() / 1_000_000d,
                    server.getBaseTps(), server.isLevelThreadMode(), server.getOnlinePlayers().size());
        }
    }

    private void consumeCommand() throws IOException {
        Path path = directory.resolve("control.json");
        if (!Files.isRegularFile(path) || Files.size(path) > 4096) {
            return;
        }
        JsonObject command;
        try {
            command = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
            String requestId = command.get("requestId").getAsString();
            if (requestId.equals(lastRequestId) || !bootId.equals(command.get("bootId").getAsString())) {
                return;
            }
            long issuedAt = command.get("issuedAt").getAsLong();
            if (Math.abs(System.currentTimeMillis() - issuedAt) > 30_000) {
                return;
            }
            lastRequestId = requestId;
            commandError = null;
            switch (command.get("action").getAsString()) {
                case "start" -> {
                    int seconds = command.get("durationSeconds").getAsInt();
                    if (seconds < 15 || seconds > 300) {
                        commandError = "Capture duration must be between 15 and 300 seconds.";
                    } else {
                        PulseProfiler.capture(requestId, seconds, cpu);
                    }
                }
                case "stop" -> PulseProfiler.finish();
                default -> commandError = "Unknown command.";
            }
        } catch (RuntimeException exception) {
            // Wings can be writing this small file while it is read; retry on the next pass.
            commandError = "Incomplete or invalid control file.";
        }
    }

    private void publishSafely() {
        try {
            consumeCommand();
            writeSnapshot(false);
            ioFailed = false;
        } catch (IOException | RuntimeException exception) {
            PulseProfiler.finish();
            if (!ioFailed) {
                log.warn("PNX Pulse publishing failed; capture was stopped", exception);
                ioFailed = true;
            }
        }
    }

    private void writeSnapshot(boolean stopped) throws IOException {
        PulseSession session = PulseProfiler.current();
        if (session != null && !session.accepting()) {
            session.stop();
        }
        Map<String, Object> snapshot = new LinkedHashMap<>();
        snapshot.put("schemaVersion", 1);
        snapshot.put("bootId", bootId);
        snapshot.put("generatedAt", System.currentTimeMillis());
        snapshot.put("bridgeStopped", stopped);
        snapshot.put("telemetry", telemetry);
        snapshot.put("cpuTiming", cpu);
        snapshot.put("lastRequestId", lastRequestId);
        snapshot.put("commandError", commandError);
        if (session != null) {
            Map<String, Object> capture = new LinkedHashMap<>();
            capture.put("id", session.id);
            capture.put("active", session.accepting());
            capture.put("startedAt", session.startedAt);
            capture.put("durationSeconds", (session.deadlineNanos - session.startedNanos) / 1_000_000_000d);
            capture.put("elapsedSeconds", session.elapsedNanos() / 1_000_000_000d);
            capture.put("dropped", session.dropped.sum());
            capture.put("maxRows", PulseSession.MAX_ROWS);
            capture.put("rows", session.snapshot());
            snapshot.put("capture", capture);
        }
        var memory = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        snapshot.put("heapUsedBytes", memory.getUsed());
        snapshot.put("heapMaxBytes", memory.getMax());
        var os = ManagementFactory.getOperatingSystemMXBean();
        double processCpu = os instanceof com.sun.management.OperatingSystemMXBean extended
                ? extended.getProcessCpuLoad() : -1;
        snapshot.put("processCpuPercent", processCpu < 0 ? null : processCpu * 100);
        Path temporary = directory.resolve("snapshot.json.tmp");
        Files.writeString(temporary, GSON.toJson(snapshot), StandardCharsets.UTF_8);
        try {
            Files.move(temporary, directory.resolve("snapshot.json"),
                    StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temporary, directory.resolve("snapshot.json"), StandardCopyOption.REPLACE_EXISTING);
        }
    }

    void close() {
        publisher.shutdownNow();
        PulseProfiler.finish();
        try {
            if (publisher.awaitTermination(2, TimeUnit.SECONDS)) {
                writeSnapshot(true);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (IOException | RuntimeException exception) {
            log.warn("Could not write the final PNX Pulse snapshot", exception);
        }
    }

    private record Telemetry(long sampledAt, double tps, double mainMspt, double tickBudgetMs,
                             int targetTps, boolean levelThreads, int players) {
    }
}
