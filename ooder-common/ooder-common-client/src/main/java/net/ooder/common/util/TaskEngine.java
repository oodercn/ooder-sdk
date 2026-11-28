package net.ooder.common.util;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

public class TaskEngine {

    private static final Logger logger = Logger.getLogger(TaskEngine.class.getName());

    public static final int HIGH_PRIORITY = 2;
    public static final int MEDIUM_PRIORITY = 1;
    public static final int LOW_PRIORITY = 0;

    private static final long DEFAULT_TASK_TIMEOUT_MS = 300000;
    private static final long WATCHDOG_INTERVAL_MS = 60000;
    private static final long HUNG_THRESHOLD_MS = 600000;

    private static PriorityQueue taskQueue = null;
    private static ThreadGroup threadGroup;
    private static TaskEngineWorker[] workers = null;
    private static Timer taskTimer = null;
    private static Object lock = new Object();
    private static long newWorkerTimestamp = currentTime();
    private static long busyTimestamp = currentTime();

    private static final Map<String, TrackedTask> runningTasks = new ConcurrentHashMap<>();
    private static final AtomicLong taskIdCounter = new AtomicLong(0);
    private static final ScheduledExecutorService watchdogExecutor =
            Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
                @Override
                public Thread newThread(Runnable r) {
                    Thread t = new Thread(r, "TaskEngine-Watchdog");
                    t.setDaemon(true);
                    return t;
                }
            });

    static {
        taskTimer = new Timer(true);
        taskQueue = new PriorityQueue();
        threadGroup = new ThreadGroup("Task Engine Workers");
        workers = new TaskEngineWorker[5];
        for (int i = 0; i < workers.length; i++) {
            workers[i] = new TaskEngineWorker("Task Engine Worker " + i);
            workers[i].setDaemon(true);
            workers[i].start();
        }

        watchdogExecutor.scheduleAtFixedRate(new Runnable() {
            @Override
            public void run() {
                checkForHungTasks();
            }
        }, WATCHDOG_INTERVAL_MS, WATCHDOG_INTERVAL_MS, TimeUnit.MILLISECONDS);
    }

    private TaskEngine() {
    }

    public static void addTask(Runnable task) {
        addTask(MEDIUM_PRIORITY, task);
    }

    public static void addTask(int priority, Runnable task) {
        synchronized (lock) {
            taskQueue.enqueue(priority, task);
            lock.notify();
        }
    }

    public static String addTimedTask(Runnable task, long timeoutMs) {
        return addTimedTask(MEDIUM_PRIORITY, task, timeoutMs);
    }

    public static String addTimedTask(int priority, Runnable task, long timeoutMs) {
        String taskId = "te_" + taskIdCounter.incrementAndGet();
        TimedRunnable timedTask = new TimedRunnable(taskId, task, timeoutMs);
        addTask(priority, timedTask);
        return taskId;
    }

    public static TimerTask scheduleTask(Runnable task, Date date) {
        return scheduleTask(MEDIUM_PRIORITY, task, date);
    }

    public static TimerTask scheduleTask(int priority, Runnable task, Date date) {
        TimerTask timerTask = new ScheduledTask(priority, task);
        taskTimer.schedule(timerTask, date);
        return timerTask;
    }

    public static TimerTask scheduleTask(Runnable task, long delay, long period) {
        return scheduleTask(MEDIUM_PRIORITY, task, delay, period);
    }

    public static TimerTask scheduleTask(int priority, Runnable task, long delay, long period) {
        TimerTask timerTask = new ScheduledTask(priority, task);
        taskTimer.scheduleAtFixedRate(timerTask, delay, period);
        return timerTask;
    }

    public static TimerTask scheduleTimedTask(Runnable task, long delay, long period, long timeoutMs) {
        return scheduleTimedTask(MEDIUM_PRIORITY, task, delay, period, timeoutMs);
    }

    public static TimerTask scheduleTimedTask(int priority, Runnable task, long delay, long period, long timeoutMs) {
        String taskId = "te_scheduled_" + taskIdCounter.incrementAndGet();
        TimedRunnable timedTask = new TimedRunnable(taskId, task, timeoutMs);
        TimerTask timerTask = new ScheduledTask(priority, timedTask);
        taskTimer.scheduleAtFixedRate(timerTask, delay, period);
        return timerTask;
    }

    public static int getRunningTaskCount() {
        return runningTasks.size();
    }

    public static List<Map<String, Object>> getRunningTaskInfo() {
        List<Map<String, Object>> result = new ArrayList<>();
        for (Map.Entry<String, TrackedTask> entry : runningTasks.entrySet()) {
            Map<String, Object> info = new HashMap<>();
            TrackedTask tracked = entry.getValue();
            info.put("taskId", entry.getKey());
            info.put("threadName", tracked.threadName);
            info.put("startTime", tracked.startTime);
            info.put("runningMs", System.currentTimeMillis() - tracked.startTime);
            info.put("timeoutMs", tracked.timeoutMs);
            info.put("timedOut", tracked.timeoutMs > 0 &&
                    (System.currentTimeMillis() - tracked.startTime) > tracked.timeoutMs);
            result.add(info);
        }
        return result;
    }

    public static int getQueueSize() {
        return taskQueue.size();
    }

    public static int getWorkerCount() {
        return workers.length;
    }

    private static void trackTask(String taskId, long timeoutMs) {
        TrackedTask tracked = new TrackedTask();
        tracked.taskId = taskId;
        tracked.threadName = Thread.currentThread().getName();
        tracked.startTime = System.currentTimeMillis();
        tracked.timeoutMs = timeoutMs;
        runningTasks.put(taskId, tracked);
    }

    private static void untrackTask(String taskId) {
        runningTasks.remove(taskId);
    }

    private static void checkForHungTasks() {
        try {
            long now = System.currentTimeMillis();
            List<String> hungTaskIds = new ArrayList<>();

            for (Map.Entry<String, TrackedTask> entry : runningTasks.entrySet()) {
                TrackedTask tracked = entry.getValue();
                long runningMs = now - tracked.startTime;

                if (runningMs > HUNG_THRESHOLD_MS) {
                    logger.log(Level.WARNING,
                            "[TaskEngine-Watchdog] HUNG TASK: {0} on thread {1} running for {2}ms",
                            new Object[]{entry.getKey(), tracked.threadName, runningMs});
                    hungTaskIds.add(entry.getKey());
                } else if (tracked.timeoutMs > 0 && runningMs > tracked.timeoutMs) {
                    logger.log(Level.WARNING,
                            "[TaskEngine-Watchdog] TIMED OUT TASK: {0} on thread {1} running for {2}ms (timeout={3}ms)",
                            new Object[]{entry.getKey(), tracked.threadName, runningMs, tracked.timeoutMs});
                }
            }

            for (String taskId : hungTaskIds) {
                runningTasks.remove(taskId);
            }

            if (!runningTasks.isEmpty()) {
                logger.log(Level.INFO,
                        "[TaskEngine-Watchdog] Status: {0} running tasks, {1} queue size, {2} workers",
                        new Object[]{runningTasks.size(), taskQueue.size(), workers.length});
            }
        } catch (Exception e) {
            logger.log(Level.SEVERE, "[TaskEngine-Watchdog] Error during check", e);
        }
    }

    private static Runnable nextTask() {
        synchronized (lock) {
            while (taskQueue.isEmpty()) {
                try {
                    lock.wait();
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }

            boolean busy = taskQueue.size() > Math.ceil(workers.length / 2);
            if (busy) {
                busyTimestamp = currentTime();
                addWorker();
            } else {
                removeWorker();
            }

            return (Runnable) taskQueue.dequeue();
        }
    }

    private static void addWorker() {
        if (workers.length < 30 && currentTime() > newWorkerTimestamp + 2000) {
            int newSize = workers.length + 1;
            int lastIndex = newSize - 1;
            TaskEngineWorker[] newWorkers = new TaskEngineWorker[newSize];
            for (int i = 0; i < workers.length; i++) {
                newWorkers[i] = workers[i];
            }
            newWorkers[lastIndex] = new TaskEngineWorker("Task Engine Worker " + lastIndex);
            newWorkers[lastIndex].setDaemon(true);
            newWorkers[lastIndex].start();
            workers = newWorkers;
            newWorkerTimestamp = currentTime();
        }
    }

    private static void removeWorker() {
        if (workers.length > 3 && currentTime() > busyTimestamp + Constants.SECOND * 5) {
            workers[workers.length - 1].stopWorker();
            int newSize = workers.length - 1;
            TaskEngineWorker[] newWorkers = new TaskEngineWorker[newSize];
            for (int i = 0; i < newSize; i++) {
                newWorkers[i] = workers[i];
            }
            workers = newWorkers;
            busyTimestamp = currentTime();
        }
    }

    private static long currentTime() {
        return System.currentTimeMillis();
    }

    private static class TrackedTask {
        String taskId;
        String threadName;
        long startTime;
        long timeoutMs;
    }

    private static class TimedRunnable implements Runnable {
        private final String taskId;
        private final Runnable delegate;
        private final long timeoutMs;

        TimedRunnable(String taskId, Runnable delegate, long timeoutMs) {
            this.taskId = taskId;
            this.delegate = delegate;
            this.timeoutMs = timeoutMs > 0 ? timeoutMs : DEFAULT_TASK_TIMEOUT_MS;
        }

        @Override
        public void run() {
            trackTask(taskId, timeoutMs);
            try {
                delegate.run();
            } catch (Exception e) {
                logger.log(Level.WARNING, "Task " + taskId + " threw exception", e);
            } finally {
                untrackTask(taskId);
            }
        }
    }

    private static class TaskEngineWorker extends Thread {

        private volatile boolean done = false;

        public TaskEngineWorker(String name) {
            super(threadGroup, name);
        }

        public void stopWorker() {
            done = true;
            this.interrupt();
        }

        public void run() {
            while (!done) {
                try {
                    Runnable task = nextTask();
                    if (task == null) continue;

                    long startMs = System.currentTimeMillis();
                    task.run();
                    long elapsedMs = System.currentTimeMillis() - startMs;

                    if (elapsedMs > DEFAULT_TASK_TIMEOUT_MS) {
                        logger.log(Level.WARNING,
                                "Task on thread {0} took {1}ms (exceeds {2}ms threshold)",
                                new Object[]{getName(), elapsedMs, DEFAULT_TASK_TIMEOUT_MS});
                    }
                } catch (Exception e) {
                    logger.log(Level.WARNING, "TaskEngine worker error on " + getName(), e);
                }
            }
        }
    }

    private static class ScheduledTask extends TimerTask {

        private int priority;
        private Runnable task;

        public ScheduledTask(int priority, Runnable task) {
            this.priority = priority;
            this.task = task;
        }

        public void run() {
            addTask(priority, task);
        }
    }

    private static class PriorityQueue {

        private LinkedList high = new LinkedList();
        private LinkedList medium = new LinkedList();
        private LinkedList low = new LinkedList();

        public void enqueue(int priority, Object object) {
            if (priority > HIGH_PRIORITY) {
                priority = HIGH_PRIORITY;
            } else if (priority < LOW_PRIORITY) {
                priority = LOW_PRIORITY;
            }
            switch (priority) {
                case HIGH_PRIORITY:
                    high.addFirst(object);
                    break;
                case MEDIUM_PRIORITY:
                    medium.addFirst(object);
                    break;
                case LOW_PRIORITY:
                    low.addFirst(object);
                    break;
            }
        }

        public boolean isEmpty() {
            return high.isEmpty() && medium.isEmpty() && low.isEmpty();
        }

        public int size() {
            return high.size() + medium.size() + low.size();
        }

        public Object dequeue() {
            Object object = null;
            if (!high.isEmpty()) {
                object = high.removeLast();
            } else if (!medium.isEmpty()) {
                object = medium.removeLast();
            } else if (!low.isEmpty()) {
                object = low.removeLast();
            } else {
                throw new NoSuchElementException("Queue is empty.");
            }
            if (!low.isEmpty()) {
                medium.addFirst(low.removeLast());
            }
            if (!medium.isEmpty()) {
                high.addFirst(medium.removeLast());
            }
            return object;
        }
    }
}
