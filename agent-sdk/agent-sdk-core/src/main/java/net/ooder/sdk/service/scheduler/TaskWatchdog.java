package net.ooder.sdk.service.scheduler;

import net.ooder.sdk.api.scheduler.TaskInfo;
import net.ooder.sdk.api.scheduler.TaskStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

public class TaskWatchdog {

    private static final Logger log = LoggerFactory.getLogger(TaskWatchdog.class);

    private static final long DEFAULT_CHECK_INTERVAL_MS = 30000;
    private static final long DEFAULT_HUNG_THRESHOLD_MS = 600000;
    private static final long DEFAULT_TIMEOUT_MS = 300000;
    private static final int MAX_ALERT_HISTORY = 100;

    private static TaskWatchdog instance;

    private final ScheduledExecutorService watchdogExecutor;
    private final Map<String, WatchedTask> watchedTasks;
    private final List<AlertRecord> alertHistory;
    private final AtomicBoolean running;
    private final AtomicInteger totalHungDetected;
    private final AtomicInteger totalTimeoutDetected;
    private final AtomicLong lastCheckTime;
    private final long checkIntervalMs;
    private final long hungThresholdMs;

    private final List<TaskHealthListener> listeners = new CopyOnWriteArrayList<>();

    public static synchronized TaskWatchdog getInstance() {
        if (instance == null || !instance.running.get()) {
            instance = new TaskWatchdog();
        }
        return instance;
    }

    public TaskWatchdog() {
        this(DEFAULT_CHECK_INTERVAL_MS, DEFAULT_HUNG_THRESHOLD_MS);
    }

