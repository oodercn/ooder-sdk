package net.ooder.scene.flow.persistence;

import net.ooder.bpm.enums.ActivityStatus;
import net.ooder.bpm.enums.ProcessStatus;
import net.ooder.scene.flow.SkillFlowEngine;
import net.ooder.scene.flow.instance.ActivityInstance;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.instance.SwimLaneInstance;
import net.ooder.scene.flow.instance.Token;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★★★ B5 回归用例（2026-09-13）：流程实例**快照持久化 + 再水化**。
 *
 * <p>审计 B5 原文："制造中断 → {@code resumeActivity} → 从**持久化快照**恢复
 * （发现仅认内存，{@code snapshot} 从未回填）"。</p>
 *
 * <p>本用例锁定六条不变量：</p>
 * <ol>
 *   <li><b>往返保真</b>：实例核心字段 + 泳道 + 活动 + 令牌 + 多层 context 全部可原样重建；</li>
 *   <li><b>时间戳对称</b>：{@code ActivityInstance} 的 {@code getEndTime():Date} / {@code setEndTime(long)}
 *       类型不对称陷阱 —— 快照必须走原始 long，保证 round-trip 相等；</li>
 *   <li><b>运行时句柄不落盘</b>：不可序列化的 context 值被剔除并**留证**（不得静默蒸发）；</li>
 *   <li><b>只读用途约束</b>：再水化结果带 {@code _rehydrated*} 标记，且**不自动注册**到引擎；</li>
 *   <li><b>fail-soft</b>：无快照 / 损坏 JSON / 缺 instanceId 一律返回 null，不抛；</li>
 *   <li><b>引擎回填约束</b>：{@code registerProcessInstance} 拒绝覆盖已有活跃实例。</li>
 * </ol>
 */
class ProcessInstanceSnapshotServiceTest {

    /** 内存 Store —— 使快照逻辑可被确定性验证（不依赖 VFS/远端） */
    private static final class InMemoryStore implements FlowSnapshotStore {
        final Map<String, String> files = new ConcurrentHashMap<>();

        @Override
        public void write(String processInstId, String fileName, String content) {
            files.put(processInstId + "/" + fileName, content);
        }

        @Override
        public String read(String processInstId, String fileName) {
            return files.get(processInstId + "/" + fileName);
        }
    }

    private static final String INST = "pi-b5-test-1";

    private ProcessInstanceSnapshotService newService(FlowSnapshotStore store) {
        return new ProcessInstanceSnapshotService(store);
    }

