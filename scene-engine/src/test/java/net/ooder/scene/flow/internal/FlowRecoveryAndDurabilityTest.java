package net.ooder.scene.flow.internal;

import net.ooder.bpm.enums.ProcessStatus;
import net.ooder.scene.flow.SkillFlowEngine;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.persistence.FlowSnapshotStore;
import net.ooder.scene.flow.persistence.ProcessInstanceSnapshotService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.alibaba.fastjson2.JSON;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★ 2026-10-11：**冷启动恢复 + 断点强一致落盘** 回归用例。
 *
 * <p>锁定本次改动的不变量：</p>
 * <ol>
 *   <li>{@code saveSnapshotStrict} 成功写盘、失败<b>重试</b>、彻底失败<b>返回 false 不抛</b>；</li>
 *   <li>{@code listSnapshotInstanceIds} 透传 store 枚举；默认实现返回空（不改契约）；</li>
 *   <li>{@code FlowRecoveryService.recoverAll()}：RUNNING 回填并重调度；PAUSED 仅回填；
 *       终态跳过；已在内存不覆盖；受上限保护。</li>
 * </ol>
 *
 * <p>不依赖真 VFS：用内存/可故障注入的 {@link FlowSnapshotStore} 实现。</p>
 */
class FlowRecoveryAndDurabilityTest {

    // ==================== 可故障注入的内存 Store ====================

    /** 可配置"先失败 N 次"或"恒失败"的 Store，用于验证严格落盘的重试语义。 */
    private static final class FlakyStore implements FlowSnapshotStore {
        final Map<String, String> files = new ConcurrentHashMap<>();
        final Set<String> ids = ConcurrentHashMap.newKeySet();
        int remainingFailures;
        boolean alwaysFail;

        FlakyStore(int remainingFailures) {
            this.remainingFailures = remainingFailures;
        }

        static FlakyStore always() {
            FlakyStore s = new FlakyStore(0);
            s.alwaysFail = true;
            return s;
        }

        @Override
        public void write(String processInstId, String fileName, String content) {
            if (alwaysFail) {
                throw new RuntimeException("simulated VFS outage");
            }
            if (remainingFailures > 0) {
                remainingFailures--;
                throw new RuntimeException("simulated transient VFS error");
            }
            files.put(processInstId + "/" + fileName, content);
            if (FILE_INSTANCE_SNAPSHOT.equals(fileName)) {
                ids.add(processInstId);
            }
        }

        @Override
        public String read(String processInstId, String fileName) {
            return files.get(processInstId + "/" + fileName);
        }

        @Override
        public List<String> listInstanceIds() {
            return new ArrayList<>(ids);
        }
    }

    /** 只实现 write/read 的 Store —— 用于验证 listInstanceIds 的**默认实现**返回空。 */
    private static final class BareStore implements FlowSnapshotStore {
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

    /** "索引"与"旧快照"分离的 Store：旧快照可先存在于 files 而未登记 index，用于验证回填。 */
    private static final class BackfillableStore implements FlowSnapshotStore {
        final Map<String, String> files = new ConcurrentHashMap<>();
        final Set<String> index = ConcurrentHashMap.newKeySet();

        /** 直接放一份"历史快照"（未经 write，故无索引标记）。 */
        void putLegacy(String instId, String content) {
            files.put(instId + "/" + FILE_INSTANCE_SNAPSHOT, content);
        }

        @Override
        public void write(String processInstId, String fileName, String content) {
            files.put(processInstId + "/" + fileName, content);
            if (FILE_INSTANCE_SNAPSHOT.equals(fileName)) {
                index.add(processInstId);
            }
        }

        @Override
        public String read(String processInstId, String fileName) {
            return files.get(processInstId + "/" + fileName);
        }

        @Override
        public List<String> listInstanceIds() {
            return new ArrayList<>(index);
        }

        @Override
        public int backfillIndex() {
            int n = 0;
            String suffix = "/" + FILE_INSTANCE_SNAPSHOT;
            for (String k : files.keySet()) {
                if (k.endsWith(suffix)) {
                    String id = k.substring(0, k.length() - suffix.length());
                    if (index.add(id)) {
                        n++;
                    }
                }
            }
            return n;
        }
    }

