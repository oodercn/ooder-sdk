package net.ooder.scene.flow.internal;

import net.ooder.scene.flow.instance.ProcessInstance;
import net.ooder.scene.flow.remote.WorkflowBridge;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * D-W43：D-W20 回写前"未命中"的判别。
 *
 * <p>硬约束：查不到该活动的远端实例时不能一律跳过——
 * 远端仍停在 START 必须返回 false（否则 START 永不完成、流程静默死在起点）；
 * 远端已推进到下一活动才允许返回 true。</p>
 */
class RemotePersistenceDelegatorDw43Test {

    private static final String INST = "inst-dw43-1";
    private static final String START = "doc-leave-approval__start";

    @SuppressWarnings("unchecked")
    private static RemotePersistenceDelegator delegator(WorkflowBridge bridge) throws Exception {
        RemotePersistenceDelegator d = new RemotePersistenceDelegator();
        Field bf = RemotePersistenceDelegator.class.getDeclaredField("workflowBridge");
        bf.setAccessible(true);
        bf.set(d, bridge);
        Field mf = RemotePersistenceDelegator.class.getDeclaredField("localToRemoteInstId");
        mf.setAccessible(true);
        ((Map<String, String>) mf.get(d)).put(INST, INST);
        return d;
    }

    private static ProcessInstance instance() {
        ProcessInstance p = new ProcessInstance();
        p.setInstanceId(INST);
        p.setDefinitionId("doc-leave-approval");
        return p;
    }

    @Test
    @DisplayName("远端仍停在 START 但按定义查不到 ⇒ 返回 false，且不得 completeActivity")
    void stillAtStartButLookupMissReturnsFalse() throws Exception {
        WorkflowBridge bridge = mock(WorkflowBridge.class);
        when(bridge.listUnfinishedActivityDefIds(INST)).thenReturn(List.of(START));

        boolean ok = delegator(bridge).completeRemoteActivityIfActive(instance(), START, null);

        assertFalse(ok, "远端仍停在 START，必须返回 false，不能静默跳过");
        verify(bridge, never()).completeActivity(anyString(), anyString());
    }

    @Test
    @DisplayName("远端已推进到 apply ⇒ 跳过回写返回 true，且不得 completeActivity")
    void advancedToNextActivityReturnsTrue() throws Exception {
        WorkflowBridge bridge = mock(WorkflowBridge.class);
        when(bridge.listUnfinishedActivityDefIds(INST))
                .thenReturn(List.of("doc-leave-approval__apply"));

        boolean ok = delegator(bridge).completeRemoteActivityIfActive(instance(), START, null);

        assertTrue(ok, "远端已推进到下一活动，应跳过回写并返回 true");
        verify(bridge, never()).completeActivity(anyString(), anyString());
    }
}
