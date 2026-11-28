package net.ooder.scene.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import jakarta.annotation.PreDestroy;
import java.util.concurrent.*;

/**
 * 统一的调度执行器管理器 — 替代分散的 Thread.sleep() 调用。
 *
 * <p>提供两种替代方案：</p>
 * <ul>
 *   <li>{@link #scheduleDelayed(String, long, Runnable)} — 替代简单延迟（Thread.sleep(n)）</li>
 *   <li>{@link #scheduleWithFixedDelay(String, long, long, Runnable)} — 替代轮询等待场景</li>
 * </ul>
 *
 * <p>所有调度共享同一个 ScheduledExecutorService，统一生命周期管理。</p>
 *
 * @author ooder Team
 * @since 2.5.0
 */
@Component
public class SceneScheduledExecutorManager {

    private static final Logger log = LoggerFactory.getLogger(SceneScheduledExecutorManager.class);

    private final ScheduledExecutorService scheduler;

    public SceneScheduledExecutorManager() {
        this.scheduler = Executors.newScheduledThreadPool(
            Runtime.getRuntime().availableProcessors(),
            r -> {
                Thread t = new Thread(r, "scene-scheduled-executor");
                t.setDaemon(true);
                return t;
            });
        log.info("[SceneScheduledExecutorManager] Initialized with {} threads", Runtime.getRuntime().availableProcessors());
    }

    /**
     * 替代 Thread.sleep(delayMs) — 使用 CompletableFuture.delayedExecutor 实现非阻塞延迟。
     *
     * @param taskName 任务名称（用于日志）
     * @param delayMs  延迟毫秒数
     * @param action   延迟后执行的动作
     * @return CompletableFuture，可进一步链式处理
     */
    public CompletableFuture<Void> scheduleDelayed(String taskName, long delayMs, Runnable action) {
        log.debug("[SceneScheduledExecutor] Scheduling delayed task '{}': {}ms", taskName, delayMs);
        CompletableFuture<Void> future = new CompletableFuture<>();
        scheduler.schedule(() -> {
            try {
                action.run();
                future.complete(null);
            } catch (Exception e) {
                log.error("[SceneScheduledExecutor] Delayed task '{}' failed: {}", taskName, e.getMessage());
                future.completeExceptionally(e);
            }
        }, delayMs, TimeUnit.MILLISECONDS);
        return future;
    }

    /**
     * 替代轮询等待场景 — 使用 ScheduledExecutorService.scheduleWithFixedDelay。
     *
     * @param taskName     任务名称（用于日志）
     * @param initialDelayMs 初始延迟毫秒数
     * @param delayMs      每次执行间延迟毫秒数
     * @param action       每次执行的动作
     * @return ScheduledFuture，可用来取消调度
     */
    public ScheduledFuture<?> scheduleWithFixedDelay(String taskName, long initialDelayMs, long delayMs, Runnable action) {
        log.debug("[SceneScheduledExecutor] Scheduling periodic task '{}': initial={}ms, delay={}ms", taskName, initialDelayMs, delayMs);
        return scheduler.scheduleWithFixedDelay(() -> {
            try {
                action.run();
            } catch (Exception e) {
                log.error("[SceneScheduledExecutor] Periodic task '{}' failed: {}", taskName, e.getMessage());
            }
        }, initialDelayMs, delayMs, TimeUnit.MILLISECONDS);
    }

    /**
     * 简单延迟执行（阻塞等待模式） — 替代 Thread.sleep + 后续操作。
     * 使用场景：需要在当前线程中等待一段时间后继续执行。
     *
     * @param delayMs 延迟毫秒数
     * @throws InterruptedException 如果等待被中断
     */
    public void sleep(long delayMs) throws InterruptedException {
        log.debug("[SceneScheduledExecutor] Managed sleep: {}ms", delayMs);
        TimeUnit.MILLISECONDS.sleep(delayMs);
    }

    /**
     * 获取底层 ScheduledExecutorService（高级用法）
     */
    public ScheduledExecutorService getScheduler() {
        return scheduler;
    }

    @PreDestroy
    public void shutdown() {
        log.info("[SceneScheduledExecutorManager] Shutting down...");
        scheduler.shutdown();
        try {
            if (!scheduler.awaitTermination(10, TimeUnit.SECONDS)) {
                scheduler.shutdownNow();
                log.warn("[SceneScheduledExecutorManager] Forced shutdown after 10s timeout");
            }
        } catch (InterruptedException e) {
            scheduler.shutdownNow();
            Thread.currentThread().interrupt();
        }
    }
}