    /** 构造一个"中途暂停"的实例：2 泳道 / 3 活动 / 2 令牌 / 多层 context */
    private ProcessInstance buildInstance() {
        ProcessInstance inst = new ProcessInstance();
        inst.setInstanceId(INST);
        inst.setDefinitionId("architect-pipeline");
        inst.setStatus(ProcessStatus.PAUSED);
        inst.setSceneGroupId("nlp-scene-1");
        inst.setProjectId("proj-1");
        inst.setUserId("admin");
        inst.setCurrentActivityId("human_intent_confirm");
        inst.setCurrentRetryCount(2);
        inst.setStartTime(1_700_000_000_000L);
        inst.setEndTime(0L);
        inst.setLastError("previous transient error");

        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("intent", "CREATE");
        ctx.put("componentType", "PAGE");
        ctx.put("nested", new LinkedHashMap<>(Map.of("a", 1, "list", new ArrayList<>(Arrays.asList("x", "y")))));
        ctx.put("deep", new LinkedHashMap<>(Map.of("m", new LinkedHashMap<>(Map.of("k", "v")))));
        inst.setContext(ctx);
        inst.setExtensions(new LinkedHashMap<>(Map.of("vfs-path", "process-inst/" + INST)));

        ActivityInstance a1 = new ActivityInstance();
        a1.setInstanceId("ai-1");
        a1.setActivityId("sf_understand");
        a1.setProcessInstanceId(INST);
        a1.setSwimLaneInstanceId("lane-understand");
        a1.setStatus(ActivityStatus.COMPLETED);
        a1.setStartTime(1_700_000_000_100L);
        a1.setEndTime(1_700_000_000_900L);
        a1.setOutputContext(new LinkedHashMap<>(Map.of("understood", true)));

        ActivityInstance a2 = new ActivityInstance();
        a2.setInstanceId("ai-2");
        a2.setActivityId("human_intent_confirm");
        a2.setProcessInstanceId(INST);
        a2.setSwimLaneInstanceId("lane-human");
        a2.setStatus(ActivityStatus.PAUSED);
        a2.setStartTime(1_700_000_001_000L);
        a2.setRetryCount(1);
        a2.setError("waiting human");

        SwimLaneInstance lane1 = new SwimLaneInstance();
        lane1.setInstanceId("lane-understand");
        lane1.setLaneId("lane-understand");
        lane1.setProcessInstanceId(INST);
        lane1.setStatus(SwimLaneInstance.LaneStatus.COMPLETED);
        lane1.addActivity(a1);

        SwimLaneInstance lane2 = new SwimLaneInstance();
        lane2.setInstanceId("lane-human");
        lane2.setLaneId("lane-human");
        lane2.setProcessInstanceId(INST);
        lane2.setStatus(SwimLaneInstance.LaneStatus.RUNNING);
        lane2.addActivity(a2);

        inst.setSwimLaneInstances(new ArrayList<>(Arrays.asList(lane1, lane2)));

        Token t1 = new Token();
        t1.setTokenId("tk-1");
        t1.setProcessInstanceId(INST);
        t1.setCurrentActivityId("human_intent_confirm");
        t1.setCurrentSwimLaneId("lane-human");
        t1.setWaiting(true);
        t1.setForkCount(2);
        t1.setJoinCount(1);
        t1.setEventBranch(true);
        t1.setParentBranchTokenId("tk-main");
        t1.setEventActivityInstId("ev-1");
        inst.setTokens(new ArrayList<>(List.of(t1)));
        return inst;
    }

    // ==================== 1. 往返保真 ====================

    @Test
    @DisplayName("B5-1 save→rehydrate 往返保真：实例/泳道/活动/令牌/多层 context")
    void roundTripFidelity() {
        InMemoryStore store = new InMemoryStore();
        ProcessInstanceSnapshotService svc = newService(store);
        ProcessInstance original = buildInstance();

        assertTrue(svc.saveSnapshot(original, ProcessInstanceSnapshotService.REASON_PAUSE));
        assertTrue(svc.hasSnapshot(INST));

        ProcessInstance r = svc.rehydrate(INST);
        assertNotNull(r, "快照存在必须能再水化");

        assertEquals(INST, r.getInstanceId());
        assertEquals("architect-pipeline", r.getDefinitionId());
        assertEquals(ProcessStatus.PAUSED, r.getStatus());
        assertEquals("nlp-scene-1", r.getSceneGroupId());
        assertEquals("proj-1", r.getProjectId());
        assertEquals("admin", r.getUserId());
        assertEquals("human_intent_confirm", r.getCurrentActivityId());
        assertEquals(2, r.getCurrentRetryCount());
        assertEquals(1_700_000_000_000L, r.getStartTimeMillis());
        assertEquals("previous transient error", r.getLastError());

        // 多层 context 保真
        assertEquals("CREATE", r.getContext().get("intent"));
        @SuppressWarnings("unchecked")
        Map<String, Object> nested = (Map<String, Object>) r.getContext().get("nested");
        assertEquals(1, nested.get("a"));
        assertEquals(Arrays.asList("x", "y"), nested.get("list"));
        @SuppressWarnings("unchecked")
        Map<String, Object> deep = (Map<String, Object>) r.getContext().get("deep");
        @SuppressWarnings("unchecked")
        Map<String, Object> inner = (Map<String, Object>) deep.get("m");
        assertEquals("v", inner.get("k"));

        // 泳道 / 活动
        assertEquals(2, r.getSwimLaneInstances().size());
        assertEquals(SwimLaneInstance.LaneStatus.RUNNING, r.getSwimLaneInstances().get(1).getStatus());
        ActivityInstance ra1 = r.findActivityInstance("sf_understand");
        assertNotNull(ra1);
        assertEquals(ActivityStatus.COMPLETED, ra1.getStatus());
        ActivityInstance ra2 = r.findActivityInstance("human_intent_confirm");
        assertNotNull(ra2);
        assertEquals(ActivityStatus.PAUSED, ra2.getStatus());
        assertEquals(1, ra2.getRetryCount());
        assertEquals("waiting human", ra2.getError());

        // 令牌
        assertEquals(1, r.getTokens().size());
        Token rt = r.getTokens().get(0);
        assertEquals("tk-1", rt.getTokenId());
        assertTrue(rt.isWaiting());
        assertTrue(rt.isEventBranch());
        assertEquals(2, rt.getForkCount());
        assertEquals(1, rt.getJoinCount());
        assertEquals("tk-main", rt.getParentBranchTokenId());
        assertEquals("ev-1", rt.getEventActivityInstId());
    }

