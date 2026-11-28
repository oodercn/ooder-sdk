package net.ooder.scene.flow.event;

import java.util.HashMap;
import java.util.Map;

/**
 * AGENT_EVENT 活动配置模型
 *
 * <p>定义事件类型、受众、匹配条件、超时策略、数据映射和钩子行为。</p>
 *
 * <h3>受众类型：</h3>
 * <ul>
 *   <li>SAME_PROCESS — 同一流程实例内的其他活动（场景内参与者）</li>
 *   <li>SCENE_GROUP — 同一SceneGroup内的其他流程实例</li>
 *   <li>CAPABILITY — 持有特定capability的Agent</li>
 *   <li>AGENT — 精确指定目标Agent</li>
 *   <li>BROADCAST — 广播给所有注册的Agent</li>
 * </ul>
 */
public class AgentEventConfig {

    /** 受众类型 */
    public enum AudienceType {
        SAME_PROCESS, SCENE_GROUP, CAPABILITY, AGENT, BROADCAST
    }

    /**
     * 事件超时策略。
     *
     * <p><b>★ PA-16（2026-09-11 属性体系对齐）—— 有意窄于 HUMAN 的超时策略：</b>
     * HUMAN 侧 {@code HumanOperationConfig.TimeoutPolicy} 为 5 值（含 {@code AUTO_ACCEPT_PARTIAL} /
     * {@code ESCALATE_HUMAN}，由 {@code BuildConfirmManager} + {@code HumanBehaviorAssembler} 实现）；
     * 本枚举只保留 <b>AgentEventBridge 已实现</b>的 3 个值。二者不合并——否则会在面板上
     * 暴露"选了但无实现"的假能力（参见 PA-32 的 consumer 契约）。若后续为事件链路补上
     * 升级人工/部分接受的行为，再在此扩展。</p>
     */
    public enum TimeoutPolicy {
        SKIP, RETRY, FAIL
    }

    /** 钩子动作 */
    public enum HookAction {
        RESUME, SKIP, RETRY_WAIT, FAIL
    }

    // ===== 核心配置 =====

    /** 事件类型标识（必填），如 compile_completed, component_generated */
    private String eventType;

    /** 事件数据结构声明（可选，用于校验和文档） */
    private Map<String, String> eventSchema = new HashMap<>();

    // ===== 受众配置 =====

    /** 受众类型（默认SAME_PROCESS） */
    private AudienceType audienceType = AudienceType.SAME_PROCESS;

    /** SceneGroup ID（SCENE_GROUP类型必填） */
    private String sceneGroupId;

    /** Capability ID（CAPABILITY类型必填） */
    private String capabilityId;

    /** Agent ID（AGENT类型必填） */
    private String agentId;

    // ===== 匹配条件 =====

    /** 匹配条件表达式（可选），如 "success == true"，支持简单表达式 */
    private String matchCondition;

    // ===== 超时配置 =====

    /** 超时毫秒数（默认300000 = 5分钟） */
    private long timeout = 300000;

    /** 超时策略（默认SKIP） */
    private TimeoutPolicy timeoutPolicy = TimeoutPolicy.SKIP;

    /** 最大重试次数（默认0，配合RETRY策略使用） */
    private int maxRetry = 0;

    // ===== 定时触发配置 (P2-a) =====

    /**
     * 定时触发类型（默认NONE=不启用定时触发，由外部事件驱动）。
     * <ul>
     *   <li>NONE — 不启用定时触发（默认，行为不变）</li>
     *   <li>FIXED_DELAY — 上一次触发完成后，等待 fixedDelayMs 再触发下一次</li>
     *   <li>FIXED_RATE — 每 fixedDelayMs 触发一次（不管上次是否完成，按起始时间算）</li>
     *   <li>CRON — 按 cronExpression 定时触发</li>
     * </ul>
     * 启用后，AgentEventBridge 在 registerSubscription 时调度定时任务，
     * 由 AgentEventBridge 自身产生 triggerData 并 publishEvent，形成自活闭环。
     */
    private TimerType timerType = TimerType.NONE;

