package net.ooder.scene.core.context.event;

import net.ooder.sdk.context.ContextEvent;
import net.ooder.sdk.context.ContextEventListener;
import net.ooder.sdk.context.ContextMetrics;
import net.ooder.scene.core.context.metrics.ContextAuditLog;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ContextEventBus {

    private static final Logger log = LoggerFactory.getLogger(ContextEventBus.class);
    private static final ContextEventBus INSTANCE = new ContextEventBus();

    private final List<ContextEventListener> listeners = new CopyOnWriteArrayList<>();
    private final ConcurrentHashMap<String, ConcurrentLinkedQueue<ContextEvent>> eventHistory = new ConcurrentHashMap<>();
    private final ExecutorService asyncExecutor = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "context-event-bus");
        t.setDaemon(true);
        return t;
    });

    private static final int MAX_HISTORY_PER_CONTEXT = 100;

    public static ContextEventBus getInstance() {
        return INSTANCE;
    }

    public void registerListener(ContextEventListener listener) {
        listeners.add(listener);
        log.info("[EventBus] Listener registered: {} (order={})", listener.getClass().getSimpleName(), listener.getOrder());
    }

    public boolean removeListener(ContextEventListener listener) {
        return listeners.remove(listener);
    }

    public void publish(ContextEvent event) {
        if (event == null) return;

        recordEvent(event);
        ContextMetrics.getInstance().recordEvent(event.getType().name());

        ContextAuditLog.getInstance().log(event.getContextId(), "EVENT",
            event.getType().name(), event.getData() != null ? event.getData().toString() : "",
            buildAuditMetadata(event));

        log.debug("[EventBus] {} : ctx={} {}", event.getType(), event.getContextId(),
            event.getData() != null && !event.getData().isEmpty() ? event.getData() : "");

        for (ContextEventListener listener : listeners) {
            try {
                asyncExecutor.submit(() -> {
                    try {
                        listener.onContextEvent(event);
                    } catch (Exception e) {
                        log.error("[EventBus] Listener {} failed: {}", listener.getClass().getSimpleName(), e.getMessage());
                    }
                });
            } catch (Exception e) {
                log.error("[EventBus] Failed to submit event to listener {}: {}", listener.getClass().getSimpleName(), e.getMessage());
            }
        }
    }

    public void publishSync(ContextEvent event) {
        if (event == null) return;

        recordEvent(event);
        ContextMetrics.getInstance().recordEvent(event.getType().name());

        for (ContextEventListener listener : listeners) {
            try {
                listener.onContextEvent(event);
            } catch (Exception e) {
                log.error("[EventBus] Sync listener {} failed: {}", listener.getClass().getSimpleName(), e.getMessage());
            }
        }
    }

    public List<ContextEvent> getEventHistory(String contextId) {
        ConcurrentLinkedQueue<ContextEvent> queue = eventHistory.get(contextId);
        if (queue == null) return java.util.Collections.emptyList();
        return new java.util.ArrayList<>(queue);
    }

    public String getEventTraceReport(String contextId) {
        List<ContextEvent> events = getEventHistory(contextId);
        if (events.isEmpty()) return "No events for context: " + contextId;

        StringBuilder sb = new StringBuilder();
        sb.append("=== Event Trace for Context: ").append(contextId).append(" ===\n");
        for (ContextEvent event : events) {
            sb.append("  ").append(event.getTimestamp()).append(" | ");
            sb.append(event.getType());
            if (event.getData() != null && !event.getData().isEmpty()) {
                sb.append(" | ").append(event.getData());
            }
            sb.append("\n");
        }
        return sb.toString();
    }

    public int getListenerCount() {
        return listeners.size();
    }

    public void clearHistory(String contextId) {
        eventHistory.remove(contextId);
    }

    private void recordEvent(ContextEvent event) {
        eventHistory.computeIfAbsent(event.getContextId(), k -> new ConcurrentLinkedQueue<>())
                .add(event);

        ConcurrentLinkedQueue<ContextEvent> queue = eventHistory.get(event.getContextId());
        while (queue != null && queue.size() > MAX_HISTORY_PER_CONTEXT) {
            queue.poll();
        }
    }

    private ContextAuditLog.AuditMetadata buildAuditMetadata(ContextEvent event) {
        ContextAuditLog.AuditMetadata meta = new ContextAuditLog.AuditMetadata();
        if (event.getData() != null) {
            Object attachmentId = event.getData().get("attachmentId");
            if (attachmentId != null) meta.attachmentId = attachmentId.toString();
            Object originalTokens = event.getData().get("originalTokens");
            if (originalTokens instanceof Number) meta.originalTokens = ((Number) originalTokens).intValue();
            Object compressedTokens = event.getData().get("compressedTokens");
            if (compressedTokens instanceof Number) meta.resultTokens = ((Number) compressedTokens).intValue();
        }
        return meta;
    }
}
