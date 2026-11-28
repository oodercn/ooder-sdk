package net.ooder.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

public class UnifiedEventSubscriber {

    private static final Logger log = LoggerFactory.getLogger(UnifiedEventSubscriber.class);

    private final ConcurrentHashMap<String, CopyOnWriteArrayList<Consumer<UnifiedEvent>>> categorySubscribers = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, CopyOnWriteArrayList<Consumer<UnifiedEvent>>> typedSubscribers = new ConcurrentHashMap<>();
    private final CopyOnWriteArrayList<Consumer<UnifiedEvent>> globalSubscribers = new CopyOnWriteArrayList<>();

    public void subscribe(String category, Consumer<UnifiedEvent> subscriber) {
        categorySubscribers.computeIfAbsent(category, k -> new CopyOnWriteArrayList<>()).add(subscriber);
    }

    public void subscribe(String category, String eventType, Consumer<UnifiedEvent> subscriber) {
        String key = category + ":" + eventType;
        typedSubscribers.computeIfAbsent(key, k -> new CopyOnWriteArrayList<>()).add(subscriber);
    }

    public void subscribeGlobal(Consumer<UnifiedEvent> subscriber) {
        globalSubscribers.add(subscriber);
    }

    public void unsubscribe(String category, Consumer<UnifiedEvent> subscriber) {
        CopyOnWriteArrayList<Consumer<UnifiedEvent>> list = categorySubscribers.get(category);
        if (list != null) { list.remove(subscriber); }
    }

    public void unsubscribe(String category, String eventType, Consumer<UnifiedEvent> subscriber) {
        String key = category + ":" + eventType;
        CopyOnWriteArrayList<Consumer<UnifiedEvent>> list = typedSubscribers.get(key);
        if (list != null) { list.remove(subscriber); }
    }

    public void dispatch(UnifiedEvent event) {
        if (event == null) return;

        for (Consumer<UnifiedEvent> subscriber : globalSubscribers) {
            try { subscriber.accept(event); } catch (Exception e) {
                log.error("[UnifiedEventSubscriber] global subscriber error: {}", e.getMessage());
            }
        }

        String category = event.getCategory();
        if (category != null) {
            CopyOnWriteArrayList<Consumer<UnifiedEvent>> catList = categorySubscribers.get(category);
            if (catList != null) {
                for (Consumer<UnifiedEvent> subscriber : catList) {
                    try { subscriber.accept(event); } catch (Exception e) {
                        log.error("[UnifiedEventSubscriber] category subscriber error: {}", e.getMessage());
                    }
                }
            }
        }

        String eventType = event.getEventType();
        if (category != null && eventType != null) {
            String typedKey = category + ":" + eventType;
            CopyOnWriteArrayList<Consumer<UnifiedEvent>> typList = typedSubscribers.get(typedKey);
            if (typList != null) {
                for (Consumer<UnifiedEvent> subscriber : typList) {
                    try { subscriber.accept(event); } catch (Exception e) {
                        log.error("[UnifiedEventSubscriber] typed subscriber error: {}", e.getMessage());
                    }
                }
            }
        }
    }

    public List<Consumer<UnifiedEvent>> getCategorySubscribers(String category) {
        return categorySubscribers.getOrDefault(category, new CopyOnWriteArrayList<>());
    }

    public List<Consumer<UnifiedEvent>> getTypedSubscribers(String category, String eventType) {
        String key = category + ":" + eventType;
        return typedSubscribers.getOrDefault(key, new CopyOnWriteArrayList<>());
    }

    public Map<String, CopyOnWriteArrayList<Consumer<UnifiedEvent>>> getCategorySubscriptions() {
        return new ConcurrentHashMap<>(categorySubscribers);
    }

    public Map<String, CopyOnWriteArrayList<Consumer<UnifiedEvent>>> getTypedSubscriptions() {
        return new ConcurrentHashMap<>(typedSubscribers);
    }

    public int getGlobalSubscriberCount() {
        return globalSubscribers.size();
    }
}