    /** 定时枚举类型 */
    public enum TimerType {
        NONE, FIXED_DELAY, FIXED_RATE, CRON
    }

    /** CRON 表达式（timerType=CRON 时必填），如 "0/30 * * * * *" 每30秒 */
    private String cronExpression;

    /** 固定延迟/速率毫秒数（timerType=FIXED_DELAY/FIXED_RATE 时必填），默认 60000=1分钟 */
    private long fixedDelayMs = 60000;

    /** 初始延迟毫秒数（默认0，立即触发首次） */
    private long initialDelayMs = 0;

    /** 触发时携带的数据模板（可选），如 {"triggerSource": "timer"}，为空时仅携带 triggerSource=timer */
    private Map<String, Object> triggerData = new HashMap<>();

    // ===== 数据映射 =====

    /** 事件字段到流程上下文的映射，如 {"artifactPath": "buildArtifact"} */
    private Map<String, String> dataMapping = new HashMap<>();

    // ===== 钩子配置 =====

    /** onEvent钩子动作（默认RESUME） */
    private HookAction onEvent = HookAction.RESUME;

    /** onTimeout钩子动作（默认SKIP） */
    private HookAction onTimeout = HookAction.SKIP;

    /** onError钩子动作（默认FAIL） */
    private HookAction onError = HookAction.FAIL;

    // ===== FactStore配置 =====

    /** 是否写入FactStore（默认false） */
    private boolean factStoreEnabled = false;

    /** 事实类型标识（如 component_generated） */
    private String factType;

    // ===== 从ActivityDefinition.config解析 =====

