package org.powernukkitx.scheduler;

import org.powernukkitx.plugin.Plugin;
import org.powernukkitx.profiler.PulseProfiler;
import lombok.extern.slf4j.Slf4j;

/**
 * @author MagicDroidX
 */
@Slf4j
public class TaskHandler {
    private final int taskId;
    private final boolean asynchronous;

    private final Plugin plugin;
    private final Runnable task;
    private final PulseProfiler.Probe pulseProbe;

    private int delay;
    private int period;

    private int lastRunTick;
    private int nextRunTick;

    private boolean cancelled;

    public TaskHandler(Plugin plugin, Runnable task, int taskId, boolean asynchronous) {
        this.asynchronous = asynchronous;
        this.plugin = plugin;
        this.task = task;
        this.taskId = taskId;
        this.pulseProbe = PulseProfiler.probe("task", plugin == null ? "(unattributed)" : plugin.getName(),
                task.getClass().getName() + " #" + taskId, asynchronous);
        if (task instanceof AsyncTask asyncTask) {
            asyncTask.setPulsePlugin(plugin);
        }
    }

    public boolean isCancelled() {
        return this.cancelled;
    }

    public int getNextRunTick() {
        return this.nextRunTick;
    }

    public void setNextRunTick(int nextRunTick) {
        this.nextRunTick = nextRunTick;
    }

    public int getTaskId() {
        return this.taskId;
    }

    public Runnable getTask() {
        return this.task;
    }

    public int getDelay() {
        return this.delay;
    }

    public boolean isDelayed() {
        return this.delay > 0;
    }

    public boolean isRepeating() {
        return this.period > 0;
    }

    public int getPeriod() {
        return this.period;
    }

    public Plugin getPlugin() {
        return plugin;
    }

    public int getLastRunTick() {
        return lastRunTick;
    }

    public void setLastRunTick(int lastRunTick) {
        this.lastRunTick = lastRunTick;
    }

    public void cancel() {
        if (!this.isCancelled() && this.task instanceof Task) {
            ((Task) this.task).onCancel();
        }
        this.cancelled = true;
    }

    public void run(int currentTick) {
        long pulseToken = pulseProbe.begin();
        try {
            setLastRunTick(currentTick);
            getTask().run();
        } catch (RuntimeException ex) {
            log.error("Exception while invoking run", ex);
        } finally {
            pulseProbe.end(pulseToken);
        }
    }

    void runAsync() {
        long pulseToken = pulseProbe.begin();
        try {
            task.run();
        } finally {
            pulseProbe.end(pulseToken);
        }
    }

    public boolean isAsynchronous() {
        return asynchronous;
    }

    public void setDelay(int delay) {
        this.delay = delay;
    }

    public void setPeriod(int period) {
        this.period = period;
    }

}
