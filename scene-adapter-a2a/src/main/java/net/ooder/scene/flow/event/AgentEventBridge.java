package net.ooder.scene.flow.event;

import net.ooder.a2a.A2AMessage;
import net.ooder.a2a.A2AMessageHandler;
import net.ooder.a2a.A2AMessageType;
import net.ooder.a2a.A2AProtocolService;
import net.ooder.a2a.A2ARoutingRule;
import net.ooder.scene.flow.SkillFlowEngine;
import net.ooder.scene.flow.event.AgentEventHook.AgentEventContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * AgentEventBridge — A2A协议与SkillFlowEngine的桥接层
 *
 * <p>职责：</p>
 * <ol>
 *   <li>AGENT_EVENT活动执行时 → 通过A2A协议注册事件订阅</li>
 *   <li>A2A消息到达时 → 匹配AGENT_EVENT活动 → 触发resumeActivity</li>
 *   <li>流程结束时 → 清理事件订阅</li>
 *   <li>超时检测 → 定期扫描超时订阅 → 触发超时钩子</li>
 * </ol>
 *
 * <h3>设计原则：</h3>
 * <ul>
 *   <li>场景内参与者：通过内存直接回调，低延迟</li>
 *   <li>场景外参与者：通过A2A协议跨进程传递，最终一致</li>
 * </ul>
 */
public class AgentEventBridge implements AgentEventBridgePort, A2AMessageHandler {

    private static final Logger log = LoggerFactory.getLogger(AgentEventBridge.class);

    private final A2AProtocolService a2aService;
    private final SkillFlowEngine flowEngine;
    private final AgentFactStore factStore;

    /** processInstId:activityId → EventSubscription */
    private final Map<String, EventSubscription> activeSubscriptions = new ConcurrentHashMap<>();

    /** eventType → List<subscriptionKey> */
    private final Map<String, List<String>> eventTypeIndex = new ConcurrentHashMap<>();

    /** activityId → AgentEventHook（可选自定义钩子） */
    private final Map<String, AgentEventHook> customHooks = new ConcurrentHashMap<>();

