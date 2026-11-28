package net.ooder.event;

import java.io.Serializable;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public class UnifiedEvent implements Serializable {

    private static final long serialVersionUID = 1L;

    public enum DeliveryMode {
        LOCAL_ONLY,
        CLUSTER_BROADCAST,
        CLUSTER_TARGETED
    }

    public static final class Category {
        public static final String VFS = "VFS";
        public static final String BPM = "BPM";
        public static final String CLUSTER = "CLUSTER";
        public static final String CUSTOM = "CUSTOM";
        public static final String COMPILE = "COMPILE";
    }

    public static final class CompileEventType {
        public static final String COMPILE_RESULT = "COMPILE_RESULT";
        public static final String COMPILE_SKIPPED = "COMPILE_SKIPPED";
        public static final String COMPILE_BATCH = "COMPILE_BATCH";
    }

    public static final class VfsEventType {
        public static final String FOLDER = "FOLDER";
        public static final String FILE = "FILE";
        public static final String FILE_VERSION = "FILE_VERSION";
        public static final String FILE_OBJECT = "FILE_OBJECT";
    }

    public static final class BpmEventType {
        public static final String PROCESS = "BPM_PROCESS";
        public static final String ACTIVITY = "BPM_ACTIVITY";
        public static final String BPD = "BPM_BPD";
        public static final String RIGHT = "BPM_RIGHT";
    }

    public static final class ClusterEventType {
        public static final String SERVER = "CLUSTER_SERVER";
        public static final String SERVICE = "CLUSTER_SERVICE";
        public static final String NODE = "CLUSTER_NODE";
    }

    public static final class VfsAction {
        public static final String CREATED = "CREATED";
        public static final String UPDATED = "UPDATED";
        public static final String DELETED = "DELETED";
        public static final String MOVED = "MOVED";
        public static final String CHILDREN_CHANGED = "CHILDREN_CHANGED";
        public static final String STATE_CHANGED = "STATE_CHANGED";
        public static final String VERSION_CREATED = "VERSION_CREATED";
        public static final String LOCKED = "LOCKED";
        public static final String UNLOCKED = "UNLOCKED";
        public static final String RECYCLED = "RECYCLED";
    }

    public static final class BpmProcessAction {
        public static final String STARTING = "STARTING";
        public static final String STARTED = "STARTED";
        public static final String SAVING = "SAVING";
        public static final String SAVED = "SAVED";
        public static final String SUSPENDING = "SUSPENDING";
        public static final String SUSPENDED = "SUSPENDED";
        public static final String RESUMING = "RESUMING";
        public static final String RESUMED = "RESUMED";
        public static final String ABORTING = "ABORTING";
        public static final String ABORTED = "ABORTED";
        public static final String COMPLETING = "COMPLETING";
        public static final String COMPLETED = "COMPLETED";
        public static final String DELETING = "DELETING";
        public static final String DELETED = "DELETED";
    }

    public static final class ClusterServerAction {
        public static final String STARTING = "STARTING";
        public static final String STARTED = "STARTED";
        public static final String STOPPING = "STOPPING";
        public static final String STOPPED = "STOPPED";
        public static final String ACTIVATING = "ACTIVATING";
        public static final String ACTIVATED = "ACTIVATED";
        public static final String FREEZING = "FREEZING";
        public static final String FREEZED = "FREEZED";
    }

    private String eventId;
    private String eventType;
    private String category;
    private String source;
    private String sourceNodeId;
    private Map<String, Object> payload;
    private Map<String, Object> metadata;
    private DeliveryMode deliveryMode;
    private String targetNodeId;
    private String targetFilter;
    private long timestamp;
    private String dedupKey;

    public UnifiedEvent() {
        this.eventId = UUID.randomUUID().toString().replace("-", "");
        this.timestamp = System.currentTimeMillis();
        this.deliveryMode = DeliveryMode.CLUSTER_BROADCAST;
    }

    public UnifiedEvent(String eventType, String category, String source) {
        this();
        this.eventType = eventType;
        this.category = category;
        this.source = source;
    }

    public static UnifiedEvent folderEvent(String source, String path, String action) {
        UnifiedEvent event = new UnifiedEvent(VfsEventType.FOLDER, Category.VFS, source);
        event.setPayloadEntry("path", path);
        event.setPayloadEntry("action", action);
        event.setDedupKey("VFS:FOLDER:" + path + ":" + action);
        return event;
    }

    public static UnifiedEvent fileEvent(String source, String path, String action) {
        UnifiedEvent event = new UnifiedEvent(VfsEventType.FILE, Category.VFS, source);
        event.setPayloadEntry("path", path);
        event.setPayloadEntry("action", action);
        event.setDedupKey("VFS:FILE:" + path + ":" + action);
        return event;
    }

    public static UnifiedEvent fileVersionEvent(String source, String path, String action) {
        UnifiedEvent event = new UnifiedEvent(VfsEventType.FILE_VERSION, Category.VFS, source);
        event.setPayloadEntry("path", path);
        event.setPayloadEntry("action", action);
        event.setDedupKey("VFS:FILE_VERSION:" + path + ":" + action);
        return event;
    }

    public static UnifiedEvent fileObjectEvent(String source, String path, String action) {
        UnifiedEvent event = new UnifiedEvent(VfsEventType.FILE_OBJECT, Category.VFS, source);
        event.setPayloadEntry("path", path);
        event.setPayloadEntry("action", action);
        event.setDedupKey("VFS:FILE_OBJECT:" + path + ":" + action);
        return event;
    }

    public static UnifiedEvent bpmProcessEvent(String source, String processId, String action) {
        UnifiedEvent event = new UnifiedEvent(BpmEventType.PROCESS, Category.BPM, source);
        event.setPayloadEntry("processId", processId);
        event.setPayloadEntry("action", action);
        event.setDedupKey("BPM:PROCESS:" + processId + ":" + action);
        return event;
    }

    public static UnifiedEvent bpmActivityEvent(String source, String activityId, String action) {
        UnifiedEvent event = new UnifiedEvent(BpmEventType.ACTIVITY, Category.BPM, source);
        event.setPayloadEntry("activityId", activityId);
        event.setPayloadEntry("action", action);
        event.setDedupKey("BPM:ACTIVITY:" + activityId + ":" + action);
        return event;
    }

    public static UnifiedEvent bpmRightEvent(String source, String rightId, String action) {
        UnifiedEvent event = new UnifiedEvent(BpmEventType.RIGHT, Category.BPM, source);
        event.setPayloadEntry("rightId", rightId);
        event.setPayloadEntry("action", action);
        event.setDedupKey("BPM:RIGHT:" + rightId + ":" + action);
        return event;
    }

    public static UnifiedEvent clusterServerEvent(String source, String serverId, String action) {
        UnifiedEvent event = new UnifiedEvent(ClusterEventType.SERVER, Category.CLUSTER, source);
        event.setPayloadEntry("serverId", serverId);
        event.setPayloadEntry("action", action);
        event.setDedupKey("CLUSTER:SERVER:" + serverId + ":" + action);
        return event;
    }

    public static UnifiedEvent clusterServiceEvent(String source, String serviceId, String action) {
        UnifiedEvent event = new UnifiedEvent(ClusterEventType.SERVICE, Category.CLUSTER, source);
        event.setPayloadEntry("serviceId", serviceId);
        event.setPayloadEntry("action", action);
        event.setDedupKey("CLUSTER:SERVICE:" + serviceId + ":" + action);
        return event;
    }

    public static UnifiedEvent clusterNodeEvent(String source, String nodeId, String action) {
        UnifiedEvent event = new UnifiedEvent(ClusterEventType.NODE, Category.CLUSTER, source);
        event.setPayloadEntry("nodeId", nodeId);
        event.setPayloadEntry("action", action);
        event.setDedupKey("CLUSTER:NODE:" + nodeId + ":" + action);
        return event;
    }

    public static UnifiedEvent customEvent(String source, String category, String eventType, Map<String, Object> payload) {
        UnifiedEvent event = new UnifiedEvent(eventType, category, source);
        if (payload != null) { event.getPayload().putAll(payload); }
        return event;
    }

    public static UnifiedEvent compileResultEvent(String source, String projectName, String className, boolean success, Map<String, Object> details) {
        UnifiedEvent event = new UnifiedEvent(CompileEventType.COMPILE_RESULT, Category.COMPILE, source);
        event.setPayloadEntry("projectName", projectName);
        event.setPayloadEntry("className", className);
        event.setPayloadEntry("success", success);
        if (details != null) { event.getPayload().putAll(details); }
        event.setDedupKey("COMPILE:RESULT:" + projectName + ":" + className + ":" + System.currentTimeMillis());
        return event;
    }

    public String getEventId() { return eventId; }
    public void setEventId(String eventId) { this.eventId = eventId; }

    public String getEventType() { return eventType; }
    public void setEventType(String eventType) { this.eventType = eventType; }

    public String getCategory() { return category; }
    public void setCategory(String category) { this.category = category; }

    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }

    public String getSourceNodeId() { return sourceNodeId; }
    public void setSourceNodeId(String sourceNodeId) { this.sourceNodeId = sourceNodeId; }

    public Map<String, Object> getPayload() {
        if (payload == null) { payload = new HashMap<>(); }
        return payload;
    }
    public void setPayload(Map<String, Object> payload) { this.payload = payload; }
    public void setPayloadEntry(String key, Object value) { getPayload().put(key, value); }

    public Map<String, Object> getMetadata() {
        if (metadata == null) { metadata = new HashMap<>(); }
        return metadata;
    }
    public void setMetadata(Map<String, Object> metadata) { this.metadata = metadata; }

    public DeliveryMode getDeliveryMode() { return deliveryMode; }
    public void setDeliveryMode(DeliveryMode deliveryMode) { this.deliveryMode = deliveryMode; }

    public String getTargetNodeId() { return targetNodeId; }
    public void setTargetNodeId(String targetNodeId) { this.targetNodeId = targetNodeId; }

    public String getTargetFilter() { return targetFilter; }
    public void setTargetFilter(String targetFilter) { this.targetFilter = targetFilter; }

    public long getTimestamp() { return timestamp; }
    public void setTimestamp(long timestamp) { this.timestamp = timestamp; }

    public String getDedupKey() { return dedupKey; }
    public void setDedupKey(String dedupKey) { this.dedupKey = dedupKey; }

    @Override
    public String toString() {
        return "UnifiedEvent{" +
                "eventId='" + eventId + '\'' +
                ", eventType='" + eventType + '\'' +
                ", category='" + category + '\'' +
                ", source='" + source + '\'' +
                ", deliveryMode=" + deliveryMode +
                '}';
    }
}
