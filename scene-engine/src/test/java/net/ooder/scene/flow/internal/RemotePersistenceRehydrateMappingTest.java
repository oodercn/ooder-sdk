package net.ooder.scene.flow.internal;

import net.ooder.bpm.enums.ProcessStatus;
import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.remote.WorkflowBridge;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * ★★★ #16 回归用例（2026-09-13）：重启后**再水化实例**的远端映射恢复策略。
 *
 * <p><b>背景</b>：{@code RemotePersistenceDelegator.localToRemoteInstId} 是进程内内存表，重启即失；
 * B5 再水化只重建本地实例图 → 后续 {@code delegate*} 抛
 * "远程实例不存在…请先调用createRemoteProcessInstance"，使重启恢复止步于起步阶段。</p>
 *
 * <p><b>本用例锁定三条策略不变量</b>（对应"先探测再决定"）：</p>
 * <ol>
 *   <li><b>探测命中</b> → 恢复**自映射**且**零远端写**（不调用 {@code newProcess}）；</li>
 *   <li><b>探测未命中</b> → 返回 null 且**拒绝补建**（{@code newProcess} 调用数必须为 0，
 *       避免产生重复远端流程实例）；</li>
 *   <li><b>远端不可用 / 无可探测活动 / 已有映射</b> → 不误调远端、可重复调用幂等。</li>
 * </ol>
 */
class RemotePersistenceRehydrateMappingTest {

    private static final String LOCAL_ID = "8d62c90a-385c-42aa-92de-aff6825814d5";
    private static final String ACT = "architect-pipeline__human_intent_confirm";

    /** 记录远端调用次数，用于断言"绝不补建/不误调" */
    private static final class Counters {
        final AtomicInteger newProcess = new AtomicInteger();
        final AtomicInteger probe = new AtomicInteger();
        final AtomicInteger instanceProbe = new AtomicInteger();
    }

    private WorkflowBridge stubBridge(boolean available, String probedActivityInstId, Counters c) {
        return stubBridge(available, probedActivityInstId, null, c);
    }

