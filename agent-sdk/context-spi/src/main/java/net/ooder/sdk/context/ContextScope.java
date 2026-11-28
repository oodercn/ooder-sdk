package net.ooder.sdk.context;

import java.util.Objects;

/**
 * 上下文作用域（L0 身份的强类型载体，三轴同构的唯一贯穿键）。
 *
 * <p>{@code correlationId} 是**必填**项：任一跨轴传递（对话→流程启动 / 流程→A2A 委托 /
 * A2A→对话回执）都必须携带，据此可反查三轴全景。</p>
 */
public final class ContextScope {

    private final String correlationId;
    private final String conversationId;
    private final String processInstId;
    private final String activityInstId;
    private final String taskId;
    private final String userId;
    private final String sceneGroupId;

    private ContextScope(Builder builder) {
        this.correlationId = require(builder.correlationId, "correlationId");
        this.conversationId = builder.conversationId;
        this.processInstId = builder.processInstId;
        this.activityInstId = builder.activityInstId;
        this.taskId = builder.taskId;
        this.userId = builder.userId;
        this.sceneGroupId = builder.sceneGroupId;
    }

    private static String require(String value, String field) {
        if (value == null || value.trim().isEmpty()) {
            throw new ContextContractException("I5", "上下文作用域缺少必填项: " + field);
        }
        return value.trim();
    }

    public static Builder builder() {
        return new Builder();
    }

    public static ContextScope of(String correlationId) {
        return builder().correlationId(correlationId).build();
    }

    public String correlationId() {
        return correlationId;
    }

    public String conversationId() {
        return conversationId;
    }

    public String processInstId() {
        return processInstId;
    }

    public String activityInstId() {
        return activityInstId;
    }

    public String taskId() {
        return taskId;
    }

    public String userId() {
        return userId;
    }

    public String sceneGroupId() {
        return sceneGroupId;
    }

    /** 进程实例维度是否具备（用于流程轴）。 */
    public boolean hasProcessAxis() {
        return processInstId != null && !processInstId.isEmpty();
    }

    /** 对话维度是否具备（用于对话轴）。 */
    public boolean hasConversationAxis() {
        return conversationId != null && !conversationId.isEmpty();
    }

    /** 协同维度是否具备（用于协同轴）。 */
    public boolean hasCollaborationAxis() {
        return taskId != null && !taskId.isEmpty();
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof ContextScope)) {
            return false;
        }
        ContextScope other = (ContextScope) o;
        return correlationId.equals(other.correlationId)
                && Objects.equals(conversationId, other.conversationId)
                && Objects.equals(processInstId, other.processInstId)
                && Objects.equals(activityInstId, other.activityInstId)
                && Objects.equals(taskId, other.taskId)
                && Objects.equals(userId, other.userId)
                && Objects.equals(sceneGroupId, other.sceneGroupId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(correlationId, conversationId, processInstId, activityInstId, taskId, userId, sceneGroupId);
    }

    @Override
    public String toString() {
        return "ContextScope{correlationId=" + correlationId
                + ", conversationId=" + conversationId
                + ", processInstId=" + processInstId
                + ", activityInstId=" + activityInstId
                + ", taskId=" + taskId + '}';
    }

    public static final class Builder {
        private String correlationId;
        private String conversationId;
        private String processInstId;
        private String activityInstId;
        private String taskId;
        private String userId;
        private String sceneGroupId;

        public Builder correlationId(String correlationId) {
            this.correlationId = correlationId;
            return this;
        }

        public Builder conversationId(String conversationId) {
            this.conversationId = conversationId;
            return this;
        }

        public Builder processInstId(String processInstId) {
            this.processInstId = processInstId;
            return this;
        }

        public Builder activityInstId(String activityInstId) {
            this.activityInstId = activityInstId;
            return this;
        }

        public Builder taskId(String taskId) {
            this.taskId = taskId;
            return this;
        }

        public Builder userId(String userId) {
            this.userId = userId;
            return this;
        }

        public Builder sceneGroupId(String sceneGroupId) {
            this.sceneGroupId = sceneGroupId;
            return this;
        }

        public ContextScope build() {
            return new ContextScope(this);
        }
    }
}
