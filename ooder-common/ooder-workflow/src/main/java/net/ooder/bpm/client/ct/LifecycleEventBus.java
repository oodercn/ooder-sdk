package net.ooder.bpm.client.ct;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * 流程生命周期事件总线 — 引擎间解耦通信的核心。
 *
 * <p><b>架构定位（ARCH-005）：</b></p>
 * <blockquote>
 * 替代原 {@code CtWorkflowClientServiceImpl} 命令式调用各引擎的 routeTo/split/combine，<br>
 * 改为事件驱动模式：{@code workflowEngine} 发布事件 → 各引擎通过 {@code subscribe} 订阅。<br>
 * <b>新增引擎只需 subscribe，无需修改 WorkflowClientServiceImpl。</b>
 * </blockquote>
 *
 * <p><b>核心原则：</b></p>
 * <ul>
 *   <li>1. 同步发布 — 事件在发布线程内同步执行，保证事务一致性</li>
 *   <li>2. 降级隔离 — 单个订阅者失败不影响其他订阅者（catch + log）</li>
 *   <li>3. 有序执行 — 订阅者按注册顺序执行（dataEngine → fileEngine → rightEngine）</li>
 *   <li>4. 线程安全 — CopyOnWriteArrayList 保证并发安全</li>
 * </ul>
 *
 * <p><b>典型用法：</b></p>
 * <pre>
 * // 引擎订阅（在 init 时注册）
 * eventBus.subscribe(this::onRouteTo);  // dataEngine
 * eventBus.subscribe(this::onRouteTo);  // fileEngine
 *
 * // workflowEngine 发布事件
 * eventBus.publish(LifecycleEvent.routeTo(activityInstId, activityDefId, processInstId, ctx));
 * </pre>
 */
public class LifecycleEventBus {

    /** 订阅者列表（线程安全，保证并发安全） */
    private final List<Consumer<LifecycleEvent>> subscribers = new CopyOnWriteArrayList<>();

    /**
     * 订阅生命周期事件。
     *
     * @param subscriber 事件消费者（通常为引擎的 onXxxEvent 方法引用）
     */
    public void subscribe(Consumer<LifecycleEvent> subscriber) {
        if (subscriber != null) {
            subscribers.add(subscriber);
        }
    }

    /**
     * 取消订阅。
     */
    public void unsubscribe(Consumer<LifecycleEvent> subscriber) {
        if (subscriber != null) {
            subscribers.remove(subscriber);
        }
    }

    /**
     * 发布生命周期事件 — 同步通知所有订阅者。
     *
     * <p>降级隔离：单个订阅者失败不影响其他订阅者，仅记录日志。
     * 这保证了 dataEngine 失败时 fileEngine 仍能执行。</p>
     *
     * @param event 生命周期事件
     */
    public void publish(LifecycleEvent event) {
        if (event == null) return;

        for (Consumer<LifecycleEvent> subscriber : subscribers) {
            try {
                subscriber.accept(event);
            } catch (Exception e) {
                // 降级隔离：记录失败但不中断其他订阅者
                System.err.println("[LifecycleEventBus] Subscriber failed for event " +
                        event.getType() + ": " + e.getMessage());
            }
        }
    }

    /**
     * 获取当前订阅者数量（用于测试和监控）。
     */
    public int getSubscriberCount() {
        return subscribers.size();
    }

    /**
     * 清空所有订阅者（仅用于测试）。
     */
    public void clear() {
        subscribers.clear();
    }
}