    // ==================== 2. 时间戳对称（Date/long 陷阱） ====================

    @Test
    @DisplayName("B5-2 ActivityInstance.endTime 走原始 long — round-trip 相等（不收 Date）")
    void endTimeSymmetric() {
        InMemoryStore store = new InMemoryStore();
        ProcessInstanceSnapshotService svc = newService(store);
        ProcessInstance original = buildInstance();

        svc.saveSnapshot(original, ProcessInstanceSnapshotService.REASON_ACTIVITY_COMPLETED);
        ProcessInstance r = svc.rehydrate(INST);

        ActivityInstance ra1 = r.findActivityInstance("sf_understand");
        assertNotNull(ra1);
        assertEquals(1_700_000_000_900L, ra1.getEndTimeMillis(),
            "endTime 必须以 long 往返；若走 getEndTime():Date 会丢精度或抛异常");
        // 未结束活动不应被写成"已结束"
        ActivityInstance ra2 = r.findActivityInstance("human_intent_confirm");
        assertNotNull(ra2);
        assertEquals(0L, ra2.getEndTimeMillis());
    }

    // ==================== 3. 运行时句柄不落盘 + 留证 ====================

    @Test
    @DisplayName("B5-3 不可序列化 context 值被剔除并留证（不静默蒸发）")
    void nonSerializableContextDroppedWithEvidence() {
        InMemoryStore store = new InMemoryStore();
        ProcessInstanceSnapshotService svc = newService(store);
        ProcessInstance inst = buildInstance();
        inst.getContext().put("_llmDelegate", new Object());          // 运行时句柄
        inst.getContext().put("_builder", new StringBuilder("t"));     // 非白名单类型
        inst.getContext().put("nestedBad", new LinkedHashMap<>(Map.of("ok", "kept", "bad", new Object())));

        assertTrue(svc.saveSnapshot(inst, ProcessInstanceSnapshotService.REASON_MANUAL));

        Map<String, Object> raw = svc.loadSnapshot(INST);
        assertNotNull(raw);
        @SuppressWarnings("unchecked")
        List<String> dropped = (List<String>) raw.get("contextDroppedKeys");
        assertNotNull(dropped);
        assertTrue(dropped.contains("context._llmDelegate"), "运行时句柄必须被记录: " + dropped);
        assertTrue(dropped.contains("context._builder"), "非白名单类型必须被记录: " + dropped);

        // 落盘内容中，被剔除的键**只允许**出现在 contextDroppedKeys（留证），
        // 绝不允许出现在 instance.context / 任何活动字段里
        @SuppressWarnings("unchecked")
        Map<String, Object> rawInstance = (Map<String, Object>) raw.get("instance");
        @SuppressWarnings("unchecked")
        Map<String, Object> rawCtx = (Map<String, Object>) rawInstance.get("context");
        assertFalse(rawCtx.containsKey("_llmDelegate"), "运行时句柄不得进入快照 context");
        assertFalse(rawCtx.containsKey("_builder"), "非白名单类型不得进入快照 context");
        // 注：剔除键名本身会出现在 contextDroppedKeys 中（留证），故此处只做结构断言，不做字符串断言

        // 再水化后：剔除的键不存在，但白名单键仍在（含嵌套白名单）
        ProcessInstance r = svc.rehydrate(INST);
        assertNotNull(r);
        assertFalse(r.getContext().containsKey("_llmDelegate"));
        assertEquals("CREATE", r.getContext().get("intent"));
        @SuppressWarnings("unchecked")
        Map<String, Object> nestedBad = (Map<String, Object>) r.getContext().get("nestedBad");
        assertEquals("kept", nestedBad.get("ok"));
        assertFalse(nestedBad.containsKey("bad"), "嵌套层非白名单值同样应被剔除");
    }