    /** 超时检测调度器 */
    private final ScheduledExecutorService timeoutScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "agent-event-timeout");
        t.setDaemon(true);
        return t;
    });

    /** ★ P2-a: 定时触发调度器（独立于超时检测，避免相互阻塞） */
    private final ScheduledExecutorService timerScheduler = Executors.newScheduledThreadPool(2, r -> {
        Thread t = new Thread(r, "agent-event-timer");
        t.setDaemon(true);
        return t;
    });

    /** ★ Phase 2: Agent事件监听器列表 — 用于将事件分发到外部系统（如SSE推送） */
    private final List<AgentEventListener> agentEventListeners = new CopyOnWriteArrayList<>();

    /** ★ Phase 2: 事件序号生成器 — 用于事件去重 */
    private final AtomicLong eventSequence = new AtomicLong(0);

    /** ★ P2-a: Spring CronExpression 类缓存（反射加载，scene-engine 不强依赖 spring-context） */
    private static volatile Class<?> cronExpressionClass = null;
    private static volatile boolean cronExpressionChecked = false;

    public AgentEventBridge(A2AProtocolService a2aService, SkillFlowEngine flowEngine) {
        this.a2aService = a2aService;
        this.flowEngine = flowEngine;
        this.factStore = new AgentFactStore(null); // VFS在运行时注入

        // 每30秒检测超时订阅
        timeoutScheduler.scheduleAtFixedRate(this::checkTimeouts, 30, 30, TimeUnit.SECONDS);
    }

    public AgentEventBridge(A2AProtocolService a2aService, SkillFlowEngine flowEngine, 
                            net.ooder.scene.flow.persistence.UnifiedVFSManager vfsManager) {
        this.a2aService = a2aService;
        this.flowEngine = flowEngine;
        this.factStore = new AgentFactStore(vfsManager);

        // ★ P0-G5(2026-09-19)：与 2 参构造对齐 —— 挂载超时检测调度。
        //   此前 3 参构造（带 VFS 的正式装配路径）遗漏该调度，导致超时订阅永不扫描。
        timeoutScheduler.scheduleAtFixedRate(this::checkTimeouts, 30, 30, TimeUnit.SECONDS);
    }

    // ===== 注册事件订阅 =====

    /**
     * 注册事件订阅 — AGENT_EVENT活动执行时调用
     *
     * @param processInstId 流程实例ID
     * @param activityId 活动ID
     * @param config 事件配置
     * @return 订阅Key
     */
    public String registerSubscription(String processInstId, String activityId, AgentEventConfig config) {
        return registerSubscription(processInstId, activityId, null, config);
    }

    /**
     * ★ 2026-09-11 接线(泛活动属性消费闭环): 支持同一活动注册多个事件订阅。
     *
     * <p>来源：活动面板 GRID 集合属性 {@code config.eventSubscribers}
     * （每项 {eventType, subscriber, callback, filter}）。此前该集合仅被注入
     * {@code _eventSubscribers} 上下文而无消费方，且单活动单订阅的 Key 规则
     * （{@code processInstId:activityId}）无法承载多条。</p>
     *
     * <p>Key 规则：{@code processInstId:activityId}，携带 discriminator 时追加 {@code #<discriminator>}；
     * discriminator 为空时与既有单订阅行为完全一致（零回归）。
     * 取消订阅按活动前缀匹配，可一并清理该活动的全部变体。</p>
     *
     * @param discriminator 订阅区分标识（如 eventType+序号），可为 null
     */
    public String registerSubscription(String processInstId, String activityId, String discriminator,
                                       AgentEventConfig config) {
        String key = processInstId + ":" + activityId
            + (discriminator != null && !discriminator.isEmpty() ? "#" + discriminator : "");
        EventSubscription sub = new EventSubscription(processInstId, activityId, config);
        activeSubscriptions.put(key, sub);
        eventTypeIndex.computeIfAbsent(config.getEventType(), k -> new CopyOnWriteArrayList<>()).add(key);

        log.info("[AgentEventBridge] 注册事件订阅: key={}, eventType={}, audience={}", 
            key, config.getEventType(), config.getAudienceType());

        // 通过A2A协议注册Handler（如果可用）
        if (a2aService != null) {
            try {
                a2aService.registerHandler("event-" + key, this);

                // 指定受众模式时，注册A2A路由规则
                if (config.getAudienceType() != AgentEventConfig.AudienceType.SAME_PROCESS) {
                    A2ARoutingRule rule = buildRoutingRule(key, config);
                    if (rule != null) {
                        a2aService.addRoutingRule(rule);
                    }
                }
            } catch (Exception e) {
                log.warn("[AgentEventBridge] A2A注册失败(非致命): key={}, err={}", key, e.getMessage());
            }
        }

        // 触发onRegistered钩子
        AgentEventHook hook = getHook(activityId, config);
        hook.onRegistered(new AgentEventContext(processInstId, activityId, config));

        // ★ P2-a: 启用定时触发时调度定时任务，由 Bridge 自身产生事件形成自活闭环
        if (config.isTimerEnabled()) {
            ScheduledFuture<?> future = scheduleTimerTrigger(sub, config);
            if (future != null) {
                sub.setTimerFuture(future);
                log.info("[AgentEventBridge] ★ 定时触发已启用: key={}, timerType={}, detail={}",
                    key, config.getTimerType(),
                    config.getTimerType() == AgentEventConfig.TimerType.CRON
                        ? "cron=" + config.getCronExpression()
                        : "delay=" + config.getFixedDelayMs() + "ms");
            }
        }

        // ★ Phase 2: 通知Agent事件监听器（订阅注册）
        Map<String, Object> regData = new HashMap<>();
        regData.put("eventType", config.getEventType());
        regData.put("audienceType", config.getAudienceType() != null ? config.getAudienceType().name() : "UNKNOWN");
        regData.put("timeoutMs", config.getTimeout());
        regData.put("sequence", eventSequence.incrementAndGet());
        notifyAgentEventListeners("SUBSCRIPTION_REGISTERED", processInstId, activityId, regData);

        return key;
    }

    /**
     * 注册自定义钩子
     */
    public void registerHook(String activityId, AgentEventHook hook) {
        customHooks.put(activityId, hook);
    }

    // ===== ★ Phase 2: Agent事件监听器管理 =====

    /**
     * 注册Agent事件监听器
     *
     * @param listener Agent事件监听器
     */
    public void addAgentEventListener(AgentEventListener listener) {
        if (listener != null && !agentEventListeners.contains(listener)) {
            agentEventListeners.add(listener);
            log.info("[AgentEventBridge] Agent事件监听器已注册: {}", listener.getClass().getSimpleName());
        }
    }

    /**
     * 注销Agent事件监听器
     *
     * @param listener Agent事件监听器
     */
    public void removeAgentEventListener(AgentEventListener listener) {
        agentEventListeners.remove(listener);
    }

    /**
     * 通知所有Agent事件监听器
     *
     * @param eventType     事件类型
     * @param processInstId 流程实例ID
     * @param activityId    活动ID
     * @param eventData     事件数据
     */
    private void notifyAgentEventListeners(String eventType, String processInstId,
                                            String activityId, Map<String, Object> eventData) {
        if (agentEventListeners.isEmpty()) return;
        for (AgentEventListener listener : agentEventListeners) {
            try {
                listener.onAgentEvent(eventType, processInstId, activityId, eventData);
            } catch (Exception e) {
                log.warn("[AgentEventBridge] Agent事件监听器通知失败: listener={}, err={}",
                    listener.getClass().getSimpleName(), e.getMessage());
            }
        }
    }

    // ===== 取消订阅 =====

    /**
     * 取消事件订阅 — 流程结束或活动完成时调用
     *
     * <p>★ 2026-09-11: 一并清理该活动的多订阅变体（{@code processInstId:activityId#*}），
     * 避免 config.eventSubscribers 注册的附加订阅在活动结束后残留（幽灵事件）。</p>
     */
    public void unregisterSubscription(String processInstId, String activityId) {
        String prefix = processInstId + ":" + activityId;
        List<String> toRemove = new ArrayList<>();
        toRemove.add(prefix);
        for (String k : activeSubscriptions.keySet()) {
            if (k.startsWith(prefix + "#")) {
                toRemove.add(k);
            }
        }
        for (String key : toRemove) {
            EventSubscription sub = activeSubscriptions.remove(key);
            if (sub == null) continue;
            // ★ P2-a: 取消定时触发任务，避免订阅已注销但调度仍在跑导致幽灵事件
            cancelTimerFuture(sub);
            List<String> keys = eventTypeIndex.get(sub.getConfig().getEventType());
            if (keys != null) {
                keys.remove(key);
            }
            log.info("[AgentEventBridge] 取消事件订阅: key={}", key);

            // ★ Phase 2: 通知Agent事件监听器（订阅注销）
            Map<String, Object> unregData = new HashMap<>();
            unregData.put("eventType", sub.getConfig().getEventType());
            unregData.put("sequence", eventSequence.incrementAndGet());
            notifyAgentEventListeners("SUBSCRIPTION_UNREGISTERED", processInstId, activityId, unregData);
        }
    }

    /**
     * 清理流程实例的所有订阅 — 流程归档时调用
     */
    public void cleanupProcessSubscriptions(String processInstId) {
        List<String> toRemove = new ArrayList<>();
        for (Map.Entry<String, EventSubscription> entry : activeSubscriptions.entrySet()) {
            if (entry.getValue().getProcessInstId().equals(processInstId)) {
                toRemove.add(entry.getKey());
            }
        }
        for (String key : toRemove) {
            EventSubscription sub = activeSubscriptions.remove(key);
            if (sub != null) {
                // ★ P2-a: 清理时一并取消定时触发
                cancelTimerFuture(sub);
                List<String> keys = eventTypeIndex.get(sub.getConfig().getEventType());
                if (keys != null) keys.remove(key);
            }
        }
        if (!toRemove.isEmpty()) {
            log.info("[AgentEventBridge] 清理流程订阅: processInstId={}, count={}", processInstId, toRemove.size());
        }
    }

    /** ★ P2-a: 取消订阅的定时触发任务 */
    private void cancelTimerFuture(EventSubscription sub) {
        if (sub == null) return;
        ScheduledFuture<?> future = sub.getTimerFuture();
        if (future != null) {
            future.cancel(false);
            sub.setTimerFuture(null);
        }
    }

    // ===== 事件发布 =====

    /**
     * 发布事件 — Agent产出物完成时调用
     *
     * @param processInstId 发布者流程实例ID
     * @param eventType 事件类型
     * @param eventData 事件数据
     */
    public void publishEvent(String processInstId, String eventType, Map<String, Object> eventData) {
        log.info("[AgentEventBridge] 发布事件: processInstId={}, eventType={}", processInstId, eventType);

        // 1. 写入FactStore（如果启用）
        if (factStore != null) {
            try {
                AgentEventConfig tempConfig = new AgentEventConfig();
                tempConfig.setEventType(eventType);
                factStore.publishFact(processInstId, eventType, eventData);
            } catch (Exception e) {
                log.warn("[AgentEventBridge] FactStore写入失败(非致命): err={}", e.getMessage());
            }
        }

        // 2. 匹配场景内订阅者（内存直接回调）
        List<String> subscriberKeys = eventTypeIndex.getOrDefault(eventType, Collections.emptyList());
        for (String subKey : new ArrayList<>(subscriberKeys)) {
            EventSubscription sub = activeSubscriptions.get(subKey);
            if (sub != null) {
                handleEventForSubscription(sub, eventData);
            }
        }

        // 3. 通过A2A协议广播给场景外订阅者
        if (a2aService != null) {
            try {
                A2AMessage message = A2AMessage.builder()
                    .from(processInstId)
                    .type(A2AMessageType.NOTIFICATION)
                    .payload(eventData)
                    .header("eventType", eventType)
                    .header("processInstId", processInstId)
                    .build();

                // 广播给所有潜在订阅者
                a2aService.broadcast(null, message);
            } catch (Exception e) {
                log.warn("[AgentEventBridge] A2A广播失败(非致命): err={}", e.getMessage());
            }
        }
    }

    // ===== A2A消息处理 =====

    @Override
    public void handle(A2AMessage message) {
        if (message == null) return;

        Map<String, Object> headers = message.getHeaders();
        String eventType = headers != null ? (String) headers.get("eventType") : null;
        if (eventType == null) return;

        log.info("[AgentEventBridge] 收到A2A事件: eventType={}, from={}", eventType, message.getFromAgentId());

        // 匹配本地订阅
        List<String> subscriberKeys = eventTypeIndex.getOrDefault(eventType, Collections.emptyList());
        for (String subKey : new ArrayList<>(subscriberKeys)) {
            EventSubscription sub = activeSubscriptions.get(subKey);
            if (sub != null && sub.matchesMessage(headers, message.getPayload())) {
                @SuppressWarnings("unchecked")
                Map<String, Object> eventData = message.getPayload() instanceof Map 
                    ? (Map<String, Object>) message.getPayload() 
                    : Collections.singletonMap("payload", message.getPayload());
                handleEventForSubscription(sub, eventData);
            }
        }
    }

    // ===== P2-a: 定时触发调度 =====

    /**
     * ★ P2-a: 按配置调度定时触发任务。
     *
     * <p>定时任务由 Bridge 自身周期性产生 triggerData 并 publishEvent，
     * 与本地订阅匹配后触发 handleEventForSubscription → resumeActivity，形成自活闭环。</p>
     *
     * <ul>
     *   <li>FIXED_DELAY — scheduleWithFixedDelay(initialDelayMs, fixedDelayMs)</li>
     *   <li>FIXED_RATE  — scheduleAtFixedRate(initialDelayMs, fixedDelayMs)</li>
     *   <li>CRON       — 反射加载 Spring CronExpression，按下次执行时间递归 schedule；加载失败降级为 FIXED_DELAY</li>
     * </ul>
     *
     * @param sub 订阅实例（用于关联 key / processInstId）
     * @param config 事件配置
     * @return 调度句柄（CRON 模式返回首次任务句柄），失败返回 null
     */
    private ScheduledFuture<?> scheduleTimerTrigger(EventSubscription sub, AgentEventConfig config) {
        if (sub == null || config == null || !config.isTimerEnabled()) {
            return null;
        }
        String processInstId = sub.getProcessInstId();
        String eventType = config.getEventType();
        long initialDelay = Math.max(0, config.getInitialDelayMs());
        long delayMs = Math.max(1000, config.getFixedDelayMs()); // 强制最小1秒，避免风暴

        Runnable triggerTask = () -> {
            try {
                // 订阅可能已被注销（cleanup后调度还在跑），二次校验
                if (!activeSubscriptions.containsKey(sub.getKey())) {
                    return;
                }
                Map<String, Object> data = new HashMap<>();
                data.put("triggerSource", "timer");
                data.put("eventType", eventType);
                data.put("activityId", sub.getActivityId());
                data.put("processInstId", processInstId);
                data.put("timestamp", System.currentTimeMillis());
                if (config.getTriggerData() != null) {
                    data.putAll(config.getTriggerData());
                }
                log.info("[AgentEventBridge] ★ 定时触发事件: key={}, eventType={}", sub.getKey(), eventType);
                // 自产事件：通过 publishEvent 走本地订阅匹配闭环
                publishEvent(processInstId, eventType, data);
            } catch (Throwable t) {
                log.error("[AgentEventBridge] 定时触发任务异常: key={}, err={}", sub.getKey(), t.getMessage(), t);
            }
        };

        try {
            switch (config.getTimerType()) {
                case FIXED_DELAY:
                    return timerScheduler.scheduleWithFixedDelay(triggerTask, initialDelay, delayMs, TimeUnit.MILLISECONDS);
                case FIXED_RATE:
                    return timerScheduler.scheduleAtFixedRate(triggerTask, initialDelay, delayMs, TimeUnit.MILLISECONDS);
                case CRON:
                    return scheduleCronTrigger(triggerTask, config.getCronExpression(), initialDelay);
                default:
                    return null;
            }
        } catch (Exception e) {
            log.error("[AgentEventBridge] 调度定时触发失败: key={}, timerType={}, err={}",
                sub.getKey(), config.getTimerType(), e.getMessage(), e);
            return null;
        }
    }

    /**
     * ★ P2-a: CRON 模式 — 反射加载 Spring CronExpression，按下次执行时间递归 schedule。
     * 若 spring-context 不可用，降级为 FIXED_DELAY（使用 fixedDelayMs）。
     */
    private ScheduledFuture<?> scheduleCronTrigger(Runnable task, String cronExpr, long initialDelay) {
        if (cronExpr == null || cronExpr.isEmpty()) {
            log.warn("[AgentEventBridge] CRON 模式但 cronExpression 为空，降级为 FIXED_DELAY(60s)");
            return timerScheduler.scheduleWithFixedDelay(task, initialDelay, 60000, TimeUnit.MILLISECONDS);
        }
        Class<?> cronCls = loadCronExpressionClass();
        if (cronCls == null) {
            log.warn("[AgentEventBridge] Spring CronExpression 不可用，CRON 模式降级为 FIXED_DELAY(60s): cron={}", cronExpr);
            return timerScheduler.scheduleWithFixedDelay(task, initialDelay, 60000, TimeUnit.MILLISECONDS);
        }
        try {
            // 反射: CronExpression.parse(cronExpr)
            java.lang.reflect.Method parse = cronCls.getMethod("parse", String.class);
            Object cronInstance = parse.invoke(null, cronExpr);
            java.lang.reflect.Method next = cronCls.getMethod("next", java.time.temporal.Temporal.class);
            // 递归调度：每次执行后计算下次执行时间
            return scheduleCronRecursively(task, cronInstance, next, initialDelay);
        } catch (Exception e) {
            log.warn("[AgentEventBridge] CRON 解析失败，降级为 FIXED_DELAY(60s): cron={}, err={}",
                cronExpr, e.getMessage());
            return timerScheduler.scheduleWithFixedDelay(task, initialDelay, 60000, TimeUnit.MILLISECONDS);
        }
    }

    /** ★ P2-a: CRON 递归调度 */
    private ScheduledFuture<?> scheduleCronRecursively(Runnable task, Object cronInstance,
                                                       java.lang.reflect.Method next, long delayMs) {
        // 由于需要每次重新计算 delay，用一个自引用的 Callable 包装
        java.util.concurrent.atomic.AtomicReference<ScheduledFuture<?>> ref = new java.util.concurrent.atomic.AtomicReference<>();
        Runnable cronTask = new Runnable() {
            @Override
            public void run() {
                try {
                    task.run();
                } finally {
                    // 计算下次执行时间并重新调度
                    try {
                        java.time.LocalDateTime now = java.time.LocalDateTime.now();
                        java.time.LocalDateTime nextTime = (java.time.LocalDateTime) next.invoke(cronInstance, now);
                        if (nextTime != null) {
                            long nextDelay = java.time.Duration.between(now, nextTime).toMillis();
                            nextDelay = Math.max(0, nextDelay);
                            ref.set(scheduleCronRecursively(task, cronInstance, next, nextDelay));
                        }
                    } catch (Exception e) {
                        log.warn("[AgentEventBridge] CRON 下次执行计算失败，停止递归: err={}", e.getMessage());
                    }
                }
            }
        };
        ScheduledFuture<?> f = timerScheduler.schedule(cronTask, delayMs, TimeUnit.MILLISECONDS);
        ref.set(f);
        return f;
    }

    /** ★ P2-a: 反射加载 Spring CronExpression（org.springframework.scheduling.support.CronExpression） */
    private static Class<?> loadCronExpressionClass() {
        if (cronExpressionChecked) return cronExpressionClass;
        synchronized (AgentEventBridge.class) {
            if (cronExpressionChecked) return cronExpressionClass;
            try {
                cronExpressionClass = Class.forName("org.springframework.scheduling.support.CronExpression");
            } catch (Throwable ignored) {
                cronExpressionClass = null;
            }
            cronExpressionChecked = true;
            return cronExpressionClass;
        }
    }

    // ===== 内部处理 =====

    /**
     * 处理订阅的事件 — 核心闭环逻辑
     */
    private void handleEventForSubscription(EventSubscription sub, Map<String, Object> eventData) {
        AgentEventConfig config = sub.getConfig();
        AgentEventHook hook = getHook(sub.getActivityId(), config);
        AgentEventContext ctx = new AgentEventContext(sub.getProcessInstId(), sub.getActivityId(), config);

        try {
            // 调用钩子
            AgentEventDecision decision = hook.onEvent(ctx, eventData);

            log.info("[AgentEventBridge] 事件决策: key={}, decision={}, reason={}", 
                sub.getKey(), decision.getType(), decision.getReason());

            switch (decision.getType()) {
                case RESUME:
                    // resumeActivity推进流程
                    Map<String, Object> resumeInput = new HashMap<>(decision.getContextUpdates());
                    resumeInput.put("fcLoopCompleted", true);
                    resumeInput.put("eventReceived", true);
                    boolean resumed = flowEngine.resumeActivity(sub.getProcessInstId(), resumeInput);
                    log.info("[AgentEventBridge] 流程resume: processInstId={}, resumed={}", 
                        sub.getProcessInstId(), resumed);
                    // ★ Phase 2: 通知Agent事件监听器（事件匹配成功→已resume）
                    Map<String, Object> resumeEventData = new HashMap<>(eventData);
                    resumeEventData.put("decision", "RESUME");
                    resumeEventData.put("reason", decision.getReason());
                    resumeEventData.put("sequence", eventSequence.incrementAndGet());
                    notifyAgentEventListeners("EVENT_MATCHED", sub.getProcessInstId(),
                        sub.getActivityId(), resumeEventData);
                    // resume成功后清理订阅
                    if (resumed) {
                        unregisterSubscription(sub.getProcessInstId(), sub.getActivityId());
                    }
                    break;

                case SKIP:
                    // 跳过当前活动
                    Map<String, Object> skipInput = new HashMap<>();
                    skipInput.put("fcLoopCompleted", true);
                    skipInput.put("eventSkipped", true);
                    skipInput.put("skipReason", decision.getReason());
                    flowEngine.resumeActivity(sub.getProcessInstId(), skipInput);
                    unregisterSubscription(sub.getProcessInstId(), sub.getActivityId());
                    break;

                case RETRY_WAIT:
                    // 继续等待，增加重试计数
                    sub.incrementRetry();
                    log.info("[AgentEventBridge] 重试等待: key={}, retryCount={}/{}", 
                        sub.getKey(), sub.getRetryCount(), config.getMaxRetry());
                    break;

                case FAIL:
                    // 终止流程
                    Map<String, Object> failInput = new HashMap<>();
                    failInput.put("fcLoopCompleted", false);
                    failInput.put("error", decision.getReason());
                    failInput.put("eventFailed", true);
                    flowEngine.resumeActivity(sub.getProcessInstId(), failInput);
                    unregisterSubscription(sub.getProcessInstId(), sub.getActivityId());
                    break;
            }
        } catch (Exception e) {
            log.error("[AgentEventBridge] 事件处理异常: key={}, err={}", sub.getKey(), e.getMessage(), e);
            // 错误路径也尝试resume
            try {
                AgentEventDecision errorDecision = hook.onError(ctx, e);
                if (errorDecision.isResume() || errorDecision.isSkip()) {
                    Map<String, Object> errorInput = new HashMap<>();
                    errorInput.put("fcLoopCompleted", false);
                    errorInput.put("error", e.getMessage());
                    flowEngine.resumeActivity(sub.getProcessInstId(), errorInput);
                    unregisterSubscription(sub.getProcessInstId(), sub.getActivityId());
                }
            } catch (Exception ex) {
                log.error("[AgentEventBridge] 错误处理也失败: key={}", sub.getKey(), ex);
            }
        }
    }

    /**
     * 超时检测 — 定期扫描
     */
    private void checkTimeouts() {
        for (Map.Entry<String, EventSubscription> entry : activeSubscriptions.entrySet()) {
            EventSubscription sub = entry.getValue();
            if (sub.isTimedOut()) {
                log.info("[AgentEventBridge] 检测到超时订阅: key={}, eventType={}", 
                    sub.getKey(), sub.getConfig().getEventType());
                handleTimeout(sub);
            }
        }
    }

    /**
     * 处理超时订阅
     */
    private void handleTimeout(EventSubscription sub) {
        AgentEventConfig config = sub.getConfig();
        AgentEventHook hook = getHook(sub.getActivityId(), config);
        AgentEventContext ctx = new AgentEventContext(sub.getProcessInstId(), sub.getActivityId(), config);
        // 恢复重试计数
        for (int i = 0; i < sub.getRetryCount(); i++) {
            ctx.incrementRetry();
        }

        try {
            AgentEventDecision decision = hook.onTimeout(ctx);
            log.info("[AgentEventBridge] 超时决策: key={}, decision={}", sub.getKey(), decision.getType());

            switch (decision.getType()) {
                case RETRY_WAIT:
                    // 重新注册（重置超时计时器）
                    if (sub.canRetry()) {
                        sub.incrementRetry();
                        // 重新创建订阅以重置超时
                        activeSubscriptions.put(sub.getKey(), 
                            new EventSubscription(sub.getProcessInstId(), sub.getActivityId(), config));
                        log.info("[AgentEventBridge] 超时重试: key={}, retry={}/{}", 
                            sub.getKey(), sub.getRetryCount(), config.getMaxRetry());
                    } else {
                        // 重试用尽，SKIP
                        handleTimeoutExhausted(sub);
                    }
                    break;
                default:
                    // SKIP 或 FAIL
                    Map<String, Object> timeoutInput = new HashMap<>();
                    timeoutInput.put("fcLoopCompleted", true);
                    timeoutInput.put("eventTimeout", true);
                    timeoutInput.put("skipReason", "Event timeout: " + config.getEventType());
                    if (decision.isFail()) {
                        timeoutInput.put("fcLoopCompleted", false);
                        timeoutInput.put("error", decision.getReason());
                    }
                    flowEngine.resumeActivity(sub.getProcessInstId(), timeoutInput);
                    unregisterSubscription(sub.getProcessInstId(), sub.getActivityId());
                    break;
            }

            // ★ Phase 2: 通知Agent事件监听器（超时）
            Map<String, Object> timeoutEventData = new HashMap<>();
            timeoutEventData.put("decision", decision.getType().name());
            timeoutEventData.put("reason", decision.getReason());
            timeoutEventData.put("retryCount", sub.getRetryCount());
            timeoutEventData.put("sequence", eventSequence.incrementAndGet());
            notifyAgentEventListeners("EVENT_TIMED_OUT", sub.getProcessInstId(),
                sub.getActivityId(), timeoutEventData);
        } catch (Exception e) {
            log.error("[AgentEventBridge] 超时处理异常: key={}", sub.getKey(), e);
        }
    }

    private void handleTimeoutExhausted(EventSubscription sub) {
        Map<String, Object> timeoutInput = new HashMap<>();
        timeoutInput.put("fcLoopCompleted", true);
        timeoutInput.put("eventTimeout", true);
        timeoutInput.put("skipReason", "Event timeout with retries exhausted: " + sub.getConfig().getEventType());
        flowEngine.resumeActivity(sub.getProcessInstId(), timeoutInput);
        unregisterSubscription(sub.getProcessInstId(), sub.getActivityId());
    }

    // ===== 辅助方法 =====

    private AgentEventHook getHook(String activityId, AgentEventConfig config) {
        // 优先使用自定义钩子
        AgentEventHook custom = customHooks.get(activityId);
        if (custom != null) return custom;

        // 根据eventType匹配内置钩子
        if (config.getEventType() != null) {
            switch (config.getEventType()) {
                case "compile_completed": return BuiltinEventHooks.compileCompleted();
                case "component_generated": return BuiltinEventHooks.componentGenerated();
                case "deploy_ready": return BuiltinEventHooks.deployReady();
                case "harness_test_passed":
                case "harness_test_failed": return BuiltinEventHooks.harnessTestResult();
                case "data_schema_changed": return BuiltinEventHooks.dataSchemaChanged();
            }
        }

        // 默认钩子（接口默认实现）
        return new AgentEventHook() {};
    }

    private A2ARoutingRule buildRoutingRule(String key, AgentEventConfig config) {
        String targetAgentId = null;
        switch (config.getAudienceType()) {
            case SCENE_GROUP:
                targetAgentId = config.getSceneGroupId();
                break;
            case CAPABILITY:
                targetAgentId = config.getCapabilityId();
                break;
            case AGENT:
                targetAgentId = config.getAgentId();
                break;
            case BROADCAST:
                targetAgentId = "*";
                break;
            default:
                return null; // SAME_PROCESS不需要路由规则
        }
        A2ARoutingRule rule = new A2ARoutingRule("event-route-" + key, "*", targetAgentId);
        rule.setPriority(100);
        return rule;
    }

    // ===== 查询方法 =====

    /** 获取活跃订阅数量 */
    public int getActiveSubscriptionCount() {
        return activeSubscriptions.size();
    }

    /** 获取指定事件类型的订阅数量 */
    public int getSubscriptionCount(String eventType) {
        List<String> keys = eventTypeIndex.get(eventType);
        return keys != null ? keys.size() : 0;
    }

    /** 获取指定流程实例的活跃订阅 */
    public List<EventSubscription> getSubscriptionsForProcess(String processInstId) {
        List<EventSubscription> result = new ArrayList<>();
        for (EventSubscription sub : activeSubscriptions.values()) {
            if (sub.getProcessInstId().equals(processInstId)) {
                result.add(sub);
            }
        }
        return result;
    }
}
