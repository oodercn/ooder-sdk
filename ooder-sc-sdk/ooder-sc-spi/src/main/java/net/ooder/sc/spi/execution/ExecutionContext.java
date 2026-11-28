package net.ooder.sc.spi.execution;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 执行上下文（契约层，零依赖）。
 *
 * <p>承载"这次执行发生在哪条链路上"，供执行端做幂等、回填与追踪。
 * 键名对齐既有 {@code ContextKeyContract} 口径（{@code _executionTarget*} 等由执行端回填到外层实例上下文）。</p>
 */
public final class ExecutionContext {

    private final String nodeId;
    private final String accountId;
    private final String processInstanceId;
    private final String activityId;
    private final String traceId;
    private final Map<String, Object> attributes;

    private ExecutionContext(Builder b) {
        this.nodeId = b.nodeId;
        this.accountId = b.accountId;
        this.processInstanceId = b.processInstanceId;
        this.activityId = b.activityId;
        this.traceId = b.traceId;
        this.attributes = Collections.unmodifiableMap(new LinkedHashMap<String, Object>(b.attributes));
    }

    public static Builder builder() {
        return new Builder();
    }

    public String getNodeId() {
        return nodeId;
    }

    public String getAccountId() {
        return accountId;
    }

    public String getProcessInstanceId() {
        return processInstanceId;
    }

    public String getActivityId() {
        return activityId;
    }

    public String getTraceId() {
        return traceId;
    }

    public Map<String, Object> getAttributes() {
        return attributes;
    }

    public Object getAttribute(String key) {
        return attributes.get(key);
    }

    /** 是否处于流程实例上下文（有 pid）。 */
    public boolean inProcessInstance() {
        return processInstanceId != null && !processInstanceId.trim().isEmpty();
    }

    /** 可变构造器。 */
    public static final class Builder {
        private String nodeId;
        private String accountId;
        private String processInstanceId;
        private String activityId;
        private String traceId;
        private final Map<String, Object> attributes = new LinkedHashMap<String, Object>();

        public Builder nodeId(String v) {
            this.nodeId = v;
            return this;
        }

        public Builder accountId(String v) {
            this.accountId = v;
            return this;
        }

        public Builder processInstanceId(String v) {
            this.processInstanceId = v;
            return this;
        }

        public Builder activityId(String v) {
            this.activityId = v;
            return this;
        }

        public Builder traceId(String v) {
            this.traceId = v;
            return this;
        }

        public Builder attribute(String k, Object v) {
            if (k != null) {
                this.attributes.put(k, v);
            }
            return this;
        }

        public Builder attributes(Map<String, Object> m) {
            if (m != null) {
                this.attributes.putAll(m);
            }
            return this;
        }

        public ExecutionContext build() {
            return new ExecutionContext(this);
        }
    }
}