    // ==================== 4. 只读用途约束 ====================

    @Test
    @DisplayName("B5-4 再水化实例带只读标记，且不自动注册到引擎")
    void rehydratedInstanceIsMarkedNotRegistered() {
        InMemoryStore store = new InMemoryStore();
        ProcessInstanceSnapshotService svc = newService(store);
        ProcessInstance original = buildInstance();
        svc.saveSnapshot(original, ProcessInstanceSnapshotService.REASON_PAUSE);

        ProcessInstance r = svc.rehydrate(INST);
        assertNotNull(r);
        assertTrue(ProcessInstanceSnapshotService.isRehydrated(r), "必须标记为再水化实例");
        assertEquals(Boolean.TRUE, r.getContext().get(ProcessInstanceSnapshotService.KEY_REHYDRATED));
        assertEquals(ProcessInstanceSnapshotService.REASON_PAUSE,
            r.getContext().get(ProcessInstanceSnapshotService.KEY_SNAPSHOT_REASON));
        Object savedAt = r.getContext().get(ProcessInstanceSnapshotService.KEY_SNAPSHOT_SAVED_AT);
        assertTrue(savedAt instanceof Number && ((Number) savedAt).longValue() > 0, "应记录快照时间");
        Object ageMs = r.getContext().get("_snapshotAgeMs");
        assertTrue(ageMs instanceof Number && ((Number) ageMs).longValue() >= 0, "应记录快照年龄");
        assertEquals(ProcessInstanceSnapshotService.SNAPSHOT_VERSION,
            r.getContext().get(ProcessInstanceSnapshotService.KEY_SNAPSHOT_VERSION));

        // 原始实例不被打标（只有再水化的才打标）
        assertFalse(ProcessInstanceSnapshotService.isRehydrated(original));
    }

    @Test
    @DisplayName("B5-5 引擎回填约束：可注册；拒绝覆盖活跃实例；同实例幂等")
    void registerProcessInstanceRespectsReadOnlyConstraint() {
        SkillFlowEngine engine = new SkillFlowEngine();
        ProcessInstance live = buildInstance();

        assertTrue(engine.registerProcessInstance(live), "首次注册应成功");
        assertTrue(engine.getProcessInstance(INST) == live);

        // 另一份同 ID 实例（如再水化结果）→ 拒绝覆盖
        ProcessInstance other = buildInstance();
        assertFalse(engine.registerProcessInstance(other), "已有活跃实例时不得覆盖");
        assertTrue(engine.getProcessInstance(INST) == live, "活跃实例必须保持不变");

        // 同实例重复注册 → 幂等成功
        assertTrue(engine.registerProcessInstance(live));

        // 非法入参
        assertFalse(engine.registerProcessInstance(null));
        ProcessInstance noId = new ProcessInstance();
        assertFalse(engine.registerProcessInstance(noId));
    }

    // ==================== 5. fail-soft ====================

