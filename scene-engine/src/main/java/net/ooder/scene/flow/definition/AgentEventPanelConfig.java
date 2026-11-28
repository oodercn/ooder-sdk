package net.ooder.scene.flow.definition;

import net.ooder.bpm.metadata.annotation.BpmField;
import net.ooder.bpm.metadata.annotation.BpmPanel;

/**
 * AGENT_EVENT 事件钩子面板 — 设计器 event 面板的核心属性 Bean。
 *
 * <p><b>★ PA-7/PA-32（2026-09-11 属性体系对齐）</b>：本 Bean 补齐 AGENT_EVENT 的
 * "核心事件属性无面板出口"缺口。</p>
 *
 * <p><b>缺口事实</b>：{@code AgentEventConfig.fromConfig(activityConfig)} 已能完整解析
 * {@code eventType / audience(Type|agentId|capabilityId|sceneGroupId) / matchCondition /
 * timeout(timeoutPolicy|maxRetry) / timer(timerType|cronExpression|fixedDelayMs|initialDelayMs) /
 * hooks(onEvent|onTimeout|onError) / factStoreEnabled|factType}（见
 * {@code net.ooder.scene.flow.event.AgentEventConfig}），且 {@code ActivityDispatcher} 按
 * {@code config.eventType} 注册订阅、{@code AgentEventBridge} 按 {@code AgentEventConfig} 消费；
 * 但 panel 侧此前只暴露了 {@code eventSubscribers} 一个字段 → 事件类型/受众/定时/钩子
 * <b>全部只能改 JSON</b>。</p>
 *
 * <p><b>键契约</b>：所有字段 {@code path = "config.<key>"}，与
 * {@code AgentEventConfig.fromConfig} 的扁平读取键一一对应（不引入别名）。</p>
 *
 * <p>L3 消费：{@code ActivityDispatcher#executeAgentEventActivity} →
 * {@code AgentEventConfig.fromConfig} → {@code AgentEventBridge#registerSubscription}。</p>
 */
@BpmPanel(id = "event", name = "事件配置", icon = "⚡", targetEntity = "activity",
          applicableTypes = {"AGENT_EVENT"}, order = 10)
public class AgentEventPanelConfig {

    // ===== 事件钩子 =====

    /** 事件类型标识（必填）— ActivityDispatcher 缺省注入 "any" */
    @BpmField(label = "事件类型", type = "text", section = "事件钩子", order = 1, path = "config.eventType",
              required = true, placeholder = "如 compile_completed / component_generated",
              description = "外部事件标识；缺省时引擎按 \"any\" 注册（ActivityDispatcher:1272）",
              consumer = "ActivityDispatcher#executeAgentEventActivity:1272 → AgentEventBridge#registerSubscription",
              observeKey = "eventType")
    private String eventType;

    /** 受众类型 */
    @BpmField(label = "受众类型", type = "select", section = "事件钩子", order = 2, path = "config.audienceType",
              defaultValue = "SAME_PROCESS",
              enumClass = "net.ooder.scene.flow.event.AgentEventConfig$AudienceType",
              description = "SAME_PROCESS=同实例内 / SCENE_GROUP=同场景组 / CAPABILITY=持能力Agent / AGENT=指定Agent / BROADCAST=广播",
              consumer = "AgentEventBridge#buildRoutingRule(A2A 路由规则)")
    private String audienceType = "SAME_PROCESS";

    /** 指定 Agent ID（audienceType=AGENT 时） */
    @BpmField(label = "目标Agent", type = "text", section = "事件钩子", order = 3, path = "config.agentId",
              pickerType = "agent", dataSource = "agentList",
              description = "audienceType=AGENT 时的目标 Agent",
              visibleWhen = "config.audienceType == 'AGENT'")
    private String agentId;

    /** 指定能力 ID（audienceType=CAPABILITY 时） */
    @BpmField(label = "目标能力", type = "text", section = "事件钩子", order = 4, path = "config.capabilityId",
              pickerType = "agent", dataSource = "agentCapabilities",
              description = "audienceType=CAPABILITY 时的能力 ID",
              visibleWhen = "config.audienceType == 'CAPABILITY'")
    private String capabilityId;

