package org.powernukkitx.scheduler;

import org.powernukkitx.Server;
import org.powernukkitx.utils.ThreadStore;
import org.powernukkitx.plugin.Plugin;
import org.powernukkitx.profiler.PulseProfiler;
import lombok.extern.slf4j.Slf4j;

import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * @author Nukkit Project Team
 */
@Slf4j
public abstract class AsyncTask implements Runnable {

    public static final Queue<AsyncTask> FINISHED_LIST = new ConcurrentLinkedQueue<>();

    private Object result;
    private int taskId;
    private boolean finished = false;
    private PulseProfiler.Probe pulseCompletion;

    void setPulsePlugin(Plugin plugin) {
        pulseCompletion = PulseProfiler.probe("task-completion", plugin == null ? "(unattributed)" : plugin.getName(),
                getClass().getName() + "#onCompletion", false);
    }

    @Override
    public void run() {
        this.result = null;
        this.onRun();
        this.finished = true;
        FINISHED_LIST.offer(this);
    }

    public boolean isFinished() {
        return this.finished;
    }

    public Object getResult() {
        return this.result;
    }

    public boolean hasResult() {
        return this.result != null;
    }

    public void setResult(Object result) {
        this.result = result;
    }

    public void setTaskId(int taskId) {
        this.taskId = taskId;
    }

    public int getTaskId() {
        return this.taskId;
    }

    public Object getFromThreadStore(String identifier) {
        return this.isFinished() ? null : ThreadStore.store.get(identifier);
    }

    public void saveToThreadStore(String identifier, Object value) {
        if (!this.isFinished()) {
            if (value == null) {
                ThreadStore.store.remove(identifier);
            } else {
                ThreadStore.store.put(identifier, value);
            }
        }
    }

    public abstract void onRun();

    public void onCompletion(Server server) {

    }

    public void cleanObject() {
        this.result = null;
        this.taskId = 0;
        this.finished = false;
    }

    public static void collectTask() {
        AsyncTask task;
        while ((task = FINISHED_LIST.poll()) != null) {
            PulseProfiler.Probe probe = task.pulseCompletion;
            long pulseToken = probe == null ? 0 : probe.begin();
            try {
                task.onCompletion(Server.getInstance());
            } catch (Exception e) {
                log.error("Exception while async task {} invoking onCompletion", task.getTaskId(), e);
            } finally {
                if (probe != null) {
                    probe.end(pulseToken);
                }
            }
        }
    }

}
