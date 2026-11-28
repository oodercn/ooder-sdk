package net.ooder.scene.group.bus;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * SceneGroup 间通讯总线。
 *
 * <p>区别于 ContextEventBus / SceneEventBus（Pub/Sub 单向广播），本总线提供：</p>
 * <ul>
 *   <li>点对点投递（sourceGroupId → targetGroupId）</li>
 *   <li>广播投递（targetGroupId="*"）</li>
 *   <li>每个 SceneGroup 注册独立的 MessageHandler</li>
 *   <li>消息 traceId/correlationId/causationId 三级因果链</li>
 * </ul>
 *
 * <p>实现：基于内存 ConcurrentHashMap，同步分发（异步可由调用方包装 ExecutorService）。</p>
 */
@Component
public class SceneGroupMessageBus {

    private static final Logger log = LoggerFactory.getLogger(SceneGroupMessageBus.class);

    /** groupId -> handlers */
    private final Map<String, List<SceneGroupMessageHandler>> handlers = new ConcurrentHashMap<>();

    /** 全局广播订阅者 */
    private final List<SceneGroupMessageHandler> globalHandlers = new CopyOnWriteArrayList<>();

    /**
     * 订阅指定场景组的消息。
     */
    public void subscribe(String groupId, SceneGroupMessageHandler handler) {
        if (groupId == null || handler == null) return;
        handlers.computeIfAbsent(groupId, k -> new CopyOnWriteArrayList<>()).add(handler);
        log.info("[SG-Bus] 订阅: groupId={}, handler={}", groupId, handler.getClass().getSimpleName());
    }

    /**
     * 订阅全局广播消息。
     */
    public void subscribeGlobal(SceneGroupMessageHandler handler) {
        if (handler == null) return;
        globalHandlers.add(handler);
        log.info("[SG-Bus] 全局订阅: handler={}", handler.getClass().getSimpleName());
    }

    public void unsubscribe(String groupId, SceneGroupMessageHandler handler) {
        List<SceneGroupMessageHandler> list = handlers.get(groupId);
        if (list != null) list.remove(handler);
    }

    /**
     * 取消全局广播订阅。
     */
    public void unsubscribeGlobal(SceneGroupMessageHandler handler) {
        if (handler != null) {
            globalHandlers.remove(handler);
            log.info("[SG-Bus] 取消全局订阅: handler={}", handler.getClass().getSimpleName());
        }
    }

    /**
     * 发送消息：根据 targetGroupId 路由到具体 handler 或广播到所有 handler。
     *
     * @return 消息ID
     */
    public String send(SceneGroupMessage message) {
        if (message == null) throw new IllegalArgumentException("message is null");
        if (message.isExpired()) {
            log.warn("[SG-Bus] 消息已过期，丢弃: messageId={}", message.getMessageId());
            return message.getMessageId();
        }

        log.info("[SG-Bus] 投递: messageId={}, source={} -> target={}, eventType={}, traceId={}, priority={}",
            message.getMessageId(), message.getSourceGroupId(), message.getTargetGroupId(),
            message.getEventType(), message.getTraceId(), message.getPriority());

        // 1. 全局广播订阅者（按优先级排序后投递）
        List<SceneGroupMessageHandler> sortedGlobals = new ArrayList<>(globalHandlers);
        sortedGlobals.sort((a, b) -> Integer.compare(
            getHandlerPriority(b), getHandlerPriority(a))); // 高优先级先执行
        for (SceneGroupMessageHandler h : sortedGlobals) {
            safeHandle(h, message);
        }

        // 2. 广播 or 点对点
        if (message.isBroadcast()) {
            for (Map.Entry<String, List<SceneGroupMessageHandler>> e : handlers.entrySet()) {
                if (e.getKey().equals(message.getSourceGroupId())) continue; // 不发给自己
                for (SceneGroupMessageHandler h : e.getValue()) {
                    safeHandle(h, message);
                }
            }
        } else {
            List<SceneGroupMessageHandler> list = handlers.get(message.getTargetGroupId());
            if (list == null || list.isEmpty()) {
                log.debug("[SG-Bus] 目标组无订阅者: targetGroupId={}", message.getTargetGroupId());
            } else {
                for (SceneGroupMessageHandler h : list) {
                    safeHandle(h, message);
                }
            }
        }

        return message.getMessageId();
    }

    private void safeHandle(SceneGroupMessageHandler handler, SceneGroupMessage message) {
        try {
            handler.handle(message);
        } catch (Exception e) {
            log.warn("[SG-Bus] handler执行异常(非致命): handler={}, messageId={}, error={}",
                handler.getClass().getSimpleName(), message.getMessageId(), e.getMessage());
        }
    }

    /**
     * 获取 handler 的优先级（默认 0，子类可覆盖）。
     */
    private int getHandlerPriority(SceneGroupMessageHandler handler) {
        // 当前所有 handler 优先级相同，未来可扩展为 handler 自带优先级
        return 0;
    }

    public int getSubscriberCount(String groupId) {
        List<SceneGroupMessageHandler> list = handlers.get(groupId);
        return list == null ? 0 : list.size();
    }
}