    /** 目标场景组（audienceType=SCENE_GROUP 时） */
    @BpmField(label = "目标场景组", type = "text", section = "事件钩子", order = 5, path = "config.sceneGroupId",
              description = "audienceType=SCENE_GROUP 时的场景组 ID",
              visibleWhen = "config.audienceType == 'SCENE_GROUP'")
    private String sceneGroupId;

    /** 匹配条件表达式 */
    @BpmField(label = "匹配条件", type = "text", section = "事件钩子", order = 6, path = "config.matchCondition",
              placeholder = "如 success == true",
              description = "事件数据需满足的条件；空=不校验",
              consumer = "AgentEventConfig#matchesCondition / AgentEventBridge 匹配判定")
    private String matchCondition;

    // ===== 匹配与超时 =====

    @BpmField(label = "超时时间", type = "number", section = "匹配与超时", order = 1, path = "config.timeout",
              defaultValue = "300000", unit = "毫秒",
              description = "等待事件的超时毫秒数（默认 5 分钟）",
              consumer = "AgentEventBridge 超时扫描(30s 周期) → onTimeout 钩子")
    private long timeout = 300000;

    @BpmField(label = "超时策略", type = "select", section = "匹配与超时", order = 2, path = "config.timeoutPolicy",
              defaultValue = "SKIP",
              enumClass = "net.ooder.scene.flow.event.AgentEventConfig$TimeoutPolicy",
              consumer = "AgentEventBridge 超时分支")
    private String timeoutPolicy = "SKIP";

    @BpmField(label = "最大重试", type = "number", section = "匹配与超时", order = 3, path = "config.maxRetry",
              defaultValue = "0", min = "0",
              description = "配合 RETRY 策略使用的最大重试次数",
              consumer = "AgentEventBridge 超时重试")
    private int maxRetry = 0;

    // ===== 定时触发 =====

    @BpmField(label = "定时类型", type = "select", section = "定时触发", order = 1, path = "config.timerType",
              defaultValue = "NONE",
              enumClass = "net.ooder.scene.flow.event.AgentEventConfig$TimerType",
              description = "NONE=仅外部事件驱动（默认）；启用后由 Bridge 自身产生事件形成自活闭环",
              consumer = "AgentEventBridge#scheduleTimerTrigger")
    private String timerType = "NONE";

    @BpmField(label = "CRON 表达式", type = "text", section = "定时触发", order = 2, path = "config.cronExpression",
              placeholder = "如 0/30 * * * * *（每30秒）",
              description = "timerType=CRON 时必填；CRON 不可用时降级为固定 60s",
              visibleWhen = "config.timerType == 'CRON'")
    private String cronExpression;

    @BpmField(label = "固定间隔", type = "number", section = "定时触发", order = 3, path = "config.fixedDelayMs",
              defaultValue = "60000", unit = "毫秒", min = "1000",
              description = "FIXED_DELAY/FIXED_RATE 的间隔；引擎下限 1000ms 防风暴",
              visibleWhen = "config.timerType == 'FIXED_DELAY' || config.timerType == 'FIXED_RATE'")
    private long fixedDelayMs = 60000;

    @BpmField(label = "初始延迟", type = "number", section = "定时触发", order = 4, path = "config.initialDelayMs",
              defaultValue = "0", unit = "毫秒", min = "0",
              description = "首次触发前延迟；0=立即",
              visibleWhen = "config.timerType != 'NONE'")
    private long initialDelayMs = 0;

    // ===== 钩子动作 =====

    @BpmField(label = "命中动作", type = "select", section = "钩子动作", order = 1, path = "config.onEvent",
              defaultValue = "RESUME",
              enumClass = "net.ooder.scene.flow.event.AgentEventConfig$HookAction",
              description = "事件命中后的动作：RESUME/SKIP/RETRY_WAIT/FAIL",
              consumer = "AgentEventConfig#onEvent → AgentEventBridge 分支激活/恢复")
    private String onEvent = "RESUME";

