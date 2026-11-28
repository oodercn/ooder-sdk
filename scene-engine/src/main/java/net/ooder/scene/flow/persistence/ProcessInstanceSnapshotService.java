package net.ooder.scene.flow.persistence;

import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONObject;
import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.bpm.enums.ProcessStatus;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.instance.SwimLaneInstance;
import net.ooder.scene.flow.instance.Token;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * ★★★ B5（2026-09-13）：流程实例**快照写入 + 再水化**服务。
 *
 * <h4>它解决什么</h4>
 * <p>审计 B5："制造中断 → {@code resumeActivity} → 从**持久化快照**恢复；发现<b>仅认内存</b>，
 * {@code snapshot} 从未回填"。修复前：</p>
 * <ul>
 *   <li>{@code ProcessInstance.saveCheckpoint()} 只写内存 Map，**全仓无落盘点**；</li>
 *   <li>{@code ResumeService.resumeActivity()} / {@code SkillFlowEngine.resumeFromPersisted()}
 *       都<b>先要求实例已在内存</b>，实例/泳道/令牌图从不回填 → 进程重启或实例被淘汰后，
 *       "恢复"退化为"找不到实例，返回 false"。</li>
 * </ul>
 *
 * <h4>三件事</h4>
 * <ol>
 *   <li><b>写入契约</b>：{@link #saveSnapshot} 把实例图（instance + 泳道 + 活动 + 令牌 + context）
 *       以**版本化、显式映射**的 JSON 落盘（默认 {@link VfsFlowSnapshotStore}）。</li>
 *   <li><b>再水化</b>：{@link #rehydrate} 从快照**重建完整实例图**，供恢复路径回填引擎。</li>
 *   <li><b>只读用途约束</b>：再水化**不自动注册**到引擎，且标记 {@code _rehydrated=true} /
 *       {@code _rehydratedAt} / 快照年龄，调用方必须显式决定是否接管。</li>
 * </ol>
 *
 * <h4>为什么用显式映射而不是对象自动绑定</h4>
 * <p>实例图里有三处**不可自动绑定**的地方，自动绑定会静默丢数据或抛异常：</p>
 * <ul>
 *   <li>{@code ActivityInstance.getEndTime()} 返回 {@code Date}、{@code setEndTime(long)} 收 {@code long}
 *       —— 读写类型不对称；</li>
 *   <li>{@code ActivityInstance} 的 {@code llmDelegate/activityDefinition/processDefinition} 是
 *       {@code transient} 运行时句柄，**不该也不可**持久化（恢复后由引擎按定义重新注入）；</li>
 *   <li>{@code context} 里可能混入运行时对象（如 {@code _llmDelegate}），需要按类型白名单**剔除并留证**。</li>
 * </ul>
 * <p>因此本类手写 map ↔ 对象双向映射，并把被剔除的键与句柄数记录进快照（{@code contextDroppedKeys} /
 * {@code droppedRuntimeHandles}），使"丢了什么"可被审计，而非静默蒸发。</p>
 *
 * @author ooder
 * @since 2.3
 * @see FlowSnapshotStore
 * @see ProcessInstance
 */
@Component
public class ProcessInstanceSnapshotService {

    private static final Logger log = LoggerFactory.getLogger(ProcessInstanceSnapshotService.class);

    /** 快照格式版本 —— 破坏性变更须递增，并在 {@link #fromSnapshotMap} 中显式兼容旧版 */
    public static final int SNAPSHOT_VERSION = 1;

    /** 再水化标记：实例来自持久化快照而非本次运行期内存 */
    public static final String KEY_REHYDRATED = "_rehydrated";
    public static final String KEY_REHYDRATED_AT = "_rehydratedAt";
    public static final String KEY_SNAPSHOT_SAVED_AT = "_snapshotSavedAt";
    public static final String KEY_SNAPSHOT_REASON = "_snapshotReason";
    public static final String KEY_SNAPSHOT_VERSION = "_snapshotVersion";

    /** 快照原因（供取证与区分恢复语义） */
    public static final String REASON_PAUSE = "PAUSE";
    /**
     * ★ D-W19（2026-11-06）：活动级守卫暂停 —— 与流程级 {@link #REASON_PAUSE} 共用同一落盘方法与
     * 同一 {@code stateVersion} 机制，仅用 reason 区分暂停来源，便于事后按 reason 统计。
     */
    public static final String REASON_PAUSE_ACTIVITY_GUARD = "PAUSE_ACTIVITY_GUARD";
    public static final String REASON_ACTIVITY_COMPLETED = "ACTIVITY_COMPLETED";
    /** ★ 2026-10-11（强一致断点）：活动**开始执行前**的落盘 —— 崩溃后可从该活动再水化恢复 */
    public static final String REASON_ACTIVITY_STARTED = "ACTIVITY_STARTED";
    public static final String REASON_MANUAL = "MANUAL";
    /** ★ 端到端 TERMINATE（2026-09-27）：人为显式终止时的终态快照原因 */
    public static final String REASON_TERMINATE = "TERMINATE";
    /**
     * ★ D-W15 B 批（2026-11-06）：流程归档终态快照原因。
     *
     * <p>归档前磁盘上最后一笔往往是 PAUSE（D-W19 (b) 证据：{@code reason=PAUSE, stateVersion=20}），
     * 归档时不落盘就等于"终态从未被记录"。归档快照只新增、不删除旧快照，靠
     * {@code stateVersion} 单调保护保证旧 PAUSE 不会覆盖本篇。</p>
     */
    public static final String REASON_ARCHIVED = "ARCHIVED";
    /**
     * ★ O2-a（2026-11-06）：HUMAN 目标远端 routeTo 失败后的显式异常态快照。
     *
     * <p>失败只改内存态会让"失败了"在磁盘上无证据，重启后水化回失败前的 {@code PAUSED}
     * 并丢掉 {@code lastError}。失败收口必须落盘，且 {@code ERROR} 属恢复期终态 ⇒ 重启不回填。</p>
     */
    public static final String REASON_ROUTE_FAILED = "ROUTE_FAILED";

    /** ★ 2026-10-11（断点强一致落盘）：严格写入的重试次数（总尝试 = 次数 + 1）。 */
    private static final int WRITE_RETRIES = 2;

    /** ★★★ D-W19（2026-11-06）：快照**状态版本**键 —— 单调递增，用于"旧状态不许覆盖新状态"。 */
    public static final String KEY_STATE_VERSION = "stateVersion";

    /** ★ D-W19：进程内单调递增版本源（每次写入自增；跨重启重新计数，恢复期无并发写，语义不受影响）。 */
    private final java.util.concurrent.atomic.AtomicLong stateSeq =
        new java.util.concurrent.atomic.AtomicLong();

    /** ★ D-W19：每实例最近一次**成功落盘**的状态版本，用于拒绝"后构建、先落盘"的陈旧快照。 */
    private final Map<String, Long> lastWrittenStateVersion =
        new java.util.concurrent.ConcurrentHashMap<>();

    private final FlowSnapshotStore store;

    @Autowired
    public ProcessInstanceSnapshotService(@Autowired(required = false) FlowSnapshotStore store) {
        // 未注入实现时退化为"显式失败"的 store（fail-soft 由调用方保证）：
        //   ① 不得因快照不可用而阻断引擎启动；
        //   ② 但也**不能假装写入成功** —— 写入抛错 → saveSnapshot 返回 false 并 WARN，
        //      使"快照未生效"在日志与返回值上都可观测，而不是静默丢恢复能力。
        this.store = store != null ? store : new FlowSnapshotStore() {
            @Override
            public void write(String processInstId, String fileName, String content) {
                throw new UnsupportedOperationException(
                    "未注入 FlowSnapshotStore：快照持久化不可用（本实例不提供恢复能力）");
            }

            @Override
            public String read(String processInstId, String fileName) {
                return null;
            }
        };
    }

    // ==================== 写入 ====================

    /**
     * 落盘实例快照（fail-soft：异常只 WARN，不阻断主链）。
     *
     * @param instance 待快照的流程实例
     * @param reason   快照原因（见 {@code REASON_*}）
     * @return true=已写入
     */
    public boolean saveSnapshot(ProcessInstance instance, String reason) {
        if (instance == null || instance.getInstanceId() == null) {
            return false;
        }
        String instId = instance.getInstanceId();
        try {
            writeSnapshot(instance, reason);
            return true;
        } catch (Exception e) {
            log.warn("[B5] 实例快照落盘失败(非致命, 不影响执行): instId={}, err={}", instId, e.getMessage());
            return false;
        }
    }

    /**
     * ★ 2026-10-11（断点**强一致**落盘）：同步写入 + 重试，失败**不静默**（ERROR 日志 + 返回 false）。
     *
     * <p>与 {@link #saveSnapshot} 的区别仅在失败语义：本方法用于"检查点提交"边界，
     * 由调用方（{@code SkillFlowEngine}）据返回值决定是否降级/暂停，消除"落盘失败但继续推进"的非确定性。</p>
     *
     * @return true=已写入（或因已有更新快照而跳过——非错误）
     */
    public boolean saveSnapshotStrict(ProcessInstance instance, String reason) {
        if (instance == null || instance.getInstanceId() == null) {
            return false;
        }
        String instId = instance.getInstanceId();
        Exception last = null;
        int attempts = WRITE_RETRIES + 1;
        for (int attempt = 1; attempt <= attempts; attempt++) {
            try {
                writeSnapshot(instance, reason);
                return true;
            } catch (Exception e) {
                last = e;
                log.warn("[B5-durable] 断点落盘失败 attempt={}/{}: instId={}, reason={}, err={}",
                    attempt, attempts, instId, reason, e.getMessage());
            }
        }
        log.error("[B5-durable] ★ 断点落盘最终失败(已重试 {} 次): instId={}, activity={}, reason={}, err={}",
            WRITE_RETRIES, instId, instance.getCurrentActivityId(), reason,
            last != null ? last.getMessage() : "unknown");
        return false;
    }

    /**
     * ★ D-W19 时序保护判定 — 本次写入是否已被"更新的快照"覆盖。
     *
     * <p>包可见以便确定性单测覆盖"后构建、先落盘"的覆盖场景，无需并发注入。</p>
     *
     * @return true=本次版本更旧，必须跳过；false=可写
     */
    boolean isStaleWrite(String instId, long stateVersion) {
        Long last = lastWrittenStateVersion.get(instId);
        return last != null && stateVersion < last;
    }

    /**
     * 单次写入（构建快照 + **时序保护** + store.write + INFO 日志）；失败抛异常，由调用方决定语义。
     *
     * <p><b>★★★ D-W19 时序保护（2026-11-06）</b>：快照构建（上下文清洗 + JSON 序列化）可能耗时，
     * 期间更新的状态可能已被别的线程先落盘；若按"构建先后"写盘，<b>旧状态会覆盖新状态</b>
     * （D-W19 的挂起态就是这样被更早的 {@code ACTIVITY_STARTED} 快照压住的，<b>只加重试治不了覆盖</b>）。
     * 这里给每次写入分配进程内单调递增的 {@code stateVersion}，写盘前与该实例"最近成功落盘的版本"比较：
     * 本次版本更小 ⇒ 已有更新的快照落地 ⇒ <b>跳过本次写入</b>（INFO 可观测，不视为失败）。</p>
     *
     * @return true=已写入，或按"陈旧"跳过（均非错误）；失败抛异常
     */
    private boolean writeSnapshot(ProcessInstance instance, String reason) throws Exception {
        String instId = instance.getInstanceId();
        long stateVersion = stateSeq.incrementAndGet();
        Map<String, Object> snapshot = toSnapshotMap(instance, reason);
        snapshot.put(KEY_STATE_VERSION, stateVersion);
        String activityId = instance.getCurrentActivityId();
        if (isStaleWrite(instId, stateVersion)) {
            log.info("[B5] 实例快照写入跳过(旧状态不覆盖新状态): instId={}, activity={}, reason={}, stateVersion={}, lastStateVersion={}",
                instId, activityId, reason, stateVersion, lastWrittenStateVersion.get(instId));
            return true;
        }
        String json = JSON.toJSONString(snapshot);
        store.write(instId, FlowSnapshotStore.FILE_INSTANCE_SNAPSHOT, json);
        lastWrittenStateVersion.merge(instId, stateVersion, Math::max);
        log.info("[B5] 实例快照已落盘: instId={}, activity={}, status={}, reason={}, stateVersion={}, bytes={}, lanes={}, tokens={}, droppedKeys={}, droppedHandles={}",
            instId, activityId, instance.getStatus(), reason, stateVersion, json.length(),
            ((Collection<?>) snapshot.getOrDefault("swimLanes", java.util.Collections.emptyList())).size(),
            ((Collection<?>) snapshot.getOrDefault("tokens", java.util.Collections.emptyList())).size(),
            snapshot.get("contextDroppedKeys"), snapshot.get("droppedRuntimeHandles"));
        return true;
    }

    /**
     * ★ 2026-10-11（冷启动恢复）：枚举存在快照的流程实例 ID（fail-soft，异常 → 空列表）。
     */
    public List<String> listSnapshotInstanceIds() {
        try {
            List<String> ids = store.listInstanceIds();
            return ids != null ? ids : java.util.Collections.emptyList();
        } catch (Exception e) {
            log.warn("[B5] 枚举流程实例快照失败(按空处理): {}", e.getMessage());
            return java.util.Collections.emptyList();
        }
    }

    /**
     * ★ 2026-10-11（历史快照迁移）：委托 store 做一次性**索引回填**（fail-soft）。
     *
     * <p>使"索引机制引入前已落盘的旧快照"也能被 {@link #listSnapshotInstanceIds()} 枚举到。</p>
     *
     * @return 本次新登记的实例数
     */
    public int backfillSnapshotIndex() {
        try {
            return store.backfillIndex();
        } catch (Exception e) {
            log.warn("[B5] 历史快照索引回填失败(按 0 处理): {}", e.getMessage());
            return 0;
        }
    }

    // ==================== 读取 ====================

    /**
     * 读取原始快照 Map。
     *
     * @return 快照；不存在/解析失败返回 null（fail-soft）
     */
    public Map<String, Object> loadSnapshot(String instanceId) {
        if (instanceId == null) {
            return null;
        }
        try {
            String json = store.read(instanceId, FlowSnapshotStore.FILE_INSTANCE_SNAPSHOT);
            if (json == null || json.isEmpty()) {
                return null;
            }
            JSONObject obj = JSON.parseObject(json);
            if (obj == null || obj.isEmpty()) {
                return null;
            }
            Object version = obj.get("snapshotVersion");
            if (version instanceof Number && ((Number) version).intValue() > SNAPSHOT_VERSION) {
                log.warn("[B5] 快照版本高于本实现: instId={}, snapshotVersion={}, supported={} — 仍尝试尽力解析",
                    instanceId, version, SNAPSHOT_VERSION);
            }
            return obj;
        } catch (Exception e) {
            log.warn("[B5] 快照解析失败(非致命): instId={}, err={}", instanceId, e.getMessage());
            return null;
        }
    }

    /** 快照是否存在（不解析内容）。 */
    public boolean hasSnapshot(String instanceId) {
        try {
            return store.exists(instanceId, FlowSnapshotStore.FILE_INSTANCE_SNAPSHOT);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 从持久化快照**再水化**出完整实例图。
     *
     * <p><b>只读用途约束</b>：本方法<b>不</b>把实例注册进引擎；调用方须显式决定
     * （{@code SkillFlowEngineInternalApi.registerProcessInstance}），以免旧快照静默覆盖活跃状态。</p>
     *
     * @return 重建的实例；无快照或重建失败返回 null
     */
    public ProcessInstance rehydrate(String instanceId) {
        Map<String, Object> snapshot = loadSnapshot(instanceId);
        if (snapshot == null) {
            log.info("[B5] 无持久化快照可再水化: instId={}", instanceId);
            return null;
        }
        try {
            ProcessInstance instance = fromSnapshotMap(snapshot);
            if (instance == null) {
                log.warn("[B5] 快照重建失败(内容不完整): instId={}", instanceId);
                return null;
            }
            log.info("[B5] ★ 实例已从持久化快照再水化: instId={}, status={}, activity={}, lanes={}, tokens={}",
                instanceId, instance.getStatus(), instance.getCurrentActivityId(),
                instance.getSwimLaneInstances().size(), instance.getTokens().size());
            return instance;
        } catch (Exception e) {
            log.warn("[B5] 实例再水化异常(非致命): instId={}, err={}", instanceId, e.getMessage());
            return null;
        }
    }

    // ==================== 映射：对象 → 快照 ====================

    /** 序列化实例为版本化快照 Map。 */
    public Map<String, Object> toSnapshotMap(ProcessInstance inst, String reason) {
        long now = System.currentTimeMillis();
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("snapshotVersion", SNAPSHOT_VERSION);
        root.put("savedAt", now);
        root.put("reason", reason != null ? reason : REASON_MANUAL);
        root.put("instanceId", inst.getInstanceId());
        root.put("definitionId", inst.getDefinitionId());

        Sanitized ctx = sanitize(inst.getContext());
        Sanitized ext = sanitize(inst.getExtensions());
        Sanitized ckpt = sanitize(inst.getSnapshot());

        Map<String, Object> core = new LinkedHashMap<>();
        core.put("status", inst.getStatus() != null ? inst.getStatus().name() : null);
        core.put("sceneGroupId", inst.getSceneGroupId());
        core.put("projectId", inst.getProjectId());
        core.put("userId", inst.getUserId());
        core.put("currentActivityId", inst.getCurrentActivityId());
        core.put("currentRetryCount", inst.getCurrentRetryCount());
        core.put("startTime", inst.getStartTimeMillis());
        core.put("endTime", inst.getEndTimeMillis());
        core.put("lastError", inst.getLastError());
        core.put("context", ctx.value);
        core.put("extensions", ext.value);
        core.put("checkpoint", ckpt.value);
        root.put("instance", core);

        List<String> droppedKeys = new ArrayList<>();
        for (String k : ctx.droppedKeys) {
            droppedKeys.add("context." + k);
        }
        for (String k : ext.droppedKeys) {
            droppedKeys.add("extensions." + k);
        }

        List<Map<String, Object>> lanes = new ArrayList<>();
        int droppedHandles = 0;
        for (SwimLaneInstance lane : inst.getSwimLaneInstances()) {
            Map<String, Object> laneMap = new LinkedHashMap<>();
            laneMap.put("instanceId", lane.getInstanceId());
            laneMap.put("laneId", lane.getLaneId());
            laneMap.put("processInstanceId", lane.getProcessInstanceId());
            laneMap.put("status", lane.getStatus() != null ? lane.getStatus().name() : null);
            laneMap.put("startTime", lane.getStartTime());
            laneMap.put("endTime", lane.getEndTime());

            List<Map<String, Object>> acts = new ArrayList<>();
            for (ActivityInstance ai : lane.getActivities()) {
                Map<String, Object> actMap = new LinkedHashMap<>();
                actMap.put("instanceId", ai.getInstanceId());
                actMap.put("activityId", ai.getActivityId());
                actMap.put("processInstanceId", ai.getProcessInstanceId());
                actMap.put("swimLaneInstanceId", ai.getSwimLaneInstanceId());
                actMap.put("status", ai.getStatus() != null ? ai.getStatus().name() : null);
                actMap.put("startTime", ai.getStartTimeMillis());
                // ★ 注意: getEndTime() 返回 Date，此处取原始 long（读写对称的唯一正确做法）
                actMap.put("endTime", ai.getEndTimeMillis());
                actMap.put("retryCount", ai.getRetryCount());
                actMap.put("error", ai.getError());
                actMap.put("inputContext", sanitize(ai.getInputContext()).value);
                actMap.put("outputContext", sanitize(ai.getOutputContext()).value);
                actMap.put("checkpoint", sanitize(ai.getCheckpoint()).value);
                actMap.put("extensions", sanitize(ai.getExtensions()).value);
                // 运行时句柄：仅统计不序列化（transient，恢复后由引擎注入）
                if (ai.getLlmDelegate() != null || ai.getActivityDefinition() != null
                    || ai.getProcessDefinition() != null) {
                    droppedHandles++;
                }
                acts.add(actMap);
            }
            laneMap.put("activities", acts);
            lanes.add(laneMap);
        }
        root.put("swimLanes", lanes);

        List<Map<String, Object>> tokens = new ArrayList<>();
        for (Token t : inst.getTokens()) {
            Map<String, Object> tk = new LinkedHashMap<>();
            tk.put("tokenId", t.getTokenId());
            tk.put("processInstanceId", t.getProcessInstanceId());
            tk.put("currentActivityId", t.getCurrentActivityId());
            tk.put("currentSwimLaneId", t.getCurrentSwimLaneId());
            tk.put("isWaiting", t.isWaiting());
            tk.put("forkCount", t.getForkCount());
            tk.put("joinCount", t.getJoinCount());
            tk.put("eventBranch", t.isEventBranch());
            tk.put("parentBranchTokenId", t.getParentBranchTokenId());
            tk.put("eventActivityInstId", t.getEventActivityInstId());
            tokens.add(tk);
        }
        root.put("tokens", tokens);

        root.put("contextDroppedKeys", droppedKeys);
        root.put("droppedRuntimeHandles", droppedHandles);
        return root;
    }

    // ==================== 映射：快照 → 对象 ====================

    /**
     * 由快照 Map 重建实例图。
     *
     * <p>重建后写入只读用途标记：{@code _rehydrated/_rehydratedAt/_snapshotSavedAt/_snapshotReason/_snapshotVersion}，
     * 并**不**注册到引擎。</p>
     */
    @SuppressWarnings("unchecked")
    public ProcessInstance fromSnapshotMap(Map<String, Object> root) {
        if (root == null) {
            return null;
        }
        Object instIdObj = root.get("instanceId");
        if (!(instIdObj instanceof String) || ((String) instIdObj).isEmpty()) {
            log.warn("[B5] 快照缺少 instanceId，拒绝重建");
            return null;
        }
        Map<String, Object> core = root.get("instance") instanceof Map
            ? (Map<String, Object>) root.get("instance") : java.util.Collections.emptyMap();

        ProcessInstance inst = new ProcessInstance();
        inst.setInstanceId((String) instIdObj);
        inst.setDefinitionId(asString(root.get("definitionId")));
        inst.setStatus(parseProcessStatus(asString(core.get("status"))));
        inst.setSceneGroupId(asString(core.get("sceneGroupId")));
        inst.setProjectId(asString(core.get("projectId")));
        inst.setUserId(asString(core.get("userId")));
        inst.setCurrentActivityId(asString(core.get("currentActivityId")));
        inst.setCurrentRetryCount(asInt(core.get("currentRetryCount")));
        inst.setStartTime(asLong(core.get("startTime")));
        inst.setEndTime(asLong(core.get("endTime")));
        inst.setLastError(asString(core.get("lastError")));

        Map<String, Object> ctx = core.get("context") instanceof Map
            ? new LinkedHashMap<>((Map<String, Object>) core.get("context")) : new LinkedHashMap<>();
        inst.setContext(ctx);
        inst.setExtensions(core.get("extensions") instanceof Map
            ? new LinkedHashMap<>((Map<String, Object>) core.get("extensions")) : new LinkedHashMap<>());
        inst.setSnapshot(core.get("checkpoint") instanceof Map
            ? new LinkedHashMap<>((Map<String, Object>) core.get("checkpoint")) : new LinkedHashMap<>());

        // 泳道 + 活动
        List<SwimLaneInstance> lanes = new ArrayList<>();
        if (root.get("swimLanes") instanceof List) {
            for (Object laneObj : (List<Object>) root.get("swimLanes")) {
                if (!(laneObj instanceof Map)) {
                    continue;
                }
                Map<String, Object> lm = (Map<String, Object>) laneObj;
                SwimLaneInstance lane = new SwimLaneInstance();
                lane.setInstanceId(asString(lm.get("instanceId")));
                lane.setLaneId(asString(lm.get("laneId")));
                lane.setProcessInstanceId(asString(lm.get("processInstanceId")));
                lane.setStatus(parseLaneStatus(asString(lm.get("status"))));
                lane.setStartTime(asLong(lm.get("startTime")));
                lane.setEndTime(asLong(lm.get("endTime")));

                if (lm.get("activities") instanceof List) {
                    for (Object actObj : (List<Object>) lm.get("activities")) {
                        if (!(actObj instanceof Map)) {
                            continue;
                        }
                        Map<String, Object> am = (Map<String, Object>) actObj;
                        ActivityInstance ai = new ActivityInstance();
                        ai.setInstanceId(asString(am.get("instanceId")));
                        ai.setActivityId(asString(am.get("activityId")));
                        ai.setProcessInstanceId(asString(am.get("processInstanceId")));
                        ai.setSwimLaneInstanceId(asString(am.get("swimLaneInstanceId")));
                        ai.setStatus(parseActivityStatus(asString(am.get("status"))));
                        ai.setStartTime(asLong(am.get("startTime")));
                        ai.setEndTime(asLong(am.get("endTime")));
                        ai.setRetryCount(asInt(am.get("retryCount")));
                        ai.setError(asString(am.get("error")));
                        ai.setInputContext(asMap(am.get("inputContext")));
                        ai.setOutputContext(asMap(am.get("outputContext")));
                        ai.setCheckpoint(asMap(am.get("checkpoint")));
                        ai.setExtensions(asMap(am.get("extensions")));
                        // llmDelegate/activityDefinition/processDefinition 刻意不还原：
                        // 由引擎在恢复执行时按定义重新注入（transient 句柄）。
                        lane.addActivity(ai);
                    }
                }
                lanes.add(lane);
            }
        }
        inst.setSwimLaneInstances(lanes);

        // 令牌
        List<Token> tokens = new ArrayList<>();
        if (root.get("tokens") instanceof List) {
            for (Object tokObj : (List<Object>) root.get("tokens")) {
                if (!(tokObj instanceof Map)) {
                    continue;
                }
                Map<String, Object> tm = (Map<String, Object>) tokObj;
                Token t = new Token();
                t.setTokenId(asString(tm.get("tokenId")));
                t.setProcessInstanceId(asString(tm.get("processInstanceId")));
                t.setCurrentActivityId(asString(tm.get("currentActivityId")));
                t.setCurrentSwimLaneId(asString(tm.get("currentSwimLaneId")));
                t.setWaiting(asBoolean(tm.get("isWaiting")));
                t.setForkCount(asInt(tm.get("forkCount")));
                t.setJoinCount(asInt(tm.get("joinCount")));
                t.setEventBranch(asBoolean(tm.get("eventBranch")));
                t.setParentBranchTokenId(asString(tm.get("parentBranchTokenId")));
                t.setEventActivityInstId(asString(tm.get("eventActivityInstId")));
                tokens.add(t);
            }
        }
        inst.setTokens(tokens);

        // ★ 只读用途标记（明确"这是水化来的，不是本次运行期内存状态"）
        long savedAt = asLong(root.get("savedAt"));
        long now = System.currentTimeMillis();
        Map<String, Object> c = inst.getContext();
        c.put(KEY_REHYDRATED, Boolean.TRUE);
        c.put(KEY_REHYDRATED_AT, now);
        c.put(KEY_SNAPSHOT_SAVED_AT, savedAt);
        c.put(KEY_SNAPSHOT_REASON, asString(root.get("reason")));
        c.put(KEY_SNAPSHOT_VERSION, asInt(root.get("snapshotVersion")) > 0
            ? asInt(root.get("snapshotVersion")) : SNAPSHOT_VERSION);
        c.put("_snapshotAgeMs", savedAt > 0 ? (now - savedAt) : -1L);
        return inst;
    }

    // ==================== 内部辅助 ====================

    /** 清洗结果：可序列化值 + 被剔除的键 */
    private static final class Sanitized {
        final Map<String, Object> value;
        final List<String> droppedKeys;

        Sanitized(Map<String, Object> value, List<String> droppedKeys) {
            this.value = value;
            this.droppedKeys = droppedKeys;
        }
    }

    /**
     * 按类型白名单清洗 Map：只保留 JSON 可往返的值（标量/集合/嵌套 Map/枚举），
     * 剔除运行时对象（如 {@code _llmDelegate}）并记录键名。
     */
    private Sanitized sanitize(Map<String, Object> source) {
        Map<String, Object> out = new LinkedHashMap<>();
        List<String> dropped = new ArrayList<>();
        if (source == null || source.isEmpty()) {
            return new Sanitized(out, dropped);
        }
        for (Map.Entry<String, Object> e : source.entrySet()) {
            String key = e.getKey();
            Object v = e.getValue();
            if (key == null) {
                continue;
            }
            Object cleaned = cleanValue(v);
            if (cleaned == NOT_SERIALIZABLE) {
                dropped.add(key);
            } else {
                out.put(key, cleaned);
            }
        }
        return new Sanitized(out, dropped);
    }

    private static final Object NOT_SERIALIZABLE = new Object();

    private Object cleanValue(Object v) {
        if (v == null || v instanceof String || v instanceof Number || v instanceof Boolean
            || v instanceof Character || v instanceof Enum) {
            return v;
        }
        if (v instanceof Map) {
            Map<String, Object> nested = new LinkedHashMap<>();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) {
                if (e.getKey() == null) {
                    continue;
                }
                Object cv = cleanValue(e.getValue());
                if (cv != NOT_SERIALIZABLE) {
                    nested.put(String.valueOf(e.getKey()), cv);
                }
            }
            return nested;
        }
        if (v instanceof Collection) {
            List<Object> list = new ArrayList<>();
            for (Object item : (Collection<?>) v) {
                Object cv = cleanValue(item);
                if (cv != NOT_SERIALIZABLE) {
                    list.add(cv);
                }
            }
            return list;
        }
        if (v.getClass().isArray() && !v.getClass().getComponentType().isPrimitive()) {
            List<Object> list = new ArrayList<>();
            for (Object item : (Object[]) v) {
                Object cv = cleanValue(item);
                if (cv != NOT_SERIALIZABLE) {
                    list.add(cv);
                }
            }
            return list;
        }
        return NOT_SERIALIZABLE;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(Object o) {
        if (o instanceof Map) {
            return new LinkedHashMap<>((Map<String, Object>) o);
        }
        return new LinkedHashMap<>();
    }

    private static String asString(Object o) {
        return o != null ? String.valueOf(o) : null;
    }

    private static int asInt(Object o) {
        if (o instanceof Number) {
            return ((Number) o).intValue();
        }
        try {
            return o != null ? Integer.parseInt(String.valueOf(o)) : 0;
        } catch (Exception e) {
            return 0;
        }
    }

    private static long asLong(Object o) {
        if (o instanceof Number) {
            return ((Number) o).longValue();
        }
        try {
            return o != null ? Long.parseLong(String.valueOf(o)) : 0L;
        } catch (Exception e) {
            return 0L;
        }
    }

    private static boolean asBoolean(Object o) {
        if (o instanceof Boolean) {
            return (Boolean) o;
        }
        return o != null && Boolean.parseBoolean(String.valueOf(o));
    }

    private static ProcessStatus parseProcessStatus(String name) {
        if (name == null) {
            return null;
        }
        try {
            return ProcessStatus.valueOf(name);
        } catch (Exception e) {
            return null;
        }
    }

    private static ActivityStatus parseActivityStatus(String name) {
        if (name == null) {
            return null;
        }
        try {
            return ActivityStatus.valueOf(name);
        } catch (Exception e) {
            return null;
        }
    }

    private static SwimLaneInstance.LaneStatus parseLaneStatus(String name) {
        if (name == null) {
            return null;
        }
        try {
            return SwimLaneInstance.LaneStatus.valueOf(name);
        } catch (Exception e) {
            return null;
        }
    }

    /** 供调用方判断再水化标记（只读用途约束的判定入口）。 */
    public static boolean isRehydrated(ProcessInstance instance) {
        return instance != null && instance.getContext() != null
            && Boolean.TRUE.equals(instance.getContext().get(KEY_REHYDRATED));
    }
}