    @Test
    @DisplayName("B5-6 无快照 / 损坏 JSON / 缺 instanceId：一律 null 且不抛")
    void failSoftOnMissingOrCorruptSnapshot() {
        InMemoryStore store = new InMemoryStore();
        ProcessInstanceSnapshotService svc = newService(store);

        assertFalse(svc.hasSnapshot("pi-none"));
        assertNull(svc.loadSnapshot("pi-none"));
        assertNull(svc.rehydrate("pi-none"));

        // 损坏 JSON
        store.write("pi-corrupt", FlowSnapshotStore.FILE_INSTANCE_SNAPSHOT, "{not-json");
        assertNull(svc.loadSnapshot("pi-corrupt"));
        assertNull(svc.rehydrate("pi-corrupt"));

        // 缺 instanceId
        store.write("pi-noid", FlowSnapshotStore.FILE_INSTANCE_SNAPSHOT, "{\"snapshotVersion\":1}");
        assertNull(svc.rehydrate("pi-noid"), "缺 instanceId 必须拒绝重建");

        // null 入参
        assertNull(svc.loadSnapshot(null));
        assertNull(svc.rehydrate(null));
        assertFalse(svc.saveSnapshot(null, ProcessInstanceSnapshotService.REASON_MANUAL));
    }

    @Test
    @DisplayName("B5-7 未注入 Store 时退化为 no-op（不阻断引擎启动）")
    void noStoreDegradesToNoOp() {
        ProcessInstanceSnapshotService svc = newService(null);
        assertFalse(svc.saveSnapshot(buildInstance(), ProcessInstanceSnapshotService.REASON_MANUAL));
        assertNull(svc.loadSnapshot(INST));
        assertNull(svc.rehydrate(INST));
        assertFalse(svc.hasSnapshot(INST));
    }

    // ==================== 6. 快照元数据与版本 ====================

    @Test
    @DisplayName("B5-8 快照含版本/时间/原因/统计，且高版本快照尽力解析")
    void snapshotMetadataAndVersionTolerance() {
        InMemoryStore store = new InMemoryStore();
        ProcessInstanceSnapshotService svc = newService(store);
        ProcessInstance inst = buildInstance();

        svc.saveSnapshot(inst, ProcessInstanceSnapshotService.REASON_ACTIVITY_COMPLETED);
        Map<String, Object> raw = svc.loadSnapshot(INST);
        assertNotNull(raw);
        assertEquals(ProcessInstanceSnapshotService.SNAPSHOT_VERSION, raw.get("snapshotVersion"));
        assertEquals(ProcessInstanceSnapshotService.REASON_ACTIVITY_COMPLETED, raw.get("reason"));
        assertEquals(INST, raw.get("instanceId"));
        assertEquals("architect-pipeline", raw.get("definitionId"));
        assertTrue(raw.get("savedAt") instanceof Number);
        assertEquals(2, ((List<?>) raw.get("swimLanes")).size());
        assertEquals(1, ((List<?>) raw.get("tokens")).size());
        assertEquals(0, ((Number) raw.get("droppedRuntimeHandles")).intValue(),
            "未设置 transient 句柄时应为 0");

        // 高版本快照：警告但仍尽力解析（不因版本号直接拒绝）
        store.write("pi-future", FlowSnapshotStore.FILE_INSTANCE_SNAPSHOT,
            "{\"snapshotVersion\":99,\"instanceId\":\"pi-future\",\"instance\":{\"status\":\"RUNNING\"},"
            + "\"swimLanes\":[],\"tokens\":[],\"savedAt\":1}");
        ProcessInstance r = svc.rehydrate("pi-future");
        assertNotNull(r, "高版本快照应尽力解析而非直接丢弃");
        assertEquals("pi-future", r.getInstanceId());
        assertEquals(ProcessStatus.RUNNING, r.getStatus());
    }