    private WorkflowBridge stubBridge(boolean available, String probedActivityInstId,
                                      String remoteInstanceState, Counters c) {
        return (WorkflowBridge) Proxy.newProxyInstance(
            WorkflowBridge.class.getClassLoader(),
            new Class<?>[]{WorkflowBridge.class},
            (proxy, method, args) -> {
                switch (method.getName()) {
                    case "isRemoteAvailable":
                        return available;
                    case "getRemoteActivityInstId":
                        c.probe.incrementAndGet();
                        return probedActivityInstId;
                    case "getProcessInstState":
                        c.instanceProbe.incrementAndGet();
                        return remoteInstanceState;
                    case "newProcess":
                        c.newProcess.incrementAndGet();
                        return null;
                    case "toString":
                        return "stubWorkflowBridge";
                    case "hashCode":
                        return System.identityHashCode(proxy);
                    case "equals":
                        return proxy == args[0];
                    default:
                        return defaultValue(method.getReturnType());
                }
            });
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) return false;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == double.class) return 0d;
        if (type == float.class) return 0f;
        if (type == short.class) return (short) 0;
        if (type == byte.class) return (byte) 0;
        if (type == char.class) return (char) 0;
        return null;
    }

    private RemotePersistenceDelegator delegatorWith(WorkflowBridge bridge) throws Exception {
        RemotePersistenceDelegator d = new RemotePersistenceDelegator();
        Field f = RemotePersistenceDelegator.class.getDeclaredField("workflowBridge");
        f.setAccessible(true);
        f.set(d, bridge);
        return d;
    }

    private ProcessInstance rehydratedInstance() {
        ProcessInstance inst = new ProcessInstance();
        inst.setInstanceId(LOCAL_ID);
        inst.setDefinitionId("architect-pipeline");
        inst.setStatus(ProcessStatus.PAUSED);
        inst.setCurrentActivityId(ACT);
        inst.setUserId("admin");
        // 模拟再水化标记（真实路径由 ProcessInstanceSnapshotService 写入）
        inst.getContext().put("_rehydrated", Boolean.TRUE);
        return inst;
    }

    // ==================== 1. 探测命中 → 自映射 + 零远端写 ====================

    @Test
    @DisplayName("#16-1 探测命中：恢复自映射、零远端写、可重复调用幂等")
    void probeHitRestoresSelfMappingWithoutRemoteWrite() throws Exception {
        Counters c = new Counters();
        RemotePersistenceDelegator d = delegatorWith(stubBridge(true, "rai-001", c));
        ProcessInstance inst = rehydratedInstance();

        String remoteId = d.ensureRemoteMappingForRehydrated(inst, null);
        assertEquals(LOCAL_ID, remoteId, "命中时应恢复为**自映射**（远端 id 与本地 id 同体）");
        assertEquals(0, c.newProcess.get(), "★ 命中时绝不允许调用 newProcess（防重复远端实例）");
        assertEquals(1, c.probe.get());

        // 幂等：已有映射 → 不再探测
        String again = d.ensureRemoteMappingForRehydrated(inst, null);
        assertEquals(LOCAL_ID, again);
        assertEquals(1, c.probe.get(), "已有映射后不应重复探测远端");

        // 映射已恢复 → delegateVfsSave 不再抛"远程实例不存在"
        // （以不抛异常作为判据；vfsSave 由 stub 默认返回 false，故此处只验证不再抛映射缺失异常）
        assertFalse(isRemoteInstanceMissing(d, inst),
            "映射恢复后不应再出现『远程实例不存在』");
    }

    /** 以 delegateRouteBackToRemote 探测映射是否可用（避免依赖 vfsSave 返回值语义） */
    private boolean isRemoteInstanceMissing(RemotePersistenceDelegator d, ProcessInstance inst) {
        try {
            d.delegateRouteBackToRemote(inst, "any-activity", "any-history");
            return false;
        } catch (RuntimeException e) {
            String msg = String.valueOf(e.getMessage());
            if (msg.contains("远程实例不存在")) {
                return true;
            }
            // 其他失败（如活动实例不存在）说明映射已恢复 → 视为"不再缺映射"
            return false;
        }
    }

    // ==================== 2. 探测未命中 → 拒绝补建 ====================

    @Test
    @DisplayName("#16-2 探测未命中：返回 null 且**拒绝补建**（newProcess 调用数=0）")
    void probeMissRefusesToCreateDuplicateRemoteInstance() throws Exception {
        Counters c = new Counters();
        RemotePersistenceDelegator d = delegatorWith(stubBridge(true, null, c));
        ProcessInstance inst = rehydratedInstance();

        assertNull(d.ensureRemoteMappingForRehydrated(inst, null), "未命中必须返回 null");
        assertEquals(0, c.newProcess.get(),
            "★ 未命中时绝不允许补建 —— 否则会产生重复远端流程实例（用户待办出现两条）");
        assertTrue(c.probe.get() >= 1, "应至少探测一次");

        // 映射仍缺失 → 远端操作保持显式失败（非静默）
        assertTrue(isRemoteInstanceMissing(d, inst),
            "未命中时后续远端操作应保持显式『远程实例不存在』，由调用方按远端不可用降级");
    }

    // ==================== 3. 远端不可用 / 无可探测活动 ====================

    @Test
    @DisplayName("#16-3 远端不可用或无可探测活动：不误调远端、返回 null")
    void unavailableOrNoProbeActivitySkipsSafely() throws Exception {
        Counters c1 = new Counters();
        RemotePersistenceDelegator d1 = delegatorWith(stubBridge(false, "rai-001", c1));
        assertNull(d1.ensureRemoteMappingForRehydrated(rehydratedInstance(), null));
        assertEquals(0, c1.probe.get(), "远端不可用时不应发起探测调用");
        assertEquals(0, c1.newProcess.get());

        Counters c2 = new Counters();
        RemotePersistenceDelegator d2 = delegatorWith(stubBridge(true, "rai-001", c2));
        ProcessInstance noActivity = rehydratedInstance();
        noActivity.setCurrentActivityId(null);
        assertNull(d2.ensureRemoteMappingForRehydrated(noActivity, null),
            "无可探测活动且无定义时无法探测 → 返回 null");
        assertEquals(0, c2.probe.get());
        assertEquals(0, c2.newProcess.get());
    }

    // ==================== 3b. 惰性探测（delegate 路径再探一次） ====================

    @Test
    @DisplayName("#16-5 惰性探测：delegate 路径映射缺失时再探一次 → 命中即恢复且不抛、不补建")
    void lazyProbeRestoresMappingOnDelegatePath() throws Exception {
        Counters c = new Counters();
        RemotePersistenceDelegator d = delegatorWith(stubBridge(true, "rai-777", c));
        ProcessInstance inst = rehydratedInstance();

        // 未经 ensureRemoteMappingForRehydrated，直接走 delegate* → 触发惰性探测
        // （stub 的 completeProcessInst 默认返回 false，不会抛异常）
        d.delegateCompleteToRemote(inst);
        assertEquals(1, c.probe.get(), "映射缺失时应在实际需要远端操作的那一刻探测一次");
        assertEquals(0, c.newProcess.get(), "★ 惰性探测命中后仍不得补建");

        // 映射已恢复 → 后续调用不再探测
        d.delegateCompleteToRemote(inst);
        assertEquals(1, c.probe.get(), "映射恢复后不应重复探测");
    }

    @Test
    @DisplayName("#16-6 惰性探测未命中：保持显式『远程实例不存在』失败（非静默）")
    void lazyProbeMissKeepsExplicitFailure() throws Exception {
        Counters c = new Counters();
        RemotePersistenceDelegator d = delegatorWith(stubBridge(true, null, c));
        ProcessInstance inst = rehydratedInstance();

        RuntimeException ex = assertThrows(RuntimeException.class, () -> d.delegateCompleteToRemote(inst));
        assertTrue(String.valueOf(ex.getMessage()).contains("远程实例不存在"),
            "未命中必须保持显式失败语义，由上层决定降级");
        assertEquals(0, c.newProcess.get(), "★ 未命中时绝不允许补建（防重复远端实例）");
    }

    // ==================== 3c. 实例级探测优先（#18 场景回归） ====================

    @Test
    @DisplayName("#16-7 实例级命中(活动级未命中)：远端已建实例但无活动镜像 → 仍恢复自映射、零远端写")
    void instanceLevelProbeWinsEvenWithoutActivityMirror() throws Exception {
        Counters c = new Counters();
        // 实例级探测返回 running（远端已知实例），活动级探测返回 null（活动镜像未路由）
        RemotePersistenceDelegator d = delegatorWith(stubBridge(true, null, "running", c));
        ProcessInstance inst = rehydratedInstance();

        String remoteId = d.ensureRemoteMappingForRehydrated(inst, null);
        assertEquals(LOCAL_ID, remoteId, "★ 实例级证据足以确认远端已知该实例（此前活动级探测在此场景恒假阴性）");
        assertEquals(0, c.newProcess.get(), "不得补建");
        assertEquals(1, c.instanceProbe.get(), "应首选实例级探测");
        assertEquals(0, c.probe.get(), "实例级命中后不应再做活动级探测");
    }

    @Test
    @DisplayName("#16-8 实例级未命中 + 活动级命中：回退活动级证据恢复自映射")
    void activityLevelFallbackStillWorks() throws Exception {
        Counters c = new Counters();
        RemotePersistenceDelegator d = delegatorWith(stubBridge(true, "rai-002", null, c));
        ProcessInstance inst = rehydratedInstance();

        String remoteId = d.ensureRemoteMappingForRehydrated(inst, null);
        assertEquals(LOCAL_ID, remoteId, "活动级命中同样足以恢复自映射");
        assertEquals(1, c.instanceProbe.get());
        assertEquals(1, c.probe.get(), "实例级未命中后应回退活动级探测");
        assertEquals(0, c.newProcess.get());
    }

    @Test
    @DisplayName("#16-9 实例级与活动级均未命中：拒绝补建（保持 #16-2 语义）")
    void bothProbesMissRefuseToCreate() throws Exception {
        Counters c = new Counters();
        RemotePersistenceDelegator d = delegatorWith(stubBridge(true, null, null, c));
        ProcessInstance inst = rehydratedInstance();

        assertNull(d.ensureRemoteMappingForRehydrated(inst, null));
        assertEquals(1, c.instanceProbe.get());
        assertTrue(c.probe.get() >= 1, "两级证据都没有时活动级应至少探测过一次（直查+命名空间回退）");
        assertEquals(0, c.newProcess.get(), "★ 仍不得补建");
    }

    // ==================== 4. 入参健壮性 ====================

    @Test
    @DisplayName("#16-4 入参健壮性：null/无 id 一律 null 且不抛")
    void nullSafety() throws Exception {
        Counters c = new Counters();
        RemotePersistenceDelegator d = delegatorWith(stubBridge(true, "rai-001", c));
        assertNull(d.ensureRemoteMappingForRehydrated(null, null));
        assertNull(d.ensureRemoteMappingForRehydrated(new ProcessInstance(), null));
        assertEquals(0, c.probe.get());
        assertEquals(0, c.newProcess.get());
    }
}