    // ==================== 1. 强一致落盘 ====================

    @Test
    @DisplayName("DUR-1 saveSnapshotStrict：成功落盘")
    void strictSaveWrites() {
        FlakyStore store = new FlakyStore(0);
        ProcessInstanceSnapshotService svc = new ProcessInstanceSnapshotService(store);
        assertTrue(svc.saveSnapshotStrict(buildInstance("pi-1", ProcessStatus.PAUSED, "act-a"), "PAUSE"));
        assertNotNull(store.read("pi-1", FlowSnapshotStore.FILE_INSTANCE_SNAPSHOT));
    }

    @Test
    @DisplayName("DUR-2 saveSnapshotStrict：先失败后成功（重试生效）")
    void strictSaveRetriesThenSucceeds() {
        FlakyStore store = new FlakyStore(1); // 第一次失败，第二次成功
        ProcessInstanceSnapshotService svc = new ProcessInstanceSnapshotService(store);
        assertTrue(svc.saveSnapshotStrict(buildInstance("pi-2", ProcessStatus.RUNNING, "act-b"), "ACTIVITY_STARTED"));
        assertNotNull(store.read("pi-2", FlowSnapshotStore.FILE_INSTANCE_SNAPSHOT));
        assertEquals(0, store.remainingFailures, "应恰好消耗一次失败（重试命中）");
    }

    @Test
    @DisplayName("DUR-3 saveSnapshotStrict：重试耗尽 → 返回 false，不抛")
    void strictSaveFailsGracefully() {
        FlakyStore store = FlakyStore.always();
        ProcessInstanceSnapshotService svc = new ProcessInstanceSnapshotService(store);
        assertFalse(svc.saveSnapshotStrict(buildInstance("pi-3", ProcessStatus.RUNNING, "act-c"), "ACTIVITY_COMPLETED"));
    }

    @Test
    @DisplayName("DUR-4 listSnapshotInstanceIds：透传 store 枚举；默认实现返回空")
    void listSnapshotInstanceIds() {
        FlakyStore store = new FlakyStore(0);
        ProcessInstanceSnapshotService svc = new ProcessInstanceSnapshotService(store);
        svc.saveSnapshotStrict(buildInstance("pi-4a", ProcessStatus.RUNNING, "a"), "MANUAL");
        svc.saveSnapshotStrict(buildInstance("pi-4b", ProcessStatus.PAUSED, "b"), "MANUAL");
        List<String> ids = svc.listSnapshotInstanceIds();
        assertTrue(ids.contains("pi-4a") && ids.contains("pi-4b"), "应枚举出两个实例: " + ids);

        // 默认实现（BareStore 未覆盖）→ 空列表（不改变既有实现的契约）
        ProcessInstanceSnapshotService bare = new ProcessInstanceSnapshotService(new BareStore());
        assertTrue(bare.listSnapshotInstanceIds().isEmpty());
    }

    // ==================== 2. 冷启动恢复 ====================

    @Test
    @DisplayName("REC-1 RUNNING 实例：回填引擎并重调度")
    void recoveryResumesRunning() throws Exception {
        FlakyStore store = new FlakyStore(0);
        ProcessInstanceSnapshotService svc = new ProcessInstanceSnapshotService(store);
        svc.saveSnapshotStrict(buildInstance("pi-run", ProcessStatus.RUNNING, "act-run"), "MANUAL");

        SkillFlowEngine engine = new SkillFlowEngine();
        FlowRecoveryService recovery = newRecovery(engine, svc, 100);

        recovery.recoverAll();

        ProcessInstance registered = engine.getInstance("pi-run");
        assertNotNull(registered, "RUNNING 非终态实例必须被回填");
    }