    /**
     * 从活动配置Map解析AgentEventConfig
     */
    @SuppressWarnings("unchecked")
    public static AgentEventConfig fromConfig(Map<String, Object> config) {
        if (config == null) return new AgentEventConfig();

        AgentEventConfig cfg = new AgentEventConfig();
        cfg.eventType = getString(config, "eventType");

        Object schema = config.get("eventSchema");
        if (schema instanceof Map) {
            cfg.eventSchema = new HashMap<>((Map<String, String>) schema);
        }

        // 受众配置
        Object audience = config.get("audience");
        if (audience instanceof Map) {
            Map<String, Object> am = (Map<String, Object>) audience;
            String type = getString(am, "type");
            if (type != null) {
                try { cfg.audienceType = AudienceType.valueOf(type); } catch (Exception ignored) {}
            }
            cfg.sceneGroupId = getString(am, "sceneGroupId");
            cfg.capabilityId = getString(am, "capabilityId");
            cfg.agentId = getString(am, "agentId");
        } else {
            // 简化格式：直接从config读取
            String audType = getString(config, "audienceType");
            if (audType != null) {
                try { cfg.audienceType = AudienceType.valueOf(audType); } catch (Exception ignored) {}
            }
            cfg.sceneGroupId = getString(config, "sceneGroupId");
            cfg.capabilityId = getString(config, "capabilityId");
            cfg.agentId = getString(config, "agentId");
        }

        cfg.matchCondition = getString(config, "matchCondition");

        Object timeout = config.get("timeout");
        if (timeout instanceof Number) {
            cfg.timeout = ((Number) timeout).longValue();
        }

        String timeoutPolicy = getString(config, "timeoutPolicy");
        if (timeoutPolicy != null) {
            try { cfg.timeoutPolicy = TimeoutPolicy.valueOf(timeoutPolicy); } catch (Exception ignored) {}
        }

        Object maxRetry = config.get("maxRetry");
        if (maxRetry instanceof Number) {
            cfg.maxRetry = ((Number) maxRetry).intValue();
        }

        // ★ P2-a: 定时触发配置解析
        Object timer = config.get("timer");
        if (timer instanceof Map) {
            Map<String, Object> tm = (Map<String, Object>) timer;
            String tt = getString(tm, "timerType");
            if (tt != null) {
                try { cfg.timerType = TimerType.valueOf(tt); } catch (Exception ignored) {}
            }
            cfg.cronExpression = getString(tm, "cronExpression");
            Object fdm = tm.get("fixedDelayMs");
            if (fdm instanceof Number) {
                cfg.fixedDelayMs = ((Number) fdm).longValue();
            }
            Object idm = tm.get("initialDelayMs");
            if (idm instanceof Number) {
                cfg.initialDelayMs = ((Number) idm).longValue();
            }
            Object td = tm.get("triggerData");
            if (td instanceof Map) {
                cfg.triggerData = new HashMap<>((Map<String, Object>) td);
            }
        } else {
            // 简化格式：直接从config读取
            String tt = getString(config, "timerType");
            if (tt != null) {
                try { cfg.timerType = TimerType.valueOf(tt); } catch (Exception ignored) {}
            }
            cfg.cronExpression = getString(config, "cronExpression");
            Object fdm = config.get("fixedDelayMs");
            if (fdm instanceof Number) {
                cfg.fixedDelayMs = ((Number) fdm).longValue();
            }
            Object idm = config.get("initialDelayMs");
            if (idm instanceof Number) {
                cfg.initialDelayMs = ((Number) idm).longValue();
            }
            Object td = config.get("triggerData");
            if (td instanceof Map) {
                cfg.triggerData = new HashMap<>((Map<String, Object>) td);
            }
        }

        Object dataMapping = config.get("dataMapping");
        if (dataMapping instanceof Map) {
            cfg.dataMapping = new HashMap<>((Map<String, String>) dataMapping);
        }

        // 钩子配置
        Object hooks = config.get("hooks");
        if (hooks instanceof Map) {
            Map<String, Object> hm = (Map<String, Object>) hooks;
            String onEvent = getString(hm, "onEvent");
            if (onEvent != null) {
                try { cfg.onEvent = HookAction.valueOf(onEvent); } catch (Exception ignored) {}
            }
            String onTimeout = getString(hm, "onTimeout");
            if (onTimeout != null) {
                try { cfg.onTimeout = HookAction.valueOf(onTimeout); } catch (Exception ignored) {}
            }
            String onError = getString(hm, "onError");
            if (onError != null) {
                try { cfg.onError = HookAction.valueOf(onError); } catch (Exception ignored) {}
            }
        } else {
            // 简化格式
            String onEvent = getString(config, "onEvent");
            if (onEvent != null) {
                try { cfg.onEvent = HookAction.valueOf(onEvent); } catch (Exception ignored) {}
            }
            String onTimeout = getString(config, "onTimeout");
            if (onTimeout != null) {
                try { cfg.onTimeout = HookAction.valueOf(onTimeout); } catch (Exception ignored) {}
            }
            String onError = getString(config, "onError");
            if (onError != null) {
                try { cfg.onError = HookAction.valueOf(onError); } catch (Exception ignored) {}
            }
        }

        Object factEnabled = config.get("factStoreEnabled");
        if (factEnabled instanceof Boolean) {
            cfg.factStoreEnabled = (Boolean) factEnabled;
        }
        cfg.factType = getString(config, "factType");

        return cfg;
    }

    private static String getString(Map<String, ?> map, String key) {
        Object v = map.get(key);
        return v != null ? v.toString() : null;
    }

    /**
     * 简单条件匹配 — 支持 == 和 != 比较
     */
    public boolean matchesCondition(Map<String, Object> eventData) {
        if (matchCondition == null || matchCondition.isEmpty()) return true;
        if (eventData == null) return false;

        // 简单表达式解析：field == value 或 field != value
        String cond = matchCondition.trim();
        if (cond.contains("==")) {
            String[] parts = cond.split("==");
            if (parts.length == 2) {
                String field = parts[0].trim();
                String expected = parts[1].trim().replace("\"", "").replace("'", "");
                Object actual = eventData.get(field);
                return expected.equals(actual != null ? actual.toString() : "");
            }
        } else if (cond.contains("!=")) {
            String[] parts = cond.split("!=");
            if (parts.length == 2) {
                String field = parts[0].trim();
                String expected = parts[1].trim().replace("\"", "").replace("'", "");
                Object actual = eventData.get(field);
                return !expected.equals(actual != null ? actual.toString() : "");
            }
        }
        return true;
    }

