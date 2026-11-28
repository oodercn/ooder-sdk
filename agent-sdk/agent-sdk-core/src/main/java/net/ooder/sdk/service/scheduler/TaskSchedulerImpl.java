package net.ooder.sdk.service.scheduler;

import net.ooder.sdk.api.scheduler.TaskInfo;
import net.ooder.sdk.api.scheduler.TaskScheduler;
import net.ooder.sdk.api.scheduler.TaskStatus;
import net.ooder.sdk.api.storage.StorageService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

public class TaskSchedulerImpl implements TaskScheduler {

    private static final Logger log = LoggerFactory.getLogger(TaskSchedulerImpl.class);

    private static final long DEFAULT_TASK_TIMEOUT_MS = 300000;
    private static final long DEFAULT_HUNG_THRESHOLD_MS = 600000;
    private static final long WATCHDOG_INTERVAL_MS = 30000;
    private static final int CORE_POOL_SIZE = 4;

    private final ScheduledExecutorService executor;
    private final ExecutorService taskExecutor;
    private final Map<String, ScheduledTask> tasks;
    private final Map<String, ScheduledFuture<?>> futures;
    private final Map<String, Future<?>> runningFutures;
    private StorageService storage;
    private final AtomicBoolean running;
    private final ScheduledFuture<?> watchdogFuture;
    private final AtomicInteger hungTaskCount = new AtomicInteger(0);
    private final AtomicInteger timedOutTaskCount = new AtomicInteger(0);

    public TaskSchedulerImpl() {
        this.executor = Executors.newScheduledThreadPool(CORE_POOL_SIZE, new ThreadFactory() {
            private final AtomicInteger counter = new AtomicInteger(0);
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "TaskScheduler-worker-" + counter.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        });
        this.taskExecutor = Executors.newCachedThreadPool(new ThreadFactory() {
            private final AtomicInteger counter = new AtomicInteger(0);
            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "TaskRunner-" + counter.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        });
        this.tasks = new ConcurrentHashMap<String, ScheduledTask>();
        this.futures = new ConcurrentHashMap<String, ScheduledFuture<?>>();
        this.runningFutures = new ConcurrentHashMap<String, Future<?>>();
        this.running = new AtomicBoolean(true);

        this.watchdogFuture = executor.scheduleAtFixedRate(new Runnable() {
            @Override
            public void run() {
                checkForHungTasks();
            }
        }, WATCHDOG_INTERVAL_MS, WATCHDOG_INTERVAL_MS, TimeUnit.MILLISECONDS);

        log.info("TaskSchedulerImpl initialized with watchdog (interval={}ms, hungThreshold={}ms)",
                WATCHDOG_INTERVAL_MS, DEFAULT_HUNG_THRESHOLD_MS);
    }

    private static class ScheduledTask {
        TaskInfo info;
        Runnable task;

        ScheduledTask(TaskInfo info, Runnable task) {
            this.info = info;
            this.task = task;
        }
    }

    @Override
    public String schedule(Runnable task, long delayMs) {
        return schedule(null, task, delayMs);
    }

    @Override
    public String schedule(String name, Runnable task, long delayMs) {
        String taskId = "task_" + UUID.randomUUID().toString().substring(0, 8);

        TaskInfo info = new TaskInfo();
        info.setTaskId(taskId);
        info.setName(name != null ? name : taskId);
        info.setDelayMs(delayMs);
        info.setRecurring(false);
        info.setScheduledAt(System.currentTimeMillis() + delayMs);
        info.setTimeoutMs(DEFAULT_TASK_TIMEOUT_MS);
        info.setHungThresholdMs(DEFAULT_HUNG_THRESHOLD_MS);

        ScheduledTask scheduledTask = new ScheduledTask(info, task);
        tasks.put(taskId, scheduledTask);

        ScheduledFuture<?> future = executor.schedule(new Runnable() {
            @Override
            public void run() {
                executeTaskWithTimeout(taskId);
            }
        }, delayMs, TimeUnit.MILLISECONDS);
        futures.put(taskId, future);

        log.info("Scheduled task: {} (name={}) with delay: {}ms, timeout: {}ms",
                taskId, name, delayMs, info.getTimeoutMs());
        return taskId;
    }

    @Override
    public String scheduleAtFixedRate(Runnable task, long initialDelayMs, long periodMs) {
        return scheduleAtFixedRate(null, task, initialDelayMs, periodMs);
    }