    @BpmField(label = "超时动作", type = "select", section = "钩子动作", order = 2, path = "config.onTimeout",
              defaultValue = "SKIP",
              enumClass = "net.ooder.scene.flow.event.AgentEventConfig$HookAction",
              consumer = "AgentEventBridge 超时分支")
    private String onTimeout = "SKIP";

    @BpmField(label = "异常动作", type = "select", section = "钩子动作", order = 3, path = "config.onError",
              defaultValue = "FAIL",
              enumClass = "net.ooder.scene.flow.event.AgentEventConfig$HookAction",
              consumer = "AgentEventBridge 异常分支")
    private String onError = "FAIL";

    @BpmField(label = "事实存证", type = "checkbox", section = "钩子动作", order = 4, path = "config.factStoreEnabled",
              defaultValue = "false",
              description = "开启后事件触发事实落入事实库（用于回溯\"事件真的来过\"）",
              consumer = "AgentEventBridge 事实存证")
    private boolean factStoreEnabled = false;

    @BpmField(label = "事实类型", type = "text", section = "钩子动作", order = 5, path = "config.factType",
              description = "factStoreEnabled=true 时的事实分类标识",
              visibleWhen = "config.factStoreEnabled == 'true'")
    private String factType;

    // ===== 声明式多订阅（透传提示，实际字段在 ActivityExtensionConfig.eventSubscribers） =====

    /**
     * 说明位：{@code config.eventSubscribers} 的实际定义在 {@link ActivityExtensionConfig}，
     * 本面板会一并渲染（多 Bean 绑定）。此处不重复声明字段，避免同路径重复。
     */

    // ===== Getters & Setters =====

    public String getEventType() { return eventType; }
    public void setEventType(String eventType) { this.eventType = eventType; }
    public String getAudienceType() { return audienceType; }
    public void setAudienceType(String audienceType) { this.audienceType = audienceType; }
    public String getAgentId() { return agentId; }
    public void setAgentId(String agentId) { this.agentId = agentId; }
    public String getCapabilityId() { return capabilityId; }
    public void setCapabilityId(String capabilityId) { this.capabilityId = capabilityId; }
    public String getSceneGroupId() { return sceneGroupId; }
    public void setSceneGroupId(String sceneGroupId) { this.sceneGroupId = sceneGroupId; }
    public String getMatchCondition() { return matchCondition; }
    public void setMatchCondition(String matchCondition) { this.matchCondition = matchCondition; }
    public long getTimeout() { return timeout; }
    public void setTimeout(long timeout) { this.timeout = timeout; }
    public String getTimeoutPolicy() { return timeoutPolicy; }
    public void setTimeoutPolicy(String timeoutPolicy) { this.timeoutPolicy = timeoutPolicy; }
    public int getMaxRetry() { return maxRetry; }
    public void setMaxRetry(int maxRetry) { this.maxRetry = maxRetry; }
    public String getTimerType() { return timerType; }
    public void setTimerType(String timerType) { this.timerType = timerType; }
    public String getCronExpression() { return cronExpression; }
    public void setCronExpression(String cronExpression) { this.cronExpression = cronExpression; }
    public long getFixedDelayMs() { return fixedDelayMs; }
    public void setFixedDelayMs(long fixedDelayMs) { this.fixedDelayMs = fixedDelayMs; }
    public long getInitialDelayMs() { return initialDelayMs; }
    public void setInitialDelayMs(long initialDelayMs) { this.initialDelayMs = initialDelayMs; }
    public String getOnEvent() { return onEvent; }
    public void setOnEvent(String onEvent) { this.onEvent = onEvent; }
    public String getOnTimeout() { return onTimeout; }
    public void setOnTimeout(String onTimeout) { this.onTimeout = onTimeout; }
    public String getOnError() { return onError; }
    public void setOnError(String onError) { this.onError = onError; }
    public boolean isFactStoreEnabled() { return factStoreEnabled; }
    public void setFactStoreEnabled(boolean factStoreEnabled) { this.factStoreEnabled = factStoreEnabled; }
    public String getFactType() { return factType; }
    public void setFactType(String factType) { this.factType = factType; }
}