    @Test
    @DisplayName("REC-2 PAUSED 实例：回填但**不**自动重调度（等待人工/事件）")
    void recoveryRegistersPausedWithoutResuming() throws Exception {
        FlakyStore store = new FlakyStore(0);
        ProcessInstanceSnapshotService svc = new ProcessInstanceSnapshotService(store);
        svc.saveSnapshotStrict(buildInstance("pi-paused", ProcessStatus.PAUSED, "human_confirm"), "PAUSE");

        SkillFlowEngine engine = new SkillFlowEngine();
        FlowRecoveryService recovery = newRecovery(engine, svc, 100);

        recovery.recoverAll();

        ProcessInstance registered = engine.getInstance("pi-paused");
        assertNotNull(registered, "PAUSED 非终态实例必须被回填");
        assertEquals(ProcessStatus.PAUSED, registered.getStatus(), "PAUSED 不得被自动改为 RUNNING");
    }

    @Test
    @DisplayName("REC-3 终态实例：跳过（不回填）")
    void recoverySkipsTerminalStates() throws Exception {
        FlakyStore store = new FlakyStore(0);
        ProcessInstanceSnapshotService svc = new ProcessInstanceSnapshotService(store);
        svc.saveSnapshotStrict(buildInstance("pi-done", ProcessStatus.COMPLETED, "end"), "MANUAL");
        svc.saveSnapshotStrict(buildInstance("pi-cancel", ProcessStatus.CANCELLED, "x"), "TERMINATE");
        svc.saveSnapshotStrict(buildInstance("pi-fail", ProcessStatus.FAILED, "y"), "MANUAL");

        SkillFlowEngine engine = new SkillFlowEngine();
        FlowRecoveryService recovery = newRecovery(engine, svc, 100);

        recovery.recoverAll();

        assertNull(engine.getInstance("pi-done"));
        assertNull(engine.getInstance("pi-cancel"));
        assertNull(engine.getInstance("pi-fail"));
    }

    @Test
    @DisplayName("REC-4 已在内存的实例：不覆盖（幂等）")
    void recoveryDoesNotOverwriteLiveInstance() throws Exception {
        FlakyStore store = new FlakyStore(0);
        ProcessInstanceSnapshotService svc = new ProcessInstanceSnapshotService(store);
        svc.saveSnapshotStrict(buildInstance("pi-live", ProcessStatus.PAUSED, "old-act"), "PAUSE");

        SkillFlowEngine engine = new SkillFlowEngine();
        ProcessInstance live = buildInstance("pi-live", ProcessStatus.RUNNING, "new-act");
        engine.registerProcessInstance(live);

        FlowRecoveryService recovery = newRecovery(engine, svc, 100);
        recovery.recoverAll();

        assertSame(live, engine.getInstance("pi-live"), "活跃实例不得被快照再水化结果覆盖");
        assertEquals("new-act", engine.getInstance("pi-live").getCurrentActivityId());
    }

    @Test
    @DisplayName("REC-5 恢复上限：超出 max 不再恢复")
    void recoveryRespectsMax() throws Exception {
        FlakyStore store = new FlakyStore(0);
        ProcessInstanceSnapshotService svc = new ProcessInstanceSnapshotService(store);
        for (int i = 0; i < 5; i++) {
            svc.saveSnapshotStrict(buildInstance("pi-cap-" + i, ProcessStatus.PAUSED, "a"), "PAUSE");
        }

        SkillFlowEngine engine = new SkillFlowEngine();
        FlowRecoveryService recovery = newRecovery(engine, svc, 2); // 上限 2

        recovery.recoverAll();

        int recovered = 0;
        for (int i = 0; i < 5; i++) {
            if (engine.getInstance("pi-cap-" + i) != null) {
                recovered++;
            }
        }
        assertEquals(2, recovered, "应恰好恢复上限许可的数量");
    }

    @Test
    @DisplayName("REC-6 空快照集合：无异常、无回填")
    void recoveryHandlesEmpty() throws Exception {
        FlakyStore store = new FlakyStore(0);
        ProcessInstanceSnapshotService svc = new ProcessInstanceSnapshotService(store);
        SkillFlowEngine engine = new SkillFlowEngine();
        FlowRecoveryService recovery = newRecovery(engine, svc, 100);

        recovery.recoverAll();
        assertTrue(engine.getAllInstances().isEmpty());
    }