    /**
     * 将事件数据映射到流程上下文
     */
    public Map<String, Object> mapToContext(Map<String, Object> eventData) {
        Map<String, Object> result = new HashMap<>();
        if (eventData == null) return result;

        if (dataMapping.isEmpty()) {
            // 无映射配置时，直接传递所有事件数据
            result.putAll(eventData);
        } else {
            for (Map.Entry<String, String> entry : dataMapping.entrySet()) {
                Object value = eventData.get(entry.getKey());
                if (value != null) {
                    result.put(entry.getValue(), value);
                }
            }
        }
        return result;
    }

    // ===== Getters & Setters =====

    public String getEventType() { return eventType; }
    public void setEventType(String eventType) { this.eventType = eventType; }

    public Map<String, String> getEventSchema() { return eventSchema; }
    public void setEventSchema(Map<String, String> eventSchema) { this.eventSchema = eventSchema; }

    public AudienceType getAudienceType() { return audienceType; }
    public void setAudienceType(AudienceType audienceType) { this.audienceType = audienceType; }

    public String getSceneGroupId() { return sceneGroupId; }
    public void setSceneGroupId(String sceneGroupId) { this.sceneGroupId = sceneGroupId; }

    public String getCapabilityId() { return capabilityId; }
    public void setCapabilityId(String capabilityId) { this.capabilityId = capabilityId; }

    public String getAgentId() { return agentId; }
    public void setAgentId(String agentId) { this.agentId = agentId; }

    public String getMatchCondition() { return matchCondition; }
    public void setMatchCondition(String matchCondition) { this.matchCondition = matchCondition; }

    public long getTimeout() { return timeout; }
    public void setTimeout(long timeout) { this.timeout = timeout; }

    public TimeoutPolicy getTimeoutPolicy() { return timeoutPolicy; }
    public void setTimeoutPolicy(TimeoutPolicy timeoutPolicy) { this.timeoutPolicy = timeoutPolicy; }

    public int getMaxRetry() { return maxRetry; }
    public void setMaxRetry(int maxRetry) { this.maxRetry = maxRetry; }

    public Map<String, String> getDataMapping() { return dataMapping; }
    public void setDataMapping(Map<String, String> dataMapping) { this.dataMapping = dataMapping; }

    public HookAction getOnEvent() { return onEvent; }
    public void setOnEvent(HookAction onEvent) { this.onEvent = onEvent; }

    public HookAction getOnTimeout() { return onTimeout; }
    public void setOnTimeout(HookAction onTimeout) { this.onTimeout = onTimeout; }

    public HookAction getOnError() { return onError; }
    public void setOnError(HookAction onError) { this.onError = onError; }

    public boolean isFactStoreEnabled() { return factStoreEnabled; }
    public void setFactStoreEnabled(boolean factStoreEnabled) { this.factStoreEnabled = factStoreEnabled; }

    public String getFactType() { return factType; }
    public void setFactType(String factType) { this.factType = factType; }

    // ===== P2-a: 定时触发 Getters & Setters =====

    public TimerType getTimerType() { return timerType; }
    public void setTimerType(TimerType timerType) { this.timerType = timerType; }

    public String getCronExpression() { return cronExpression; }
    public void setCronExpression(String cronExpression) { this.cronExpression = cronExpression; }

    public long getFixedDelayMs() { return fixedDelayMs; }
    public void setFixedDelayMs(long fixedDelayMs) { this.fixedDelayMs = fixedDelayMs; }

    public long getInitialDelayMs() { return initialDelayMs; }
    public void setInitialDelayMs(long initialDelayMs) { this.initialDelayMs = initialDelayMs; }

    public Map<String, Object> getTriggerData() { return triggerData; }
    public void setTriggerData(Map<String, Object> triggerData) { this.triggerData = triggerData; }

    /** ★ P2-a: 是否启用定时触发 */
    public boolean isTimerEnabled() {
        return timerType != null && timerType != TimerType.NONE;
    }
}