    @Override
    public String scheduleAtFixedRate(String name, Runnable task, long initialDelayMs, long periodMs) {
        String taskId = "task_" + UUID.randomUUID().toString().substring(0, 8);

        TaskInfo info = new TaskInfo();
        info.setTaskId(taskId);
        info.setName(name != null ? name : taskId);
        info.setDelayMs(initialDelayMs);
        info.setPeriodMs(periodMs);
        info.setRecurring(true);
        info.setScheduledAt(System.currentTimeMillis() + initialDelayMs);
        info.setTimeoutMs(DEFAULT_TASK_TIMEOUT_MS);
        info.setHungThresholdMs(DEFAULT_HUNG_THRESHOLD_MS);

        ScheduledTask scheduledTask = new ScheduledTask(info, task);
        tasks.put(taskId, scheduledTask);

        ScheduledFuture<?> future = executor.scheduleAtFixedRate(new Runnable() {
            @Override
            public void run() {
                executeTaskWithTimeout(taskId);
            }
        }, initialDelayMs, periodMs, TimeUnit.MILLISECONDS);
        futures.put(taskId, future);

        log.info("Scheduled recurring task: {} (name={}) with period: {}ms, timeout: {}ms",
                taskId, name, periodMs, info.getTimeoutMs());
        return taskId;
    }

    @Override
    public String scheduleWithCron(Runnable task, String cronExpression) {
        return scheduleWithCron(null, task, cronExpression);
    }

    @Override
    public String scheduleWithCron(String name, Runnable task, String cronExpression) {
        String taskId = "task_" + UUID.randomUUID().toString().substring(0, 8);

        long delayMs = calculateCronDelay(cronExpression);

        TaskInfo info = new TaskInfo();
        info.setTaskId(taskId);
        info.setName(name != null ? name : taskId);
        info.setCronExpression(cronExpression);
        info.setRecurring(true);
        info.setScheduledAt(System.currentTimeMillis() + delayMs);
        info.setTimeoutMs(DEFAULT_TASK_TIMEOUT_MS);
        info.setHungThresholdMs(DEFAULT_HUNG_THRESHOLD_MS);

        ScheduledTask scheduledTask = new ScheduledTask(info, task);
        tasks.put(taskId, scheduledTask);

        scheduleCronTask(taskId, cronExpression);

        log.info("Scheduled cron task: {} (name={}) with expression: {}, timeout: {}ms",
                taskId, name, cronExpression, info.getTimeoutMs());
        return taskId;
    }

    private long calculateCronDelay(String cronExpression) {
        if (cronExpression == null || cronExpression.isEmpty()) {
            log.warn("Empty cron expression, using default delay");
            return 60000L;
        }

        try {
            String[] parts = cronExpression.trim().split("\\s+");
            if (parts.length < 5 || parts.length > 6) {
                log.warn("Invalid cron expression format: {}", cronExpression);
                return 60000L;
            }

            java.util.Calendar now = java.util.Calendar.getInstance();
            java.util.Calendar next = java.util.Calendar.getInstance();

            int second = parts.length == 6 ? parseCronPart(parts[0], 0, 59) : 0;
            int minute = parseCronPart(parts[parts.length == 6 ? 1 : 0], 0, 59);
            int hour = parseCronPart(parts[parts.length == 6 ? 2 : 1], 0, 23);
            int dayOfMonth = parseCronPart(parts[parts.length == 6 ? 3 : 2], 1, 31);
            int month = parseCronPart(parts[parts.length == 6 ? 4 : 3], 1, 12);
            int dayOfWeek = parseCronPart(parts[parts.length == 6 ? 5 : 4], 0, 6);

            next.set(java.util.Calendar.SECOND, second);
            next.set(java.util.Calendar.MINUTE, minute);
            next.set(java.util.Calendar.HOUR_OF_DAY, hour);

            if (next.getTimeInMillis() <= now.getTimeInMillis()) {
                next.add(java.util.Calendar.DAY_OF_MONTH, 1);
            }

            long delay = next.getTimeInMillis() - now.getTimeInMillis();

            log.debug("Cron expression '{}' next execution in {}ms", cronExpression, delay);
            return delay;

        } catch (Exception e) {
            log.warn("Failed to parse cron expression '{}': {}", cronExpression, e.getMessage());
            return 60000L;
        }
    }

    private int parseCronPart(String part, int min, int max) {
        if (part.equals("*")) {
            return min;
        }

        if (part.contains("/")) {
            String[] rangeParts = part.split("/");
            int step = Integer.parseInt(rangeParts[1]);
            return min + step;
        }

        if (part.contains("-")) {
            String[] rangeParts = part.split("-");
            return Integer.parseInt(rangeParts[0]);
        }

        if (part.contains(",")) {
            String[] values = part.split(",");
            return Integer.parseInt(values[0]);
        }

        return Integer.parseInt(part);
    }

