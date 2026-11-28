package net.ooder.event;

import java.util.function.Consumer;

public interface UnifiedEventBus {

    void publish(UnifiedEvent event);

    void publishLocal(UnifiedEvent event);

    void publishCluster(UnifiedEvent event);

    void subscribe(String category, String eventType, Consumer<UnifiedEvent> subscriber);

    void subscribe(String category, Consumer<UnifiedEvent> subscriber);

    void unsubscribe(String category, String eventType, Consumer<UnifiedEvent> subscriber);

    void registerClusterEndpoint(String endpointPath);

    String getNodeId();

    boolean isClusterAvailable();
}
