package net.ooder.skills.sync.event;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class EventListenerRegistry {

    private static final Logger log = LoggerFactory.getLogger(EventListenerRegistry.class);
    
    private final List<SyncEventListener> listeners;
    
    public EventListenerRegistry() {
        this.listeners = new CopyOnWriteArrayList<>();
    }
    
    public void addListener(SyncEventListener listener) {
        if (listener != null && !listeners.contains(listener)) {
            listeners.add(listener);
        }
    }
    
    public void removeListener(SyncEventListener listener) {
        listeners.remove(listener);
    }
    
    public void notifyListeners(SyncEvent event) {
        for (SyncEventListener listener : listeners) {
            try {
                if (listener.supports(event.getType())) {
                    listener.onEvent(event);
                }
            } catch (Exception e) {
                log.error("Error notifying listener for event {}: {}", event.getType(), e.getMessage());
            }
        }
    }
    
    public int getListenerCount() {
        return listeners.size();
    }
    
    public void clear() {
        listeners.clear();
    }
}