    private void scheduleCronTask(String taskId, String cronExpression) {
        ScheduledTask scheduledTask = tasks.get(taskId);
        if (scheduledTask == null) return;

        long delayMs = calculateCronDelay(cronExpression);

        ScheduledFuture<?> oldFuture = futures.get(taskId);
        if (oldFuture != null && !oldFuture.isDone()) {
            oldFuture.cancel(false);
        }

        ScheduledFuture<?> future = executor.schedule(new Runnable() {
            @Override
            public void run() {
                executeTaskWithTimeout(taskId);
                if (tasks.containsKey(taskId) && scheduledTask.info.isRecurring()
                        && scheduledTask.info.getStatus() != TaskStatus.CANCELLED
                        && scheduledTask.info.getStatus() != TaskStatus.HUNG) {
                    scheduleCronTask(taskId, cronExpression);
                }
            }
        }, delayMs, TimeUnit.MILLISECONDS);
        futures.put(taskId, future);
    }

    private void executeTaskWithTimeout(String taskId) {
        ScheduledTask scheduledTask = tasks.get(taskId);
        if (scheduledTask == null) return;

        TaskInfo info = scheduledTask.info;
        if (info.getStatus() == TaskStatus.PAUSED) {
            log.debug("Task {} is paused, skipping execution", taskId);
            return;
        }

        if (info.getStatus() == TaskStatus.RUNNING) {
            log.warn("Task {} is already RUNNING (possible overlap), skipping. Running for {}ms",
                    taskId, info.getRunningDuration());
            return;
        }

        info.setStatus(TaskStatus.RUNNING);
        info.setExecutedAt(System.currentTimeMillis());
        info.setThreadName(Thread.currentThread().getName());
        info.incrementExecutionCount();

        log.info("Executing task: {} (name={}, execution #{}, timeout={}ms)",
                taskId, info.getName(), info.getExecutionCount(), info.getTimeoutMs());

        long timeoutMs = info.getTimeoutMs() > 0 ? info.getTimeoutMs() : DEFAULT_TASK_TIMEOUT_MS;

        Future<?> taskFuture = taskExecutor.submit(new Runnable() {
            @Override
            public void run() {
                try {
                    scheduledTask.task.run();
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }
        });
        runningFutures.put(taskId, taskFuture);

        try {
            taskFuture.get(timeoutMs, TimeUnit.MILLISECONDS);

            info.setStatus(info.isRecurring() ? TaskStatus.PENDING : TaskStatus.COMPLETED);
            info.setCompletedAt(System.currentTimeMillis());

            if (!info.isRecurring()) {
                tasks.remove(taskId);
                futures.remove(taskId);
            }

            runningFutures.remove(taskId);
            persistTask(info);

            log.info("Task {} completed successfully in {}ms", taskId,
                    info.getCompletedAt() - info.getExecutedAt());

        } catch (TimeoutException e) {
            taskFuture.cancel(true);
            runningFutures.remove(taskId);

            info.setStatus(TaskStatus.TIMED_OUT);
            info.setError("Task timed out after " + timeoutMs + "ms");
            info.setCompletedAt(System.currentTimeMillis());
            timedOutTaskCount.incrementAndGet();

            persistTask(info);
            log.error("Task {} TIMED OUT after {}ms (name={})", taskId, timeoutMs, info.getName());

            if (!info.isRecurring()) {
                tasks.remove(taskId);
                futures.remove(taskId);
            } else {
                info.setStatus(TaskStatus.PENDING);
            }

        } catch (ExecutionException e) {
            runningFutures.remove(taskId);
            Throwable cause = e.getCause() != null ? e.getCause() : e;

            info.setStatus(TaskStatus.FAILED);
            info.setError(cause.getMessage());
            info.setCompletedAt(System.currentTimeMillis());

            persistTask(info);
            log.error("Task {} FAILED (name={}): {}", taskId, info.getName(), cause.getMessage());

            if (!info.isRecurring()) {
                tasks.remove(taskId);
                futures.remove(taskId);
            } else {
                info.setStatus(TaskStatus.PENDING);
            }

        } catch (InterruptedException e) {
            runningFutures.remove(taskId);
            Thread.currentThread().interrupt();

            info.setStatus(TaskStatus.CANCELLED);
            info.setCompletedAt(System.currentTimeMillis());

            persistTask(info);
            log.warn("Task {} interrupted (name={})", taskId, info.getName());
        }
    }

    private void checkForHungTasks() {
        if (!running.get()) return;

        try {
            int hungCount = 0;
            int runningCount = 0;

            for (ScheduledTask scheduledTask : tasks.values()) {
                TaskInfo info = scheduledTask.info;
                if (info.getStatus() == TaskStatus.RUNNING) {
                    runningCount++;
                    if (info.isPotentiallyHung()) {
                        hungCount++;
                        long duration = info.getRunningDuration();
                        log.error("[WATCHDOG] HUNG TASK DETECTED: {} (name={}) running for {}ms (threshold={}ms, thread={})",
                                info.getTaskId(), info.getName(), duration,
                                info.getHungThresholdMs(), info.getThreadName());

                        markTaskAsHung(info);
                    }
                }
            }

            if (runningCount > 0 || hungCount > 0) {
                log.info("[WATCHDOG] Status: {} total tasks, {} running, {} hung (cumulative), {} timed_out (cumulative)",
                        tasks.size(), runningCount, hungTaskCount.get(), timedOutTaskCount.get());
            }
        } catch (Exception e) {
            log.error("[WATCHDOG] Error during hung task check", e);
        }
    }

    private void markTaskAsHung(TaskInfo info) {
        info.setStatus(TaskStatus.HUNG);
        info.setError("Task marked as HUNG by watchdog after running for " + info.getRunningDuration() + "ms");
        info.setCompletedAt(System.currentTimeMillis());
        hungTaskCount.incrementAndGet();

        Future<?> runningFuture = runningFutures.remove(info.getTaskId());
        if (runningFuture != null && !runningFuture.isDone()) {
            runningFuture.cancel(true);
            log.info("[WATCHDOG] Cancelled hung task future: {}", info.getTaskId());
        }

        ScheduledFuture<?> scheduledFuture = futures.remove(info.getTaskId());
        if (scheduledFuture != null && !scheduledFuture.isDone()) {
            scheduledFuture.cancel(false);
        }

        tasks.remove(info.getTaskId());

        persistTask(info);
    }

    private void persistTask(TaskInfo info) {
        if (storage != null) {
            try {
                storage.saveAsync("task:" + info.getTaskId(), info);
            } catch (Exception e) {
                log.warn("Failed to persist task: {}", info.getTaskId(), e);
            }
        }
    }

    @Override
    public CompletableFuture<String> scheduleAsync(Runnable task, long delayMs) {
        return CompletableFuture.supplyAsync(() -> schedule(task, delayMs));
    }

    @Override
    public void cancel(String taskId) {
        log.info("Cancelling task: {}", taskId);

        Future<?> runningFuture = runningFutures.remove(taskId);
        if (runningFuture != null && !runningFuture.isDone()) {
            runningFuture.cancel(true);
        }

        ScheduledFuture<?> future = futures.remove(taskId);
        if (future != null) {
            future.cancel(false);
        }

        ScheduledTask scheduledTask = tasks.remove(taskId);
        if (scheduledTask != null) {
            scheduledTask.info.setStatus(TaskStatus.CANCELLED);
            scheduledTask.info.setCompletedAt(System.currentTimeMillis());
            persistTask(scheduledTask.info);
        }

        log.info("Task cancelled: {}", taskId);
    }

    @Override
    public boolean pause(String taskId) {
        ScheduledTask scheduledTask = tasks.get(taskId);
        if (scheduledTask == null) {
            return false;
        }

        TaskStatus currentStatus = scheduledTask.info.getStatus();
        if (currentStatus == TaskStatus.RUNNING) {
            log.warn("Cannot pause RUNNING task: {} (use cancel instead)", taskId);
            return false;
        }

        if (currentStatus == TaskStatus.PAUSED) {
            return true;
        }

        scheduledTask.info.setStatus(TaskStatus.PAUSED);
        log.info("Task paused: {} (name={})", taskId, scheduledTask.info.getName());
        return true;
    }

    @Override
    public boolean resume(String taskId) {
        ScheduledTask scheduledTask = tasks.get(taskId);
        if (scheduledTask == null) {
            return false;
        }

        if (scheduledTask.info.getStatus() != TaskStatus.PAUSED) {
            return false;
        }

        scheduledTask.info.setStatus(TaskStatus.PENDING);
        log.info("Task resumed: {} (name={})", taskId, scheduledTask.info.getName());
        return true;
    }

    @Override
    public TaskStatus getStatus(String taskId) {
        ScheduledTask scheduledTask = tasks.get(taskId);
        return scheduledTask != null ? scheduledTask.info.getStatus() : null;
    }

    @Override
    public TaskInfo getTaskInfo(String taskId) {
        ScheduledTask scheduledTask = tasks.get(taskId);
        return scheduledTask != null ? scheduledTask.info : null;
    }

    @Override
    public List<TaskInfo> getAllTasks() {
        List<TaskInfo> result = new ArrayList<TaskInfo>();
        for (ScheduledTask task : tasks.values()) {
            result.add(task.info);
        }
        return result;
    }

    @Override
    public List<TaskInfo> getTasksByStatus(TaskStatus status) {
        List<TaskInfo> result = new ArrayList<TaskInfo>();
        for (ScheduledTask task : tasks.values()) {
            if (task.info.getStatus() == status) {
                result.add(task.info);
            }
        }
        return result;
    }

    public List<TaskInfo> getHungTasks() {
        return getTasksByStatus(TaskStatus.HUNG);
    }

    public List<TaskInfo> getTimedOutTasks() {
        return getTasksByStatus(TaskStatus.TIMED_OUT);
    }

    public int getHungTaskCount() {
        return hungTaskCount.get();
    }

    public int getTimedOutTaskCount() {
        return timedOutTaskCount.get();
    }

    @Override
    public int getTaskCount() {
        return tasks.size();
    }

    @Override
    public void enablePersistence(StorageService storage) {
        this.storage = storage;
        log.info("Task persistence enabled");
    }

    @Override
    public void recoverTasks() {
        if (storage == null) {
            log.warn("Storage not configured, cannot recover tasks");
            return;
        }

        log.info("Recovering persisted tasks...");
        List<String> taskKeys = storage.listKeys("task:");
        int recoveredCount = 0;
        int hungRecoveredCount = 0;

        for (String key : taskKeys) {
            try {
                TaskInfo info = storage.load(key, TaskInfo.class).orElse(null);
                if (info == null) continue;

                if (info.getStatus() == TaskStatus.COMPLETED
                        || info.getStatus() == TaskStatus.CANCELLED) {
                    continue;
                }

                if (info.getStatus() == TaskStatus.HUNG
                        || info.getStatus() == TaskStatus.TIMED_OUT) {
                    log.warn("Recovering {} task: {} (name={}) - resetting to PENDING",
                            info.getStatus(), info.getTaskId(), info.getName());
                    info.setStatus(TaskStatus.PENDING);
                    info.setError("Recovered from " + info.getStatus() + " state");
                    hungRecoveredCount++;
                }

                if (info.getStatus() == TaskStatus.RUNNING) {
                    log.warn("Recovering RUNNING task: {} (name={}) - was likely hung, resetting to PENDING",
                            info.getTaskId(), info.getName());
                    info.setStatus(TaskStatus.PENDING);
                    info.setError("Recovered from RUNNING state after restart");
                    hungRecoveredCount++;
                }

                String taskId = info.getTaskId();

                Runnable placeholderTask = new Runnable() {
                    @Override
                    public void run() {
                        log.info("Recovered task executed: {}", taskId);
                    }
                };

                ScheduledTask scheduledTask = new ScheduledTask(info, placeholderTask);
                tasks.put(taskId, scheduledTask);

                long delay = info.getScheduledTime() - System.currentTimeMillis();
                if (delay < 0) {
                    delay = 0;
                }

                ScheduledFuture<?> future = executor.schedule(new Runnable() {
                    @Override
                    public void run() {
                        executeTaskWithTimeout(taskId);
                    }
                }, delay, TimeUnit.MILLISECONDS);
                futures.put(taskId, future);
                info.setStatus(TaskStatus.SCHEDULED);

                recoveredCount++;
                log.info("Recovered and rescheduled task: {} (name={})", taskId, info.getName());

            } catch (Exception e) {
                log.warn("Failed to recover task: {}", key, e);
            }
        }

        log.info("Task recovery completed: {} tasks recovered ({} were HUNG/RUNNING/TIMED_OUT)",
                recoveredCount, hungRecoveredCount);
    }

    @Override
    public void shutdown() {
        log.info("Shutting down TaskScheduler (hungTasks={}, timedOutTasks={})",
                hungTaskCount.get(), timedOutTaskCount.get());
        running.set(false);

        if (watchdogFuture != null) {
            watchdogFuture.cancel(false);
        }

        for (Future<?> future : runningFutures.values()) {
            if (!future.isDone()) {
                future.cancel(true);
            }
        }

        for (ScheduledFuture<?> future : futures.values()) {
            future.cancel(false);
        }

        executor.shutdown();
        taskExecutor.shutdown();

        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
            if (!taskExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                taskExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            taskExecutor.shutdownNow();
        }

        tasks.clear();
        futures.clear();
        runningFutures.clear();
        log.info("TaskScheduler shutdown complete");
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }
}