    public TaskWatchdog(long checkIntervalMs, long hungThresholdMs) {
        this.checkIntervalMs = checkIntervalMs;
        this.hungThresholdMs = hungThresholdMs;
        this.watchedTasks = new ConcurrentHashMap<>();
        this.alertHistory = new CopyOnWriteArrayList<>();
        this.running = new AtomicBoolean(false);
        this.totalHungDetected = new AtomicInteger(0);
        this.totalTimeoutDetected = new AtomicInteger(0);
        this.lastCheckTime = new AtomicLong(0);
        this.watchdogExecutor = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
            private final AtomicInteger counter = new AtomicInteger(0);
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "TaskWatchdog-" + counter.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        });
        start();
    }

    public void start() {
        if (running.compareAndSet(false, true)) {
            watchdogExecutor.scheduleAtFixedRate(new Runnable() {
                @Override
                public void run() {
                    performHealthCheck();
                }
            }, checkIntervalMs, checkIntervalMs, TimeUnit.MILLISECONDS);
            log.info("TaskWatchdog started (checkInterval={}ms, hungThreshold={}ms)",
                    checkIntervalMs, hungThresholdMs);
        }
    }

    public void stop() {
        if (running.compareAndSet(true, false)) {
            watchdogExecutor.shutdown();
            try {
                if (!watchdogExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                    watchdogExecutor.shutdownNow();
                }
            } catch (InterruptedException e) {
                watchdogExecutor.shutdownNow();
            }
            log.info("TaskWatchdog stopped (hungDetected={}, timeoutDetected={})",
                    totalHungDetected.get(), totalTimeoutDetected.get());
        }
    }

    public String registerTask(String name, long timeoutMs) {
        return registerTask(name, timeoutMs, hungThresholdMs);
    }

    public String registerTask(String name, long timeoutMs, long taskHungThresholdMs) {
        String taskId = "wd_" + UUID.randomUUID().toString().substring(0, 8);
        WatchedTask watched = new WatchedTask();
        watched.taskId = taskId;
        watched.name = name;
        watched.timeoutMs = timeoutMs > 0 ? timeoutMs : DEFAULT_TIMEOUT_MS;
        watched.hungThresholdMs = taskHungThresholdMs > 0 ? taskHungThresholdMs : hungThresholdMs;
        watched.startTime = System.currentTimeMillis();
        watched.lastHeartbeat = System.currentTimeMillis();
        watched.status = TaskStatus.RUNNING;
        watchedTasks.put(taskId, watched);
        log.debug("TaskWatchdog registered: {} (name={}, timeout={}ms)", taskId, name, timeoutMs);
        return taskId;
    }

    public void heartbeat(String taskId) {
        WatchedTask watched = watchedTasks.get(taskId);
        if (watched != null) {
            watched.lastHeartbeat = System.currentTimeMillis();
        }
    }

    public void completeTask(String taskId) {
        WatchedTask watched = watchedTasks.remove(taskId);
        if (watched != null) {
            watched.status = TaskStatus.COMPLETED;
            watched.completedTime = System.currentTimeMillis();
            log.debug("TaskWatchdog completed: {} (name={}, duration={}ms)",
                    taskId, watched.name, watched.completedTime - watched.startTime);
        }
    }

    public void failTask(String taskId, String error) {
        WatchedTask watched = watchedTasks.remove(taskId);
        if (watched != null) {
            watched.status = TaskStatus.FAILED;
            watched.error = error;
            watched.completedTime = System.currentTimeMillis();
        }
    }

    public void cancelTask(String taskId) {
        WatchedTask watched = watchedTasks.remove(taskId);
        if (watched != null) {
            watched.status = TaskStatus.CANCELLED;
            watched.completedTime = System.currentTimeMillis();
        }
    }

    public void addListener(TaskHealthListener listener) {
        listeners.add(listener);
    }

    public void removeListener(TaskHealthListener listener) {
        listeners.remove(listener);
    }

    private void performHealthCheck() {
        if (!running.get()) return;

        lastCheckTime.set(System.currentTimeMillis());
        long now = System.currentTimeMillis();
        int runningCount = 0;
        int hungCount = 0;
        int timeoutCount = 0;
        int stalledCount = 0;

        for (Map.Entry<String, WatchedTask> entry : watchedTasks.entrySet()) {
            WatchedTask watched = entry.getValue();
            if (watched.status != TaskStatus.RUNNING) continue;

            runningCount++;
            long runningMs = now - watched.startTime;
            long heartbeatMs = now - watched.lastHeartbeat;

            if (runningMs > watched.hungThresholdMs) {
                hungCount++;
                handleHungTask(entry.getKey(), watched, runningMs);
            } else if (runningMs > watched.timeoutMs) {
                timeoutCount++;
                handleTimeoutTask(entry.getKey(), watched, runningMs);
            } else if (heartbeatMs > watched.timeoutMs / 2 && heartbeatMs > 60000) {
                stalledCount++;
                log.warn("[TaskWatchdog] STALLED TASK: {} (name={}) no heartbeat for {}ms",
                        entry.getKey(), watched.name, heartbeatMs);
            }
        }

        if (runningCount > 0) {
            log.info("[TaskWatchdog] Health check: {} running, {} hung, {} timeout, {} stalled, total_hung={}, total_timeout={}",
                    runningCount, hungCount, timeoutCount, stalledCount,
                    totalHungDetected.get(), totalTimeoutDetected.get());
        }
    }

    private void handleHungTask(String taskId, WatchedTask watched, long runningMs) {
        totalHungDetected.incrementAndGet();
        watched.status = TaskStatus.HUNG;
        watched.error = "Task marked as HUNG after running for " + runningMs + "ms";
        watched.completedTime = System.currentTimeMillis();

        AlertRecord alert = new AlertRecord();
        alert.taskId = taskId;
        alert.taskName = watched.name;
        alert.alertType = AlertType.HUNG;
        alert.message = "Task HUNG: " + watched.name + " running for " + runningMs + "ms";
        alert.timestamp = System.currentTimeMillis();
        addAlert(alert);

        log.error("[TaskWatchdog] HUNG TASK: {} (name={}) running for {}ms (threshold={}ms)",
                taskId, watched.name, runningMs, watched.hungThresholdMs);

        for (TaskHealthListener listener : listeners) {
            try {
                listener.onTaskHung(taskId, watched.name, runningMs);
            } catch (Exception e) {
                log.warn("Listener error on onTaskHung", e);
            }
        }

        watchedTasks.remove(taskId);
    }

    private void handleTimeoutTask(String taskId, WatchedTask watched, long runningMs) {
        totalTimeoutDetected.incrementAndGet();

        AlertRecord alert = new AlertRecord();
        alert.taskId = taskId;
        alert.taskName = watched.name;
        alert.alertType = AlertType.TIMEOUT;
        alert.message = "Task TIMEOUT: " + watched.name + " running for " + runningMs + "ms (timeout=" + watched.timeoutMs + "ms)";
        alert.timestamp = System.currentTimeMillis();
        addAlert(alert);

        log.warn("[TaskWatchdog] TIMEOUT TASK: {} (name={}) running for {}ms (timeout={}ms)",
                taskId, watched.name, runningMs, watched.timeoutMs);

        for (TaskHealthListener listener : listeners) {
            try {
                listener.onTaskTimeout(taskId, watched.name, runningMs);
            } catch (Exception e) {
                log.warn("Listener error on onTaskTimeout", e);
            }
        }
    }

    private void addAlert(AlertRecord alert) {
        alertHistory.add(alert);
        while (alertHistory.size() > MAX_ALERT_HISTORY) {
            alertHistory.remove(0);
        }
    }

    public Map<String, Object> getHealthReport() {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("running", running.get());
        report.put("watchedTaskCount", watchedTasks.size());
        report.put("totalHungDetected", totalHungDetected.get());
        report.put("totalTimeoutDetected", totalTimeoutDetected.get());
        report.put("lastCheckTime", lastCheckTime.get());
        report.put("checkIntervalMs", checkIntervalMs);
        report.put("hungThresholdMs", hungThresholdMs);

        List<Map<String, Object>> runningTaskList = new ArrayList<>();
        for (Map.Entry<String, WatchedTask> entry : watchedTasks.entrySet()) {
            WatchedTask w = entry.getValue();
            Map<String, Object> taskInfo = new LinkedHashMap<>();
            taskInfo.put("taskId", entry.getKey());
            taskInfo.put("name", w.name);
            taskInfo.put("runningMs", System.currentTimeMillis() - w.startTime);
            taskInfo.put("lastHeartbeatMs", System.currentTimeMillis() - w.lastHeartbeat);
            taskInfo.put("timeoutMs", w.timeoutMs);
            taskInfo.put("hungThresholdMs", w.hungThresholdMs);
            runningTaskList.add(taskInfo);
        }
        report.put("runningTasks", runningTaskList);

        List<Map<String, Object>> recentAlerts = new ArrayList<>();
        int start = Math.max(0, alertHistory.size() - 10);
        for (int i = start; i < alertHistory.size(); i++) {
            AlertRecord a = alertHistory.get(i);
            Map<String, Object> alertInfo = new LinkedHashMap<>();
            alertInfo.put("taskId", a.taskId);
            alertInfo.put("taskName", a.taskName);
            alertInfo.put("type", a.alertType);
            alertInfo.put("message", a.message);
            alertInfo.put("timestamp", a.timestamp);
            recentAlerts.add(alertInfo);
        }
        report.put("recentAlerts", recentAlerts);

        return report;
    }

    public List<AlertRecord> getAlertHistory() {
        return new ArrayList<>(alertHistory);
    }

    public boolean isRunning() {
        return running.get();
    }

    private static class WatchedTask {
        String taskId;
        String name;
        long timeoutMs;
        long hungThresholdMs;
        long startTime;
        volatile long lastHeartbeat;
        volatile TaskStatus status;
        String error;
        Long completedTime;
    }

    public static class AlertRecord {
        public String taskId;
        public String taskName;
        public AlertType alertType;
        public String message;
        public long timestamp;
    }

    public enum AlertType {
        HUNG, TIMEOUT, STALLED, RECOVERED
    }

    public interface TaskHealthListener {
        void onTaskHung(String taskId, String taskName, long runningMs);
        void onTaskTimeout(String taskId, String taskName, long runningMs);
    }
}