    @Test
    @DisplayName("REC-7 历史快照迁移：索引为空时自动回填旧快照并恢复")
    void recoveryBackfillsLegacySnapshots() throws Exception {
        BackfillableStore store = new BackfillableStore();
        ProcessInstanceSnapshotService svc = new ProcessInstanceSnapshotService(store);
        // "旧快照"：直接落盘、无索引标记（模拟索引机制引入前落盘），内容为合法 PAUSED 快照
        ProcessInstance legacy = buildInstance("pi-legacy", ProcessStatus.PAUSED, "human_confirm");
        store.putLegacy("pi-legacy", JSON.toJSONString(svc.toSnapshotMap(legacy, "PAUSE")));

        SkillFlowEngine engine = new SkillFlowEngine();
        FlowRecoveryService recovery = newRecovery(engine, svc, 100);
        setField(recovery, "indexBackfillEnabled", true);   // 开启一次性回填

        recovery.recoverAll();

        assertTrue(store.index.contains("pi-legacy"), "旧快照应被回填登记到索引");
        assertNotNull(engine.getInstance("pi-legacy"), "旧快照应被回填并恢复");
    }

    @Test
    @DisplayName("REC-8 resume-enabled=false：RUNNING 仅回填、不重调度（灰度/只读验证）")
    void recoveryResumeDisabledRegistersWithoutResume() throws Exception {
        FlakyStore store = new FlakyStore(0);
        ProcessInstanceSnapshotService svc = new ProcessInstanceSnapshotService(store);
        svc.saveSnapshotStrict(buildInstance("pi-noresume", ProcessStatus.RUNNING, "act-x"), "MANUAL");

        SpyEngine engine = new SpyEngine();
        FlowRecoveryService recovery = newRecovery(engine, svc, 100);
        setField(recovery, "resumeEnabled", false);

        recovery.recoverAll();

        assertNotNull(engine.getInstance("pi-noresume"), "RUNNING 应被回填");
        assertEquals(0, engine.resumeCalls, "重调度被禁用时不得调用 scheduleRecoveredExecution");
    }

    // ==================== 辅助 ====================

    /** 记录 scheduleRecoveredExecution 调用次数的引擎（验证 resume-enabled 开关）。 */
    private static final class SpyEngine extends SkillFlowEngine {
        int resumeCalls = 0;

        @Override
        public boolean scheduleRecoveredExecution(String instanceId) {
            resumeCalls++;
            return true;
        }
    }

    private static ProcessInstance buildInstance(String id, ProcessStatus status, String activityId) {
        ProcessInstance inst = new ProcessInstance();
        inst.setInstanceId(id);
        inst.setDefinitionId("architect-pipeline");
        inst.setStatus(status);
        inst.setCurrentActivityId(activityId);
        Map<String, Object> ctx = new LinkedHashMap<>();
        ctx.put("intent", "CREATE");
        inst.setContext(ctx);
        return inst;
    }

    /** 通过反射装配 FlowRecoveryService（其依赖为私有字段注入，测试无需 Spring 容器）。 */
    private static FlowRecoveryService newRecovery(SkillFlowEngine engine,
                                                    ProcessInstanceSnapshotService svc,
                                                    int max) throws Exception {
        FlowRecoveryService recovery = new FlowRecoveryService();
        setField(recovery, "skillFlowEngine", engine);
        setField(recovery, "snapshotService", svc);
        setField(recovery, "enabled", true);
        setField(recovery, "maxInstances", max);
        setField(recovery, "delayMs", 0L);
        setField(recovery, "scanTimeoutMs", 30000L);
        setField(recovery, "rehydrateTimeoutMs", 30000L);
        setField(recovery, "indexBackfillEnabled", false);
        setField(recovery, "backfillTimeoutMs", 30000L);
        setField(recovery, "resumeEnabled", true);
        return recovery;
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getDeclaredField(name);
        f.setAccessible(true);
        f.set(target, value);
    }
}