    @Test
    @DisplayName("B5-9 快照自身可被再次快照（幂等、无累积污染）")
    void snapshotOfRehydratedInstanceIsStable() {
        InMemoryStore store = new InMemoryStore();
        ProcessInstanceSnapshotService svc = newService(store);
        svc.saveSnapshot(buildInstance(), ProcessInstanceSnapshotService.REASON_PAUSE);

        ProcessInstance r1 = svc.rehydrate(INST);
        assertNotNull(r1);
        svc.saveSnapshot(r1, ProcessInstanceSnapshotService.REASON_MANUAL);
        ProcessInstance r2 = svc.rehydrate(INST);
        assertNotNull(r2);

        assertEquals(r1.getCurrentActivityId(), r2.getCurrentActivityId());
        assertEquals(r1.getSwimLaneInstances().size(), r2.getSwimLaneInstances().size());
        assertEquals(r1.getTokens().size(), r2.getTokens().size());
        assertEquals(r1.getContext().get("intent"), r2.getContext().get("intent"));
        // 只读标记不因再快照而膨胀出重复键
        assertEquals(Boolean.TRUE, r2.getContext().get(ProcessInstanceSnapshotService.KEY_REHYDRATED));
    }

    @Test
    @DisplayName("B5-11 时序保护：旧 stateVersion 不得覆盖新状态（D-W19）")
    void staleStateVersionCannotOverwriteNewer() {
        InMemoryStore store = new InMemoryStore();
        ProcessInstanceSnapshotService svc = newService(store);
        ProcessInstance inst = buildInstance();

        svc.saveSnapshot(inst, ProcessInstanceSnapshotService.REASON_PAUSE);
        Map<String, Object> first = svc.loadSnapshot(INST);
        assertNotNull(first);
        assertTrue(first.get("stateVersion") instanceof Number, "快照必须带 stateVersion 供审计");
        long v1 = ((Number) first.get("stateVersion")).longValue();

        assertTrue(svc.isStaleWrite(INST, v1 - 1), "更旧的版本必须判为陈旧、跳过写入");
        assertFalse(svc.isStaleWrite(INST, v1 + 1), "更新的版本必须允许写入");
        assertFalse(svc.isStaleWrite("pi-never-written", 1), "无落盘记录时不得拦截");

        // 正常路径：更新状态落盘后版本递增，读回的是新状态
        inst.getContext().put("_humanConfirmRequired", Boolean.TRUE);
        svc.saveSnapshot(inst, ProcessInstanceSnapshotService.REASON_ACTIVITY_COMPLETED);
        Map<String, Object> second = svc.loadSnapshot(INST);
        assertNotNull(second);
        assertTrue(((Number) second.get("stateVersion")).longValue() > v1);
        assertEquals(ProcessInstanceSnapshotService.REASON_ACTIVITY_COMPLETED, second.get("reason"));
        assertEquals(Boolean.TRUE, svc.rehydrate(INST).getContext().get("_humanConfirmRequired"));
    }

    @Test
    @DisplayName("B5-10 空集合/空 context 边界")
    void emptyCollectionsAreSafe() {
        InMemoryStore store = new InMemoryStore();
        ProcessInstanceSnapshotService svc = newService(store);
        ProcessInstance bare = new ProcessInstance();
        bare.setInstanceId("pi-bare");
        bare.setStatus(ProcessStatus.RUNNING);
        bare.setContext(new HashMap<>());

        assertTrue(svc.saveSnapshot(bare, ProcessInstanceSnapshotService.REASON_MANUAL));
        ProcessInstance r = svc.rehydrate("pi-bare");
        assertNotNull(r);
        assertEquals("pi-bare", r.getInstanceId());
        assertEquals(ProcessStatus.RUNNING, r.getStatus());
        assertTrue(r.getSwimLaneInstances().isEmpty());
        assertTrue(r.getTokens().isEmpty());
        assertNull(r.getCurrentActivityId());
        assertTrue(ProcessInstanceSnapshotService.isRehydrated(r));
    }
}
